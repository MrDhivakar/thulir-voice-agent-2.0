package online.dhiva404.thulirai.phone

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.launch
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.R
import online.dhiva404.thulirai.data.Reminder

/** Inexact-while-idle alarms: may fire a few minutes late in Doze, needs no special permission. */
object Reminders {
    private fun pending(context: Context, r: Reminder): PendingIntent = PendingIntent.getBroadcast(
        context, r.id.toInt(),
        Intent(context, ReminderReceiver::class.java).putExtra("id", r.id).putExtra("text", r.text),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun schedule(context: Context, r: Reminder) {
        context.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pending(context, r))
    }

    suspend fun add(app: App, text: String, minutes: Int) {
        val at = System.currentTimeMillis() + minutes * 60_000L
        val id = app.db.dao().addReminder(Reminder(text = text, at = at))
        schedule(app, Reminder(id, text, at))
    }

    suspend fun rescheduleAll(app: App) = app.db.dao().reminders().forEach { schedule(app, it) }

    suspend fun cancelAll(app: App) = app.db.dao().reminders().forEach {
        app.getSystemService(AlarmManager::class.java).cancel(pending(app, it))
        app.db.dao().deleteReminder(it.id)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        val id = intent.getLongExtra("id", 0)
        val notification = NotificationCompat.Builder(context, App.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_leaf)
            .setContentTitle("THULIR reminder")
            .setContentText(intent.getStringExtra("text"))
            .setAutoCancel(true)
            .build()
        val manager = NotificationManagerCompat.from(context)
        if (manager.areNotificationsEnabled()) {
            try {
                manager.notify(id.toInt(), notification)
            } catch (e: SecurityException) {
                // Permission revoked between the check and the call.
            }
        }
        val result = goAsync()
        app.scope.launch {
            try {
                app.db.dao().deleteReminder(id)
            } finally {
                result.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as App
        val result = goAsync()
        app.scope.launch {
            try {
                Reminders.rescheduleAll(app)
            } finally {
                result.finish()
            }
        }
    }
}
