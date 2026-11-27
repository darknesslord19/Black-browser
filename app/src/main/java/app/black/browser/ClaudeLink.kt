package app.black.browser

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Aracı sunucuyu uzun yoklamayla dinler ve Claude'un komutlarını [handle] ile çalıştırır. */
class ClaudeLink(
    private val base: String,
    private val token: String,
    private val onStatus: (Boolean) -> Unit,
    private val handle: (String, JSONObject) -> JSONObject
) {
    @Volatile private var running = true

    fun stop() { running = false }

    private fun open(path: String) = (URL("$base/device/$token/$path").openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 40000
    }

    fun start() = Thread {
        while (running) {
            try {
                val con = open("poll")
                val code = con.responseCode
                if (!running) break
                if (code == 200) {
                    onStatus(true)
                    val cmd = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
                    val result = try {
                        handle(cmd.getString("action"), cmd.optJSONObject("args") ?: JSONObject())
                    } catch (e: Exception) {
                        JSONObject().put("ok", false).put("error", e.message ?: e.toString())
                    }
                    send(result.put("id", cmd.getString("id")))
                } else if (code == 204) {
                    onStatus(true)
                } else {
                    onStatus(false)
                    Thread.sleep(5000)
                }
                con.disconnect()
            } catch (_: Exception) {
                if (running) {
                    onStatus(false)
                    Thread.sleep(5000)
                }
            }
        }
    }.start()

    private fun send(body: JSONObject) {
        val con = open("result")
        con.requestMethod = "POST"
        con.doOutput = true
        con.setRequestProperty("Content-Type", "application/json")
        con.outputStream.use { it.write(body.toString().toByteArray()) }
        con.responseCode
        con.disconnect()
    }

    companion object {
        /** "https://host/mcp/ANAHTAR" adresini (sunucu, anahtar) çiftine ayırır. Yalnızca HTTPS. */
        fun parse(link: String): Pair<String, String>? {
            val i = link.indexOf("/mcp/")
            if (i < 0 || !link.startsWith("https://")) return null
            val token = link.substring(i + 5).trim('/').substringBefore('/').substringBefore('?')
            return if (token.isNotEmpty()) Pair(link.substring(0, i).trimEnd('/'), token) else null
        }
    }
}
