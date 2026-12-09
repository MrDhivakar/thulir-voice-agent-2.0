package online.dhiva404.thulirai.helper

// Launch strategy adapted from OpenLine's ShellLauncher (MIT); the root route is new and untested.

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.util.concurrent.TimeUnit

/**
 * Starts the privileged call-audio helper. Route 1: this phone's own adbd through Wireless
 * debugging, which you pair once (shell uid, the way Shizuku works). Route 2: `su`, if you have
 * root (experimental). Nothing is installed outside the app and no security check is bypassed.
 */
object HelperLauncher {
    private const val TAG = "HelperLauncher"
    private const val PROC = "thulir_helper"
    private const val TCP_PORT = 5557

    sealed interface Result {
        data object Running : Result
        data object PairingRequired : Result
        data object NeedsWifi : Result
        data class Failed(val reason: String) : Result
    }

    fun isPaired(c: Context) = prefs(c).getBoolean("paired", false)

    fun pair(c: Context, port: Int, code: String) {
        prepare()
        check(AdbManager.get(c).pair("127.0.0.1", port, code.trim())) { "pairing rejected" }
        prefs(c).edit().putBoolean("paired", true).apply()
    }

    fun rootAvailable(): Boolean = runCatching {
        val p = ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText().trim()
        p.waitFor(3, TimeUnit.SECONDS) && out == "0"
    }.getOrDefault(false)

    @Synchronized
    fun ensureRunning(c: Context): Result = launch(c).also { if (it != Result.Running) Log.w(TAG, "helper not running: $it") }

    private fun launch(c: Context): Result {
        val client = HelperClient(c)
        if (client.isRunning()) return Result.Running
        if (!isPaired(c)) return if (prefs(c).getBoolean("useRoot", false) && rootAvailable()) startWithRoot(c, client) else Result.PairingRequired
        val adb = AdbManager.get(c)
        return try {
            prepare()
            if (!adb.isConnected && !loopback(adb)) {
                if (!onWifi(c)) return Result.NeedsWifi
                if (!adb.autoConnect(c, 10_000L)) return Result.Failed("Wireless debugging not reachable. Is it on, with Wi-Fi connected?")
                tcpMode(c, adb)
            }
            client.exit()
            val out = shell(adb, command(c, client))
            repeat(40) { if (client.isRunning()) return Result.Running; Thread.sleep(200) }
            // Detached launch died (some phones kill it when the shell closes). The helper runs fine in the
            // foreground, so keep one adb shell stream open for as long as it should live.
            if (startAttached(c, adb) && waitRunning(client)) return Result.Running
            Result.Failed("helper did not start. " + diagnose(c, adb, out))
        } catch (e: io.github.muntashirakon.adb.AdbPairingRequiredException) {
            prefs(c).edit().putBoolean("paired", false).apply(); Result.PairingRequired
        } catch (e: Exception) {
            Log.e(TAG, "launch failed", e); runCatching { adb.disconnect() }; Result.Failed(e.message ?: e.toString())
        }
    }

    /** Holds the adb shell that the helper runs in; closing it (or losing adb) ends the helper. */
    @Volatile private var attached: Any? = null

    private fun startAttached(c: Context, adb: AdbManager): Boolean = runCatching {
        runCatching { (attached as? java.io.Closeable)?.close() }
        shell(adb, "pkill -f '^$PROC'; sleep 0.3; echo ok")
        val client = HelperClient(c)
        val cmd = "export CLASSPATH='${c.applicationInfo.sourceDir}'; exec app_process /system/bin --nice-name=$PROC " +
            "${HelperMain::class.java.name} ${client.port} '${client.token}' ${client.version} </dev/null >$LOG 2>&1"
        attached = adb.openStream("shell:$cmd")
        true
    }.onFailure { Log.w(TAG, "attached start failed", it) }.getOrDefault(false)

    private fun waitRunning(client: HelperClient): Boolean {
        repeat(40) { if (client.isRunning()) return true; Thread.sleep(200) }
        return false
    }

