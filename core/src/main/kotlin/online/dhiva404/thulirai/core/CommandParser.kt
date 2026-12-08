package online.dhiva404.thulirai.core

/**
 * Deterministic recogniser for common commands in English, Tanglish and Tamil.
 * It works without a model; anything it does not match goes to the LLM.
 */
object CommandParser {
    private val wake = Regex("^\\s*(hey\\s+|ok\\s+|hi\\s+)?(thulir|thulirr|tulir|thulur|துளிர்)\\s*(ai)?[\\s,.!:]*", RegexOption.IGNORE_CASE)
    private val negation = Regex(
        "\\b(don'?t|do not|never|venda|vendam|vendaam|pannadha|pannatha|pannadhe|pannaadha|pannaathe|anuppadha|anuppatha)\\b|வேண்டாம்|பண்ணாத|அனுப்பாத",
    )

    fun stripWakeWord(text: String): String = text.replaceFirst(wake, "").trim()
    fun hasWakeWord(text: String): Boolean = wake.containsMatchIn(text)

    private fun String.has(pattern: String) = Regex(pattern).containsMatchIn(this)
    private fun call(tool: Tool, vararg args: Pair<String, String>) = ToolCall(tool, mapOf(*args))

    private const val ON = "\\b(on|poodu|podu|start|enable)\\b|ஆன்|போடு"
    private const val OFF = "\\b(off|anai|anaichidu|niruthu|stop|disable)\\b|ஆஃப்|ஆப்|அணை|நிறுத்து"

    fun isNegated(text: String): Boolean = negation.containsMatchIn(text.lowercase())

    fun parse(input: String): ToolCall? {
        val original = stripWakeWord(input).trim().trimEnd('.', '!', '?')
        val t = original.lowercase()
        if (t.isEmpty()) return null

        // Dictated text may itself contain words like "don't", so extract it first.
        memory(original, t)?.let { return it }
        reminder(original, t)?.let { return it }
        if (!isNegated(t)) calls(original, t)?.let { return it }
        messaging(original, t)?.let { return it }
        if (isNegated(t)) return null

        if (t.matches(Regex("(stop|shut up|quiet|niruthu|podhum|pothum|நிறுத்து|போதும்)( it| pannu| talking)?"))) return call(Tool.STOP)
        if (t.has("flash ?light|\\btorch\\b|டார்ச்|ஃப்ளாஷ்|பிளாஷ்")) {
            return if (t.has(OFF)) call(Tool.FLASHLIGHT, "state" to "off")
            else if (t.has(ON)) call(Tool.FLASHLIGHT, "state" to "on") else null
        }
        if (t.has("volume|sound|சத்தம்|வால்யூம்")) {
            val n = Regex("\\d{1,3}").find(t)?.value?.toInt()?.coerceIn(0, 100)
            val level = when {
                n != null -> n.toString()
                t.has("\\bmute\\b|silent|மியூட்") -> "mute"
                t.has("\\bup\\b|increase|raise|louder|kootu|koodu|adhigam|athigam|கூட்டு|அதிகம்") -> "up"
                t.has("\\bdown\\b|decrease|reduce|lower|kammi|kurai|குறை|கம்மி") -> "down"
                else -> return null
            }
            return call(Tool.VOLUME, "level" to level)
        }
        alarm(t)?.let { return it }
        if (t.has("charging|charge aag|சார்ஜிங்|சார்ஜ் ஆக")) return call(Tool.DEVICE_STATUS, "what" to "charging")
        if (t.has("battery|பேட்டரி")) return call(Tool.DEVICE_STATUS, "what" to "battery")
        val asking = t.has("status|\\bis\\b|check|connected|irukk?a|irukk?u|iruka|\\?|இருக்க")
        if (t.has("wi-?fi|வைஃபை|வைபை")) {
            return if (asking) call(Tool.DEVICE_STATUS, "what" to "wifi") else call(Tool.OPEN_SETTINGS, "page" to "wifi")
        }
        if (t.has("bluetooth|ப்ளூடூத்|புளூடூத்")) {
            return if (asking) call(Tool.DEVICE_STATUS, "what" to "bluetooth") else call(Tool.OPEN_SETTINGS, "page" to "bluetooth")
        }
        if (t.has("network|internet|இன்டர்நெட்|நெட்வொர்க்")) return call(Tool.DEVICE_STATUS, "what" to "network")

        if (t.has("summar|surukk|சுருக்க") && t.has("notification|message|நோட்டிஃபிகேஷன்|மெசேஜ்|செய்தி")) {
            return call(Tool.SUMMARIZE_NOTIFICATIONS)
        }
        if (t.has("\\b(read|padi|padinga|sollu|check)\\b|படி|சொல்லு|வாசி") && t.has("notification|messages?\\b|நோட்டிஃபிகேஷன்|மெசேஜ்|செய்தி")) {
            return if (t.has("whats ?app|வாட்ஸ்")) call(Tool.READ_NOTIFICATIONS, "app" to "whatsapp")
            else call(Tool.READ_NOTIFICATIONS)
        }

        if (t.has("^(answer|pick up|attend)\\b.*\\bcall|call (attend|answer|edu)\\b|கால் எடு")) return call(Tool.ANSWER_CALL)
        if (t.has("^(reject|decline|end|hang up|cut)\\b.*(call|phone)?|call (cut|reject)\\b|கால் கட்") && t.has("call|phone|hang up|கால்")) {
            return call(Tool.END_CALL)
        }
        dial(original, t)?.let { return it }

        youtube(original)?.let { return it }
        if (t.has("\\b(camera|selfie)\\b|கேமரா") && !t.has("settings")) return call(Tool.OPEN_CAMERA)
        if (t.has("\\b(next|aduth?a)\\b.*(song|track|paatu|pattu)|அடுத்த பாட")) return call(Tool.MEDIA, "action" to "next")
        if (t.has("\\b(previous|munn?adi|pazhaya)\\b.*(song|track|paatu|pattu)|முந்தைய பாட")) return call(Tool.MEDIA, "action" to "previous")
        if (t.has("\\bpause\\b|(music|song|paatu|pattu).*(stop|niruthu)|பாட்டு(ை)? நிறுத்து")) return call(Tool.MEDIA, "action" to "pause")
        if (t.has("^(play|resume)( music| song)?$|(paatu|pattu|music|song) (podu|poodu|play)|பாட்டு போடு")) return call(Tool.MEDIA, "action" to "play")

        screen(original, t)?.let { return it }

        if (t.has("settings|அமைப்பு|செட்டிங்ஸ்") && t.has("open|thora|thira|po|திற|ஓபன்|^settings")) {
            val page = listOf("wifi", "bluetooth", "display", "sound", "battery", "location", "apps", "accessibility")
                .firstOrNull { it in t.replace("-", "") }
            return if (page == null) call(Tool.OPEN_SETTINGS) else call(Tool.OPEN_SETTINGS, "page" to page)
        }
        openApp(original)?.let { return it }
        return null
    }

