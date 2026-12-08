package online.dhiva404.thulirai.automation

import android.Manifest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.a11y.ThulirAccessibilityService
import online.dhiva404.thulirai.ai.OnlineFallback
import online.dhiva404.thulirai.call.AgentInCallService
import online.dhiva404.thulirai.call.CallCapabilities
import online.dhiva404.thulirai.call.CallSessions
import online.dhiva404.thulirai.data.OwnerLock
import online.dhiva404.thulirai.data.Vault
import online.dhiva404.thulirai.helper.HelperLauncher
import online.dhiva404.thulirai.core.*
import online.dhiva404.thulirai.data.ChatMessage
import online.dhiva404.thulirai.data.CommandStat
import online.dhiva404.thulirai.data.MemoryItem
import online.dhiva404.thulirai.data.NotificationRecord
import online.dhiva404.thulirai.notify.NotificationHub
import online.dhiva404.thulirai.phone.DeviceActions
import online.dhiva404.thulirai.phone.Reminders
import online.dhiva404.thulirai.voice.Heard
import online.dhiva404.thulirai.voice.Listener

enum class Phase { IDLE, LISTENING, THINKING, SPEAKING }

data class AssistantState(
    val phase: Phase = Phase.IDLE,
    val level: Float = 0f,
    val partial: String = "",
    val lastReply: String = "",
    /** Description of the sensitive action awaiting approval, if any. */
    val awaitingConfirmation: String? = null,
    val session: List<Turn> = emptyList(),
)

/** Dialogue manager: speech -> intent -> validation -> confirmation -> action -> speech. Main thread only. */
class Assistant(private val app: App) {
    val device = DeviceActions(app)
    private val listener = Listener(app)
    private val mutableState = MutableStateFlow(AssistantState())
    val state: StateFlow<AssistantState> = mutableState

    private val pending = PendingAction()
    private var pendingRun: (suspend () -> String)? = null
    private var slot: Pair<ToolCall, String>? = null
    private var language = Language.ENGLISH
    private var voiceJob: Job? = null
    private var textJob: Job? = null

    private val expectingAnswer get() = pending.peek() != null || slot != null

    /** Tap-to-talk. Also interrupts any speech or generation in progress. */
    fun startVoice(background: Boolean = false, onEnd: () -> Unit = {}) {
        stopVoice()
        voiceJob = app.scope.launch {
            try {
                voiceLoop(background)
            } finally {
                mutableState.update { it.copy(phase = Phase.IDLE, level = 0f, partial = "") }
                onEnd()
            }
        }
    }

    fun stopVoice() {
        voiceJob?.cancel()
        voiceJob = null
        textJob?.cancel()
        app.speaker.stop()
        app.ai.cancel()
    }

    private suspend fun voiceLoop(background: Boolean) {
        var silent = 0
        var errors = 0
        while (true) {
            val settings = app.settings.load()
            if (!device.granted(Manifest.permission.RECORD_AUDIO)) {
                say(device.needPermission("Microphone", language))
                return
            }
            mutableState.update { it.copy(phase = Phase.LISTENING, partial = "") }
            val stt = if (settings.speechLanguage == "auto") {
                if (language == Language.TAMIL) "ta-IN" else "en-IN"
            } else {
                settings.speechLanguage
            }
            val heard = listener.listen(
                stt, settings.preferOfflineSpeech,
                onLevel = { v -> mutableState.update { it.copy(level = v) } },
                onPartial = { p -> mutableState.update { it.copy(partial = p) } },
            )
            val keepGoing = background || settings.continuous
            when (heard) {
                is Heard.Text -> {
                    silent = 0
                    errors = 0
                    val needsWake = background && settings.wakeWord && !expectingAnswer
                    if (!needsWake || CommandParser.hasWakeWord(heard.text)) {
                        val command = CommandParser.stripWakeWord(heard.text)
                        if (command.isEmpty()) say("Yes?") else if (!process(command)) return
                    }
                    if (!keepGoing && !expectingAnswer) return
                }
                Heard.Silence -> {
                    silent++
                    // Foreground conversations end after repeated silence; background waits, backing off.
                    if (!background && (!keepGoing || silent >= 3)) return
                    delay(if (silent > 10) 2000L else 300L)
                }
                is Heard.Error -> {
                    errors++
                    if (!background || errors >= 5) {
                        say(heard.message)
                        return
                    }
                    delay(errors * 2000L)
                }
            }
        }
    }

