package ai.grokbuild.phone

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import ai.grokbuild.phone.net.ACTION_OPEN_TASK
import ai.grokbuild.phone.net.EXTRA_TASK_SESSION
import ai.grokbuild.phone.net.LISTEN_CHANNEL_ID
import ai.grokbuild.phone.net.LISTEN_NOTIFICATION_ID
import ai.grokbuild.phone.net.TASK_CHANNEL_ID
import ai.grokbuild.phone.net.TASK_NOTIFICATION_ID
import ai.grokbuild.phone.net.TaskNotice
import ai.grokbuild.phone.net.nextTaskNotices
import ai.grokbuild.phone.net.taskNoticeCopy
import ai.grokbuild.phone.net.taskOpenData

fun notificationsAllowed(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 33) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
}

fun appNotificationSettings(packageName: String): Intent =
    Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)

/**
 * Posts one completion card. A later completion is added only while that card is still in the shade.
 */
object TaskAlerts {
    private val gate = Any()
    private var posted: List<TaskNotice> = emptyList()

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(TASK_CHANNEL_ID) == null) {
            val done = NotificationChannel(
                TASK_CHANNEL_ID,
                "Completed tasks",
                NotificationManager.IMPORTANCE_HIGH,
            )
            done.description = "Shown when a session finishes a task."
            manager.createNotificationChannel(done)
        }
        if (manager.getNotificationChannel(LISTEN_CHANNEL_ID) == null) {
            val listen = NotificationChannel(
                LISTEN_CHANNEL_ID,
                "Waiting for task",
                NotificationManager.IMPORTANCE_LOW,
            )
            listen.description = "Keeps the app awake until a background session finishes."
            listen.setSound(null, null)
            listen.enableVibration(false)
            manager.createNotificationChannel(listen)
        }
    }

    fun post(context: Context, notice: TaskNotice) {
        if (notice.sessionId.isBlank() || !notificationsAllowed(context)) return
        synchronized(gate) {
            ensureChannels(context)
            val nm = NotificationManagerCompat.from(context)
            val still = try {
                nm.activeNotifications.any { it.id == TASK_NOTIFICATION_ID }
            } catch (_: RuntimeException) {
                posted.isNotEmpty()
            }
            val lines = nextTaskNotices(still, posted, notice)
            nm.notify(TASK_NOTIFICATION_ID, doneNotification(context, lines))
            posted = lines
        }
    }

    fun listeningNotification(context: Context): android.app.Notification {
        ensureChannels(context)
        return NotificationCompat.Builder(context, LISTEN_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notice)
            .setContentTitle("Grok Build")
            .setContentText("Waiting for task to finish")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openApp(context, sessionId = null, requestCode = LISTEN_NOTIFICATION_ID))
            .build()
    }

    private fun doneNotification(context: Context, lines: List<TaskNotice>): android.app.Notification {
        val copy = taskNoticeCopy(lines)
        val style = if (lines.size <= 1) {
            NotificationCompat.BigTextStyle().bigText(copy.text)
        } else {
            NotificationCompat.InboxStyle().also { inbox ->
                copy.lines.forEach { inbox.addLine(it) }
            }
        }
        return NotificationCompat.Builder(context, TASK_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_notice)
            .setContentTitle(copy.title)
            .setContentText(copy.text)
            .setStyle(style)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setNumber(lines.size)
            .setColor(0xFFF4C38B.toInt())
            .setContentIntent(openApp(context, copy.openSessionId, TASK_NOTIFICATION_ID))
            .build()
    }

    private fun openApp(context: Context, sessionId: String?, requestCode: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            // The shade sends this outside the activity, so NEW_TASK is required.
            // CLEAR_TOP and CLEAR_TASK finish the resumed activity and the task disappears.
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            if (sessionId != null) {
                action = ACTION_OPEN_TASK
                data = Uri.parse(taskOpenData(sessionId))
                putExtra(EXTRA_TASK_SESSION, sessionId)
            }
        }
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
