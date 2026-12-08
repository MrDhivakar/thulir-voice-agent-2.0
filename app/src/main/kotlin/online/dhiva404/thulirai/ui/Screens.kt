package online.dhiva404.thulirai.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.a11y.ThulirAccessibilityService
import online.dhiva404.thulirai.ai.ModelState
import online.dhiva404.thulirai.core.Language
import online.dhiva404.thulirai.core.MessageTaker
import online.dhiva404.thulirai.data.CallRecord
import online.dhiva404.thulirai.data.MemoryItem
import online.dhiva404.thulirai.notify.NotificationHub
import online.dhiva404.thulirai.phone.Reminders
import online.dhiva404.thulirai.service.AssistantService

@Composable
internal fun Page(content: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

private fun Context.open(intent: Intent) {
    runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Changes every time the screen resumes, e.g. on return from system settings. */
@Composable
private fun resumeTick(): Int {
    var tick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return tick
}

@Composable
fun HistoryScreen(app: App) {
    val messages by remember { app.db.dao().messages() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    Page {
        if (messages.isEmpty()) Hint("No saved conversation yet.")
        else OutlinedButton({
            scope.launch { app.db.dao().clearMessages() }
            app.assistant.clearSession()
        }) { Text("Clear history") }
        messages.asReversed().forEach { Bubble(it.fromUser, it.text) }
    }
}

@Composable
fun ModelScreen(app: App) {
    val context = LocalContext.current
    val state by app.ai.state.collectAsStateWithLifecycle()
    val settings by app.settings.flow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var importing by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(app.ai.models()) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // App scope: the copy must survive leaving this screen.
            app.scope.launch {
                importing = 0f
                error = ""
                app.ai.import(uri) { importing = it }
                    .onSuccess { name -> app.settings.update { it.copy(activeModel = name) } }
                    .onFailure { error = it.message ?: "Import failed" }
                importing = null
                models = app.ai.models()
            }
        }
    }
    Page {
        Section("Status") {
            when (val s = state) {
                is ModelState.Ready -> Text("Loaded: ${s.name}, context ${s.contextTokens} tokens")
                is ModelState.Loading -> LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
                is ModelState.Failed -> Text(s.reason, color = Amber)
                ModelState.Unloaded -> Text("Not loaded. It loads when first needed and unloads after 5 idle minutes.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.launch { app.ai.ensureLoaded(settings.activeModel) } }, enabled = models.isNotEmpty()) { Text("Load now") }
                OutlinedButton({ app.ai.unload() }) { Text("Unload") }
            }
        }
        Section("Default model") {
            Text("Qwen2.5-1.5B-Instruct, Q4_K_M (about 1 GB)")
            Hint("Download the .gguf file in your browser, then import it here. It is copied into private app storage.")
            OutlinedButton({
                context.open(Intent(Intent.ACTION_VIEW, Uri.parse("https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/tree/main")))
            }) { Text("Open download page") }
            Button({ picker.launch(arrayOf("*/*")) }, enabled = importing == null) { Text("Import GGUF file") }
            importing?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
            if (error.isNotEmpty()) Text(error, color = Amber)
        }
        val active = app.ai.resolve(settings.activeModel)?.name
        models.forEach { file ->
            Section(file.name) {
                Hint("${file.length() / 1_000_000} MB" + if (file.name == active) " - selected" else "")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({
                        app.ai.unload()
                        app.settings.update { it.copy(activeModel = file.name) }
                    }) { Text("Use") }
                    TextButton({
                        app.ai.delete(file)
                        models = models - file
                    }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
fun SettingsScreen(app: App) {
    val context = LocalContext.current
    val s by app.settings.flow.collectAsStateWithLifecycle()
    var voices by remember { mutableStateOf(emptyList<String>()) }
    var voiceMenu by remember { mutableStateOf(false) }
    var url by remember(s.onlineUrl) { mutableStateOf(s.onlineUrl) }
    var model by remember(s.onlineModel) { mutableStateOf(s.onlineModel) }
    var key by remember { mutableStateOf("") }
    Page {
        Section("Speech input") {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("auto" to "Auto", "en-IN" to "English", "ta-IN" to "Tamil").forEach { (tag, label) ->
                    FilterChip(s.speechLanguage == tag, { app.settings.update { it.copy(speechLanguage = tag) } }, { Text(label) })
                }
            }
            Hint("Auto follows the language of your last request. For Tanglish choose English.")
            Toggle("Prefer offline recognition", s.preferOfflineSpeech, "Needs the language pack in your phone's speech service.") { v ->
                app.settings.update { it.copy(preferOfflineSpeech = v) }
            }
            Toggle("Continuous conversation", s.continuous) { v -> app.settings.update { it.copy(continuous = v) } }
            Toggle("Wake word \"Thulir\" in background mode", s.wakeWord, "Keeps the recogniser running and uses noticeably more battery.") { v ->
                app.settings.update { it.copy(wakeWord = v) }
            }
        }
        Section("Voice output") {
            Toggle("Speak replies", s.speakReplies) { v -> app.settings.update { it.copy(speakReplies = v) } }
            var rate by remember(s.speechRate) { mutableFloatStateOf(s.speechRate) }
            Text("Speed %.1fx".format(rate))
            Slider(rate, { rate = it }, valueRange = 0.5f..2f, onValueChangeFinished = { app.settings.update { it.copy(speechRate = rate) } })
            Box {
                OutlinedButton({
                    voices = app.speaker.voices()
                    voiceMenu = true
                }) { Text(s.voiceName.ifEmpty { "System default voice" }) }
                DropdownMenu(voiceMenu, { voiceMenu = false }) {
                    (listOf("") + voices).forEach { voice ->
                        DropdownMenuItem({ Text(voice.ifEmpty { "System default" }) }, {
                            app.settings.update { it.copy(voiceName = voice) }
                            voiceMenu = false
                        })
                    }
                }
            }
            Hint("Tap the microphone while THULIR is speaking to interrupt.")
        }
        Section("Online fallback (optional)") {
            Toggle("Use when no local model can answer", s.onlineEnabled, "Sends your current sentence to the server below. Off by default.") { v ->
                app.settings.update { it.copy(onlineEnabled = v) }
            }
            if (s.onlineEnabled) {
                OutlinedTextField(url, { url = it }, label = { Text("https://…/v1/chat/completions") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(model, { model = it }, label = { Text("Model name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                OutlinedTextField(key, { key = it }, label = { Text("API key (stored encrypted)") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
                Button({
                    app.settings.update { it.copy(onlineUrl = url.trim(), onlineModel = model.trim()) }
                    if (key.isNotBlank()) app.settings.setApiKey(key.trim())
                    key = ""
                }) { Text("Save") }
            }
        }
        Section("Background") {
            OutlinedButton({
                AssistantService.stop(context)
                app.assistant.stopVoice()
                app.ai.unload()
            }) { Text("Stop assistant completely") }
        }
    }
}

@Composable
fun PermissionsScreen(app: App) {
    val context = LocalContext.current
    var tick = resumeTick()
    var granted by remember { mutableIntStateOf(0) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted++ }
    val appSettings = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    val runtime = buildList {
        add(Triple(Manifest.permission.RECORD_AUDIO, "Microphone", "Voice commands"))
        if (Build.VERSION.SDK_INT >= 33) add(Triple(Manifest.permission.POST_NOTIFICATIONS, "Notifications", "Reminders, call alerts, listening status"))
        add(Triple(Manifest.permission.READ_CONTACTS, "Contacts", "Find people by name"))
        add(Triple(Manifest.permission.CALL_PHONE, "Phone calls", "Dial after you confirm"))
        add(Triple(Manifest.permission.ANSWER_PHONE_CALLS, "Answer calls", "Answer or end calls on request"))
        if (Build.VERSION.SDK_INT >= 31) add(Triple(Manifest.permission.BLUETOOTH_CONNECT, "Nearby devices", "Report Bluetooth status"))
    }
    Page {
        // Reading these keys recomposes the list after any grant or settings visit.
        key(tick, granted) {
            runtime.forEach { (permission, name, why) ->
                val on = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
                Section(name) {
                    Hint(why)
                    if (on) Text("Allowed", color = Sprout)
                    else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ request.launch(permission) }) { Text("Allow") }
                        TextButton({ context.open(appSettings) }) { Text("App settings") }
                    }
                }
            }
            Section("Notification access") {
                Hint("Read messages and use their reply buttons.")
                if (NotificationHub.hasAccess(context)) Text("Allowed", color = Sprout)
                OutlinedButton({ context.open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }) { Text("Open settings") }
            }
            Section("Accessibility service") {
                Hint("Optional. Back, home, scroll, tap by label, and press WhatsApp Send after approval.")
                if (ThulirAccessibilityService.instance != null) Text("Enabled", color = Sprout)
                OutlinedButton({ context.open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) { Text("Open settings") }
                Hint("Sideloaded apps on Android 13+ may first need \"Allow restricted settings\" in App info.")
                TextButton({ context.open(appSettings) }) { Text("App info") }
            }
        }
    }
}

@Composable
fun CallScreen(app: App) {
    val context = LocalContext.current
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val calls by remember { app.db.dao().calls() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    val tick = resumeTick()
    val role = if (Build.VERSION.SDK_INT >= 29) context.getSystemService(RoleManager::class.java) else null
    var granted by remember { mutableIntStateOf(0) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { granted++ }
    var taker by remember { mutableStateOf<MessageTaker?>(null) }
    var line by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf("") }
    Page {
        Section("What Android allows") {
            Text("Apps cannot hear or speak into a cellular call. THULIR therefore does not hold phone conversations with callers.")
            Hint("It screens and logs calls, announces them, can silence unknown callers, answers or ends calls on your command, and offers a disclosed AI text reply and callback reminders. Nothing is recorded.")
        }
        Section("Call screening") {
            val held = key(tick, granted) { role?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true }
            if (held) Text("Active", color = Sprout)
            else if (role != null && role.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                Button({ request.launch(role.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)) }) { Text("Make THULIR the screening app") }
            } else Hint("Requires Android 10 or newer with telephony.")
            Toggle("Announce callers", s.announceCalls) { v -> app.settings.update { it.copy(announceCalls = v) } }
            Toggle("Silence unknown callers", s.silenceUnknownCalls, "Needs the Contacts permission.") { v ->
                app.settings.update { it.copy(silenceUnknownCalls = v) }
            }
        }
        Section("Message taker (not connected to calls)") {
            Hint("For a visitor at your phone. THULIR discloses it is an AI, asks consent, and takes a typed or spoken-to-keyboard message.")
            val current = taker
            if (current == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Language.ENGLISH to "English", Language.TANGLISH to "Tanglish", Language.TAMIL to "Tamil").forEach { (language, label) ->
                        OutlinedButton({
                            val m = MessageTaker(language)
                            answer = m.greeting()
                            taker = m
                            scope.launch { app.assistant.announce(answer) }
                        }) { Text(label) }
                    }
                }
            } else {
                Text(answer)
                OutlinedTextField(line, { line = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Visitor's answer") })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({
                        answer = current.hear(line)
                        line = ""
                        scope.launch {
                            app.assistant.announce(answer)
                        }
                        current.summary()?.let { summary ->
                            scope.launch {
                                app.db.dao().addCall(CallRecord(number = "", name = current.name, summary = summary))
                                Reminders.add(app, "Follow up with $summary", 30)
                            }
                            taker = null
                        }
                        if (current.step == MessageTaker.Step.DECLINED) taker = null
                    }, enabled = line.isNotBlank()) { Text("Next") }
                    TextButton({ taker = null }) { Text("Cancel") }
                }
            }
        }
        Section("Call log") {
            if (calls.isEmpty()) Hint("Nothing yet.")
            calls.forEach { call ->
                Text("${call.name}: ${call.summary}")
                Hint(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(call.time)))
                if (call.number.isNotBlank()) {
                    TextButton({ context.open(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", call.number, null))) }) { Text("Call back") }
                }
            }
            if (calls.isNotEmpty()) OutlinedButton({ scope.launch { app.db.dao().clearCalls() } }) { Text("Clear call log") }
        }
    }
}

@Composable
fun MessagesScreen(app: App) {
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val notes by NotificationHub.notes.collectAsStateWithLifecycle()
    val saved by remember { app.db.dao().notifications() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var code by remember(s.countryCode) { mutableStateOf(s.countryCode) }
    Page {
        Section("Behaviour") {
            Toggle("Announce WhatsApp and important messages", s.announceNotifications) { v ->
                app.settings.update { it.copy(announceNotifications = v) }
            }
            Toggle("Keep message and notification history", s.saveNotifications, "Stored only on this phone. One-time codes are masked.") { v ->
                app.settings.update { it.copy(saveNotifications = v) }
            }
            OutlinedTextField(code, { v ->
                code = v.filter(Char::isDigit).take(4)
                app.settings.update { it.copy(countryCode = code) }
            }, label = { Text("Default country code for WhatsApp") }, singleLine = true)
            Hint("THULIR uses only notifications and public intents. It cannot read old chats, media or WhatsApp's database. Muted or already-read chats may not be replyable.")
        }
        Section("Per-app settings") {
            val apps = (notes.map { it.packageName to it.appName } + s.mutedApps.map { it to it }).distinctBy { it.first }
            if (apps.isEmpty()) Hint("Apps appear here after they send a notification.")
            apps.forEach { (pkg, name) ->
                Toggle(name, pkg !in s.mutedApps) { on ->
                    app.settings.update { it.copy(mutedApps = if (on) it.mutedApps - pkg else it.mutedApps + pkg) }
                }
            }
        }
        Section("Recent") {
            notes.take(10).forEach { note ->
                Text("${note.appName} - ${note.sender}: ${note.text}")
                if (note.canReply) TextButton({ app.assistant.submitText("reply to ${note.sender}") }) { Text("Draft reply") }
            }
            if (notes.isNotEmpty()) OutlinedButton({ NotificationHub.clear() }) { Text("Forget recent") }
            state(app)
        }
        Section("Saved history") {
            saved.take(50).forEach { Hint("${if (it.outgoing) "To" else it.app} ${it.sender}: ${it.text}") }
            OutlinedButton({ scope.launch { app.db.dao().clearNotifications() } }) { Text("Clear saved history") }
        }
    }
}

/** Shows the approval card for replies drafted from this screen. */
@Composable
private fun state(app: App) {
    val assistant by app.assistant.state.collectAsStateWithLifecycle()
    val prompt = assistant.awaitingConfirmation
    if (prompt != null) {
        Text(prompt, color = Amber)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ app.assistant.submitText("yes") }) { Text("Send") }
            OutlinedButton({ app.assistant.submitText("no") }) { Text("Cancel") }
        }
    } else if (assistant.lastReply.isNotEmpty()) {
        Hint(assistant.lastReply)
    }
}

@Composable
fun MemoryScreen(app: App) {
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val items by remember { app.db.dao().memories() }.collectAsStateWithLifecycle(emptyList())
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<MemoryItem?>(null) }
    fun save(kind: String) {
        val value = text.trim()
        if (value.isEmpty()) return
        val old = editing
        scope.launch {
            if (old == null) app.db.dao().addMemory(MemoryItem(kind = kind, text = value))
            else app.db.dao().updateMemory(old.copy(text = value))
        }
        text = ""
        editing = null
    }
    Page {
        Toggle("Use memory", s.memoryEnabled, "Off: memories are not used and new ones are not saved by voice.") { v ->
            app.settings.update { it.copy(memoryEnabled = v) }
        }
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(if (editing == null) "New memory or note" else "Edit") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ save("memory") }) { Text(if (editing == null) "Save memory" else "Update") }
            if (editing == null) OutlinedButton({ save("note") }) { Text("Save note") }
        }
        items.forEach { item ->
            Section(if (item.kind == "note") "Note" else "Memory") {
                Text(item.text)
                Row {
                    TextButton({ editing = item; text = item.text }) { Text("Edit") }
                    TextButton({ scope.launch { app.db.dao().deleteMemory(item.id) } }) { Text("Delete") }
                }
            }
        }
    }
}

@Composable
fun PrivacyScreen(app: App) {
    val context = LocalContext.current
    val s by app.settings.flow.collectAsStateWithLifecycle()
    var confirming by remember { mutableStateOf(false) }
    Page {
        Section("Privacy policy") {
            Text("THULIR has no account, no server of its own, no ads and no analytics.")
            Text("The language model runs on this phone. Conversations, memories, notes, call log and settings stay in private app storage and are excluded from backups.")
            Text("Speech recognition and speech output are provided by your phone's installed services, which may use the network under their own policies.")
            Text("Data leaves the phone only when you approve a message or call, or if you turn on the online fallback.")
            Text("No audio or call is ever recorded. AI calls are summarised; summaries (and transcripts, only if you consent and enable it) are encrypted with the Android Keystore.")
        }
        Section("Your controls") {
            Toggle("Save conversation history", s.saveHistory) { v -> app.settings.update { it.copy(saveHistory = v) } }
            Hint("Online fallback: ${if (s.onlineEnabled) "ON" else "off"}")
            Button({ confirming = true }) { Text("Clear all data") }
        }
    }
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Clear all data?") },
        text = { Text("Deletes history, memories, notes, reminders, logs and settings. Imported models are kept.") },
        confirmButton = {
            TextButton({
                confirming = false
                AssistantService.stop(context)
                app.scope.launch {
                    Reminders.cancelAll(app)
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { app.db.clearAllTables() }
                    app.settings.clear()
                    NotificationHub.clear()
                    app.assistant.clearSession()
                }
            }) { Text("Delete") }
        },
        dismissButton = { TextButton({ confirming = false }) { Text("Keep") } },
    )
}

@Composable
fun AboutScreen() = Page {
    Text("THULIR AI", style = MaterialTheme.typography.headlineMedium, color = Sprout)
    Text("Version 1.0.0")
    Text("Developed by Dhiva 404")
    Hint("Local inference by llama.cpp (MIT). Default model Qwen2.5-1.5B-Instruct (Apache-2.0), imported by you.")
}