    fun submitText(text: String) {
        if (text.isBlank()) return
        stopVoice()
        textJob = app.scope.launch {
            try {
                process(text.trim())
            } finally {
                mutableState.update { it.copy(phase = Phase.IDLE) }
            }
        }
    }

    suspend fun announce(text: String) {
        // Never talk over an active conversation.
        if (state.value.phase == Phase.IDLE) {
            val s = app.settings.load()
            app.speaker.speak(text, s.speechRate, s.voiceName)
        }
    }

    fun clearSession() {
        pending.clear()
        pendingRun = null
        slot = null
        mutableState.value = AssistantState()
    }

    private suspend fun record(turn: Turn) {
        mutableState.update { it.copy(session = (it.session + turn).takeLast(40)) }
        if (!turn.external && app.settings.load().saveHistory) app.db.dao().addMessage(ChatMessage(fromUser = turn.fromUser, text = turn.text))
    }

    private suspend fun say(text: String, external: Boolean = false) {
        record(Turn(false, text, external))
        val s = app.settings.load()
        mutableState.update {
            it.copy(lastReply = text, phase = Phase.SPEAKING, awaitingConfirmation = if (pending.peek() == null) null else it.awaitingConfirmation)
        }
        if (s.speakReplies) app.speaker.speak(text, s.speechRate, s.voiceName)
    }

    /** Returns false when the user asked the assistant to stop. */
    private suspend fun process(text: String): Boolean {
        val history = state.value.session
        language = LanguageDetector.detect(text).takeUnless { text.length < 12 && it == Language.ENGLISH } ?: language
        record(Turn(true, text))
        mutableState.update { it.copy(phase = Phase.THINKING, partial = "") }
        try {
            if (pending.peek() != null) {
                val answer = Confirmation.classify(text)
                val run = pendingRun
                val valid = pending.take() != null
                pendingRun = null
                mutableState.update { it.copy(awaitingConfirmation = null) }
                when (answer) {
                    Answer.YES -> if (valid && run != null) {
                        say(run())
                        return true
                    }
                    Answer.NO -> {
                        say(language.pick("Okay, cancelled.", "Sari, cancel pannitten.", "சரி, ரத்து செய்தேன்."))
                        return true
                    }
                    // Anything else drops the pending action and is treated as a new request.
                    Answer.OTHER -> Unit
                }
            }
            slot?.let { (call, name) ->
                slot = null
                if (Confirmation.classify(text) == Answer.NO) {
                    say(language.pick("Okay.", "Sari.", "சரி."))
                    return true
                }
                if (CommandParser.parse(text) == null) {
                    handle(call.copy(args = call.args + (name to text)))
                    return true
                }
            }
            val call = CommandParser.parse(text)
            if (call != null) {
                countCommand(call.tool)
                handle(call)
                return call.tool != Tool.STOP
            }
            if (CommandParser.isNegated(text)) {
                say(language.pick("Okay, I won't.", "Sari, pannala.", "சரி, செய்யவில்லை."))
                return true
            }
            return think(text, history)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            say(language.pick("Something went wrong: ${e.message}", "Oru problem: ${e.message}", "பிழை: ${e.message}"))
            return true
        }
    }

    private suspend fun countCommand(tool: Tool) {
        // Only the command type is counted, never its contents.
        if (!app.settings.load().memoryEnabled) return
        val dao = app.db.dao()
        dao.putStat(CommandStat(tool.id, (dao.uses(tool.id) ?: 0) + 1))
    }