    fun enableRoot(c: Context) = prefs(c).edit().putBoolean("useRoot", true).apply()

    private fun startWithRoot(c: Context, client: HelperClient): Result = runCatching {
        ProcessBuilder("su", "-c", command(c, client)).redirectErrorStream(true).start()
        repeat(75) { if (client.isRunning()) return Result.Running; Thread.sleep(200) }
        Result.Failed("root helper did not start")
    }.getOrElse { Result.Failed(it.message ?: "root failed") }

    private const val LOG = "/data/local/tmp/thulir_helper.log"

    /** Starts the helper detached from the shell and writes everything it prints to [LOG] so failures can be shown. */
    private fun command(c: Context, client: HelperClient): String =
        "pkill -f '^$PROC'; sleep 0.3; export CLASSPATH='${c.applicationInfo.sourceDir}'; " +
            "if command -v setsid >/dev/null 2>&1; then S=setsid; else S=; fi; " +
            "\$S app_process /system/bin --nice-name=$PROC ${HelperMain::class.java.name} ${client.port} '${client.token}' ${client.version} " +
            "</dev/null >$LOG 2>&1 & echo launched"

    /** What the shell and the helper said, so "helper did not start" comes with a reason. */
    private fun diagnose(c: Context, adb: AdbManager, shellOutput: String): String = runCatching {
        val running = shell(adb, "pgrep -f '^$PROC' >/dev/null 2>&1 && echo process-alive || echo process-dead").trim()
        val log = shell(adb, "tail -c 600 $LOG 2>&1").trim()
        val tools = shell(adb, "echo uid=\$(id -u); for t in setsid nohup timeout app_process; do command -v \$t >/dev/null 2>&1 && echo has-\$t || echo no-\$t; done").trim().replace('\n', ' ')
        // Run once in the foreground for 3 s on a spare port to capture what it prints when it starts.
        val trial = shell(adb,
            "export CLASSPATH='${c.applicationInfo.sourceDir}'; " +
                "(app_process /system/bin --nice-name=thulir_probe ${HelperMain::class.java.name} 47899 probe 0 2>&1 & P=\$!; sleep 3; kill \$P 2>/dev/null) | head -c 700").trim()
        "$running. $tools. Shell: ${shellOutput.trim().take(100)}. Log: ${log.ifBlank { "(empty)" }}. Trial run: ${trial.ifBlank { "(no output)" }}"
    }.getOrElse { "no diagnostics (${it.message})" }

    private fun loopback(adb: AdbManager) = runCatching {
        adb.setTimeout(4_000, TimeUnit.MILLISECONDS); adb.connect("127.0.0.1", TCP_PORT)
    }.getOrDefault(false).also { adb.setTimeout(10_000, TimeUnit.MILLISECONDS) }

    /** Like `adb tcpip`: lets the helper be restarted later on mobile data until the next reboot. */
    private fun tcpMode(c: Context, adb: AdbManager) {
        runCatching { shell(adb, "", "tcpip:$TCP_PORT") }
        runCatching { adb.disconnect() }
        repeat(10) { Thread.sleep(700); if (loopback(adb)) return }
        check(adb.isConnected || adb.autoConnect(c, 10_000L)) { "Wireless debugging dropped" }
    }

    private fun onWifi(c: Context): Boolean {
        val cm = c.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private fun shell(adb: AdbManager, cmd: String, service: String = "shell:$cmd"): String {
        val out = StringBuilder()
        val stream = adb.openStream(service)
        try {
            val buf = ByteArray(4096); val input = stream.openInputStream()
            while (true) { val n = input.read(buf); if (n < 0) break; out.append(String(buf, 0, n)) }
        } catch (e: java.io.IOException) {
            if (!stream.isClosed && e.message?.contains("closed", true) != true) throw e
        } finally { runCatching { stream.close() } }
        return out.toString()
    }

    private fun prepare() { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) HiddenApiBypass.addHiddenApiExemptions("L") }
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("helper", Context.MODE_PRIVATE)
}
