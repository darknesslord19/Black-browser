package app.black.browser

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

/** Alan adı tabanlı reklam/izleyici engelleyici ve basit kozmetik gizleme. */
object AdBlock {
    private class Rules(
        val block: Set<String>,
        val allow: Set<String>,
        val cosmetic: Map<String, List<String>>
    )

    private val builtin = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "googletagservices.com", "adnxs.com", "adsrvr.org", "taboola.com",
        "outbrain.com", "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com", "popads.net",
        "popcash.net", "propellerads.com", "adsterra.com", "exoclick.com", "juicyads.com",
        "trafficjunky.net", "onclickalgo.com", "hilltopads.net", "mgid.com", "scorecardresearch.com",
        "amazon-adsystem.com", "adform.net", "smartadserver.com", "openx.net", "yandexadexchange.net"
    )

    private val genericSelectors = listOf(
        "ins.adsbygoogle", "[id^='google_ads']", "[id^='div-gpt-ad']", "iframe[src*='doubleclick.net']",
        ".ad-banner", ".adsbox", ".ad-container"
    )

    val lists = listOf(
        "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
        "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
        "https://filters.adtidy.org/extension/ublock/filters/13.txt"
    )

    @Volatile private var rules = Rules(builtin, emptySet(), emptyMap())
    val total = AtomicInteger()

    private fun prefs(c: Context) = c.getSharedPreferences("adblock", Context.MODE_PRIVATE)

    @Volatile var enabled = true
        private set
    @Volatile private var allowedSites: Set<String> = emptySet()

    fun init(c: Context) {
        enabled = prefs(c).getBoolean("enabled", true)
        allowedSites = prefs(c).getStringSet("sites", emptySet())!!.toSet()
        Thread {
            val f = File(c.filesDir, "filters.txt")
            if (f.exists()) try { rules = parse(f.readText()) } catch (_: Exception) { }
        }.start()
    }

    fun setEnabled(c: Context, v: Boolean) {
        enabled = v
        prefs(c).edit().putBoolean("enabled", v).apply()
    }

    fun isSiteAllowed(host: String) = host in allowedSites

    fun toggleSite(c: Context, host: String) {
        allowedSites = if (host in allowedSites) allowedSites - host else allowedSites + host
        prefs(c).edit().putStringSet("sites", allowedSites).apply()
    }

    /** Ağ üzerinden listeleri indirir. Arka plan iş parçacığında çağrılmalı. */
    fun update(c: Context): String {
        val all = StringBuilder()
        var ok = 0
        for (u in lists) {
            try {
                val con = URL(u).openConnection() as HttpURLConnection
                con.connectTimeout = 15000
                con.readTimeout = 30000
                if (con.responseCode == 200) {
                    all.append(con.inputStream.bufferedReader().use { it.readText() }).append('\n')
                    ok++
                }
                con.disconnect()
            } catch (_: Exception) { }
        }
        // Eksik indirmede eldeki tam liste korunur.
        if (ok < lists.size) return "$ok/${lists.size} liste indirildi, eski kurallar korundu"
        val parsed = parse(all.toString())
        File(c.filesDir, "filters.txt").writeText(all.toString())
        rules = parsed
        return "${parsed.block.size} engelleme kuralı yüklendi"
    }

    private val hostRule = Regex("^[a-z0-9._-]+\\.[a-z0-9-]+$")

    private fun parse(text: String): Rules {
        val block = HashSet<String>(builtin)
        val allow = HashSet<String>()
        val cosmetic = HashMap<String, MutableList<String>>()
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) return@forEach
            val css = line.indexOf("##")
            if (css >= 0) {
                val selector = line.substring(css + 2)
                // Yalnızca siteye özel, düz CSS seçicileri.
                if (css > 0 && !selector.startsWith("+js") && !selector.contains(":has-text") && !selector.contains('{')) {
                    line.substring(0, css).split(',').forEach { d ->
                        if (!d.startsWith("~")) cosmetic.getOrPut(d) { mutableListOf() }.add(selector)
                    }
                }
                return@forEach
            }
            if (line.startsWith("#")) return@forEach
            if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ")) {
                val h = line.substringAfter(' ').trim().substringBefore(' ').lowercase()
                if (hostRule.matches(h) && h != "0.0.0.0" && h != "localhost.localdomain") block.add(h)
                return@forEach
            }
            val isAllow = line.startsWith("@@||")
            if (isAllow || line.startsWith("||")) {
                val body = line.substring(if (isAllow) 4 else 2)
                val end = body.indexOf('^')
                if (end <= 0) return@forEach
                val tail = body.substring(end + 1)
                val h = body.substring(0, end).lowercase()
                if ((tail.isEmpty() || tail == "\$third-party") && hostRule.matches(h)) {
                    if (isAllow) allow.add(h) else block.add(h)
                }
            }
        }
        return Rules(block, allow, cosmetic)
    }

    private fun suffixes(host: String): Sequence<String> =
        generateSequence(host) { h -> h.substringAfter('.', "").takeIf { it.contains('.') } }

    fun isBlockedHost(host: String): Boolean {
        val r = rules
        if (suffixes(host).any { it in r.allow }) return false
        return suffixes(host).any { it in r.block }
    }

    fun shouldBlock(url: Uri, pageHost: String): Boolean {
        if (!enabled || pageHost in allowedSites) return false
        val host = url.host?.lowercase() ?: return false
        return isBlockedHost(host)
    }

    /** Sayfaya eklenecek, boş reklam kutularını gizleyen betik. */
    fun cosmeticScript(host: String): String? {
        if (!enabled || host in allowedSites) return null
        val r = rules
        val selectors = genericSelectors + suffixes(host).flatMap { (r.cosmetic[it] ?: emptyList<String>()).asSequence() }.take(500).toList()
        // Her seçici ayrı kural: geçersiz biri diğerlerini bozmaz.
        val css = selectors.joinToString("\n") { "$it{display:none!important}" }
        return "(function(){var i=document.getElementById('black-ab');if(!i){i=document.createElement('style');i.id='black-ab';(document.head||document.documentElement).appendChild(i)}i.textContent=" +
            JSONObject.quote(css) + "})()"
    }
}