    private suspend fun think(text: String, history: List<Turn>): Boolean {
        val settings = app.settings.load()
        val memories = if (settings.memoryEnabled) app.db.dao().memoriesForPrompt().map { it.text } else emptyList()
        var output: String? = null
        if (settings.onlineEnabled && settings.onlineUrl.isNotBlank()) {
            // API brain: its reply is only a suggestion; ToolCodec validates it and sensitive tools still ask for a yes.
            val messages = PromptBuilder.agentMessages(text, history, memories, language)
            val raw = OnlineFallback.agent(settings.onlineUrl, app.settings.apiKey(), settings.onlineModel, messages)
            raw.getOrNull()?.let { reply ->
                return when (val decision = ToolCodec.decode(reply)) {
                    is Decision.Act -> { handle(decision.call); decision.call.tool != Tool.STOP }
                    is Decision.Reply -> { say(decision.text); true }
                    is Decision.Invalid -> { say(if (reply.trimStart().startsWith("{")) language.pick("Sorry, I couldn't work that out. Please rephrase.", "Puriyala, vera maadhiri sollunga.", "புரியவில்லை, வேறு விதமாகச் சொல்லுங்கள்.") else reply.take(600)); true }
                }
            }
            raw.exceptionOrNull()?.let { say(language.pick("The AI service didn't answer: ${it.message?.take(80)}", "AI service badhil sollala: ${it.message?.take(80)}", "AI சேவை பதிலளிக்கவில்லை.")) ; return true }
        }
        if (app.ai.ensureLoaded(settings.activeModel)) {
            val prompt = PromptBuilder.agent(text, history.takeLast(8), memories, language, app.ai.contextTokens - 300)
            output = app.ai.generate(settings.activeModel, prompt, ToolCodec.grammar(), maxTokens = 260)
        }
        if (output != null) {
            return when (val decision = ToolCodec.decode(output)) {
                is Decision.Act -> {
                    handle(decision.call)
                    decision.call.tool != Tool.STOP
                }
                is Decision.Reply -> {
                    say(decision.text)
                    true
                }
                is Decision.Invalid -> {
                    say(language.pick("Sorry, I couldn't work that out. Please rephrase.", "Puriyala, vera maadhiri sollunga.", "புரியவில்லை, வேறு விதமாகச் சொல்லுங்கள்."))
                    true
                }
            }
        }
        if (settings.onlineEnabled) {
            // The online answer is spoken only; it can never trigger a tool.
            OnlineFallback.chat(settings.onlineUrl, app.settings.apiKey(), settings.onlineModel, text)?.let {
                say(it)
                return true
            }
        }
        say(
            language.pick(
                "I can handle phone commands now. For open conversation, import a GGUF model on the Model screen.",
                "Phone commands pannuven. Pesa, Model screen-la oru GGUF model import pannunga.",
                "தொலைபேசி கட்டளைகளைச் செய்ய முடியும். உரையாட, Model திரையில் GGUF மாதிரியைச் சேர்க்கவும்.",
            ),
        )
        return true
    }

