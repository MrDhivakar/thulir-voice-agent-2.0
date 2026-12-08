package online.dhiva404.thulirai.call

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.R

/** Foreground notification for a call in progress: keeps the process alive, shows the full-screen ring UI and the Stop AI / Hang up buttons. */
class CallAgentService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_AI -> CallSessions.emergencyStop()
            ACTION_HANGUP -> CallSessions.hangUp()
            ACTION_ANSWER -> CallSessions.answer()
            ACTION_ANSWER_AI -> CallSessions.answerWithAi()
            ACTION_DECLINE -> CallSessions.decline()
        }
        show(CallSessions.ui.value)
        scope.launch { CallSessions.ui.collect { show(it) } }
        return START_NOT_STICKY
    }

    private fun show(ui: CallUi) {
        val n = build(ui)
        if (Build.VERSION.SDK_INT >= 30) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL) else startForeground(ID, n)
    }

    private fun build(ui: CallUi): Notification {
        fun act(a: String, code: Int) = PendingIntent.getService(this, code, Intent(this, CallAgentService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val open = PendingIntent.getActivity(this, 0, Intent(this, InCallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val who = ui.name.ifBlank { ui.number.ifBlank { "Unknown" } }
        val b = NotificationCompat.Builder(this, App.CHANNEL_ALERTS).setSmallIcon(R.drawable.ic_leaf)
            .setContentTitle(if (ui.aiHandling) "THULIR AI is on a call" else if (ui.ringing) "Incoming call" else "Call")
            .setContentText("$who - ${ui.state}${ui.engine.takeIf { it.isNotBlank() }?.let { " - $it" } ?: ""}")
            .setCategory(NotificationCompat.CATEGORY_CALL).setOngoing(true).setContentIntent(open)
        if (ui.ringing) {
            b.setFullScreenIntent(open, true)
            b.addAction(0, "Answer", act(ACTION_ANSWER, 1)).addAction(0, "Answer with AI", act(ACTION_ANSWER_AI, 2)).addAction(0, "Decline", act(ACTION_DECLINE, 3))
        } else {
            if (ui.aiHandling) b.addAction(0, "Stop AI", act(ACTION_STOP_AI, 4))
            b.addAction(0, "Hang up", act(ACTION_HANGUP, 5))
        }
        return b.build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val ID = 7100
        const val ACTION_STOP_AI = "online.dhiva404.thulirai.STOP_AI"
        const val ACTION_HANGUP = "online.dhiva404.thulirai.HANGUP"
        const val ACTION_ANSWER = "online.dhiva404.thulirai.ANSWER"
        const val ACTION_ANSWER_AI = "online.dhiva404.thulirai.ANSWER_AI"
        const val ACTION_DECLINE = "online.dhiva404.thulirai.DECLINE"
        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, CallAgentService::class.java)) } }
        fun stop(c: Context) { c.stopService(Intent(c, CallAgentService::class.java)) }
    }
}
