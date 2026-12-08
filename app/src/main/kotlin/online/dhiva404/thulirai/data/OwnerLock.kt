package online.dhiva404.thulirai.data

import android.content.Context
import android.util.Base64
import online.dhiva404.thulirai.core.Tool
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * THULIR's own owner PIN (separate from the phone lock). Someone who got past the phone lock still cannot open THULIR
 * or make it call, message, read notifications or unlock until the PIN is entered. Only a salted PBKDF2 hash is stored.
 * The unlocked period lives in memory, so it ends when the app process ends. It cannot check whose voice is speaking.
 */
object OwnerLock {
    sealed interface Result {
        data object Ok : Result
        data class Wrong(val left: Int) : Result
        data class Locked(val seconds: Long) : Result
    }

    @Volatile private var until = 0L
    private const val MAX_FREE_TRIES = 5

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("ownerlock", Context.MODE_PRIVATE)
    private fun derive(pin: String, salt: ByteArray) =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 120_000, 256)).encoded

    fun hasPin(c: Context) = prefs(c).contains("hash")

    fun setPin(c: Context, pin: String) {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        prefs(c).edit().putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP)).putString("hash", Base64.encodeToString(derive(pin, salt), Base64.NO_WRAP))
            .putInt("fails", 0).putLong("lockUntil", 0).apply()
        grant(c)
    }

    fun verify(c: Context, pin: String): Result {
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val lock = p.getLong("lockUntil", 0)
        if (now < lock) return Result.Locked((lock - now + 999) / 1000)
        val salt = Base64.decode(p.getString("salt", null) ?: return Result.Ok, Base64.NO_WRAP)
        val expected = Base64.decode(p.getString("hash", null) ?: return Result.Ok, Base64.NO_WRAP)
        if (MessageDigest.isEqual(expected, derive(pin, salt))) {
            p.edit().putInt("fails", 0).putLong("lockUntil", 0).apply(); grant(c); return Result.Ok
        }
        val fails = p.getInt("fails", 0) + 1
        val wait = if (fails >= MAX_FREE_TRIES) minOf(30_000L shl (fails - MAX_FREE_TRIES).coerceAtMost(7), 3_600_000L) else 0L
        p.edit().putInt("fails", fails).putLong("lockUntil", if (wait > 0) now + wait else 0).apply()
        return if (wait > 0) Result.Locked(wait / 1000) else Result.Wrong(MAX_FREE_TRIES - fails)
    }

    /** Removing the PIN needs the current PIN. */
    fun removePin(c: Context, pin: String): Boolean {
        if (verify(c, pin) != Result.Ok) return false
        prefs(c).edit().clear().apply(); until = 0; return true
    }

    fun minutes(c: Context) = prefs(c).getInt("minutes", 15)
    fun setMinutes(c: Context, m: Int) { prefs(c).edit().putInt("minutes", m).apply() }
    private fun grant(c: Context) { until = System.currentTimeMillis() + minutes(c) * 60_000L }
    fun lockNow() { until = 0 }
    fun isOwner(c: Context) = !hasPin(c) || System.currentTimeMillis() < until

    /** Tools that touch other people, private data or the lock screen. */
    fun needsOwner(t: Tool) = t.sensitive || t in setOf(
        Tool.UNLOCK_SCREEN, Tool.AUTO_ANSWER, Tool.CALL_SUMMARY, Tool.READ_NOTIFICATIONS, Tool.SUMMARIZE_NOTIFICATIONS,
        Tool.RECALL, Tool.FIND_CONTACT, Tool.ANSWER_WITH_AI,
    )
}
