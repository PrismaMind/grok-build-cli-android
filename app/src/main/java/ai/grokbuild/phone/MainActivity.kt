package ai.grokbuild.phone

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import ai.grokbuild.phone.net.ACTION_OPEN_TASK
import ai.grokbuild.phone.net.EXTRA_TASK_SESSION
import ai.grokbuild.phone.net.NotificationAsk
import ai.grokbuild.phone.net.notificationAsk
import ai.grokbuild.phone.net.taskSessionFromOpen
import ai.grokbuild.phone.ui.AppRoot
import ai.grokbuild.phone.ui.GrokTheme
import ai.grokbuild.phone.update.ShizukuShell
import ai.grokbuild.phone.update.remoteUpdateRequested

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private val askNotifications = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { vm.refreshNotificationGrant() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        deliverRemoteUpdate(intent)
        deliverTaskNotice(intent)
        setContent {
            GrokTheme { AppRoot(vm, onAskNotifications = ::askForNotifications) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        deliverRemoteUpdate(intent)
        deliverTaskNotice(this.intent)
    }

    override fun onResume() {
        super.onResume()
        deliverTaskNotice(intent)
        vm.onAppForeground()
        ShizukuShell.askWhenOpened(applicationContext)
        if (vm.consumeNotificationPrompt(Build.VERSION.SDK_INT)) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun deliverRemoteUpdate(source: Intent?) {
        if (!remoteUpdateRequested(BuildConfig.DEBUG, source?.action)) return
        val cleaned = Intent(source)
        cleaned.action = Intent.ACTION_MAIN
        setIntent(cleaned)
        vm.startRemoteUpdate()
    }

    private fun deliverTaskNotice(source: Intent?) {
        if (source == null) return
        val id = taskSessionFromOpen(
            source.hasExtra(EXTRA_TASK_SESSION),
            source.getStringExtra(EXTRA_TASK_SESSION),
            source.dataString,
        ) ?: return
        source.removeExtra(EXTRA_TASK_SESSION)
        source.data = null
        if (source.action == ACTION_OPEN_TASK) source.action = Intent.ACTION_MAIN
        setIntent(source)
        vm.openTaskNotice(id)
    }

    private fun askForNotifications() {
        val sdk = Build.VERSION.SDK_INT
        val granted = notificationsAllowed(this)
        val rationale = sdk >= 33 && shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        when (notificationAsk(sdk, granted, vm.prefs.notificationAsked, rationale)) {
            NotificationAsk.None -> Unit
            NotificationAsk.System -> {
                vm.markNotificationAsked()
                askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            NotificationAsk.AppSettings -> startActivity(appNotificationSettings(packageName))
        }
    }

    override fun onPause() {
        vm.onAppBackground()
        super.onPause()
    }
}
