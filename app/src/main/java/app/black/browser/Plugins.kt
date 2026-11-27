package app.black.browser

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Eklentiler: başında kullanıcı betiği (userscript) başlığı olan JavaScript dosyaları.
 * @name, @description, @version, @match (birden çok olabilir), @run-at (document-start | document-end)
 */
object Plugins {
    class Plugin(
        val id: String,
        val name: String,
        val description: String,
        val matches: List<String>,
        val atStart: Boolean,
        val code: String,
        val enabled: Boolean
    )

    private const val MAX_SIZE = 500_000

    private fun dir(c: Context) = File(c.filesDir, "plugins").apply { mkdirs() }
    private fun prefs(c: Context) = c.getSharedPreferences("plugins", Context.MODE_PRIVATE)

    @Volatile private var cache: List<Plugin>? = null

    fun all(c: Context): List<Plugin> = cache ?: (dir(c).listFiles() ?: emptyArray<File>())
        .filter { it.name.endsWith(".user.js") }
        .sortedBy { it.name }
        .map { parse(it.name.removeSuffix(".user.js"), it.readText(), prefs(c).getBoolean(it.name.removeSuffix(".user.js"), false)) }
        .also { cache = it }

    private fun parse(id: String, code: String, enabled: Boolean): Plugin {
        val meta = HashMap<String, MutableList<String>>()
        val header = code.substringAfter("==UserScript==", "").substringBefore("==/UserScript==")
        Regex("//\\s*@([\\w-]+)\\s+(.+)").findAll(header).forEach {
            meta.getOrPut(it.groupValues[1]) { mutableListOf() }.add(it.groupValues[2].trim())
        }
        return Plugin(
            id,
            meta["name"]?.first() ?: id,
            meta["description"]?.first() ?: "",
            meta["match"] ?: listOf("*"),
            meta["run-at"]?.first() == "document-start",
            code,
            enabled
        )
    }

    private fun idFor(code: String): String {
        val name = Regex("//\\s*@name\\s+(.+)").find(code)?.groupValues?.get(1)?.trim()
        require(!name.isNullOrBlank()) { "Eklenti başlığında // @name satırı yok" }
        val slug = name.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-').take(60)
        return slug.ifEmpty { "eklenti-" + name.hashCode().toUInt() }
    }

    /** Kaydeder. enabled=false ise kullanıcı onaylayana kadar çalışmaz. */
    fun save(c: Context, code: String, enabled: Boolean): String {
        require(code.length <= MAX_SIZE) { "Eklenti çok büyük" }
        val id = idFor(code)
        prefs(c).edit().putBoolean(id, enabled).commit()
        File(dir(c), "$id.user.js").writeText(code)
        cache = null
        return id
    }

    fun setEnabled(c: Context, id: String, v: Boolean) {
        prefs(c).edit().putBoolean(id, v).commit()
        cache = null
    }

    fun delete(c: Context, id: String) {
        File(dir(c), "$id.user.js").delete()
        prefs(c).edit().remove(id).commit()
        cache = null
    }

    /**
     * Uygulamayla gelen eklentileri kapalı olarak kurar. Her dosya bir kez kurulur:
     * güncellemeyle gelen yeniler eklenir, kullanıcının sildiği ya da düzenlediği değişmez.
     */
    fun installSamples(c: Context) {
        val p = prefs(c)
        val seen = HashSet<String>(p.getStringSet("_seen", emptySet())!!)
        // İlk sürüm yalnızca bu iki örneği kurmuştu.
        if (p.getBoolean("_samples", false)) seen.addAll(listOf("karanlik-mod.user.js", "video-hizi.user.js"))
        c.assets.list("plugins")?.filter { it !in seen }?.forEach { f ->
            val code = c.assets.open("plugins/$f").bufferedReader().use { it.readText() }
            if (!File(dir(c), "${idFor(code)}.user.js").exists()) save(c, code, false)
            seen.add(f)
        }
        p.edit().putStringSet("_seen", seen).apply()
    }

    private fun matches(pattern: String, url: String): Boolean {
        if (pattern == "*" || pattern == "<all_urls>") return true
        val regex = pattern.split('*').joinToString(".*") { Regex.escape(it) }
        return Regex("^$regex$").matches(url)
    }

    fun scriptsFor(c: Context, url: String, atStart: Boolean): List<String> =
        all(c).filter { p -> p.enabled && p.atStart == atStart && p.matches.any { matches(it, url) } }
            .map { wrap(it) }

    private fun wrap(p: Plugin): String {
        val key = JSONObject.quote(p.id)
        return """
(function(){
  window.__blackRan = window.__blackRan || {};
  if (window.__blackRan[$key]) return;
  window.__blackRan[$key] = true;
  var Black = {
    url: location.href,
    toast: function(m){ BlackNative.toast(String(m)); },
    play: function(u){ BlackNative.play(new URL(u, location.href).href); },
    css: function(t){ var s=document.createElement('style'); s.textContent=t; (document.head||document.documentElement).appendChild(s); },
    hide: function(sel){ Black.css(sel + '{display:none!important}'); },
    get: function(k, d){ var v=localStorage.getItem('black:'+$key+':'+k); return v===null ? d : JSON.parse(v); },
    set: function(k, v){ localStorage.setItem('black:'+$key+':'+k, JSON.stringify(v)); }
  };
  try {
${p.code}
  } catch (e) { console.error('Eklenti hatası', $key, e); }
})();
"""
    }
}