    private suspend fun handle(call: ToolCall) {
        ToolCodec.validate(call)?.let { problem ->
            val missing = call.tool.required.firstOrNull { call[it].isNullOrBlank() }
            if (missing == null) say(problem) else ask(call, missing)
            return
        }
        if (OwnerLock.needsOwner(call.tool) && !OwnerLock.isOwner(app)) {
            say(language.pick("Please open THULIR and enter your PIN first.", "Mudhalla THULIR open panni PIN enter pannunga.", "முதலில் துளிரைத் திறந்து PIN உள்ளிடவும்."))
            device.launch(android.content.Intent(app, online.dhiva404.thulirai.ui.MainActivity::class.java), "Enter your THULIR PIN")
            return
        }
        when (call.tool) {
            Tool.SEND_WHATSAPP, Tool.SEND_SMS, Tool.CALL -> prepareContactAction(call)
            Tool.DRAFT_REPLY -> prepareReply(call)
            Tool.TAP_TEXT -> {
                val label = call["label"]!!
                confirm(call, language.pick("Tap \"$label\" on screen?", "\"$label\" tap pannattuma?", "\"$label\" தட்டட்டுமா?")) {
                    val service = ThulirAccessibilityService.instance
                    when {
                        service == null -> needAccessibility()
                        service.tap(label) -> language.pick("Done.", "Aachu.", "ஆச்சு.")
                        else -> language.pick("I can't see that button.", "Andha button theriyala.", "அந்த பொத்தான் தெரியவில்லை.")
                    }
                }
            }
            Tool.AI_CALL -> prepareAiCall(call)
            Tool.TELL_CALLER -> {
                val msg = call["message"]!!
                confirm(call, language.pick("Tell the caller: \"$msg\"?", "Caller-kitta \"$msg\" nu solla?", "அழைப்பவரிடம் \"$msg\" என்று சொல்லவா?")) {
                    if (CallSessions.tell(msg)) language.pick("Passed to the caller.", "Caller-kitta sollitten.", "சொல்லிவிட்டேன்.")
                    else language.pick("There is no AI call in progress.", "AI call edhuvum nadakkala.", "AI அழைப்பு எதுவும் இல்லை.")
                }
            }
            Tool.END_CALL -> confirm(call, language.pick("End the call?", "Call cut pannattuma?", "அழைப்பை முடிக்கவா?")) { device.endCall(language) }
            else -> say(execute(call), external = call.tool == Tool.READ_NOTIFICATIONS || call.tool == Tool.SUMMARIZE_NOTIFICATIONS)
        }
    }

    private suspend fun ask(call: ToolCall, missing: String) {
        slot = call to missing
        say(
            when (missing) {
                "contact", "target" -> language.pick("Who, or which number?", "Yaarukku? Illa enna number?", "யாருக்கு? அல்லது எந்த எண்?")
                "message" -> language.pick("What should the message say?", "Enna message anuppanum?", "என்ன செய்தி அனுப்ப வேண்டும்?")
                else -> language.pick("Please tell me the $missing.", "$missing enna nu sollunga.", "$missing சொல்லுங்கள்.")
            },
        )
    }

    private suspend fun confirm(call: ToolCall, prompt: String, external: Boolean = false, run: suspend () -> String) {
        pending.offer(call)
        pendingRun = run
        mutableState.update { it.copy(awaitingConfirmation = prompt) }
        say(prompt, external)
    }

    /** Resolves a name or number; speaks the problem and returns null if ambiguous or unknown. */
    private suspend fun resolve(who: String): Pair<String, String>? {
        if (who.count(Char::isDigit) >= 3 && who.all { it.isDigit() || it in "+ -()" }) return who to who
        if (!device.granted(Manifest.permission.READ_CONTACTS)) {
            say(device.needPermission("Contacts", language))
            return null
        }
        val found = device.contacts(who)
        val names = found.map { it.name }.distinct()
        return when {
            found.size == 1 -> found[0].name to found[0].number
            found.isEmpty() -> {
                say(language.pick("I couldn't find $who in your contacts.", "Contacts-la $who illa.", "தொடர்புகளில் $who இல்லை."))
                null
            }
            else -> {
                val options = if (names.size > 1) names.joinToString() else found.joinToString { "${it.name} ${it.number.takeLast(4)}" }
                say(language.pick("Several matches: $options. Say the full name or number.", "Neraya irukku: $options. Full name illa number sollunga.", "பல பொருத்தங்கள்: $options. முழுப் பெயர் சொல்லுங்கள்."))
                null
            }
        }
    }

