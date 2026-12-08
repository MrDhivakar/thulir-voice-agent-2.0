package online.dhiva404.thulirai.call

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.Call
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.R
import online.dhiva404.thulirai.core.Language
import online.dhiva404.thulirai.core.call.CallBrief
import online.dhiva404.thulirai.core.call.CallEngine
import online.dhiva404.thulirai.core.call.CallMessage
import online.dhiva404.thulirai.core.call.CallPrompts
import online.dhiva404.thulirai.core.call.Direction
import online.dhiva404.thulirai.core.call.EngineCallbacks
import online.dhiva404.thulirai.core.call.EngineChoice
import online.dhiva404.thulirai.core.call.EngineFailure
import online.dhiva404.thulirai.core.call.ModeSelector
import online.dhiva404.thulirai.core.call.Role
import online.dhiva404.thulirai.core.call.TranscriptLine
import online.dhiva404.thulirai.core.pick
import online.dhiva404.thulirai.data.AiCall
import online.dhiva404.thulirai.data.Settings
import online.dhiva404.thulirai.data.Vault
import online.dhiva404.thulirai.helper.HelperClient
import online.dhiva404.thulirai.helper.HelperLauncher
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One AI-handled call. Order is fixed and not model-controlled:
 *  1. connect the privileged audio helper, 2. speak the AI disclosure with the local voice,
 *  3. run the chosen engine (falling back to offline only in hybrid mode), 4. summarise and save.
 * If the audio path or the disclosure cannot be set up the call is ended, never left silent.
 */
