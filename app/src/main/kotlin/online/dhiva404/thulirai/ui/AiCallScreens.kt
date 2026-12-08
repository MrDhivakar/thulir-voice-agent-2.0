package online.dhiva404.thulirai.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.call.CallCapabilities
import online.dhiva404.thulirai.call.CallSessions
import online.dhiva404.thulirai.core.call.AiMode
import online.dhiva404.thulirai.core.call.CapabilityReport
import online.dhiva404.thulirai.core.call.Level
import online.dhiva404.thulirai.core.call.OnlineProvider
import online.dhiva404.thulirai.core.call.Role
import online.dhiva404.thulirai.core.call.TrustedCallers
import online.dhiva404.thulirai.core.call.UnknownCallers
import online.dhiva404.thulirai.data.AiCall
import online.dhiva404.thulirai.data.Vault
import online.dhiva404.thulirai.helper.HelperLauncher
import online.dhiva404.thulirai.helper.PairingService

@Composable
private fun <T> Choice(label: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, name) -> FilterChip(selected == value, { onPick(value) }, { Text(name) }) }
        }
    }
}

@Composable
private fun VoiceChips(options: List<String>, selected: String, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { v -> FilterChip(selected.equals(v, true), { onPick(v) }, { Text(v) }) }
    }
}

@Composable
private fun Field(label: String, value: String, secret: Boolean = false, hint: String? = null, onSave: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    OutlinedTextField(
        text, { text = it }, label = { Text(label) }, singleLine = !label.contains("notes", true), modifier = Modifier.fillMaxWidth(),
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        supportingText = hint?.let { { Text(it) } },
        trailingIcon = { if (text != value) TextButton({ onSave(text.trim()) }) { Text("Save") } },
    )
}

/** Dashboard: live status, controls, history, usage. */
@Composable
fun AiCallsScreen(app: App, open: (Screen) -> Unit) {
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val ui by CallSessions.ui.collectAsStateWithLifecycle()
    val calls by app.db.dao().aiCalls().collectAsStateWithLifecycle(emptyList())
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var report by remember { mutableStateOf<CapabilityReport?>(null) }
    LaunchedEffect(Unit) { report = CallCapabilities.report(app); while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val seconds = if (ui.active && ui.startedAt > 0) (now - ui.startedAt) / 1000 else 0
    Page {
        Section("Status") {
            Text(report?.summary ?: "Checking this phone...")
            Toggle("Answer calls automatically with AI", s.autoAnswer, "Unknown callers: ${if (s.unknownCallers == UnknownCallers.ANSWER_WITH_AI) "AI answers" else "keep ringing"}. After ${s.autoAnswerDelay}s. Max ${s.maxCallSeconds}s per call.") { v ->
                app.settings.update { it.copy(autoAnswer = v) }
            }
            Hint("Mode ${s.callMode.name.lowercase()} - provider ${s.callProvider.label} - voice ${s.callVoiceName.ifBlank { "system default" }}")
            TextButton({ open(Screen.COMPAT) }) { Text("Compatibility report") }
            TextButton({ open(Screen.AI_CALL_SETTINGS) }) { Text("AI call settings") }
        }
        Section("Current call") {
            if (!ui.active) Text("No call in progress") else {
                Text("${ui.name.ifBlank { ui.number }} - ${ui.state}${if (seconds > 0) " - %d:%02d".format(seconds / 60, seconds % 60) else ""}")
                if (ui.aiHandling) Hint("AI engine: ${ui.engine.ifBlank { "starting" }} ${ui.connection}")
                ui.message?.let { Text("Message: ${it.callerName.ifBlank { "Caller" }} - ${it.reason}") }
                if (ui.aiHandling) {
                    Button({ CallSessions.emergencyStop() }, colors = ButtonDefaults.buttonColors(containerColor = Amber, contentColor = Ink)) { Text("Emergency stop AI") }
                    Button({ CallSessions.takeOver() }) { Text("Take over call") }
                }
                if (s.liveTranscript) ui.transcript.takeLast(12).forEach { l ->
                    Text("${when (l.role) { Role.CALLER -> "Caller"; Role.AGENT -> "AI"; Role.OWNER -> "You" }}: ${l.text}", color = if (l.role == Role.CALLER) Mist else Sprout)
                }
            }
            if (ui.note.isNotBlank()) Hint(ui.note)
        }
        Section("Usage") {
            val total = calls.sumOf { it.durationSec }
            Text("${calls.size} AI calls, ${total / 60} min total")
            calls.groupBy { it.engine }.forEach { (engine, list) -> Hint("$engine: ${list.size} calls, ${list.sumOf { it.durationSec } / 60} min") }
            Hint("Provider token or billing usage is not available to the app; check your provider's console.")
        }
        Section("History") {
            if (calls.isEmpty()) Text("No AI calls yet")
            calls.take(30).forEach { CallRow(it) }
            if (calls.isNotEmpty()) TextButton({ app.scope.launch(Dispatchers.IO) { app.db.dao().clearAiCalls() } }) { Text("Clear AI call history") }
        }
    }
}

@Composable
private fun CallRow(c: AiCall) {
    val summary = remember(c.id) { runCatching { Vault.decrypt(c.summaryEnc) }.getOrDefault("(could not decrypt)") }
    val transcript = remember(c.id) { if (c.transcriptEnc.isBlank()) "" else runCatching { Vault.decrypt(c.transcriptEnc) }.getOrDefault("") }
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("${if (c.outgoing) "To" else "From"} ${c.name.ifBlank { c.number }} - ${c.durationSec}s${if (c.urgency == "high") " - URGENT" else ""}", color = if (c.urgency == "high") Amber else Sprout)
        Hint(java.text.DateFormat.getDateTimeInstance().format(c.startTime) + " - " + c.engine)
        Text(summary)
        if (transcript.isNotBlank()) {
            TextButton({ expanded = !expanded }) { Text(if (expanded) "Hide transcript" else "Show transcript") }
            if (expanded) Text(transcript, color = Mist)
        }
    }
}