    private suspend fun prepareContactAction(call: ToolCall) {
        val who = call["contact"] ?: call["target"] ?: return
        val (name, number) = resolve(who) ?: return
        val message = call["message"].orEmpty()
        val prompt = when (call.tool) {
            Tool.CALL -> language.pick("Call $name at $number?", "$name-ku ($number) call pannattuma?", "$name ($number) அழைக்கவா?")
            else -> {
                val via = if (call.tool == Tool.SEND_SMS) "SMS" else "WhatsApp"
                language.pick(
                    "$via to $name: \"$message\". Send it?",
                    "$name-ku $via message ready: \"$message\". Send pannattuma?",
                    "$name-க்கு $via செய்தி: \"$message\". அனுப்பவா?",
                )
            }
        }
        confirm(call, prompt) {
            val settings = app.settings.load()
            when (call.tool) {
                Tool.CALL -> device.dial(number, language)
                Tool.SEND_SMS -> device.sms(number, message, language)
                else -> {
                    val note = NotificationHub.latestFrom(name, whatsappOnly = true)
                    if (note != null && NotificationHub.reply(app, note.key, message)) sent(name, message)
                    else device.whatsapp(number, message, settings.countryCode, language)
                }
            }
        }
    }

    /** Turns auto-answer on or off and says honestly what is still missing for it to work. */
    private suspend fun setAutoAnswer(on: Boolean): String {
        app.settings.update { it.copy(autoAnswer = on) }
        CallSessions.autoAnswerOverride = null
        if (!on) return language.pick("Automatic AI answering is off.", "Auto answer off pannitten.", "தானியங்கி பதில் நிறுத்தப்பட்டது.")
        val facts = CallCapabilities.collect(app)
        val missing = buildList {
            if (!facts.isDefaultDialer) add(language.pick("THULIR is not the default phone app", "THULIR default phone app illa", "துளிர் இயல்புநிலை தொலைபேசி செயலி அல்ல"))
            if (!facts.helperRunning) add(language.pick("the call-audio helper is not running", "call-audio helper odala", "அழைப்பு ஒலி உதவி இயங்கவில்லை"))
        }
        val base = language.pick("Automatic AI answering is on.", "Auto answer on pannitten.", "தானியங்கி பதில் இயக்கப்பட்டது.")
        return if (missing.isEmpty()) base else "$base " + language.pick("But ${missing.joinToString(" and ")}, so calls will keep ringing. See Compatibility.", "Aana ${missing.joinToString(", ")}, so call ring aagitte irukkum. Compatibility paarunga.", "ஆனால் ${missing.joinToString(", ")}. இணக்கத்தன்மையைப் பார்க்கவும்.")
    }

    private suspend fun prepareAiCall(call: ToolCall) {
        val who = call["target"] ?: return
        val (name, number) = resolve(who) ?: return
        if (android.telephony.PhoneNumberUtils.isEmergencyNumber(number)) {
            say(language.pick("I won't let the AI call an emergency number.", "Emergency number-ku AI call panna mudiyadhu.", "அவசர எண்ணுக்கு AI அழைக்காது."))
            return
        }
        val goal = call["goal"].orEmpty()
        val prompt = language.pick(
            "Let THULIR AI phone $name at $number${if (goal.isNotBlank()) " and $goal" else ""}? They will be told it is an AI.",
            "THULIR AI $name-ku ($number) call pannattuma${if (goal.isNotBlank()) ": $goal" else ""}? Avanga AI nu sollidum.",
            "துளிர் AI $name ($number) அழைக்கவா? அது AI என்று சொல்லப்படும்.",
        )
        confirm(call, prompt) {
            val facts = CallCapabilities.collect(app)
            when {
                !facts.isDefaultDialer -> language.pick("THULIR must be the default phone app first (Compatibility screen).", "Mudhalla THULIR-ai default phone app aakkunga.", "முதலில் துளிரை இயல்புநிலை தொலைபேசி செயலியாக்குங்கள்.")
                !facts.phoneGranted -> device.needPermission("Phone", language)
                HelperLauncher.ensureRunning(app) != HelperLauncher.Result.Running -> language.pick("The call-audio helper is not running, so the AI can't speak on the call. See Compatibility.", "Call-audio helper odala. Compatibility paarunga.", "அழைப்பு ஒலி உதவி இயங்கவில்லை.")
                else -> {
                    CallSessions.pendingAi = CallSessions.PendingAiCall(number, goal, name)
                    runCatching {
                        app.getSystemService(android.telecom.TelecomManager::class.java).placeCall(android.net.Uri.fromParts("tel", number, null), android.os.Bundle())
                        language.pick("Calling $name with the AI.", "$name-ku AI call pannuren.", "$name-ஐ AI மூலம் அழைக்கிறேன்.")
                    }.getOrElse { CallSessions.pendingAi = null; "Could not place the call: ${it.message}" }
                }
            }
        }
    }

