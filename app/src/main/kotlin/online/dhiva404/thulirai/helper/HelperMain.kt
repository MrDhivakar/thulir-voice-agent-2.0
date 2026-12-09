package online.dhiva404.thulirai.helper

import android.os.Process
import android.util.Log
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.system.exitProcess

/**
 * Entry point of the privileged helper, started through `app_process`:
 *   app_process /system/bin --nice-name=thulir_helper ...HelperMain <port> <token> <version>
 * Control protocol: one JSON object per line on 127.0.0.1:<port>, each carrying the token.
 *   ping / start{callId,audioPort,audioToken} / stop{callId} / exit
 */
object HelperMain {
    private const val TAG = "ThulirHelper"

    @JvmStatic
    fun main(args: Array<String>) {
        // Uncaught errors in app_process only reach logcat; print them so the launcher log shows why we died.
        System.err.println("thulir_helper: starting uid=${Process.myUid()} args=${args.size}")
        try {
            run(args)
        } catch (t: Throwable) {
            System.err.println("thulir_helper: crashed: $t")
            t.printStackTrace()
            Log.e(TAG, "crashed", t)
            exitProcess(2)
        }
    }

    private fun run(args: Array<String>) {
        val port = args.getOrNull(0)?.toIntOrNull() ?: die("missing port")
        val token = args.getOrNull(1) ?: die("missing token")
        val version = args.getOrNull(2)?.toLongOrNull() ?: 0L
        val context = runCatching { HelperRuntime.install() }
            .onFailure { Log.e(TAG, "no context", it); System.err.println("thulir_helper: no context: $it") }.getOrNull()
        val audio = HelperAudio(context)
        val server = try { ServerSocket(port, 8, InetAddress.getByName("127.0.0.1")) } catch (e: Exception) { die("cannot bind: $e") }
        Log.i(TAG, "listening on $port uid=${Process.myUid()} version=$version")
        System.err.println("thulir_helper: listening on $port")
        while (true) {
            val s = server.accept()
            Thread({ serve(s, token, version, audio) }, "helper-control").start()
        }
    }

    private fun serve(socket: Socket, token: String, version: Long, audio: HelperAudio) = socket.use {
        socket.soTimeout = 10_000
        val reader = socket.getInputStream().bufferedReader()
        val writer = socket.getOutputStream().bufferedWriter()
        val reply = runCatching {
            val req = JSONObject(reader.readLine() ?: return)
            if (req.optString("token") != token) return
            handle(req, version, audio)
        }.getOrElse { JSONObject().put("ok", false).put("error", it.message ?: it.toString()) }
        writer.write(reply.toString()); writer.newLine(); writer.flush()
    }

    private fun handle(req: JSONObject, version: Long, audio: HelperAudio): JSONObject {
        val ok = JSONObject().put("ok", true)
        when (req.getString("op")) {
            "ping" -> ok.put("uid", Process.myUid()).put("version", version).put("callId", audio.activeCallId())
            "start" -> audio.start(req.getString("callId"), req.getInt("audioPort"), req.getString("audioToken"))
            "stop" -> audio.stop(req.optString("callId").takeIf { it.isNotEmpty() })
            "exit" -> Thread { audio.stop(); Thread.sleep(200); exitProcess(0) }.start()
            else -> return JSONObject().put("ok", false).put("error", "unknown op")
        }
        return ok
    }

    private fun die(message: String): Nothing { Log.e(TAG, message); System.err.println(message); exitProcess(1) }
}
