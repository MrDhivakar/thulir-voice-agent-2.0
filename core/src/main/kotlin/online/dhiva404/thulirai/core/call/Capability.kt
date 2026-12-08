package online.dhiva404.thulirai.core.call

enum class Level { OK, WARN, FAIL, INFO }
data class CapabilityItem(val name: String, val level: Level, val detail: String)

data class DeviceFacts(
    val sdk: Int,
    val manufacturer: String,
    val model: String,
    val isDefaultDialer: Boolean,
    val dialerRoleAvailable: Boolean,
    val hasTelephony: Boolean,
    val helperRunning: Boolean,
    val helperUid: Int?,
    val helperPaired: Boolean,
    val rootAvailable: Boolean,
    val micGranted: Boolean,
    val phoneGranted: Boolean,
    val contactsGranted: Boolean,
    val answerGranted: Boolean,
    val ramBytes: Long,
    val modelBytes: Long?,
    val onDeviceSpeech: Boolean,
    val network: Boolean,
    val wifi: Boolean,
)

data class CapabilityReport(val items: List<CapabilityItem>, val canHandleCalls: Boolean, val summary: String)

object Capability {
    private val strictVendors = setOf("xiaomi", "redmi", "poco", "oppo", "realme", "oneplus", "vivo", "iqoo", "huawei", "honor", "samsung")

    fun evaluate(f: DeviceFacts): CapabilityReport {
        val items = ArrayList<CapabilityItem>()
        fun add(n: String, l: Level, d: String) { items.add(CapabilityItem(n, l, d)) }

        add("Device", Level.INFO, "${f.manufacturer} ${f.model}, Android API ${f.sdk}")
        add("Android version", if (f.sdk >= 29) Level.OK else Level.FAIL,
            if (f.sdk >= 29) "Call roles and background audio processing exist." else "AI call handling needs Android 10 or newer.")
        add("Telephony", if (f.hasTelephony) Level.OK else Level.FAIL, if (f.hasTelephony) "Phone hardware present." else "No telephony hardware.")
        add("Default phone app", if (f.isDefaultDialer) Level.OK else if (f.dialerRoleAvailable) Level.FAIL else Level.FAIL,
            if (f.isDefaultDialer) "THULIR is the default phone app, so Android shows it every call."
            else if (f.dialerRoleAvailable) "Not set. Required: only the default phone app can answer calls and take them into background audio processing."
            else "This device does not offer the phone-app role.")
        val helperLevel = when {
            f.helperRunning -> Level.OK
            f.helperPaired || f.rootAvailable -> Level.WARN
            else -> Level.FAIL
        }
        val uidName = when (f.helperUid) { 2000 -> "shell"; 0 -> "root"; null -> "unknown"; else -> "uid ${f.helperUid}" }
        add("Call-audio helper", helperLevel,
            when {
                f.helperRunning -> "Running as $uidName: can capture the caller's voice and play audio into the call."
                f.helperPaired -> "Paired but not running. It needs Wi-Fi once after every reboot."
                f.rootAvailable -> "Root detected: the helper can be started through root (experimental, untested)."
                else -> "Not set up. Ordinary apps cannot read cellular call audio; the helper gets that permission through your own phone's Wireless debugging."
            })
        add("Root", Level.INFO, if (f.rootAvailable) "Available (optional route)." else "Not detected (not needed).")
        add("Microphone permission", if (f.micGranted) Level.OK else Level.WARN, if (f.micGranted) "Granted." else "Needed for the voice assistant, not for call audio.")
        add("Phone permission", if (f.phoneGranted) Level.OK else Level.FAIL, if (f.phoneGranted) "Granted." else "Needed to place calls.")
        add("Answer-calls permission", if (f.answerGranted) Level.OK else Level.WARN, if (f.answerGranted) "Granted." else "Needed for the voice command to answer calls.")
        add("Contacts permission", if (f.contactsGranted) Level.OK else Level.WARN, if (f.contactsGranted) "Granted." else "Needed for trusted contacts and to resolve names.")
        val gb = f.ramBytes / (1L shl 30)
        add("Memory", if (f.ramBytes >= 3L shl 30) Level.OK else Level.WARN, "$gb GB RAM. ${if (f.ramBytes < 5L shl 30) "Use the offline model only with few other apps open." else "Enough for the 1.5B model."}")
        add("Offline model", if (f.modelBytes != null) Level.OK else Level.WARN, if (f.modelBytes != null) "Imported (${f.modelBytes / 1_000_000} MB)." else "None imported; offline calls are unavailable.")
        add("Offline speech recognition", if (f.onDeviceSpeech) Level.OK else Level.WARN,
            if (f.onDeviceSpeech) "On-device recogniser can read call audio." else "Needs Android 13+ with an on-device recogniser; otherwise use an online provider.")
        add("Network", if (f.network) Level.OK else Level.WARN, if (f.network) (if (f.wifi) "Wi-Fi connected." else "Mobile data connected.") else "Offline.")
        if (strictVendors.contains(f.manufacturer.lowercase())) {
            add("Manufacturer", Level.WARN, "${f.manufacturer} limits background apps and sideloaded permissions. Disable battery optimisation for THULIR and allow auto-start; call audio is verified only on one Vivo phone.")
        }
        val can = f.sdk >= 29 && f.hasTelephony && f.isDefaultDialer && f.helperRunning
        val summary = when {
            can -> "Ready: THULIR can answer calls and talk to callers on this phone."
            f.sdk < 29 -> "Not supported: Android 10 or newer is required."
            !f.hasTelephony -> "Not supported: no telephony hardware."
            !f.isDefaultDialer -> "Not ready: make THULIR the default phone app."
            else -> "Not ready: set up the call-audio helper."
        }
        return CapabilityReport(items, can, summary)
    }
}