    private suspend fun sent(to: String, message: String): String {
        if (app.settings.load().saveNotifications) {
            app.db.dao().addNotification(NotificationRecord(app = "Reply", sender = to, text = message, outgoing = true))
        }
        return language.pick("Reply handed to the app for sending.", "Reply anuppa app-kitta kuduthutten.", "பதில் அனுப்பக் கொடுக்கப்பட்டது.")
    }

    private suspend fun prepareReply(call: ToolCall) {
        val note = NotificationHub.latestFrom(call["contact"], whatsappOnly = false)
        if (note == null) {
            say(language.pick("I don't have a message I can reply to from them.", "Reply panna message edhuvum illa.", "பதிலளிக்கக்கூடிய செய்தி இல்லை."))
            return
        }
        var message = call["message"]
        if (message == null) {
            val settings = app.settings.load()
            message = app.ai.generate(
                settings.activeModel,
                PromptBuilder.task("Write one short, polite reply to this message. Output only the reply.", "${note.sender}: ${note.text}", LanguageDetector.detect(note.text)),
                maxTokens = 100,
            )?.takeIf { it.isNotBlank() }
            if (message == null) {
                ask(call.copy(args = call.args + ("contact" to note.sender)), "message")
                return
            }
        }
        val reply = message
        confirm(call, language.pick("Reply to ${note.sender}: \"$reply\". Send?", "${note.sender}-ku reply: \"$reply\". Send pannattuma?", "${note.sender}-க்கு பதில்: \"$reply\". அனுப்பவா?"), external = true) {
            if (NotificationHub.reply(app, note.key, reply)) sent(note.sender, reply)
            else language.pick("That notification can no longer be replied to.", "Andha notification-ku reply panna mudiyadhu.", "இனி பதிலளிக்க முடியாது.")
        }
    }

    private fun needAccessibility() = language.pick(
        "Turn on THULIR in Accessibility settings first.",
        "Mudhalla Accessibility settings-la THULIR on pannunga.",
        "முதலில் அணுகல்தன்மை அமைப்பில் துளிரை இயக்குங்கள்.",
    )

