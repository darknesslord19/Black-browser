package app.black.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Geçmiş ve kayıtlı linkler. En yeni kayıt başta durur. */
object Library {
    class Item(val title: String, val url: String, val time: Long)

    const val HISTORY = "history"
    const val SAVED = "saved"
    private const val HISTORY_LIMIT = 1000

    private fun prefs(c: Context) = c.getSharedPreferences("library", Context.MODE_PRIVATE)

    fun list(c: Context, key: String): List<Item> {
        val a = JSONArray(prefs(c).getString(key, "[]"))
        return (0 until a.length()).map {
            val o = a.getJSONObject(it)
            Item(o.optString("t"), o.getString("u"), o.optLong("d"))
        }
    }

    private fun write(c: Context, key: String, items: List<Item>) {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("t", it.title).put("u", it.url).put("d", it.time)) }
        prefs(c).edit().putString(key, a.toString()).apply()
    }

    /** Aynı adres varsa en üste taşır. */
    fun add(c: Context, key: String, title: String, url: String) {
        if (!url.startsWith("http")) return
        var items = listOf(Item(title, url, System.currentTimeMillis())) + list(c, key).filter { it.url != url }
        if (key == HISTORY) items = items.take(HISTORY_LIMIT)
        write(c, key, items)
    }

    fun remove(c: Context, key: String, url: String) = write(c, key, list(c, key).filter { it.url != url })

    fun clear(c: Context, key: String) = write(c, key, emptyList())
}
