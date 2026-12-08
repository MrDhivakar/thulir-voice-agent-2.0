package online.dhiva404.thulirai.call

// Call lifecycle pattern (answer, enter background audio processing on ACTIVE, start on
// AUDIO_PROCESSING) follows OpenLine's InCallService (MIT). See THIRD_PARTY_NOTICES.md.

import android.content.Context
import android.telecom.Call
import android.telecom.InCallService
import android.telecom.VideoProfile
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.core.call.AnswerDecision
import online.dhiva404.thulirai.core.call.AutoAnswer
import online.dhiva404.thulirai.helper.HelperLauncher
import java.util.Collections

/**
 * Only the default phone app gets this service. It shows every call (so ordinary calls keep
 * working), and for calls the owner allowed it takes them into AI handling.
 * It never answers emergency numbers and never answers while the owner is on another call.
 */
class AgentInCallService : InCallService() {
    private val app get() = application as App
    private val callbacks = HashMap<Call, Call.Callback>()
    private val aiCalls: MutableSet<Call> = Collections.synchronizedSet(HashSet())
    private val entered: MutableSet<Call> = Collections.synchronizedSet(HashSet())
    private val timers = HashMap<Call, Job>()
    /** Goal of calls the owner asked THULIR to place; only those are AI-originated (outgoing) calls. */
    private val goals = HashMap<Call, String>()

    override fun onCreate() { super.onCreate(); instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    override fun onCallAdded(call: Call) {
        val number = call.details.handle?.schemeSpecificPart.orEmpty()
        val outgoing = call.details.callDirection == Call.Details.DIRECTION_OUTGOING || call.state == Call.STATE_DIALING || call.state == Call.STATE_CONNECTING
        val busy = calls.any { it !== call && it.state in setOf(Call.STATE_ACTIVE, Call.STATE_HOLDING, Call.STATE_DIALING) }
        if (CallSessions.primary == null || !busy) CallSessions.primary = call
        CallAgentService.start(this)
        val callback = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) = handle(call, state)
        }
        callbacks[call] = callback
        call.registerCallback(callback)

        val pending = CallSessions.pendingAi
        if (outgoing && pending != null && System.currentTimeMillis() - pending.at < 60_000 && AutoAnswer.key(pending.number) == AutoAnswer.key(number)) {
            aiCalls.add(call); goals[call] = pending.goal; CallSessions.pendingAi = null
        }
        CallSessions.update { it.copy(active = true, number = number, outgoing = outgoing, aiHandling = call in aiCalls, ringing = call.state == Call.STATE_RINGING, state = label(call.state), name = it.name.takeIf { n -> n.isNotBlank() && it.number == number }.orEmpty(), note = "") }
        handle(call, call.state)
        if (call.state == Call.STATE_RINGING) scheduleAutoAnswer(call, number)
    }

    override fun onCallRemoved(call: Call) {
        timers.remove(call)?.cancel()
        callbacks.remove(call)?.let(call::unregisterCallback)
        aiCalls.remove(call); entered.remove(call); goals.remove(call)
        if (CallSessions.primary === call) {
            CallSessions.session?.finish(); CallSessions.session = null; CallSessions.primary = calls.firstOrNull { it !== call }
            if (CallSessions.primary == null) CallSessions.update { it.copy(ringing = false, aiHandling = false, state = if (it.state == "Idle") it.state else "Ended") }
        }
        if (calls.none { it !== call }) CallAgentService.stop(this)
    }

    private fun handle(call: Call, state: Int) {
        if (CallSessions.primary === call) CallSessions.update { it.copy(state = label(state), ringing = state == Call.STATE_RINGING) }
        when (state) {
            Call.STATE_ACTIVE -> if (call in aiCalls && entered.add(call)) {
                CallHidden.enter(call).onFailure { e ->
                    CallSessions.update { it.copy(note = e.message.orEmpty(), state = "AI failed") }
                    call.disconnect()
                }
            }
            CallHidden.STATE_AUDIO_PROCESSING -> if (call in aiCalls && CallSessions.primary === call && CallSessions.session == null) {
                val s = CallSession(app, call, outgoing = call in goals, goal = goals[call].orEmpty())
                CallSessions.session = s; s.begin()
            }
        }
    }

    private fun scheduleAutoAnswer(call: Call, number: String) {
        timers.remove(call)?.cancel()
        timers[call] = app.scope.launch {
            val settings = app.settings.load()
            val tm = getSystemService(TelephonyManager::class.java)
            val emergency = runCatching { tm.isEmergencyNumber(number) }.getOrDefault(false) || PhoneNumberUtils.isEmergencyNumber(number)
            val busy = calls.any { it !== call && it.state in setOf(Call.STATE_ACTIVE, Call.STATE_HOLDING, Call.STATE_DIALING) }
            val enabled = CallSessions.autoAnswerOverride ?: settings.autoAnswer
            val decision = AutoAnswer.decide(settings.autoAnswerConfig().copy(enabled = enabled), number, emergency, busy)
            when (decision) {
                is AnswerDecision.LetRing -> CallSessions.update { it.copy(note = decision.reason) }
                is AnswerDecision.AnswerAfter -> {
                    CallSessions.update { it.copy(note = "THULIR AI will answer in ${decision.seconds}s unless you do.") }
                    delay(decision.seconds * 1000L)
                    if (call.state == Call.STATE_RINGING) answerWithAi(call)
                }
            }
        }
    }

    /** Checks that call audio can work first; if not, the phone keeps ringing for the owner. */
    fun answerWithAi(call: Call) {
        app.scope.launch {
            aiCalls.add(call)
            val result = withContext(Dispatchers.IO) { HelperLauncher.ensureRunning(this@AgentInCallService) }
            if (result != HelperLauncher.Result.Running) {
                aiCalls.remove(call)
                CallSessions.update { it.copy(note = "AI could not answer: call-audio helper is not running ($result). The call keeps ringing for you.") }
                return@launch
            }
            if (call.state == Call.STATE_RINGING) call.answer(VideoProfile.STATE_AUDIO_ONLY)
        }
    }

    private fun label(state: Int) = when (state) {
        Call.STATE_RINGING -> "Ringing"; Call.STATE_DIALING, Call.STATE_CONNECTING -> "Calling"
        Call.STATE_ACTIVE -> "Connected"; Call.STATE_HOLDING -> "On hold"; Call.STATE_DISCONNECTING -> "Ending"
        Call.STATE_DISCONNECTED -> "Ended"; CallHidden.STATE_AUDIO_PROCESSING -> "AI connecting"; else -> "Call"
    }

    companion object {
        @Volatile var instance: AgentInCallService? = null
    }
}
