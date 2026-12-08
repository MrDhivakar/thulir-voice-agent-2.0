package online.dhiva404.thulirai.call

import android.telecom.Call
import android.telecom.VideoProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import online.dhiva404.thulirai.core.call.CallMessage
import online.dhiva404.thulirai.core.call.Role

data class Line(val role: Role, val text: String)

/** What the dashboard and the in-call screen show. */
data class CallUi(
    val active: Boolean = false,
    val number: String = "",
    val name: String = "",
    val outgoing: Boolean = false,
    val state: String = "Idle",
    val aiHandling: Boolean = false,
    val engine: String = "",
    val connection: String = "",
    val startedAt: Long = 0,
    val transcript: List<Line> = emptyList(),
    val message: CallMessage? = null,
    val note: String = "",
    val ringing: Boolean = false,
)

/** Process-wide holder for the current call; the InCallService feeds it and the screens read it. */
object CallSessions {
    private val state = MutableStateFlow(CallUi())
    val ui: StateFlow<CallUi> = state

    @Volatile var primary: Call? = null
    @Volatile var session: CallSession? = null
    /** Set by "call X and ask ..." after the owner confirmed; consumed by the InCallService when the call appears. */
    @Volatile var pendingAi: PendingAiCall? = null
    @Volatile var autoAnswerOverride: Boolean? = null

    data class PendingAiCall(val number: String, val goal: String, val name: String, val at: Long = System.currentTimeMillis())

    fun update(change: (CallUi) -> CallUi) = state.update(change)
    fun reset() { state.value = CallUi() }

    fun answer() { primary?.answer(VideoProfile.STATE_AUDIO_ONLY) }
    fun decline() { primary?.reject(false, null) }
    fun hangUp() { primary?.disconnect() }
    fun answerWithAi() { (primary?.let { AgentInCallService.instance?.answerWithAi(it) }) }
    fun takeOver() { session?.takeOver() }
    fun emergencyStop() { session?.emergencyStop() }
    fun tell(text: String): Boolean = session?.tell(text) == true
    val aiActive: Boolean get() = session != null
}