    private fun calls(original: String, t: String): ToolCall? {
        if (t.has("summar|surukk|சுருக்க") && t.has("last|previous|recent|latest|kadaisi|கடைசி") && t.has("\\bai call|call summary|calls? (la|il)?")) {
            return call(Tool.CALL_SUMMARY)
        }
        if (t.has("calls?|கால்|அழைப்பு") && t.has("auto(matic(ally)?)?|thaanaga|thanaga|தானாக") && t.has("answer|attend|pick up|edu|எடு|ஏற்று")) {
            return call(Tool.AUTO_ANSWER, "state" to if (t.has(OFF)) "off" else "on")
        }
        Regex("^(?:please )?(?:tell|inform|let)\\s+(?:the )?caller\\s+(?:that\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(original)?.let {
            return call(Tool.TELL_CALLER, "message" to it.groupValues[1].trim())
        }
        Regex("^(?:the )?caller(?:-?kitta|-?kita|-?ku)?\\s+(.+?)\\s+(?:nu\\s+)?(?:sollu|sollunga)$", RegexOption.IGNORE_CASE).find(original)?.let {
            return call(Tool.TELL_CALLER, "message" to it.groupValues[1].trim())
        }
        if (t.has("(speak|talk) to (the )?caller|collect (their|the) message|take (a |the )?message|caller(-?kitta| kitta) pes|message edu(th)?thuko|message eduthuko")) return call(Tool.ANSWER_WITH_AI)
        Regex("^(?:please )?(?:call|phone|ring)\\s+(.+?)\\s+(?:and|to)\\s+((?:ask|tell|say|check|inform|let)\\b.*)$", RegexOption.IGNORE_CASE).find(original)?.let {
            return call(Tool.AI_CALL, "target" to cleanName(it.groupValues[1]).orEmpty(), "goal" to it.groupValues[2].trim())
        }
        Regex("^(.+?)(?:-?ku|-?kku)?\\s+call\\s+(?:panni|pannitu|pannittu)\\s+(.+?)\\s+(?:nu\\s+)?(kelu|kelunga|sollu|sollunga)$", RegexOption.IGNORE_CASE).find(original)?.let {
            val verb = if (it.groupValues[3].startsWith("kel")) "Ask" else "Tell"
            return call(Tool.AI_CALL, "target" to cleanName(it.groupValues[1]).orEmpty(), "goal" to "$verb: ${it.groupValues[2].trim()}")
        }
        Regex("^(?:ai call|call with ai)\\s+(.+)$", RegexOption.IGNORE_CASE).find(original)?.let {
            return call(Tool.AI_CALL, "target" to cleanName(it.groupValues[1]).orEmpty())
        }
        return null
    }

