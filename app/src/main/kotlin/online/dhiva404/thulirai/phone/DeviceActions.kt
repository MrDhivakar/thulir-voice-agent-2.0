package online.dhiva404.thulirai.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.R
import online.dhiva404.thulirai.a11y.ThulirAccessibilityService
import online.dhiva404.thulirai.core.Language
import online.dhiva404.thulirai.core.pick

data class Contact(val name: String, val number: String)
enum class Launch { STARTED, NEEDS_TAP, FAILED }

class DeviceActions(private val app: App) {
    fun granted(permission: String) = ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Android blocks activity starts from the background. In that case a
     * notification is posted for the user to tap instead of failing silently.
     */
    fun launch(intent: Intent, label: String, fullScreen: Boolean = false): Launch {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val service = ThulirAccessibilityService.instance
        if (app.visible || service != null) {
            return runCatching { (service ?: app).startActivity(intent) }.fold({ Launch.STARTED }, { Launch.FAILED })
        }
        val manager = NotificationManagerCompat.from(app)
        if (!manager.areNotificationsEnabled()) return Launch.FAILED
        val pending = PendingIntent.getActivity(app, label.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return try {
            manager.notify(
                label.hashCode(),
                NotificationCompat.Builder(app, App.CHANNEL_ALERTS).setSmallIcon(R.drawable.ic_leaf)
                    .setContentTitle("Tap to continue").setContentText(label)
                    .setContentIntent(pending).setAutoCancel(true)
                    .apply { if (fullScreen) { setFullScreenIntent(pending, true); setPriority(NotificationCompat.PRIORITY_HIGH) } }.build(),
            )
            Launch.NEEDS_TAP
        } catch (e: SecurityException) {
            Launch.FAILED
        }
    }

    private fun report(result: Launch, ok: String, language: Language) = when (result) {
        Launch.STARTED -> ok
        Launch.NEEDS_TAP -> language.pick("Tap my notification to continue.", "En notification-a tap pannunga.", "என் அறிவிப்பைத் தட்டுங்கள்.")
        Launch.FAILED -> language.pick("I couldn't open that on this device.", "Idhu indha phone-la open aagala.", "இதைத் திறக்க முடியவில்லை.")
    }

    fun webSearch(query: String, language: Language): String {
        val intent = Intent(Intent.ACTION_WEB_SEARCH).putExtra(android.app.SearchManager.QUERY, query.take(200))
        return report(launch(intent, "Search: ${query.take(40)}"), language.pick("Searching.", "Thedren.", "தேடுகிறேன்."), language)
    }

    /** Opens the YouTube app's search results. Starting the first video needs one tap; THULIR does not tap it for you. */
    suspend fun youtube(query: String, language: Language): String {
        val intent = Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra(android.app.SearchManager.QUERY, query.take(200))
        var r = launch(intent, "YouTube: ${query.take(40)}")
        if (r == Launch.FAILED) r = launch(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(query.take(200)))), "YouTube: ${query.take(40)}")
        val service = ThulirAccessibilityService.instance
        if (r == Launch.STARTED && service != null && service.tapFirstYoutubeResult()) {
            return language.pick("Playing $query on YouTube.", "YouTube-la $query play pannuren.", "YouTube-ல் $query இயக்குகிறேன்.")
        }
        return report(r, language.pick("Opened YouTube results for $query. Tap the song to play.", "YouTube-la $query thedi kaattitten. Paatta tap pannunga.", "YouTube-ல் $query தேடினேன். பாட்டைத் தட்டுங்கள்."), language)
    }

    /** Android never lets an app unlock the phone. This wakes the screen and shows the system PIN/fingerprint prompt for the owner. */
    fun unlock(language: Language): String =
        report(launch(Intent(app, online.dhiva404.thulirai.ui.UnlockActivity::class.java), "Unlock your phone", fullScreen = true),
            language.pick("Please unlock with your fingerprint or PIN.", "Fingerprint illa PIN-la unlock pannunga.", "கைரேகை அல்லது PIN மூலம் திறக்கவும்."), language)

    private fun done(language: Language) = language.pick("Done.", "Aachu.", "ஆச்சு.")

    fun openApp(name: String, language: Language): String {
        val pm = app.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        fun key(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it in '஀'..'௿' }
        val wanted = key(name)
        val apps = pm.queryIntentActivities(main, 0).map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        val match = apps.firstOrNull { key(it.first) == wanted }
            ?: apps.filter { wanted.length >= 3 && wanted in key(it.first) }.minByOrNull { it.first.length }
        val intent = match?.let { pm.getLaunchIntentForPackage(it.second) }
            ?: return language.pick("I couldn't find an app called $name.", "$name nu oru app kedaikkala.", "$name என்ற ஆப் இல்லை.")
        return report(launch(intent, "Open ${match.first}"), language.pick("Opening ${match.first}.", "${match.first} open panren.", "${match.first} திறக்கிறேன்."), language)
    }

    fun openSettings(page: String?, language: Language): String {
        val action = when (page) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return report(launch(Intent(action), "Open settings"), language.pick("Opening settings.", "Settings open panren.", "அமைப்புகளைத் திறக்கிறேன்."), language)
    }

    fun flashlight(on: Boolean, language: Language): String = runCatching {
        val cameras = app.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.first { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
        cameras.setTorchMode(id, on)
        if (on) language.pick("Flashlight is on.", "Flashlight on pannitten.", "டார்ச் ஆன் செய்தேன்.")
        else language.pick("Flashlight is off.", "Flashlight off pannitten.", "டார்ச் அணைத்தேன்.")
    }.getOrElse { language.pick("The flashlight is not available.", "Flashlight available illa.", "டார்ச் கிடைக்கவில்லை.") }

    fun volume(level: String, language: Language): String = runCatching {
        val audio = app.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        val max = audio.getStreamMaxVolume(stream)
        when (level) {
            "up" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "down" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "mute" -> audio.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
            else -> audio.setStreamVolume(stream, max * level.toInt() / 100, AudioManager.FLAG_SHOW_UI)
        }
        val now = audio.getStreamVolume(stream) * 100 / max
        language.pick("Media volume $now percent.", "Volume $now percent.", "ஒலி அளவு $now சதவீதம்.")
    }.getOrElse { language.pick("I couldn't change the volume.", "Volume maatha mudiyala.", "ஒலி அளவை மாற்ற முடியவில்லை.") }

    @SuppressLint("MissingPermission")
    fun status(what: String, language: Language): String {
        fun onOff(on: Boolean) = if (on) language.pick("on", "on-la irukku", "ஆனில் உள்ளது") else language.pick("off", "off-la irukku", "அணைந்துள்ளது")
        val battery = app.getSystemService(BatteryManager::class.java)
        return when (what) {
            "battery" -> battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).let {
                language.pick("Battery is at $it percent.", "Battery $it percent irukku.", "பேட்டரி $it சதவீதம்.")
            }
            "charging" -> if (battery.isCharging) language.pick("The phone is charging.", "Charge aagudhu.", "சார்ஜ் ஆகிறது.")
            else language.pick("The phone is not charging.", "Charge aagala.", "சார்ஜ் ஆகவில்லை.")
            "network" -> {
                val cm = app.getSystemService(ConnectivityManager::class.java)
                val caps = cm.getNetworkCapabilities(cm.activeNetwork)
                val kind = when {
                    caps == null -> language.pick("not connected", "connect aagala", "இணைப்பு இல்லை")
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile data"
                    else -> language.pick("connected", "connected", "இணைக்கப்பட்டுள்ளது")
                }
                "Network: $kind."
            }
            "wifi" -> "Wi-Fi ${onOff(app.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true)}."
            else -> {
                if (android.os.Build.VERSION.SDK_INT >= 31 && !granted(Manifest.permission.BLUETOOTH_CONNECT)) {
                    return needPermission("Bluetooth", language)
                }
                val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
                    ?: return language.pick("This phone has no Bluetooth.", "Bluetooth illa.", "ப்ளூடூத் இல்லை.")
                "Bluetooth ${onOff(adapter.isEnabled)}."
            }
        }
    }

    fun needPermission(name: String, language: Language) = language.pick(
        "I need the $name permission. You can allow it on the Permissions screen.",
        "$name permission venum. Permissions screen-la allow pannunga.",
        "$name அனுமதி தேவை. அனுமதிகள் திரையில் வழங்கவும்.",
    )

    fun alarm(hour: Int, minute: Int, label: String?, language: Language): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label ?: "THULIR").putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        val time = "%d:%02d".format(hour, minute)
        return report(launch(intent, "Set alarm $time"), language.pick("Asked the clock app to set an alarm for $time.", "$time-ku alarm set panna sonnen.", "$time மணிக்கு அலாரம் வைக்கக் கேட்டேன்."), language)
    }

    fun camera(language: Language) = report(launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "Open camera"), done(language), language)

    fun media(action: String, language: Language): String {
        val code = when (action) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            else -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        val audio = app.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        return done(language)
    }

    /** Needs READ_CONTACTS. Returns at most a handful of distinct name/number pairs. */
    suspend fun contacts(query: String): List<Contact> = withContext(Dispatchers.IO) {
        if (!granted(Manifest.permission.READ_CONTACTS)) return@withContext emptyList()
        val aliases = mapOf("அம்மா" to "amma", "அப்பா" to "appa", "அண்ணா" to "anna", "அக்கா" to "akka", "தம்பி" to "thambi")
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_FILTER_URI
        fun search(q: String): List<Contact> {
            val found = mutableListOf<Contact>()
            app.contentResolver.query(
                Uri.withAppendedPath(phone, Uri.encode(q)),
                arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext() && found.size < 20) found.add(Contact(c.getString(0).orEmpty(), c.getString(1).orEmpty()))
            }
            return found.distinctBy { it.name to it.number.filter(Char::isDigit).takeLast(10) }
        }
        var results = search(query)
        if (results.isEmpty()) aliases[query]?.let { results = search(it) }
        val exact = results.filter { it.name.equals(query, true) || it.name.equals(aliases[query], true) }
        exact.ifEmpty { results }.take(5)
    }

    fun dial(number: String, language: Language): String {
        val action = if (granted(Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL
        return report(
            launch(Intent(action, Uri.fromParts("tel", number, null)), "Call $number"),
            if (action == Intent.ACTION_CALL) language.pick("Calling.", "Call panren.", "அழைக்கிறேன்.")
            else language.pick("I opened the dialer. Press call.", "Dialer open pannen. Call press pannunga.", "டயலரைத் திறந்தேன்."),
            language,
        )
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun answerCall(language: Language): String {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) return needPermission("Answer calls", language)
        return runCatching { app.getSystemService(TelecomManager::class.java).acceptRingingCall(); done(language) }
            .getOrElse { language.pick("I couldn't answer the call.", "Call attend panna mudiyala.", "அழைப்பை ஏற்க முடியவில்லை.") }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun endCall(language: Language): String {
        if (!granted(Manifest.permission.ANSWER_PHONE_CALLS)) return needPermission("Answer calls", language)
        val ended = runCatching { app.getSystemService(TelecomManager::class.java).endCall() }.getOrDefault(false)
        return if (ended) done(language) else language.pick("There was no call I could end.", "End panna call illa.", "முடிக்க அழைப்பு இல்லை.")
    }

    fun smsIntent(number: String, body: String): Intent =
        Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)).putExtra("sms_body", body)

    /** With the SMS permission the approved text is sent directly (no tap); otherwise the SMS app opens with it ready. */
    @SuppressLint("MissingPermission")
    fun sms(number: String, body: String, language: Language): String {
        if (granted(Manifest.permission.SEND_SMS)) {
            val sent = runCatching {
                val manager = app.getSystemService(android.telephony.SmsManager::class.java)
                manager.sendMultipartTextMessage(number, null, manager.divideMessage(body), null, null)
            }.isSuccess
            if (sent) return language.pick("SMS sent.", "SMS anuppitten.", "SMS அனுப்பினேன்.")
        }
        return report(
            launch(smsIntent(number, body), "Send SMS"),
            language.pick("The message is ready. Press send in your SMS app.", "Message ready. SMS app-la send press pannunga.", "செய்தி தயார். அனுப்பு அழுத்தவும்."),
            language,
        )
    }

    /** Opens the chat for [number]; presses Send only through the opted-in accessibility service. */
    suspend fun whatsapp(number: String, message: String, countryCode: String, language: Language): String {
        var digits = number.filter(Char::isDigit)
        if (!number.trim().startsWith("+")) digits = countryCode + digits.trimStart('0').let { if (it.length > 10 && it.startsWith(countryCode)) it.drop(countryCode.length) else it }
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { app.packageManager.getLaunchIntentForPackage(it) != null }
            ?: return language.pick("WhatsApp is not installed.", "WhatsApp install aagala.", "வாட்ஸ்அப் இல்லை.")
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}")).setPackage(pkg)
        val result = launch(intent, "Open WhatsApp chat")
        val service = ThulirAccessibilityService.instance
        if (result == Launch.STARTED && service != null && service.pressWhatsAppSend(pkg, message)) {
            return language.pick("I pressed Send in WhatsApp.", "WhatsApp-la Send press pannitten.", "வாட்ஸ்அப்பில் அனுப்பு அழுத்தினேன்.")
        }
        return report(result, language.pick("The chat is open with your message. Please press Send.", "Chat open-a irukku. Send press pannunga.", "உரையாடல் திறந்துள்ளது. அனுப்பு அழுத்தவும்."), language)
    }
}
