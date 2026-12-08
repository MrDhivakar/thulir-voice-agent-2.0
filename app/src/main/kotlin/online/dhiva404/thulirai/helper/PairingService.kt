package online.dhiva404.thulirai.helper

// Adapted from OpenLine's PairingService (MIT).

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.Executors

/** One-time setup: finds the pairing port over mDNS, takes the 6-digit code from a notification reply, pairs, starts the helper. */
class PairingService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private var mdns: AdbMdns? = null
    @Volatile private var pairingPort = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CODE -> RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString()?.let(::pairWith)
            else -> begin()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel(CHANNEL, "Call-audio setup", NotificationManager.IMPORTANCE_HIGH))
        val n = note("Open Settings > Developer options > Wireless debugging > Pair device with pairing code")
        if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE) else startForeground(ID, n)
        if (mdns != null) return
        mdns = AdbMdns(this, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { _, port ->
            if (port <= 0 || port == pairingPort) return@AdbMdns
            pairingPort = port
            post(codePrompt())
        }.also(AdbMdns::start)
    }

    private fun pairWith(code: String) {
        val port = pairingPort
        if (port <= 0) return post(note("Pairing service not found yet; keep the pairing dialog open."))
        post(note("Pairing..."))
        worker.execute {
            val msg = try {
                HelperLauncher.pair(this, port, code)
                when (val r = HelperLauncher.ensureRunning(this)) {
                    HelperLauncher.Result.Running -> "Call audio is ready. You can close Settings."
                    HelperLauncher.Result.PairingRequired -> "Pairing was not accepted. Try again."
                    HelperLauncher.Result.NeedsWifi -> "Paired. Connect to Wi-Fi to start call audio."
                    is HelperLauncher.Result.Failed -> "Paired, but start failed: ${r.reason}"
                }
            } catch (e: Exception) { "Pairing failed: ${e.message ?: e}. Check the code and try again." }
            post(note(msg, done = true))
            stopForeground(STOP_FOREGROUND_DETACH); stopSelf()
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) { post(note("Pairing timed out. Tap Set up again.", done = true)); stopSelf() }
    @Deprecated("Pre-Android-15 variant") override fun onTimeout(startId: Int) { stopSelf() }
    override fun onDestroy() { mdns?.stop(); worker.shutdown(); super.onDestroy() }

    private fun codePrompt(): Notification {
        val input = RemoteInput.Builder(KEY_CODE).setLabel("6-digit pairing code").build()
        val reply = PendingIntent.getService(this, 1, Intent(this, PairingService::class.java).setAction(ACTION_CODE), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
        return builder("Pairing service found. Tap \"Enter code\" and type the code shown in Settings.")
            .addAction(Notification.Action.Builder(null, "Enter code", reply).addRemoteInput(input).build()).build()
    }

    private fun note(text: String, done: Boolean = false) = builder(text).setOngoing(!done).setAutoCancel(done).build()
    private fun builder(text: String) = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_phone_call)
        .setContentTitle("THULIR call-audio setup").setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
    private fun post(n: Notification) = getSystemService(NotificationManager::class.java).notify(ID, n)

    companion object {
        private const val CHANNEL = "helper-setup"; private const val ID = 7001; private const val KEY_CODE = "code"
        private const val ACTION_CODE = "online.dhiva404.thulirai.PAIRING_CODE"
        fun start(c: Context) { c.startForegroundService(Intent(c, PairingService::class.java)) }
    }
}
