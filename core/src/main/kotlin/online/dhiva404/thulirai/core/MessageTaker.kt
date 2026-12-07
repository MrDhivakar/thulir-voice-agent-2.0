package online.dhiva404.thulirai.core

/**
 * Scripted receptionist dialogue with mandatory AI disclosure. It runs over the
 * phone's own microphone and speaker. It is NOT connected to cellular call audio,
 * which Android does not expose to ordinary apps.
 */
class MessageTaker(private val language: Language = Language.ENGLISH) {
    enum class Step { CONSENT, NAME, PURPOSE, DONE, DECLINED }

    var step = Step.CONSENT
        private set
    var name = ""
        private set
    var purpose = ""
        private set
    private val log = mutableListOf<String>()
    val transcript: List<String> get() = log.toList()

    private fun say(text: String): String = text.also { log.add("THULIR: $it") }

    fun greeting(): String = say(
        language.pick(
            "Hello, I'm THULIR, an AI assistant. The phone owner is currently unavailable. May I note down your message as text? Please say yes or no.",
            "Vanakkam, naan THULIR, oru AI assistant. Phone owner ippo available illa. Unga message-a text-a note pannalama? Aama illa venda nu sollunga.",
            "வணக்கம், நான் துளிர், ஒரு AI உதவியாளர். உரிமையாளர் இப்போது இல்லை. உங்கள் செய்தியை எழுத்தாக குறித்துக்கொள்ளலாமா? ஆமா அல்லது வேண்டாம் என்று சொல்லுங்கள்.",
        ),
    )

    fun hear(utterance: String): String {
        val text = utterance.trim()
        if (step == Step.DONE || step == Step.DECLINED) return ""
        if (step == Step.CONSENT) {
            return when (Confirmation.classify(text)) {
                Answer.YES -> { step = Step.NAME; say(language.pick("May I know your name?", "Unga peru enna?", "உங்கள் பெயர் என்ன?")) }
                Answer.NO -> { step = Step.DECLINED; log.clear(); language.pick("Okay, nothing was saved. Goodbye.", "Sari, edhuvum save pannala.", "சரி, எதுவும் சேமிக்கப்படவில்லை.") }
                Answer.OTHER -> language.pick("Please say yes or no.", "Aama illa venda nu sollunga.", "ஆமா அல்லது வேண்டாம் என்று சொல்லுங்கள்.")
            }
        }
        log.add("Caller: $text")
        return if (step == Step.NAME) {
            name = text; step = Step.PURPOSE
            say(language.pick("What is the purpose of your call?", "Enna vishayam?", "என்ன விஷயம்?"))
        } else {
            purpose = text; step = Step.DONE
            say(language.pick("Thank you. I will let them know.", "Nandri. Naan solliduren.", "நன்றி. தெரிவிக்கிறேன்."))
        }
    }

    fun summary(): String? = if (step == Step.DONE) "$name: $purpose" else null
}

object CallPolicy {
    fun smsDisclosure(language: Language): String = language.pick(
        "This is THULIR, an AI assistant. The person you called is unavailable. Please reply with your name and message.",
        "Naan THULIR, oru AI assistant. Neenga call panna person ippo available illa. Unga peru, message-a reply pannunga.",
        "நான் துளிர், ஒரு AI உதவியாளர். நீங்கள் அழைத்தவர் இப்போது இல்லை. உங்கள் பெயரையும் செய்தியையும் பதிலாக அனுப்புங்கள்.",
    )
}
