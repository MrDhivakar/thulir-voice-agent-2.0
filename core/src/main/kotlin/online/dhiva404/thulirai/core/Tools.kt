package online.dhiva404.thulirai.core

/**
 * The closed set of actions the assistant can perform. There is deliberately no
 * shell, script or arbitrary-intent tool.
 *
 * @property sensitive true if the action contacts people or shares data and so
 *   must be confirmed by the user every time.
 */
enum class Tool(
    val id: String,
    val description: String,
    val required: List<String> = emptyList(),
    val optional: List<String> = emptyList(),
    val sensitive: Boolean = false,
) {
    OPEN_APP("open_app", "Open an installed app", listOf("name")),
    OPEN_SETTINGS("open_settings", "Open Android settings", optional = listOf("page")),
    FLASHLIGHT("flashlight", "Turn torch on or off", listOf("state")),
    VOLUME("volume", "Media volume: up, down, mute or 0-100", listOf("level")),
    DEVICE_STATUS("device_status", "Report battery, charging, network, wifi or bluetooth", listOf("what")),
    SET_ALARM("set_alarm", "Set an alarm (24h clock)", listOf("hour", "minute"), listOf("label")),
    SET_REMINDER("set_reminder", "Remind after some minutes", listOf("minutes", "text")),
    OPEN_CAMERA("open_camera", "Open the camera"),
    MEDIA("media", "Media control: play, pause, next, previous", listOf("action")),
    READ_NOTIFICATIONS("read_notifications", "Read recent notifications aloud", optional = listOf("app")),
    SUMMARIZE_NOTIFICATIONS("summarize_notifications", "Summarize recent notifications"),
    DRAFT_REPLY("draft_reply", "Reply to the latest message from someone", optional = listOf("contact", "message"), sensitive = true),
    SEND_WHATSAPP("send_whatsapp", "Send a WhatsApp message", listOf("contact", "message"), sensitive = true),
    SEND_SMS("send_sms", "Compose an SMS", listOf("contact", "message"), sensitive = true),
    CALL("call", "Phone a contact or number", listOf("target"), sensitive = true),
    ANSWER_CALL("answer_call", "Answer the ringing call"),
    END_CALL("end_call", "Reject or end the current call", sensitive = true),
    FIND_CONTACT("find_contact", "Look up a contact", listOf("name")),
    SCREEN_ACTION("screen_action", "Accessibility action: back, home, recents, notifications, quick_settings, screenshot, lock, scroll_down, scroll_up", listOf("action")),
    UNLOCK_SCREEN("unlock_screen", "Wake the screen and ask the owner to unlock it (the owner must authenticate)"),
    PLAY_YOUTUBE("play_youtube", "Open YouTube search results for a song or video", listOf("query")),
    WEB_SEARCH("web_search", "Search the web in the browser", listOf("query")),
    TAP_TEXT("tap_text", "Tap a visible button by its label", listOf("label"), sensitive = true),
    REMEMBER("remember", "Save a memory the user asked to keep", listOf("text")),
    RECALL("recall", "List saved memories"),
    ADD_NOTE("add_note", "Save a personal note", listOf("text")),
    AUTO_ANSWER("auto_answer", "Turn automatic AI answering of incoming calls on or off", listOf("state")),
    AI_CALL("ai_call", "Phone someone and speak with them on the user's behalf", listOf("target"), listOf("goal"), sensitive = true),
    ANSWER_WITH_AI("answer_with_ai", "Answer the ringing call with the AI call agent to collect a message"),
    TELL_CALLER("tell_caller", "Relay a message to the person on the current AI call", listOf("message"), sensitive = true),
    CALL_SUMMARY("call_summary", "Summarize the most recent AI call"),
    STOP("stop", "Stop speaking and listening");

    companion object {
        fun byId(id: String): Tool? = entries.firstOrNull { it.id == id }
    }
}

data class ToolCall(val tool: Tool, val args: Map<String, String> = emptyMap()) {
    operator fun get(key: String): String? = args[key]
}

sealed interface Decision {
    data class Act(val call: ToolCall) : Decision
    data class Reply(val text: String) : Decision
    data class Invalid(val reason: String) : Decision
}

object ToolCodec {
    private const val MAX_ARG = 1000
    private val enums = mapOf(
        "state" to setOf("on", "off"),
        "what" to setOf("battery", "charging", "network", "wifi", "bluetooth"),
    )
    private val actions = mapOf(
        Tool.MEDIA to setOf("play", "pause", "next", "previous"),
        Tool.SCREEN_ACTION to setOf("back", "home", "recents", "notifications", "quick_settings", "screenshot", "lock", "scroll_down", "scroll_up"),
    )

    /** Returns null when [call] is well formed, else why it is not. */
    fun validate(call: ToolCall): String? {
        val t = call.tool
        val unknown = call.args.keys - (t.required + t.optional).toSet()
        if (unknown.isNotEmpty()) return "Unknown arguments $unknown"
        t.required.firstOrNull { call[it].isNullOrBlank() }?.let { return "Missing $it" }
        if (call.args.values.any { it.length > MAX_ARG }) return "Argument too long"
        for ((k, v) in call.args) {
            enums[k]?.let { if (v !in it) return "Bad $k" }
            if (k == "action") actions[t]?.let { if (v !in it) return "Bad action" }
        }
        if (t == Tool.SET_ALARM && (call["hour"]?.toIntOrNull() !in 0..23 || call["minute"]?.toIntOrNull() !in 0..59)) return "Bad time"
        if (t == Tool.SET_REMINDER && call["minutes"]?.toIntOrNull() !in 1..525600) return "Bad duration"
        if (t == Tool.VOLUME) {
            val v = call["level"]!!
            if (v !in setOf("up", "down", "mute") && v.toIntOrNull() !in 0..100) return "Bad level"
        }
        return null
    }

    /** Decodes model output of the form {"tool":..,"args":{..}} or {"reply":..}. */
    fun decode(raw: String): Decision {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return Decision.Invalid("No JSON object")
        val obj = try {
            Json.parse(raw.substring(start, end + 1)) as? Map<*, *>
        } catch (e: IllegalArgumentException) {
            null
        } ?: return Decision.Invalid("Malformed JSON")
        (obj["reply"] as? String)?.let { return Decision.Reply(it) }
        val tool = (obj["tool"] as? String)?.let(Tool::byId) ?: return Decision.Invalid("Unknown tool")
        val args = (obj["args"] as? Map<*, *>).orEmpty().entries.associate { (k, v) ->
            val text = if (v is Double && v % 1.0 == 0.0) v.toLong().toString() else v?.toString().orEmpty()
            k.toString() to text
        }.filterValues { it.isNotBlank() }
        val call = ToolCall(tool, args)
        return validate(call)?.let { Decision.Invalid(it) } ?: Decision.Act(call)
    }

    /** GBNF grammar that forces the model to emit one of the two accepted shapes. */
    fun grammar(): String {
        val names = Tool.entries.joinToString(" | ") { "\"\\\"${it.id}\\\"\"" }
        return """
            root ::= "{" ws ( reply | call ) ws "}"
            reply ::= "\"reply\":" ws string
            call ::= "\"tool\":" ws name "," ws "\"args\":" ws args
            name ::= $names
            args ::= "{" ws ( pair ( "," ws pair )* )? ws "}"
            pair ::= string ":" ws string
            string ::= "\"" char* "\""
            char ::= [^"\\\x00-\x1F] | "\\" ["\\/bfnrt]
            ws ::= [ \n]?
        """.trimIndent() + "\n"
    }
}