@Composable
fun AiCallSettingsScreen(app: App) {
    val s by app.settings.flow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var keys by remember { mutableStateOf(setOf<String>()) }
    LaunchedEffect(Unit) { keys = listOf("gemini", "openai", "cascade-stt", "cascade-llm", "cascade-tts").filter { app.settings.hasApiKey(it) }.toSet() }
    fun saveKey(name: String, v: String) { app.settings.setApiKey(v, name); scope.launch { delay(300); keys = if (v.isBlank()) keys - name else keys + name } }
    var number by remember { mutableStateOf("") }
    Page {
        Section("Who and how") {
            Field("Your name (spoken to callers)", s.ownerName) { v -> app.settings.update { it.copy(ownerName = v) } }
            Field("Facts the AI may share (notes)", s.callNotes, hint = "Only this is shared. Never put secrets here.") { v -> app.settings.update { it.copy(callNotes = v.take(800)) } }
            Choice("Language", listOf("auto" to "Auto", "en" to "English", "ta" to "Tamil", "tanglish" to "Tanglish"), s.callLanguage) { v -> app.settings.update { it.copy(callLanguage = v) } }
            Hint("The AI always tells the caller it is an AI before anything else, using the local voice.")
        }
        Section("No AI: say my message") {
            Field("What callers hear (after the AI disclosure) - notes", s.callScript, hint = "Example: Dhivakar can't take your call. Please say your name and message after this.") { v -> app.settings.update { it.copy(callScript = v.take(400)) } }
            Toggle("Never use AI on calls", s.scriptOnly, "Only this message is spoken. With Android 13+ and an offline speech pack one reply is noted; otherwise the call ends after the message. Also used automatically when no AI is reachable.") { v -> app.settings.update { it.copy(scriptOnly = v) } }
            Hint("For \"Thulir, call Arun and say I'll be late\", the AI says it if one is connected; without AI the same words are spoken as text-to-speech.")
        }
        Section("Voice") {
            var menu by remember { mutableStateOf(false) }
            var voices by remember { mutableStateOf(emptyList<String>()) }
            Text("Phone voice (used with no AI and offline, and for the AI disclosure)")
            Box {
                OutlinedButton({ voices = app.speaker.voices(); menu = true }) { Text(s.callVoiceName.ifEmpty { "System default voice" }) }
                DropdownMenu(menu, { menu = false }) {
                    (listOf("") + voices).forEach { v -> DropdownMenuItem({ Text(v.ifEmpty { "System default" }) }, { app.settings.update { it.copy(callVoiceName = v) }; menu = false }) }
                }
            }
            Button({ app.scope.launch { app.speaker.speak("Hello, this is THULIR AI. Vanakkam, naan THULIR AI.", 1f, s.callVoiceName) } }) { Text("Preview this voice") }
            Text("Gemini Live voice")
            VoiceChips(listOf("Kore", "Aoede", "Leda", "Zephyr", "Puck", "Charon", "Fenrir", "Orus"), s.geminiVoice) { v -> app.settings.update { it.copy(geminiVoice = v) } }
            Text("OpenAI Realtime voice")
            VoiceChips(listOf("marin", "cedar", "coral", "shimmer", "sage", "verse", "alloy", "ash", "ballad", "echo"), s.openAiVoice) { v -> app.settings.update { it.copy(openAiVoice = v) } }
            Hint("Android and the AI providers do not label voices as male or female, so I can't promise which is which. Listen to each in a test call and pick the one you like. OpenAI recommends marin and cedar as its best-sounding voices. The online voices (Gemini, OpenAI) sound most like a real person; the phone voice is more robotic.")
        }
        Section("Answering rules") {
            Choice("Unknown callers", listOf(UnknownCallers.ANSWER_WITH_AI to "AI answers", UnknownCallers.LET_RING to "Keep ringing"), s.unknownCallers) { v -> app.settings.update { it.copy(unknownCallers = v) } }
            Choice("Trusted contacts", listOf(TrustedCallers.LET_RING to "Keep ringing", TrustedCallers.ANSWER_WITH_AI to "AI answers"), s.trustedCallers) { v -> app.settings.update { it.copy(trustedCallers = v) } }
            Text("Answer delay: ${s.autoAnswerDelay}s")
            Slider(s.autoAnswerDelay.toFloat(), { v -> app.settings.update { it.copy(autoAnswerDelay = v.toInt()) } }, valueRange = 5f..45f)
            Text("Maximum call length: ${s.maxCallSeconds}s")
            Slider(s.maxCallSeconds.toFloat(), { v -> app.settings.update { it.copy(maxCallSeconds = v.toInt() / 30 * 30) } }, valueRange = 30f..600f)
            Text("Trusted numbers (${s.trustedNumbers.size})")
            s.trustedNumbers.forEach { n -> Row(verticalAlignment = Alignment.CenterVertically) { Text(n, Modifier.weight(1f)); TextButton({ app.settings.update { it.copy(trustedNumbers = it.trustedNumbers - n) } }) { Text("Remove") } } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(number, { number = it.filter { c -> c.isDigit() || c == '+' } }, label = { Text("Add number") }, singleLine = true, modifier = Modifier.weight(1f))
                TextButton({ if (number.count(Char::isDigit) >= 5) { app.settings.update { it.copy(trustedNumbers = it.trustedNumbers + number) }; number = "" } }) { Text("Add") }
            }
            Hint("Emergency numbers are never answered or dialled by the AI.")
        }
        Section("AI engine") {
            Choice("Mode", listOf(AiMode.ONLINE to "Online", AiMode.OFFLINE to "Offline", AiMode.HYBRID to "Hybrid"), s.callMode) { v -> app.settings.update { it.copy(callMode = v) } }
            Hint("Hybrid uses the online provider, and switches to the offline model if it fails or there is no network. Online mode never falls back silently.")
            Choice("Online provider", OnlineProvider.entries.map { it to it.label.substringBefore(" ").let { n -> if (it == OnlineProvider.CASCADE) "Cascade" else n } }, s.callProvider) { v -> app.settings.update { it.copy(callProvider = v) } }
            Hint("Offline model: ${s.activeModel.ifBlank { "default Qwen2.5-1.5B if imported" }} (choose on the AI model screen). Offline speech recognition needs Android 13+.")
        }
        Section("Gemini Live") {
            Field("Model", s.geminiModel) { v -> app.settings.update { it.copy(geminiModel = v) } }
            Field("API key${if ("gemini" in keys) " (saved)" else ""}", "", secret = true) { saveKey("gemini", it) }
        }
        Section("OpenAI Realtime") {
            Field("Model", s.openAiModel) { v -> app.settings.update { it.copy(openAiModel = v) } }
            Field("API key${if ("openai" in keys) " (saved)" else ""}", "", secret = true) { saveKey("openai", it) }
        }
        Section("Custom STT + LLM + TTS") {
            Hint("Any OpenAI-compatible endpoints. Each service has its own key.")
            Field("STT URL", s.cascadeSttUrl) { v -> app.settings.update { it.copy(cascadeSttUrl = v) } }
            Field("STT model", s.cascadeSttModel) { v -> app.settings.update { it.copy(cascadeSttModel = v) } }
            Field("STT key${if ("cascade-stt" in keys) " (saved)" else ""}", "", secret = true) { saveKey("cascade-stt", it) }
            Field("LLM URL", s.cascadeLlmUrl) { v -> app.settings.update { it.copy(cascadeLlmUrl = v) } }
            Field("LLM model", s.cascadeLlmModel) { v -> app.settings.update { it.copy(cascadeLlmModel = v) } }
            Field("LLM key${if ("cascade-llm" in keys) " (saved)" else ""}", "", secret = true) { saveKey("cascade-llm", it) }
            Field("TTS URL", s.cascadeTtsUrl) { v -> app.settings.update { it.copy(cascadeTtsUrl = v) } }
            Field("TTS model", s.cascadeTtsModel) { v -> app.settings.update { it.copy(cascadeTtsModel = v) } }
            Field("TTS voice", s.cascadeTtsVoice) { v -> app.settings.update { it.copy(cascadeTtsVoice = v) } }
            Field("TTS key${if ("cascade-tts" in keys) " (saved)" else ""}", "", secret = true) { saveKey("cascade-tts", it) }
            Hint("Keys are encrypted with the Android Keystore and are never part of the app or its backups.")
        }
        Section("Transcripts and history") {
            Toggle("Show live transcript on screen", s.liveTranscript) { v -> app.settings.update { it.copy(liveTranscript = v) } }
            Toggle("I may transcribe calls under my local law", s.transcriptConsent, "Recording or transcribing calls can need the other person's consent. Required before transcripts can be kept.") { v ->
                app.settings.update { it.copy(transcriptConsent = v, saveTranscripts = s.saveTranscripts && v) }
            }
            Toggle("Keep encrypted transcripts", s.saveTranscripts && s.transcriptConsent, "Off by default. Audio is never stored; summaries are always kept.") { v ->
                app.settings.update { it.copy(saveTranscripts = v && it.transcriptConsent) }
            }
        }
    }
}

