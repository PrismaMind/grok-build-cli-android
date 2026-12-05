package ai.grokbuild.phone.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Parcel
import android.util.Log
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

data class BinderState(val ping: Boolean, val permitted: Boolean)

data class ShellResult(
    val ok: Boolean,
    val exitCode: Int = -1,
    val stdout: String = "",
    val stderr: String = "",
    val message: String? = null,
    val timedOut: Boolean = false,
    val ordered: String = "",
)

data class ByteShellResult(
    val ok: Boolean,
    val exitCode: Int = -1,
    val stdout: ByteArray = byteArrayOf(),
    val stderr: String = "",
    val timedOut: Boolean = false,
)

/**
 * One-shot shell as uid 2000. Android `pm grant` of API_V23 is not Shizuku's allow list.
 * [ensurePermitted] asks Shizuku once; that can show Shizuku's confirmation.
 */
object ShizukuShell {
    const val PRIKAZ_PID_FILE = "/data/local/tmp/grokbuild-prikaz.pid"
    private const val TAG = "GrokBuild.Shizuku"
    private const val BINDER_TRIES = 20
    private const val BINDER_WAIT_MS = 400L
    private const val REQUEST_CODE = 10059
    private const val OPEN_ASK_MS = 60_000L
    private val askGate = Any()
    @Volatile private var inflight: CountDownLatch? = null
    @Volatile private var askedThisProcess = false

    /**
     * The binder often arrives a few seconds after the first ask. One check
     * made the update button give up and fall through to adb.
     */
    fun ready(context: Context): Boolean {
        val state = binderState(context)
        return state.ping && state.permitted
    }

    /**
     * Same wait as [ready], then one Shizuku permission request when the binder is up
     * and Shizuku's own allow list still says no. `pm grant` does not fill that list.
     */
    fun ensurePermitted(context: Context, waitMs: Long): Boolean {
        val state = binderState(context)
        if (state.ping && state.permitted) return true
        if (!shouldAskShizuku(state.ping, state.permitted, permanentlyDenied())) return false
        return requestAndWait(waitMs)
    }

    /** Asks at most once per process, from a background thread, when the app is opened. */
    fun askWhenOpened(context: Context) {
        if (askedThisProcess) return
        val app = context.applicationContext ?: context
        thread(name = "shizuku-permission", isDaemon = true) {
            if (askedThisProcess) return@thread
            val state = binderState(app)
            if (state.ping && state.permitted) {
                askedThisProcess = true
                return@thread
            }
            if (!shouldAskShizuku(state.ping, state.permitted, permanentlyDenied())) return@thread
            askedThisProcess = true
            requestAndWait(OPEN_ASK_MS)
        }
    }

    /** Same wait the update button uses, with the last ping and permission result. */
    fun binderState(context: Context): BinderState {
        var last = BinderState(ping = false, permitted = false)
        repeat(BINDER_TRIES) { attempt ->
            warm(context)
            last = BinderState(ping(), permitted())
            if (last.ping && last.permitted) return last
            if (attempt < BINDER_TRIES - 1) Thread.sleep(BINDER_WAIT_MS)
        }
        return last
    }

    /**
     * Stops the recorded command and its children. The pid must be a decimal
     * other than 0 or 1, and only that process group is killed.
     */
    internal fun commandStopScript(pidFile: String = PRIKAZ_PID_FILE): String =
        "pid=\$(tr -cd 0-9 < $pidFile 2>/dev/null); " +
            "case \$pid in ''|0|1) exit 0;; esac; " +
            "kill -9 -- -\$pid >/dev/null 2>&1; " +
            "kill -9 \$pid >/dev/null 2>&1; " +
            "rm -f $pidFile"

    /** Bounded so the reply is not held past the bridge grace. */
    fun killCommandGroup() {
        val proc = start(arrayOf("/system/bin/sh", "-c", commandStopScript())) ?: return
        val waiter = thread(name = "shizuku-kill", isDaemon = true) {
            runCatching { proc.waitFor() }
        }
        waiter.join(1_000)
        if (waiter.isAlive) runCatching { proc.destroyForcibly() }
    }

