package online.dhiva404.thulirai.helper

import android.content.Context
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64

/** App-side client of the helper's control channel. Blocking; call off the main thread. */
class HelperClient(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("helper", Context.MODE_PRIVATE)

    /** Changes on every install/update so a helper running old code is replaced. */
    val version: Long = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    val port: Int = PORT
    val token: String
        get() = prefs.getString("token", null) ?: ByteArray(24).also(SecureRandom()::nextBytes)
            .let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }.also { prefs.edit().putString("token", it).apply() }

    fun ping(): JSONObject? = request(JSONObject().put("op", "ping"))?.takeIf { it.optBoolean("ok") && it.optLong("version") == version }
    fun isRunning() = ping() != null
    fun uid(): Int? = ping()?.optInt("uid")
    fun start(callId: String, audioPort: Int, audioToken: String) =
        request(JSONObject().put("op", "start").put("callId", callId).put("audioPort", audioPort).put("audioToken", audioToken))
    fun stop(callId: String) = request(JSONObject().put("op", "stop").put("callId", callId))
    fun exit() = request(JSONObject().put("op", "exit"))

    private fun request(body: JSONObject): JSONObject? = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), 1_000)
            s.soTimeout = 10_000
            val w = s.getOutputStream().bufferedWriter()
            w.write(body.put("token", token).toString()); w.newLine(); w.flush()
            s.getInputStream().bufferedReader().readLine()?.let(::JSONObject)
        }
    }.getOrNull()

    private companion object { const val PORT = 47_821 }
}