@Composable
fun CompatScreen(app: App) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<CapabilityReport?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    fun refresh() { scope.launch { report = CallCapabilities.report(app) } }
    LaunchedEffect(Unit) { refresh() }
    val role = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        PairingService.start(context)
        context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    Page {
        Section("Can this phone let the AI take calls?") {
            val r = report
            if (r == null) Text("Checking...") else {
                Text(r.summary)
                r.items.forEach { i ->
                    val mark = when (i.level) { Level.OK -> "OK"; Level.WARN -> "WARN"; Level.FAIL -> "NO"; Level.INFO -> "i" }
                    Text("[$mark] ${i.name}", color = when (i.level) { Level.OK -> Jade; Level.WARN -> Amber; Level.FAIL -> MaterialTheme.colorScheme.error; Level.INFO -> Mist })
                    Hint(i.detail)
                }
            }
            Button({ refresh() }) { Text("Check again") }
        }
        Section("If Android says \"App was denied access\"") {
            Text("Android blocks sensitive permissions (phone app, notification access, accessibility) for apps installed from a file. Open App info, tap the three dots at the top right, choose \"Allow restricted settings\", confirm with your PIN, then come back and try again.")
            Hint("The three dots only appear after Android has shown the denied message once. On Xiaomi: Settings > Apps > Manage apps > THULIR AI > three dots.")
            Button({
                context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Open App info") }
        }
        Section("Set up") {
            Text("1. Make THULIR your phone app")
            Hint("Only the default phone app can answer calls and hand their audio to an assistant. Your normal calls keep working through THULIR's dial pad and call screen.")
            Button({
                val rm = context.getSystemService(RoleManager::class.java)
                if (rm.isRoleAvailable(RoleManager.ROLE_DIALER)) role.launch(rm.createRequestRoleIntent(RoleManager.ROLE_DIALER)) else message = "This phone does not offer the phone-app role."
            }) { Text("Set as default phone app") }
            Text("2. Allow call audio (one time)")
            Hint("Android does not let ordinary apps hear cellular calls. THULIR starts a small helper through this phone's own Wireless debugging, the way Shizuku does. Turn on Developer options > Wireless debugging, tap below, then in Wireless debugging choose \"Pair device with pairing code\" and type the code into the THULIR notification. Needs Wi-Fi once after every reboot.")
            Button({
                if (Build.VERSION.SDK_INT >= 33) notif.launch(Manifest.permission.POST_NOTIFICATIONS) else {
                    PairingService.start(context)
                    context.startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }) { Text("Pair with Wireless debugging") }
            Button({
                busy = true
                scope.launch {
                    val r = withContext(Dispatchers.IO) { HelperLauncher.ensureRunning(context) }
                    message = when (r) {
                        HelperLauncher.Result.Running -> "Helper is running."
                        HelperLauncher.Result.PairingRequired -> "Pair first."
                        HelperLauncher.Result.NeedsWifi -> "Connect to Wi-Fi once, then try again."
                        is HelperLauncher.Result.Failed -> "Failed: ${r.reason}"
                    }
                    busy = false; refresh()
                }
            }, enabled = !busy) { Text("Start call-audio helper") }
            Text("Optional: root")
            Hint("If your phone is rooted, the helper can start through su instead of pairing. This route is experimental and untested. Nothing here bypasses Android security on an unrooted phone.")
            OutlinedButton({
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { HelperLauncher.rootAvailable() }
                    if (ok) { HelperLauncher.enableRoot(context); message = "Root found and enabled." } else message = "No root access."
                    refresh()
                }
            }) { Text("Use root if available") }
            if (message.isNotBlank()) Text(message, color = Amber)
        }
        Section("Hard limits") {
            Text("No normal app can record or inject cellular call audio. The helper route is the only legitimate one and is verified by its original author only on one Vivo phone (Android 16). Some makers block it. Carrier voicemail can answer an AI-placed call. Call forwarding to a cloud number is the alternative that works on any phone.")
        }
    }
}