    /** Non-sensitive tools only; sensitive ones go through [confirm]. */
    private suspend fun execute(call: ToolCall): String {
        check(!call.tool.sensitive) { "Sensitive tool bypassed confirmation" }
        val dao = app.db.dao()
        val saved = language.pick("Saved.", "Save pannitten.", "சேமித்தேன்.")
        return when (call.tool) {
            Tool.OPEN_APP -> device.openApp(call["name"]!!, language)
            Tool.OPEN_SETTINGS -> device.openSettings(call["page"], language)
            Tool.FLASHLIGHT -> device.flashlight(call["state"] == "on", language)
            Tool.VOLUME -> device.volume(call["level"]!!, language)
            Tool.DEVICE_STATUS -> device.status(call["what"]!!, language)
            Tool.SET_ALARM -> device.alarm(call["hour"]!!.toInt(), call["minute"]!!.toInt(), call["label"], language)
            Tool.SET_REMINDER -> {
                val minutes = call["minutes"]!!.toInt()
                Reminders.add(app, call["text"]!!, minutes)
                language.pick("I'll remind you in $minutes minutes.", "$minutes minutes-la nyabaga paduthuren.", "$minutes நிமிடத்தில் நினைவூட்டுகிறேன்.")
            }
            Tool.OPEN_CAMERA -> device.camera(language)
            Tool.MEDIA -> device.media(call["action"]!!, language)
            Tool.READ_NOTIFICATIONS, Tool.SUMMARIZE_NOTIFICATIONS -> {
                if (!NotificationHub.hasAccess(app)) {
                    return language.pick("Allow notification access on the Permissions screen first.", "Permissions screen-la notification access kudunga.", "அறிவிப்பு அணுகலை வழங்கவும்.")
                }
                var notes = NotificationHub.notes.value
                if (call["app"]?.contains("whatsapp", true) == true) notes = notes.filter { it.packageName in NotificationRules.whatsappPackages }
                if (call.tool == Tool.READ_NOTIFICATIONS) {
                    NotificationRules.spoken(notes, language)
                } else {
                    val settings = app.settings.load()
                    val model = if (notes.size > 1) {
                        app.ai.generate(
                            settings.activeModel,
                            PromptBuilder.task("Summarize these notifications in at most three sentences.", NotificationRules.spoken(notes, Language.ENGLISH, 10), language),
                        )
                    } else {
                        null
                    }
                    model?.takeIf { it.isNotBlank() } ?: NotificationRules.summary(notes, language)
                }
            }
            Tool.ANSWER_CALL -> device.answerCall(language)
            Tool.UNLOCK_SCREEN -> device.unlock(language)
            Tool.PLAY_YOUTUBE -> device.youtube(call["query"]!!, language)
            Tool.WEB_SEARCH -> device.webSearch(call["query"]!!, language)
            Tool.AUTO_ANSWER -> setAutoAnswer(call["state"] == "on")
            Tool.ANSWER_WITH_AI -> {
                val ringing = CallSessions.primary?.takeIf { CallSessions.ui.value.ringing }
                if (ringing == null || AgentInCallService.instance == null) {
                    language.pick("No call is ringing, or THULIR is not the default phone app.", "Ring aagura call illa, illa THULIR default phone app illa.", "அழைப்பு ஒலிக்கவில்லை, அல்லது துளிர் இயல்புநிலை தொலைபேசி செயலி அல்ல.")
                } else {
                    CallSessions.answerWithAi()
                    language.pick("Answering with the AI.", "AI-oda answer pannuren.", "AI மூலம் பதிலளிக்கிறேன்.")
                }
            }
            Tool.CALL_SUMMARY -> {
                val last = dao.lastAiCall()
                if (last == null) language.pick("There is no AI call yet.", "AI call innum illa.", "AI அழைப்பு இன்னும் இல்லை.")
                else runCatching { Vault.decrypt(last.summaryEnc) }.getOrElse { "The summary could not be decrypted." }
            }
            Tool.FIND_CONTACT -> resolve(call["name"]!!)?.let { "${it.first}: ${it.second}" } ?: ""
            Tool.SCREEN_ACTION -> {
                val service = ThulirAccessibilityService.instance ?: return needAccessibility()
                if (service.perform(call["action"]!!)) language.pick("Done.", "Aachu.", "ஆச்சு.")
                else language.pick("That isn't possible on this screen.", "Indha screen-la mudiyadhu.", "இந்தத் திரையில் முடியாது.")
            }
            Tool.REMEMBER, Tool.ADD_NOTE -> {
                val isNote = call.tool == Tool.ADD_NOTE
                if (!isNote && !app.settings.load().memoryEnabled) {
                    return language.pick("Memory is turned off.", "Memory off-la irukku.", "நினைவகம் அணைக்கப்பட்டுள்ளது.")
                }
                dao.addMemory(MemoryItem(kind = if (isNote) "note" else "memory", text = call["text"]!!))
                saved
            }
            Tool.RECALL -> {
                val items = if (app.settings.load().memoryEnabled) dao.memoriesForPrompt() else emptyList()
                if (items.isEmpty()) language.pick("I have no saved memories.", "Memory edhuvum illa.", "நினைவுகள் இல்லை.")
                else items.joinToString(". ") { it.text }
            }
            Tool.STOP -> language.pick("Okay.", "Sari.", "சரி.")
            Tool.DRAFT_REPLY, Tool.SEND_WHATSAPP, Tool.SEND_SMS, Tool.CALL, Tool.END_CALL, Tool.TAP_TEXT, Tool.AI_CALL, Tool.TELL_CALLER -> error("handled above")
        }
    }
}