    fun exec(
        context: Context,
        argv: Array<String>,
        stdin: File? = null,
        timeoutMs: Long,
        beforeKill: () -> Unit = {},
        cwd: String? = null,
        env: Array<String>? = null,
        captureOrder: Boolean = false,
        readOrder: Boolean = true,
    ): ShellResult {
        if (!ready(context)) return shellUnavailable()
        val logging = captureOrder && ensureOrderLibrary(context)
        val launch = if (logging) {
            if (readOrder) discardOrderLog()
            orderArgv(argv, cwd)
        } else if (!cwd.isNullOrEmpty()) {
            arrayOf("/system/bin/env", "TMPDIR=$cwd", *argv)
        } else {
            argv
        }
        val proc = start(launch, env, cwd) ?: return shellDidNotStart()
        val capture = StreamOrder()
        val outThread = drainStream(proc.inputStream, stderr = false, capture)
        val errThread = drainStream(proc.errorStream, stderr = true, capture)
        val limit = timeoutMs.coerceAtLeast(1L)
        val killed = AtomicBoolean(false)
        val ended = AtomicBoolean(false)
        val onTimeout = {
            if (ended.compareAndSet(false, true)) {
                // Kill this process directly. A second shell here waits behind it and
                // holds the reply until that shell can start.
                runCatching { proc.destroyForcibly() }
            }
        }
        val watchdog = thread(name = "shizuku-watchdog", isDaemon = true) {
            try {
                Thread.sleep(limit)
            } catch (_: InterruptedException) {
                return@thread
            }
            killed.set(true)
            onTimeout()
        }
        if (stdin != null) {
            try {
                stdin.inputStream().use { input -> proc.outputStream.use { output -> input.copyTo(output) } }
            } catch (t: Throwable) {
                watchdog.interrupt()
                runCatching { proc.destroyForcibly() }
                return collected(capture, outThread, errThread, watchdog, killed, t.message ?: "package write failed")
            }
        } else {
            runCatching { proc.outputStream.close() }
        }
        val exit = awaitProcess(proc, limit, killed, onTimeout)
        watchdog.interrupt()
        val streams = readStreams(capture, outThread, errThread, watchdog, killed)
        val logged = if (logging && readOrder) runCatching { takeOrderLog() }.getOrNull() else null
        val stdout = logged?.stdout ?: streams.stdout
        val stderr = logged?.stderr ?: streams.stderr
        val ordered = logged?.ordered?.takeIf { it.isNotEmpty() } ?: streams.ordered
        if (exit != 0 || streams.timedOut) {
            return failedShellResult(exit, stdout, stderr, ordered, streams.timedOut)
        }
        return ShellResult(
            ok = true,
            exitCode = 0,
            stdout = stdout,
            stderr = stderr,
            ordered = ordered,
        )
    }

    /**
     * Writes [source] to [destPath] as uid 2000. The bytes go in on stdin.
     * [drainStream] is only the text coming back on stdout and stderr.
     */
    fun writeFile(context: Context, destPath: String, source: File, timeoutMs: Long): ShellResult =
        exec(
            context,
            arrayOf("/system/bin/sh", "-c", "cat > \"\$1\"", "_", destPath),
            stdin = source,
            timeoutMs = timeoutMs,
        )