    private fun memory(original: String, t: String): ToolCall? {
        if (t.has("what do you remember|enna (nyabagam|gnabagam|ninaivu)|என்ன நினைவில்|show (my )?memor")) return call(Tool.RECALL)
        Regex("^(?:please )?remember (?:that )?(.+)$", RegexOption.IGNORE_CASE).find(original)?.let {
            return call(Tool.REMEMBER, "text" to it.groupValues[1])
        }
        Regex("^(.+?)\\s*(?:nu |nnu |என்று |ன்னு )?(?:nyabagam v[ae]chukko|gnabagam v[ae]chukko|ninaivil? v[ae]i|நினைவில் வை|ஞாபகம் வச்சுக்கோ)$", RegexOption.IGNORE_CASE)
            .find(original)?.let { return call(Tool.REMEMBER, "text" to it.groupValues[1]) }
        Regex("^(?:take a note|note down|add (?:a )?note|note pannu|குறிப்பு எடு)[:,]?\\s+(.+)$", RegexOption.IGNORE_CASE)
            .find(original)?.let { return call(Tool.ADD_NOTE, "text" to it.groupValues[1]) }
        return null
    }

    private fun reminder(original: String, t: String): ToolCall? {
        if (!t.has("remind|nyabaga ?padu|gnabaga ?paduthu|நினைவூட்டு|ஞாபகப்படுத்து")) return null
        val m = Regex("(\\d{1,4})\\s*(minutes?|mins?|nimisham?|nimidam|நிமிட\\S*|hours?|hrs?|mani neram|மணி நேர\\S*)").find(t) ?: return null
        val unit = m.groupValues[2]
        val minutes = m.groupValues[1].toInt() * if (unit.startsWith("h") || unit.startsWith("mani") || unit.startsWith("மணி")) 60 else 1
        val text = original.removeRange(m.range)
            .replace(Regex("(?i)\\b(remind me|remind pannu|remind|nyabaga ?paduthu|gnabaga ?paduthu|in|after|to|kazhichu|appuram|apram)\\b|நினைவூட்டு|ஞாபகப்படுத்து|கழித்து|கழிச்சு"), " ")
            .replace(Regex("\\s+"), " ").trim(' ', ',', '-')
        return call(Tool.SET_REMINDER, "minutes" to minutes.toString(), "text" to text.ifEmpty { "Reminder" })
    }

