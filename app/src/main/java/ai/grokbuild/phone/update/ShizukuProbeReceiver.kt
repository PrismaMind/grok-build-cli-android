package ai.grokbuild.phone.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import ai.grokbuild.phone.BuildConfig
import kotlin.concurrent.thread

/**
 * Debug-only status of the Shizuku binder in this app process.
 * Shell: am broadcast -n ai.grokbuild.phone/.update.ShizukuProbeReceiver -a ai.grokbuild.phone.DEV_PROBE
 * The line is in logcat under GrokBuild.Probe. A release build ignores the broadcast.
 */
class ShizukuProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        if (intent?.action != ACTION) return
        val pending = goAsync()
        val app = context.applicationContext ?: context
        thread(name = "shizuku-probe", isDaemon = true) {
            try {
                val state = ShizukuShell.binderState(app)
                val exec = if (state.ping && state.permitted) {
                    ShizukuShell.exec(app, arrayOf("echo", "probe-ok"), timeoutMs = 8_000).ok
                } else {
                    false
                }
                val line = shizukuProbeText(
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_CODE,
                    state.ping,
                    state.permitted,
                    exec,
                )
                Log.i(TAG, line)
            } catch (t: Throwable) {
                Log.w(TAG, "probe failed", t)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "ai.grokbuild.phone.DEV_PROBE"
        const val TAG = "GrokBuild.Probe"
    }
}
