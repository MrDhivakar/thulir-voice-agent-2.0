package online.dhiva404.thulirai.call

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.launch
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.R
import online.dhiva404.thulirai.core.CallPolicy
import online.dhiva404.thulirai.core.Language
import online.dhiva404.thulirai.data.CallRecord
import online.dhiva404.thulirai.phone.Reminders

/**
 * Uses the official call-screening role: identify, optionally silence, log and
 * offer follow-ups. It cannot hear or speak into the cellular call.
 */
class ScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        if (Build.VERSION.SDK_INT >= 29 && details.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(details, CallScreeningService.CallResponse.Builder().build())
            return
        }
        val app = application as App
        val number = details.handle?.schemeSpecificPart.orEmpty()
        app.scope.launch {
            val settings = app.settings.load()
            val name = contactName(number)
            val knowContacts = app.assistant.device.granted(android.Manifest.permission.READ_CONTACTS)
            val silence = settings.silenceUnknownCalls && knowContacts && name == null
            val response = CallScreeningService.CallResponse.Builder()
            if (silence && Build.VERSION.SDK_INT >= 29) response.setSilenceCall(true)
            respondToCall(details, response.build())
            val who = name ?: number.ifBlank { "Private number" }
            app.db.dao().addCall(CallRecord(number = number, name = who, summary = if (silence) "Silenced unknown caller" else "Incoming call"))
            notifyOwner(number, who, silence)
            if (settings.announceCalls && !silence) app.assistant.announce("Incoming call from ${name ?: "an unknown number"}")
        }
    }

    private fun contactName(number: String): String? {
        if (number.isBlank()) return null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    }

    private fun notifyOwner(number: String, who: String, silenced: Boolean) {
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val id = number.hashCode()
        val builder = NotificationCompat.Builder(this, App.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_leaf)
            .setContentTitle(if (silenced) "Silenced call from $who" else "Call from $who")
            .setContentText("Screened by THULIR")
            .setAutoCancel(true)
        if (number.isNotBlank()) {
            val sms = (application as App).assistant.device.smsIntent(number, CallPolicy.smsDisclosure(Language.ENGLISH))
            val dial = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null))
            val remind = Intent(this, CallActionReceiver::class.java).putExtra("who", who).putExtra("id", id)
            builder.addAction(0, "Text caller", PendingIntent.getActivity(this, id, sms, flags))
                .addAction(0, "Call back", PendingIntent.getActivity(this, id + 1, dial, flags))
                .addAction(0, "Remind in 30 min", PendingIntent.getBroadcast(this, id, remind, flags))
        }
        try {
            manager.notify(id, builder.build())
        } catch (e: SecurityException) {
            // Notification permission was revoked.
        }
    }
}

class CallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as App
        val who = intent.getStringExtra("who") ?: return
        NotificationManagerCompat.from(context).cancel(intent.getIntExtra("id", 0))
        val result = goAsync()
        app.scope.launch {
            try {
                Reminders.add(app, "Call back $who", 30)
            } finally {
                result.finish()
            }
        }
    }
}
