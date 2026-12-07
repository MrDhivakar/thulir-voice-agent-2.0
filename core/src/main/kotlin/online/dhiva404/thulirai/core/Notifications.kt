package online.dhiva404.thulirai.core

data class Note(
    val key: String,
    val packageName: String,
    val appName: String,
    val sender: String,
    val text: String,
    val time: Long,
    val canReply: Boolean = false,
)

object NotificationRules {
    val whatsappPackages = setOf("com.whatsapp", "com.whatsapp.w4b")
    private val urgent = Regex("(?i)\\b(urgent|emergency|asap|important|otp|call me|hospital|deadline|udane|avasaram)\\b|அவசரம்|உடனே|முக்கியம்")
    private val secret = Regex("(?i)\\b(otp|one[- ]time|verification code|password|cvv|pin)\\b")

    fun isImportant(note: Note, favourites: Set<String> = emptySet()): Boolean =
        urgent.containsMatchIn(note.text) || favourites.any { it.equals(note.sender, ignoreCase = true) }

    /** One-time codes are never spoken, stored or sent to a model. */
    fun redact(text: String): String =
        if (secret.containsMatchIn(text)) text.replace(Regex("\\b\\d{3,8}\\b"), "••••") else text

    fun spoken(notes: List<Note>, language: Language, limit: Int = 5): String {
        if (notes.isEmpty()) return language.pick("You have no new notifications.", "Pudhu notifications edhuvum illa.", "புதிய அறிவிப்புகள் எதுவும் இல்லை.")
        val items = notes.sortedByDescending { it.time }.take(limit)
            .joinToString(" ") { "${it.appName}, ${it.sender}: ${redact(it.text).take(240).trimEnd('.')}." }
        val more = notes.size - limit
        return if (more > 0) "$items " + language.pick("And $more more.", "Innum $more irukku.", "மேலும் $more உள்ளன.") else items
    }

    /** Summary that needs no model. */
    fun summary(notes: List<Note>, language: Language): String {
        if (notes.isEmpty()) return spoken(notes, language)
        val groups = notes.groupBy { it.appName }.entries.sortedByDescending { it.value.size }
            .joinToString { "${it.key} ${it.value.size}" }
        val important = notes.count { isImportant(it) }
        return language.pick("${notes.size} notifications: $groups. $important look important.",
            "${notes.size} notifications irukku: $groups. $important important-a theriyudhu.",
            "${notes.size} அறிவிப்புகள்: $groups. $important முக்கியமானவை.")
    }
}
