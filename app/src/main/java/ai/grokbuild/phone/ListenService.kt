package ai.grokbuild.phone

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import ai.grokbuild.phone.net.LISTEN_NOTIFICATION_ID
import ai.grokbuild.phone.net.LOG_TAG
import ai.grokbuild.phone.net.listenerMayStop
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the process awake while a session is still working and the app is in the background.
 * The completion notice is a different notification. This one is silent and goes away in the foreground.
 */
class ListenService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val note = TaskAlerts.listeningNotification(this)
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(LISTEN_NOTIFICATION_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(LISTEN_NOTIFICATION_ID, note)
            }
            promoted.set(true)
        } catch (err: Exception) {
            Log.w(LOG_TAG, "listen foreground", err)
            running.set(false)
            stopSelf()
            return START_NOT_STICKY
        }
        if (!running.get()) {
            retire()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        promoted.set(false)
        super.onDestroy()
    }

    private fun retire() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        promoted.set(false)
    }

    companion object {
        private const val ARM_MS = 500L
        private val running = AtomicBoolean(false)
        private val promoted = AtomicBoolean(false)
        private val gate = Handler(Looper.getMainLooper())
        @Volatile private var appContext: Context? = null
        private val launch = Runnable {
            val app = appContext ?: return@Runnable
            if (!running.get()) return@Runnable
            try {
                ContextCompat.startForegroundService(app, Intent(app, ListenService::class.java))
            } catch (err: RuntimeException) {
                running.set(false)
                Log.w(LOG_TAG, "listen start", err)
            }
        }

        fun start(context: Context) {
            appContext = context.applicationContext
            running.set(true)
            gate.removeCallbacks(launch)
            gate.postDelayed(launch, ARM_MS)
        }

        fun stop(context: Context) {
            running.set(false)
            gate.removeCallbacks(launch)
            if (!listenerMayStop(promoted.get())) return
            context.applicationContext.stopService(Intent(context, ListenService::class.java))
        }
    }
}
