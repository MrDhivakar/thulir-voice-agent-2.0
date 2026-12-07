package online.dhiva404.thulirai.core

enum class Answer { YES, NO, OTHER }

object Confirmation {
    private val yes = setOf("yes", "yeah", "yep", "ok", "okay", "sure", "confirm", "send", "aama", "aamam", "ama", "amam", "sari", "seri", "anuppu", "pannu", "ஆமா", "ஆம்", "சரி", "அனுப்பு", "பண்ணு")
    private val no = setOf("no", "nope", "cancel", "stop", "don't", "dont", "venda", "vendam", "vendaam", "illa", "illai", "வேண்டாம்", "இல்லை", "இல்ல")
    private val filler = setOf("please", "it", "do", "go", "ahead", "thulir", "pannunga", "ah", "pa", "da", "message", "call", "now", "துளிர்")

    /**
     * YES only when every word is affirmative or filler. Anything ambiguous is
     * not consent.
     */
    fun classify(text: String): Answer {
        val words = text.lowercase().split(Regex("[\\s,.!?]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return Answer.OTHER
        if (words.any { it in no } || CommandParser.isNegated(text)) {
            return if (words.size <= 5) Answer.NO else Answer.OTHER
        }
        val allKnown = words.all { it in yes || it in filler || it == "ahead" }
        val affirmative = words.any { it in yes } || words.joinToString(" ").contains("go ahead")
        return if (allKnown && affirmative) Answer.YES else Answer.OTHER
    }
}

/** Holds at most one sensitive action awaiting approval. Approval expires. */
class PendingAction(private val ttlMillis: Long = 60_000, private val clock: () -> Long = System::currentTimeMillis) {
    private var call: ToolCall? = null
    private var at = 0L

    @Synchronized fun offer(c: ToolCall) { call = c; at = clock() }
    @Synchronized fun peek(): ToolCall? = call?.takeIf { clock() - at <= ttlMillis }
    @Synchronized fun take(): ToolCall? = peek().also { call = null }
    @Synchronized fun clear() { call = null }
}
