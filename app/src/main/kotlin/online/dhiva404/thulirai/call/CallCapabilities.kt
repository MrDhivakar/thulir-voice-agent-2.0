package online.dhiva404.thulirai.call

import android.Manifest
import android.app.ActivityManager
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import online.dhiva404.thulirai.App
import online.dhiva404.thulirai.call.engines.LocalStt
import online.dhiva404.thulirai.core.call.Capability
import online.dhiva404.thulirai.core.call.CapabilityReport
import online.dhiva404.thulirai.core.call.DeviceFacts
import online.dhiva404.thulirai.helper.HelperClient
import online.dhiva404.thulirai.helper.HelperLauncher

/** Reads the real state of this phone; every line of the compatibility report comes from a live check. */
object CallCapabilities {
    suspend fun collect(app: App): DeviceFacts = withContext(Dispatchers.IO) {
        fun granted(p: String) = ContextCompat.checkSelfPermission(app, p) == PackageManager.PERMISSION_GRANTED
        val roles = app.getSystemService(RoleManager::class.java)
        val telecom = app.getSystemService(TelecomManager::class.java)
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val mem = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val client = HelperClient(app)
        val ping = client.ping()
        DeviceFacts(
            sdk = Build.VERSION.SDK_INT, manufacturer = Build.MANUFACTURER, model = Build.MODEL,
            isDefaultDialer = telecom.defaultDialerPackage == app.packageName,
            dialerRoleAvailable = roles.isRoleAvailable(RoleManager.ROLE_DIALER),
            hasTelephony = app.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY),
            helperRunning = ping != null, helperUid = ping?.optInt("uid"), helperPaired = HelperLauncher.isPaired(app),
            rootAvailable = HelperLauncher.rootAvailable(),
            micGranted = granted(Manifest.permission.RECORD_AUDIO), phoneGranted = granted(Manifest.permission.CALL_PHONE),
            contactsGranted = granted(Manifest.permission.READ_CONTACTS), answerGranted = granted(Manifest.permission.ANSWER_PHONE_CALLS),
            ramBytes = mem.totalMem, modelBytes = app.ai.resolve(app.settings.value.activeModel)?.length(),
            onDeviceSpeech = LocalStt.available(app),
            network = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
        )
    }

    suspend fun report(app: App): CapabilityReport = Capability.evaluate(collect(app))
}
