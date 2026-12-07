package online.dhiva404.thulirai.core

enum class Language(val tag: String) { ENGLISH("en-IN"), TAMIL("ta-IN"), TANGLISH("en-IN") }

object LanguageDetector {
    private val tanglishMarkers = setOf(
        "enakku", "naan", "nee", "unga", "enga", "pannu", "panna", "pannunga", "sollu", "sollunga",
        "anuppu", "kita", "kitta", "venum", "venda", "vendam", "illa", "aama", "sari", "irukku", "iruku",
        "evlo", "enna", "eppo", "inga", "anga", "podu", "poren", "varen", "vandha", "vantha", "intha",
        "antha", "padi", "kaattu", "thora", "niruthu", "mani", "nimisham", "ku", "nu",
    )

    fun detect(text: String): Language {
        if (text.any { it in '஀'..'௿' }) return Language.TAMIL
        val words = text.lowercase().split(Regex("[^a-z]+"))
        return if (words.any { it in tanglishMarkers }) Language.TANGLISH else Language.ENGLISH
    }
}

/** Picks the reply wording that matches the user's language. */
fun Language.pick(english: String, tanglish: String, tamil: String): String = when (this) {
    Language.ENGLISH -> english
    Language.TANGLISH -> tanglish
    Language.TAMIL -> tamil
}
