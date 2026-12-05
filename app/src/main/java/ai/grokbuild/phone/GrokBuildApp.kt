package ai.grokbuild.phone

import android.app.Application
import android.util.Log
import ai.grokbuild.phone.net.AppDiag
import ai.grokbuild.phone.net.LOG_TAG
import ai.grokbuild.phone.net.crashLine
import ai.grokbuild.phone.net.deliverCrash
import ai.grokbuild.phone.tts.TtsManager

class GrokBuildApp : Application() {
    override fun onCreate() {
        super.onCreate()
        TtsManager.init(this)
        TaskAlerts.ensureChannels(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            deliverCrash(error, AppDiag.log) { thrown ->
                try {
                    Log.e(LOG_TAG, crashLine(thrown))
                } catch (_: Throwable) {
                    /* the ring already has the crash line */
                }
                if (previous != null) previous.uncaughtException(thread, thrown)
                else throw thrown
            }
        }
    }
}
