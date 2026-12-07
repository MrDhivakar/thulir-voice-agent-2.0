package online.dhiva404.thulirai.notify

import android.app.Notification
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.core.Note
import online.dhiva404.thulirai.core.NotificationRules
import online.dhiva404.thulirai.data.NotificationRecord

/** In-memory view of recent notifications plus their official inline-reply actions. */
object NotificationHub {
    private val mutableNotes = MutableStateFlow<List<Note>>(emptyList())
    val notes: StateFlow<List<Note>> = mutableNotes
    private val replies = LinkedHashMap<String, Notification.Action>()

    /** Returns false when this exact message was already seen (apps repost often). */
    @Synchronized
    fun add(note: Note, reply: Notification.Action?): Boolean {
        val duplicate = mutableNotes.value.any { it.key == note.key && it.text == note.text }
        if (reply != null) replies[note.key] = reply
        while (replies.size > 50) replies.remove(replies.keys.first())
        if (!duplicate) mutableNotes.update { (listOf(note) + it).take(50) }
        return !duplicate
    }

    /** The newest replyable message whose sender is exactly [contact]. */
    fun latestFrom(contact: String?, whatsappOnly: Boolean): Note? = notes.value.firstOrNull {
        it.canReply &&
            (!whatsappOnly || it.packageName in NotificationRules.whatsappPackages) &&
            (contact == null || it.sender.equals(contact, ignoreCase = true))
    }

    @Synchronized
    fun reply(context: Context, key: String, message: String): Boolean {
        val action = replies[key] ?: return false
        val inputs = action.remoteInputs ?: return false
        return runCatching {
            val results = Bundle()
            inputs.forEach { results.putCharSequence(it.resultKey, message) }
            val intent = Intent()
            RemoteInput.addResultsToIntent(inputs, intent, results)
            action.actionIntent.send(context, 0, intent)
        }.isSuccess
    }

    @Synchronized
    fun clear() {
        replies.clear()
        mutableNotes.value = emptyList()
    }

    fun hasAccess(context: Context): Boolean =
        context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
}

class ThulirNotificationListener : NotificationListenerService() {
    private val app get() = application as App

    override fun onListenerDisconnected() {
        requestRebind(ComponentName(this, ThulirNotificationListener::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (sbn.packageName == packageName || sbn.isOngoing || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() || text.isBlank()) return
        app.scope.launch {
            val settings = app.settings.load()
            if (sbn.packageName in settings.mutedApps) return@launch
            val label = runCatching {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString()
            }.getOrDefault(sbn.packageName)
            val group = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
            val reply = n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
            // Group titles are not people, so they are labelled and never matched as a contact.
            val sender = if (group) "$title (group)" else title
            val note = Note(sbn.key, sbn.packageName, label, sender, NotificationRules.redact(text), sbn.postTime, reply != null)
            if (!NotificationHub.add(note, reply)) return@launch
            if (settings.saveNotifications) {
                app.db.dao().addNotification(NotificationRecord(app = label, sender = sender, text = note.text))
            }
            if (settings.announceNotifications &&
                (sbn.packageName in NotificationRules.whatsappPackages || NotificationRules.isImportant(note))
            ) {
                app.assistant.announce("$label, $sender: ${note.text.take(200)}")
            }
        }
    }
}
