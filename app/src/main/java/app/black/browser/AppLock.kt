package app.black.browser

import android.content.Context
import java.security.MessageDigest

/** Uygulama kilidi: PIN'i yalnızca cihazda, özetlenmiş (hash) olarak saklar. */
object AppLock {
    private fun prefs(c: Context) = c.getSharedPreferences("lock", Context.MODE_PRIVATE)

    private fun hash(pin: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(pin.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    fun hasPin(c: Context) = prefs(c).getString("pin", null) != null

    fun enabled(c: Context) = prefs(c).getBoolean("on", false) && hasPin(c)

    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()

    fun setPin(c: Context, pin: String) = prefs(c).edit().putString("pin", hash(pin)).putBoolean("on", true).apply()

    fun check(c: Context, pin: String) = pin.isNotEmpty() && prefs(c).getString("pin", null) == hash(pin)

    fun clear(c: Context) = prefs(c).edit().remove("pin").putBoolean("on", false).apply()
}