    private fun alarm(t: String): ToolCall? {
        if (!t.has("alarm|wake me|அலாரம்|எழுப்பு")) return null
        val m = Regex("(\\d{1,2})(?:[:.](\\d{2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?").find(t) ?: return null
        var hour = m.groupValues[1].toInt()
        val minute = m.groupValues[2].ifEmpty { "0" }.toInt()
        val suffix = m.groupValues[3].replace(".", "")
        val pm = suffix == "pm" || (suffix.isEmpty() && t.has("evening|night|saayang|sayang|raathiri|rathiri|மாலை|இரவு"))
        val am = suffix == "am" || t.has("morning|kaalai|kaalaila|kalaila|காலை")
        if (pm && hour < 12) hour += 12
        if (am && !pm && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null
        return call(Tool.SET_ALARM, "hour" to hour.toString(), "minute" to minute.toString())
    }

    private val notNames = setOf("enakku", "naan", "whatsapp", "message", "msg", "oru", "a", "the", "sms", "text", "me", "my", "send", "intha", "antha")

    private fun cleanName(raw: String): String? {
        val name = raw.trim().replace(Regex("(?i)^(my|en|enga)\\s+"), "").trim(' ', '-', ',')
        return name.takeIf { it.isNotEmpty() && it.lowercase() !in notNames }
    }

    private fun messaging(original: String, t: String): ToolCall? {
        val reply = Regex("^(?:reply|பதில்)\\b(?:\\s+to\\s+(.+?))?(?:\\s+(?:saying|that|with)\\s+(.+))?$", RegexOption.IGNORE_CASE).find(original)
        val tanglishReply = Regex("^(?:(.+?)(?:-?ku|-?kku)\\s+)?(?:(.+?)\\s+nu\\s+)?reply\\s+(?:pannu|panna|anuppu|sollu)\\S*$", RegexOption.IGNORE_CASE).find(original)
        (reply ?: tanglishReply)?.let { m ->
            val args = buildMap {
                cleanName(m.groupValues[1])?.let { put("contact", it) }
                m.groupValues[2].trim().takeIf(String::isNotEmpty)?.let { put("message", it) }
            }
            return ToolCall(Tool.DRAFT_REPLY, args)
        }

        val whatsapp = t.has("whats ?app|வாட்ஸ்")
        val sms = t.has("\\bsms\\b|text message")
        val sendVerb = t.has("\\b(send|anuppu|anuppunga|anupu|message|msg|text)\\b|அனுப்பு")
        if (!(whatsapp || sms) && !(sendVerb && t.has("message|msg|\\btext\\b|மெசேஜ்|செய்தி"))) return null
        if (!sendVerb) return null
        if (Regex("^(don'?t|do not|never)\\b").containsMatchIn(t)) return null
        val tool = if (sms && !whatsapp) Tool.SEND_SMS else Tool.SEND_WHATSAPP

        var contact: String? = null
        var message: String? = null

        // English: "send a whatsapp message to Ravi saying I'm late"
        Regex("\\bto\\s+(.+?)\\s+(?:saying|that|:)\\s+(.+)$", RegexOption.IGNORE_CASE).find(original)?.let {
            contact = cleanName(it.groupValues[1].replace(Regex("(?i)\\s+(on|in|via) whats ?app"), ""))
            message = it.groupValues[2]
        }
        if (contact == null) {
            Regex("^(?:send )?(?:whats ?app|message|text|sms)\\s+(?!message\\b)(.+?)\\s+(?:saying|that)\\s+(.+)$", RegexOption.IGNORE_CASE)
                .find(original)?.let { contact = cleanName(it.groupValues[1]); message = it.groupValues[2] }
        }
        // Tanglish: "amma kita WhatsApp message anuppu. Naan office-ku poren nu sollu"
        if (contact == null) {
            contact = Regex("([\\p{L}\\p{M}]+)(?:\\s+(?:kita|kitta|ku|kku)\\b|-(?:ku|kku)\\b)", RegexOption.IGNORE_CASE)
                .findAll(original).mapNotNull { cleanName(it.groupValues[1]) }.firstOrNull()
        }
        // Tamil: "அம்மாவுக்கு ..." / "அம்மா கிட்ட ..."
        if (contact == null) {
            contact = Regex("(\\S+?)(?:வுக்கு|க்கு|\\s+கிட்ட|\\s+இடம்)(?=\\s)").findAll(original)
                .map { it.groupValues[1] }.firstOrNull { it != "என" && it != "எனக்" }
        }
        if (message == null) {
            val quoted = Regex("^(.*?)\\s+(?:nu|nnu|ன்னு|என்று|னு)\\s+(?:sollu|sollunga|anuppu|anupu|message|சொல்லு|அனுப்பு)\\S*", RegexOption.IGNORE_CASE)
            val body = original.split(Regex("[.!?]\\s+|\\s+(?:anuppu|அனுப்பு)[,.]?\\s+")).last()
            message = quoted.find(body)?.groupValues?.get(1)
                ?.replace(Regex("(?i)^.*?(?:whats ?app|message|msg)\\s+(?:message\\s+)?(?:anuppu[,.]?\\s+)?"), "")
        }
        val args = buildMap {
            contact?.let { put("contact", it) }
            message?.trim()?.takeIf(String::isNotEmpty)?.let { put("message", it) }
        }
        // May be incomplete; the dialogue manager asks for what is missing.
        return ToolCall(tool, args)
    }

    private fun dial(original: String, t: String): ToolCall? {
        if (!t.has("\\b(call|dial|phone)\\b|கால்|அழை|போன் (பண்ணு|போடு)")) return null
        if (t.has("(call|phone) (log|history|settings|summary)|screening")) return null
        Regex("\\+?\\d[\\d\\s-]{2,}\\d").find(original)?.let {
            return call(Tool.CALL, "target" to it.value.filter { c -> c.isDigit() || c == '+' })
        }
        if (t.has("\\b(intha|antha|this|that) number\\b|இந்த நம்பர்")) return ToolCall(Tool.CALL)
        val patterns = listOf(
            "^(?:please )?(?:call|dial|phone)\\s+(?:to\\s+)?(.+)$",
            "^(.+?)(?:-?ku|-?kku|-a|-ah)?\\s+(?:call|phone)\\s+(?:pannu|pannunga|panna sollu|podu|poodu)$",
            "^(.+?)(?:வுக்கு|க்கு|ஐ|வை)?\\s+(?:கால்|போன்)\\s*(?:பண்ணு|போடு)$",
        )
        for (p in patterns) {
            val m = Regex(p, RegexOption.IGNORE_CASE).find(original) ?: continue
            val name = cleanName(m.groupValues[1].replace(Regex("(?i)(-ku|-kku|\\s+ku)$"), "")) ?: continue
            return call(Tool.CALL, "target" to name)
        }
        return null
    }

    private fun youtube(original: String): ToolCall? {
        for (p in listOf(
            "^(?:please )?(?:play|put on)\\s+(.+?)\\s+(?:on|in)\\s+(?:you ?tube|யூடியூப்)$",
            "^(?:you ?tube)(?:-?la| la| il)?\\s+(.+?)\\s+(?:play pannu|play pannunga|podu|poodu|pottu kaattu)$",
            "^(.+?)\\s+(?:you ?tube)(?:-?la| la)\\s+(?:play pannu|play pannunga|podu|poodu)$",
        )) Regex(p, RegexOption.IGNORE_CASE).find(original)?.let { return call(Tool.PLAY_YOUTUBE, "query" to it.groupValues[1].trim()) }
        return null
    }

    private fun screen(original: String, t: String): ToolCall? {
        if (t.has("\\bunlock\\b|(wake|turn on|switch on) (up )?(the )?(phone|screen|mobile)|screen (on|wake)( pannu)?|screen-?a (on|ezhuppu)|அன்லாக்")) return call(Tool.UNLOCK_SCREEN)
        Regex("^(?:please )?(?:search|google)(?: for| about)?\\s+(.+)$", RegexOption.IGNORE_CASE).find(original)?.let {
            return call(Tool.WEB_SEARCH, "query" to it.groupValues[1].trim())
        }
        Regex("^(.+?)\\s+(?:search pannu|search pannunga|thedu|theduga|தேடு)$", RegexOption.IGNORE_CASE).find(original)?.let {
            return call(Tool.WEB_SEARCH, "query" to it.groupValues[1].trim())
        }
        val action = when {
            t.has("lock (the |my )?(phone|screen|mobile)|(phone|screen|mobile)[- ]?(a |ai )?lock( pannu| pannunga)?|லாக் பண்ணு") -> "lock"
            t.has("screen ?shot|ஸ்கிரீன்ஷாட்") -> "screenshot"
            t.has("quick settings") -> "quick_settings"
            t.matches(Regex("(go )?back( po| pannu)?|பின்னாடி போ")) -> "back"
            t.matches(Regex("(go )?(to )?home( screen)?( po)?|ஹோம் போ")) -> "home"
            t.has("recent apps") -> "recents"
            t.has("(open|show) (the )?notification (panel|shade|bar)") -> "notifications"
            t.has("scroll (down|keezha)|keezha scroll") -> "scroll_down"
            t.has("scroll (up|mela)|mela scroll") -> "scroll_up"
            else -> null
        }
        if (action != null) return call(Tool.SCREEN_ACTION, "action" to action)
        Regex("^(?:tap|click|press)(?: on)?\\s+(.+)$", RegexOption.IGNORE_CASE).find(original)?.let {
            return call(Tool.TAP_TEXT, "label" to it.groupValues[1])
        }
        return null
    }

    private fun openApp(original: String): ToolCall? {
        val patterns = listOf(
            "^(?:please )?(?:open|launch|start)\\s+(?:the )?(.+?)(?:\\s+app)?$",
            "^(.+?)(?:\\s+app)?(?:-a|-ah)?\\s+(?:open pannu|open pannunga|thora|thira|launch pannu)$",
            "^(.+?)(?:\\s+ஆப்)?(?:ஐ|யை)?\\s+(?:திற|ஓபன் பண்ணு)$",
        )
        for (p in patterns) {
            val m = Regex(p, RegexOption.IGNORE_CASE).find(original) ?: continue
            return call(Tool.OPEN_APP, "name" to m.groupValues[1].trim())
        }
        return null
    }
}