    /**
     * Same watchdog as [exec]. Stdout stays bytes so a PNG is not decoded as text.
     */
    fun execBytes(context: Context, argv: Array<String>, timeoutMs: Long): ByteShellResult {
        if (!ready(context)) return ByteShellResult(ok = false, stderr = "Shizuku is unavailable")
        val proc = start(argv) ?: return ByteShellResult(ok = false, stderr = "Shizuku failed to start process")
        val stdout = ByteArrayOutputStream()
        val stderr = ByteArrayOutputStream()
        val outThread = thread(name = "shizuku-png", isDaemon = true) {
            runCatching {
                val input = proc.inputStream
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    stdout.write(buf, 0, n)
                }
            }
        }
        val errThread = thread(name = "shizuku-png-err", isDaemon = true) {
            runCatching {
                val input = proc.errorStream
                val buf = ByteArray(8 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    stderr.write(buf, 0, n)
                }
            }
        }
        val limit = timeoutMs.coerceAtLeast(1L)
        val killed = AtomicBoolean(false)
        val ended = AtomicBoolean(false)
        val onTimeout = {
            if (ended.compareAndSet(false, true)) {
                runCatching { proc.destroyForcibly() }
            }
        }
        val watchdog = thread(name = "shizuku-watchdog", isDaemon = true) {
            try {
                Thread.sleep(limit)
            } catch (_: InterruptedException) {
                return@thread
            }
            killed.set(true)
            onTimeout()
        }
        runCatching { proc.outputStream.close() }
        val exit = awaitProcess(proc, limit, killed, onTimeout)
        watchdog.interrupt()
        outThread.join(500)
        errThread.join(500)
        watchdog.join(500)
        val errText = stderr.toByteArray().toString(Charsets.UTF_8)
        val timedOut = killed.get()
        if (exit != 0 || timedOut) {
            return ByteShellResult(
                ok = false,
                exitCode = exit,
                stdout = stdout.toByteArray(),
                stderr = errText,
                timedOut = timedOut,
            )
        }
        return ByteShellResult(
            ok = true,
            exitCode = 0,
            stdout = stdout.toByteArray(),
            stderr = errText,
        )
    }

    /**
     * One copy of the write logger per process. The shell on the phone loads it
     * with LD_PRELOAD. A missing asset leaves the pipes as they are.
     */
    @Volatile private var orderLibReady = false

    /** Copy the write logger before the phone reports that the limit has started. */
    fun prepareOrderCapture(context: Context) {
        ensureOrderLibrary(context)
    }

    private fun ensureOrderLibrary(context: Context): Boolean {
        if (orderLibReady) return true
        val cached = File(context.cacheDir, "libgrokorder.so")
        try {
            context.assets.open("libgrokorder.so").use { input ->
                cached.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (_: Throwable) {
            return false
        }
        val proc = start(
            arrayOf("/system/bin/sh", "-c", "cat > $ORDER_LIB_PATH && chmod 755 $ORDER_LIB_PATH"),
            null,
            null,
        ) ?: return false
        val copied = try {
            cached.inputStream().use { input -> proc.outputStream.use { output -> input.copyTo(output) } }
            true
        } catch (_: Throwable) {
            runCatching { proc.destroyForcibly() }
            false
        }
        if (!copied) return false
        val waiter = thread(name = "shizuku-order-lib", isDaemon = true) { runCatching { proc.waitFor() } }
        waiter.join(5_000)
        if (waiter.isAlive) {
            runCatching { proc.destroyForcibly() }
            return false
        }
        if (runCatching { proc.exitValue() }.getOrDefault(-1) != 0) return false
        orderLibReady = true
        return true
    }

    private fun discardOrderLog() {
        shellBytes("rm -f $ORDER_LOG_PATH")
    }

    private fun takeOrderLog(): OrderedStreams? {
        val bytes = shellBytes("cat $ORDER_LOG_PATH 2>/dev/null; rm -f $ORDER_LOG_PATH")
        return parseOrderLog(bytes)
    }

    private fun shellBytes(script: String): ByteArray {
        val proc = start(arrayOf("/system/bin/sh", "-c", script), null, null) ?: return ByteArray(0)
        runCatching { proc.outputStream.close() }
        val out = ByteArrayOutputStream()
        val reader = thread(name = "shizuku-order-read", isDaemon = true) {
            runCatching { proc.inputStream.copyTo(out) }
        }
        val waiter = thread(name = "shizuku-order-wait", isDaemon = true) { runCatching { proc.waitFor() } }
        waiter.join(2_000)
        if (waiter.isAlive) runCatching { proc.destroyForcibly() }
        reader.join(500)
        return out.toByteArray()
    }

    /** What [exec] returns when the process exits nonzero or the limit hits. Message is not command output. */
    internal fun failedShellResult(
        exit: Int,
        stdout: String,
        stderr: String,
        ordered: String = "",
        timedOut: Boolean,
    ): ShellResult {
        val why = (stderr.ifBlank { stdout }).ifBlank {
            if (timedOut) "command timed out" else "command exited with code $exit"
        }
        return ShellResult(
            ok = false,
            exitCode = exit,
            stdout = stdout,
            stderr = stderr,
            message = why.take(300),
            timedOut = timedOut,
            ordered = ordered,
        )
    }

    internal fun shellUnavailable(): ShellResult = ShellResult(ok = false, message = "Shizuku is unavailable")

    internal fun shellDidNotStart(): ShellResult = ShellResult(ok = false, message = "Shizuku failed to start process")

    /**
     * Returns when the process exits, or when [limitMs] elapses.
     * A process that is still alive is destroyed. The caller keeps text it already read.
     */
    internal fun awaitProcess(
        proc: Process,
        limitMs: Long,
        killed: AtomicBoolean,
        onTimeout: () -> Unit = { runCatching { proc.destroyForcibly() } },
    ): Int {
        val waiter = thread(name = "shizuku-wait", isDaemon = true) {
            runCatching { proc.waitFor() }
        }
        waiter.join(limitMs.coerceAtLeast(1L))
        if (!waiter.isAlive) {
            return runCatching { proc.exitValue() }.getOrDefault(-1)
        }
        killed.set(true)
        onTimeout()
        return -1
    }

    private data class ReadStreams(
        val stdout: String,
        val stderr: String,
        val ordered: String,
        val timedOut: Boolean,
    )

    /** Stdout and stderr already read, including after the watchdog kills the process. */
    private fun readStreams(
        capture: StreamOrder,
        outThread: Thread,
        errThread: Thread,
        watchdog: Thread,
        killed: AtomicBoolean,
    ): ReadStreams {
        outThread.join(500)
        errThread.join(500)
        watchdog.join(500)
        val done = capture.finish()
        return ReadStreams(done.stdout, done.stderr, done.ordered, killed.get())
    }

    private fun collected(
        capture: StreamOrder,
        outThread: Thread,
        errThread: Thread,
        watchdog: Thread,
        killed: AtomicBoolean,
        message: String,
    ): ShellResult {
        val streams = readStreams(capture, outThread, errThread, watchdog, killed)
        return ShellResult(
            ok = false,
            stdout = streams.stdout,
            stderr = streams.stderr,
            ordered = streams.ordered,
            message = message,
            timedOut = streams.timedOut,
        )
    }

    private fun start(argv: Array<String>, env: Array<String>? = null, cwd: String? = null): Process? {
        return try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            )
            method.isAccessible = true
            method.invoke(null, argv, env, cwd) as? Process
        } catch (t: Throwable) {
            Log.w(TAG, "newProcess", t)
            null
        }
    }

    private fun permanentlyDenied(): Boolean = try {
        Shizuku.shouldShowRequestPermissionRationale()
    } catch (_: Throwable) {
        false
    }

    private fun requestAndWait(waitMs: Long): Boolean {
        val (latch, owner) = synchronized(askGate) {
            if (permitted()) return true
            val existing = inflight
            if (existing != null) {
                existing to false
            } else {
                val created = CountDownLatch(1)
                inflight = created
                created to true
            }
        }
        if (!owner) {
            latch.await(waitMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
            return permitted()
        }
        val listener = Shizuku.OnRequestPermissionResultListener { _, _ -> latch.countDown() }
        try {
            Shizuku.addRequestPermissionResultListener(listener)
            Log.i(TAG, "requestPermission")
            Shizuku.requestPermission(REQUEST_CODE)
            latch.await(waitMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            Log.w(TAG, "requestPermission", t)
        } finally {
            runCatching { Shizuku.removeRequestPermissionResultListener(listener) }
            synchronized(askGate) { if (inflight === latch) inflight = null }
            latch.countDown()
        }
        return permitted()
    }

    private fun ping(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    private fun permitted(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        Log.w(TAG, "checkSelfPermission", t)
        false
    }

    /**
     * Shizuku 13 only pushes a binder when this uid first becomes active.
     * An app that is already in front never gets another push, and
     * [ShizukuProvider.requestBinderForNonProviderProcess] does nothing in the
     * provider process. The manager still answers REQUEST_BINDER by transacting
     * the binder back to the binder we put in the broadcast.
     */
    private val replyBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != 1) return super.onTransact(code, data, reply, flags)
            val received = runCatching { data.readStrongBinder() }.getOrNull()
            runCatching { data.readString() }
            if (received != null) {
                Log.i(TAG, "binder from Shizuku manager")
                runCatching { Shizuku.onBinderReceived(received, clientPackage) }
            }
            return true
        }
    }

    @Volatile private var clientPackage: String = "ai.grokbuild.phone"

    private fun warm(context: Context) {
        if (ping()) return
        val app = context.applicationContext ?: context
        clientPackage = app.packageName
        runCatching {
            val bundle = Bundle()
            bundle.putBinder("binder", replyBinder)
            app.sendBroadcast(
                Intent("rikka.shizuku.intent.action.REQUEST_BINDER")
                    .setPackage("moe.shizuku.privileged.api")
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
                    .putExtra("data", bundle),
            )
        }
        runCatching { ShizukuProvider.requestBinderForNonProviderProcess(app) }
        runCatching {
            val uri = Uri.parse("content://${app.packageName}.shizuku")
            app.contentResolver.call(uri, ShizukuProvider.METHOD_GET_BINDER, null, null)
        }
        runCatching {
            app.contentResolver.acquireUnstableContentProviderClient("${app.packageName}.shizuku")?.close()
        }
    }
}
