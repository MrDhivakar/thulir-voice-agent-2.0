package online.dhiva404.thulirai.service

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.R
import online.dhiva404.thulirai.ui.MainActivity

/**
 * Background listening. Only started from a visible screen by the user, always
 * shows a notification with Stop, and is never restarted automatically.
 */
class AssistantService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as App
        if (intent == null || intent.action == ACTION_STOP) {
            app.assistant.stopVoice()
            stopSelf()
            return START_NOT_STICKY
        }
        val immutable = PendingIntent.FLAG_IMMUTABLE
        val notification = NotificationCompat.Builder(this, App.CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_leaf)
            .setContentTitle("THULIR is listening")
            .setContentText("Microphone is in use. Tap Stop to end.")
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable))
            .addAction(0, "Stop", PendingIntent.getService(this, 1, Intent(this, AssistantService::class.java).setAction(ACTION_STOP), immutable))
            .build()
        try {
            val type = if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            ServiceCompat.startForeground(this, 1, notification, type)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        running.value = true
        app.assistant.startVoice(background = true) {
            // A newer voice session (tap-to-talk) or an error ends background mode.
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running.value = false
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "stop"
        val running = MutableStateFlow(false)

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, AssistantService::class.java).setAction("start"))

        fun stop(context: Context) {
            (context.applicationContext as App).assistant.stopVoice()
            context.stopService(Intent(context, AssistantService::class.java))
        }
    }
}