class CallSession(private val app: App, private val call: Call, private val outgoing: Boolean, private val goal: String) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val factory = EngineFactory(app)
    private val lines = CopyOnWriteArrayList<TranscriptLine>()
    private val callId = UUID.randomUUID().toString()
    @Volatile private var link: CallAudioLink? = null
    @Volatile private var engine: CallEngine? = null
    @Volatile private var engineJob: Job? = null
    @Volatile private var message: CallMessage? = null
    @Volatile private var ended = false
    @Volatile private var handedOver = false
    @Volatile private var offlineUsed = false
    @Volatile private var engineLabel = ""
    @Volatile private var startedAt = 0L
    @Volatile private var failure: String? = null
    private lateinit var brief: CallBrief
    private lateinit var settings: Settings

    private val number get() = call.details.handle?.schemeSpecificPart.orEmpty()

    fun begin() {
        scope.launch {
            try { setUp() } catch (e: CancellationException) { throw e } catch (e: Exception) { abort(e.message ?: e.toString()) }
        }
    }

    private suspend fun setUp() {
        settings = app.settings.load()
        brief = makeBrief()
        startedAt = System.currentTimeMillis()
        factory.status = { s -> CallSessions.update { it.copy(connection = s) } }
        CallSessions.update { it.copy(active = true, aiHandling = true, state = "AI connecting", startedAt = startedAt, number = number, name = brief.remoteName, outgoing = outgoing, ringing = false, transcript = emptyList(), message = null, note = "") }

        val helper = withContext(Dispatchers.IO) { HelperLauncher.ensureRunning(app) }
        if (helper != HelperLauncher.Result.Running) return abort("Call-audio helper is not running ($helper). Open THULIR > Compatibility.")
        val audio = CallAudioLink(onCapture = { engine?.feed(it) }, onError = { reason -> if (!ended && !handedOver) abort("Call audio failed: $reason") })
        link = audio
        val started = withContext(Dispatchers.IO) { HelperClient(app).start(callId, audio.port, audio.token) }
        if (started?.optBoolean("ok") != true) return abort("Helper could not start call audio: ${started?.optString("error") ?: "no answer"}")
        if (!withContext(Dispatchers.IO) { audio.awaitHelper(callId, 8_000) }) return abort("Call-audio helper did not connect.")

        // Mandatory AI disclosure, spoken locally so it never depends on a model or a network.
        val greeting = CallPrompts.greeting(brief)
        val pcm = try { factory.voice(brief.language, settings).synthesize(greeting) } catch (e: Exception) { return abort("Cannot speak the AI disclosure (${e.message}). The call was not continued.") }
        lines.add(TranscriptLine(Role.AGENT, greeting)); pushLine(Role.AGENT, greeting)
        audio.play(pcm)
        waitForPlayback(audio)
        CallSessions.update { it.copy(state = "AI on the call") }
        scope.launch { limitTimer() }
        engineJob = scope.launch { runEngines(audio) }
    }

    private suspend fun runEngines(audio: CallAudioLink) {
        if (settings.scriptOnly) return runScript(audio)
        var choice = ModeSelector.choose(factory.facts(settings))
        while (!ended && !handedOver) {
            if (choice is EngineChoice.Unavailable) {
                // No AI is reachable: still say the owner's message instead of leaving the caller hanging.
                if (settings.callScript.isNotBlank() || outgoing) return runScript(audio, "No AI available (${choice.reason})")
                return failAfterGreeting(choice.reason)
            }
            val e = try { factory.build(choice, settings, brief) } catch (x: Exception) { return failAfterGreeting(x.message ?: "engine unavailable") }
            engine = e; engineLabel = e.label; if (choice == EngineChoice.Offline) offlineUsed = true
            CallSessions.update { it.copy(engine = e.label) }
            try {
                e.run(brief, lines.toList(), audio, callbacks)
                return
            } catch (x: CancellationException) { throw x } catch (x: EngineFailure) {
                engine = null
                val next = ModeSelector.fallback(factory.facts(settings), choice)
                if (next == null) return failAfterGreeting(x.message ?: "engine failed")
                CallSessions.update { it.copy(note = "${e.label} failed (${x.message}); switched to offline") }
                choice = next
            }
        }
    }

    private suspend fun runScript(audio: CallAudioLink, note: String = "") {
        val e = factory.script(brief, settings)
        engine = e; engineLabel = e.label
        CallSessions.update { it.copy(engine = e.label, note = note.ifBlank { it.note }) }
        try { e.run(brief, lines.toList(), audio, callbacks) } catch (x: CancellationException) { throw x } catch (x: EngineFailure) { failAfterGreeting(x.message ?: "script failed") }
    }

    private suspend fun failAfterGreeting(reason: String) {
        CallSessions.update { it.copy(note = "AI stopped: $reason") }
        failure = reason
        val ln = brief.language
        runCatching {
            val bye = ln.pick("Sorry, I'm having trouble right now. Please call again a little later. Goodbye.", "Sorry, ippo konjam problem. Konjam neram kazhichu thirumba call pannunga. Bye.", "மன்னிக்கவும், இப்போது சிறிது சிக்கல். சிறிது நேரம் கழித்து மீண்டும் அழைக்கவும். நன்றி.")
            link?.play(factory.voice(ln, settings).synthesize(bye)); link?.let { waitForPlayback(it) }
        }
        call.disconnect()
    }

    private suspend fun limitTimer() {
        delay(settings.maxCallSeconds.coerceAtLeast(30) * 1000L)
        if (ended || handedOver) return
        engineJob?.cancel(); link?.clear()
        runCatching {
            val ln = brief.language
            val t = ln.pick("I'm sorry, I have to end this call now. Goodbye.", "Sorry, naan call-a mudikkanum. Bye.", "மன்னிக்கவும், அழைப்பை முடிக்க வேண்டும். நன்றி.")
            link?.play(factory.voice(ln, settings).synthesize(t)); link?.let { waitForPlayback(it) }
        }
        call.disconnect()
    }

    private suspend fun waitForPlayback(a: CallAudioLink) { while (a.queuedMs() > 0 && !ended) delay(100); delay(300) }

    private val callbacks = object : EngineCallbacks {
        override fun transcript(role: Role, text: String) { lines.add(TranscriptLine(role, text)); pushLine(role, text) }
        override fun message(m: CallMessage) { message = m; CallSessions.update { it.copy(message = m) } }
        override fun endRequested() { scope.launch { call.disconnect() } }
    }

    private fun pushLine(role: Role, text: String) {
        if (settings.liveTranscript) CallSessions.update { it.copy(transcript = (it.transcript + Line(role, text)).takeLast(60)) }
    }

    private fun abort(reason: String) {
        if (ended) return
        failure = reason
        CallSessions.update { it.copy(note = reason, state = "AI failed") }
        notify("THULIR AI could not handle the call", reason, urgent = true)
        engineJob?.cancel()
        call.disconnect()
    }

    // ---- owner controls ----

    /** Sends an owner instruction (e.g. "I'll call back later") through the running engine. */
    fun tell(text: String): Boolean {
        val e = engine ?: return false
        lines.add(TranscriptLine(Role.OWNER, text)); pushLine(Role.OWNER, text)
        e.instruct(text); return true
    }

    /** Owner joins: AI stops, the call goes to the handset. */
    fun takeOver() { release("You have the call.", polite = true) }

    /** Immediate stop: no more AI speech, call handed to the handset. */
    fun emergencyStop() { release("AI stopped by you.", polite = false) }

    private fun release(note: String, polite: Boolean) {
        if (handedOver || ended) return
        handedOver = true
        scope.launch {
            engineJob?.cancel(); engine = null
            val a = link
            if (polite && a != null) runCatching {
                a.clear()
                val t = brief.language.pick("One moment please, ${brief.ownerName} will take over.", "Oru nimisham, ${brief.ownerName} pesuvaanga.", "ஒரு நிமிடம், ${brief.ownerName} பேசுவார்.")
                a.play(factory.voice(brief.language, settings).synthesize(t)); waitForPlayback(a)
            } else a?.clear()
            runCatching { HelperClient(app).stop(callId) }
            a?.close(); link = null
            CallHidden.exit(call, false).onFailure { CallSessions.update { u -> u.copy(note = it.message.orEmpty()) } }
            CallSessions.update { it.copy(aiHandling = false, state = "You are on the call", note = note) }
        }
    }

    // ---- end of call ----

    fun finish() {
        if (ended) return
        ended = true
        scope.launch(NonCancellable) {
            engineJob?.cancel()
            runCatching { HelperClient(app).stop(callId) }
            link?.close()
            if (startedAt == 0L) { scope.cancel(); return@launch }
            val seconds = (System.currentTimeMillis() - startedAt) / 1000
            val summary = factory.summarize(settings, brief, lines.toList(), message, seconds, offlineUsed) +
                (failure?.let { " (AI problem: $it)" } ?: "") + (if (handedOver) " Owner took over the call." else "")
            val keepText = settings.transcriptConsent && settings.saveTranscripts
            val transcript = if (keepText) lines.joinToString("\n") { "${it.role.name}: ${it.text}" } else ""
            app.db.dao().addAiCall(AiCall(
                number = number, name = brief.remoteName, outgoing = outgoing, startTime = startedAt, durationSec = seconds,
                engine = engineLabel.ifBlank { "none" }, urgency = message?.urgency ?: "normal",
                summaryEnc = Vault.encrypt(summary), transcriptEnc = if (transcript.isBlank()) "" else Vault.encrypt(transcript),
            ))
            CallSessions.update { it.copy(active = false, aiHandling = false, state = "Ended", note = summary, ringing = false) }
            notify(if (message?.urgency == "high") "Urgent AI call summary" else "AI call summary", summary, urgent = message?.urgency == "high")
            factory.shutdown()
            scope.cancel()
        }
    }

    // ---- helpers ----

    private fun makeBrief(): CallBrief {
        val language = when (settings.callLanguage) {
            "en" -> Language.ENGLISH; "ta" -> Language.TAMIL; "tanglish" -> Language.TANGLISH
            else -> if (Locale.getDefault().language == "ta") Language.TAMIL else Language.ENGLISH
        }
        return CallBrief(
            direction = if (outgoing) Direction.OUTGOING else Direction.INCOMING,
            ownerName = settings.ownerName.ifBlank { "the phone's owner" },
            remoteName = lookupName(number) ?: "", remoteNumber = number,
            goal = goal, notes = settings.callNotes, language = language,
            script = if (outgoing) "" else settings.callScript,
        )
    }

    private fun lookupName(number: String): String? {
        if (number.isBlank() || ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            app.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
    }

    private fun notify(title: String, text: String, urgent: Boolean) {
        val m = NotificationManagerCompat.from(app)
        if (!m.areNotificationsEnabled()) return
        val n = NotificationCompat.Builder(app, App.CHANNEL_ALERTS).setSmallIcon(R.drawable.ic_leaf)
            .setContentTitle(title).setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT).setAutoCancel(true).build()
        runCatching { m.notify((System.currentTimeMillis() % 100_000).toInt() + 20_000, n) }
    }
}
