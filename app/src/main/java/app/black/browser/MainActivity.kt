package app.black.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.DownloadManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.format.DateFormat
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private const val HOME = "file:///android_asset/home.html"
private val BG = Color.parseColor("#0E0F14")
private val CARD = Color.parseColor("#191B24")
private val LINE = Color.parseColor("#2C2F3D")
private val INK = Color.parseColor("#EEF0F6")
private val MUTED = Color.parseColor("#8A8FA3")
private val ACCENT = Color.parseColor("#7C6CFF")
private val GOOD = Color.parseColor("#37D399")
private val BAD = Color.parseColor("#FF6B6B")

private val MEDIA = Regex("\\.(m3u8|mpd|mp4|mkv|webm|m4v)$")
private val SUBTITLE = Regex("\\.(vtt|srt)$")

class MainActivity : Activity() {

    private class Media(val referer: String, val origin: String?)

    private class Tab(val web: WebView) {
        var title = ""
        var url = ""
        @Volatile var pageUrl = ""
        @Volatile var pageHost = ""
        @Volatile var blocked = 0
        val media = LinkedHashMap<String, Media>()
        val subs = LinkedHashSet<String>()

        fun clearMedia() {
            synchronized(media) { media.clear(); subs.clear() }
        }
    }

    private val tabs = mutableListOf<Tab>()
    private var active = 0
    private val tab get() = tabs[active]
    private val web get() = tab.web
    private val main = Handler(Looper.getMainLooper())

    private lateinit var root: LinearLayout
    private lateinit var holder: FrameLayout
    private lateinit var urlBox: EditText
    private lateinit var progress: ProgressBar
    private lateinit var shield: TextView
    private lateinit var linkDot: View
    private lateinit var tabCount: TextView
    private lateinit var playButton: TextView

    private var fullView: View? = null
    private var fullCallback: WebChromeClient.CustomViewCallback? = null
    private var defaultUa = ""
    private var desktop = false
    private var lastBridgeCall = 0L

    private var link: ClaudeLink? = null
    @Volatile private var navLatch: CountDownLatch? = null
    @Volatile private var navTarget: WebView? = null

    private val prefs by lazy { getSharedPreferences("main", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdBlock.init(applicationContext)
        Plugins.installSamples(this)
        defaultUa = WebSettings.getDefaultUserAgent(this)
        buildUi()
        newTab(intent?.dataString?.takeIf { it.startsWith("http") })
        startLink()
        // Filtre listeleri üç günde bir yenilenir.
        if (System.currentTimeMillis() - prefs.getLong("lists_at", 0) > 3 * 86_400_000L) updateLists(false)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.dataString?.takeIf { it.startsWith("http") }?.let { newTab(it) }
    }

    override fun onResume() {
        super.onResume()
        tabs.forEach { it.web.onResume() }
    }

    override fun onDestroy() {
        link?.stop()
        stopService(Intent(this, KeepAliveService::class.java))
        tabs.forEach { it.web.destroy() }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            fullView != null -> exitFullscreen()
            web.canGoBack() -> web.goBack()
            tabs.size > 1 -> closeTab(active)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    // ---------- Arayüz ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun label(value: String, size: Float, color: Int = INK) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
    }

    private fun button(value: String, size: Float = 20f, onClick: () -> Unit) = label(value, size).apply {
        gravity = Gravity.CENTER
        minWidth = dp(44)
        minHeight = dp(48)
        setOnClickListener { onClick() }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun buildUi() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }

        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(4))
        }
        shield = button("🛡", 13f) { showShield() }
        linkDot = View(this).apply { visibility = View.GONE; background = rounded(MUTED, 4) }
        urlBox = EditText(this).apply {
            hint = "Ara ya da adres yaz"
            setHintTextColor(MUTED)
            setTextColor(INK)
            textSize = 14f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setSelectAllOnFocus(true)
            background = rounded(CARD, 22, LINE)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnEditorActionListener { _, _, _ -> openInput(text.toString()); true }
        }
        top.addView(shield)
        top.addView(urlBox, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(linkDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginStart = dp(8) })
        top.addView(button("⟳") { web.reload() })

        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.INVISIBLE
        }

        holder = FrameLayout(this)
        playButton = label("", 15f, Color.WHITE).apply {
            background = rounded(ACCENT, 28)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            elevation = dp(6).toFloat()
            visibility = View.GONE
            setOnClickListener { chooseMedia() }
        }
        val content = FrameLayout(this)
        content.addView(holder)
        content.addView(playButton, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(16), dp(16))
        })

        val bottom = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        tabCount = button("1", 14f) { showTabs() }
        listOf(
            button("‹", 26f) { if (web.canGoBack()) web.goBack() },
            button("›", 26f) { if (web.canGoForward()) web.goForward() },
            button("⌂", 22f) { web.loadUrl(HOME) },
            button("＋", 20f) { newTab(null) },
            tabCount,
            button("☰") { showMenu() }
        ).forEach { bottom.addView(it, LinearLayout.LayoutParams(0, dp(52), 1f)) }

        root.addView(top)
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(2)))
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bottom)
        setContentView(root)
    }

    private fun refreshChrome() {
        if (tabs.isEmpty()) return
        if (!urlBox.hasFocus()) urlBox.setText(if (tab.url.startsWith("http")) tab.url else "")
        tabCount.text = "▢ ${tabs.size}"
        refreshBadges()
    }

    private fun refreshBadges() {
        if (tabs.isEmpty()) return
        val on = AdBlock.enabled && !AdBlock.isSiteAllowed(tab.pageHost)
        shield.text = if (on) "🛡 ${tab.blocked}" else "⚠ kapalı"
        shield.setTextColor(if (on) GOOD else BAD)
        val count = synchronized(tab.media) { tab.media.size }
        playButton.visibility = if (count > 0 && fullView == null) View.VISIBLE else View.GONE
        playButton.text = "▶  Oynatıcıda aç ($count)"
    }

    private val badgeTask = Runnable { refreshBadges() }

    private fun refreshBadgesSoon() {
        main.removeCallbacks(badgeTask)
        main.postDelayed(badgeTask, 250)
    }

    private fun openInput(input: String) {
        val v = input.trim()
        if (v.isEmpty()) return
        val target = when {
            v.startsWith("http://", true) || v.startsWith("https://", true) -> v
            !v.contains(' ') && v.contains('.') -> "https://$v"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(v, "UTF-8")
        }
        urlBox.clearFocus()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(urlBox.windowToken, 0)
        web.loadUrl(target)
    }

    // ---------- Sekmeler ve WebView ----------

    private fun newTab(url: String?, load: Boolean = true): Tab {
        val t = Tab(WebView(this))
        setup(t)
        tabs.add(t)
        holder.addView(t.web, FrameLayout.LayoutParams(-1, -1))
        selectTab(tabs.size - 1)
        if (load) t.web.loadUrl(url ?: HOME)
        return t
    }

    private fun selectTab(i: Int) {
        active = i
        tabs.forEachIndexed { n, t -> t.web.visibility = if (n == i) View.VISIBLE else View.GONE }
        progress.visibility = View.INVISIBLE
        urlBox.clearFocus()
        refreshChrome()
    }

    private fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        if (tabs.size == 1) {
            tabs[0].web.loadUrl(HOME)
            return
        }
        val t = tabs.removeAt(i)
        holder.removeView(t.web)
        t.web.destroy()
        selectTab(if (i < active) active - 1 else minOf(active, tabs.size - 1))
    }

    inner class Bridge {
        @JavascriptInterface
        fun toast(message: String) {
            main.post { if (allowBridge()) this@MainActivity.toast(message.take(120)) }
        }

        @JavascriptInterface
        fun play(url: String) {
            if (!url.startsWith("http://") && !url.startsWith("https://")) return
            main.post { if (allowBridge()) openPlayer(url, tab.url, null) }
        }
    }

    /** Köprüyü sayfalar da çağırabilir; art arda çağrılar yok sayılır. */
    private fun allowBridge(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lastBridgeCall < 1500) return false
        lastBridgeCall = now
        return true
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setup(t: Tab) {
        val w = t.web
        w.setBackgroundColor(BG)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            setSupportMultipleWindows(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        applyUa(w)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.addJavascriptInterface(Bridge(), "BlackNative")

        w.webViewClient = object : WebViewClient() {
            // Arka plan iş parçacığında çalışır.
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.scheme != "http" && u.scheme != "https") return null
                if (!request.isForMainFrame && AdBlock.shouldBlock(u, t.pageHost)) {
                    t.blocked++
                    AdBlock.total.incrementAndGet()
                    main.post { refreshBadgesSoon() }
                    return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                }
                val path = (u.path ?: "").lowercase()
                val s = u.toString()
                if (MEDIA.containsMatchIn(path)) {
                    val h = request.requestHeaders
                    synchronized(t.media) {
                        if (t.media.size < 40) t.media[s] = Media(h["Referer"] ?: t.pageUrl, h["Origin"])
                    }
                    main.post { refreshBadgesSoon() }
                } else if (SUBTITLE.containsMatchIn(path) && !path.contains("thumb")) {
                    synchronized(t.media) { if (t.subs.size < 12) t.subs.add(s) }
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                return when (u.scheme) {
                    "http", "https" -> {
                        // Dokunma olmadan reklam adresine yönlendirme engellenir.
                        request.isForMainFrame && !request.hasGesture() && AdBlock.shouldBlock(u, t.pageHost)
                    }
                    "tel", "mailto" -> {
                        if (request.hasGesture()) try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) { }
                        true
                    }
                    else -> true
                }
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                t.url = url
                t.pageUrl = url
                t.pageHost = Uri.parse(url).host?.lowercase() ?: ""
                t.blocked = 0
                t.clearMedia()
                if (t === tabs.getOrNull(active)) refreshChrome()
                if (url.startsWith("http")) Plugins.scriptsFor(this@MainActivity, url, true).forEach { view.evaluateJavascript(it, null) }
            }

            override fun onPageFinished(view: WebView, url: String) {
                t.url = url
                t.pageUrl = url
                if (url == HOME) fillHome(view)
                if (url.startsWith("http")) {
                    AdBlock.cosmeticScript(t.pageHost)?.let { view.evaluateJavascript(it, null) }
                    // document-start betikleri erken çalışamadıysa burada bir kez daha denenir.
                    (Plugins.scriptsFor(this@MainActivity, url, true) + Plugins.scriptsFor(this@MainActivity, url, false))
                        .forEach { view.evaluateJavascript(it, null) }
                    Library.add(this@MainActivity, Library.HISTORY, view.title ?: url, url)
                }
                if (t === tabs.getOrNull(active)) refreshChrome()
                if (view === navTarget) navLatch?.countDown()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                t.url = url
                t.pageUrl = url
                if (t === tabs.getOrNull(active)) refreshChrome()
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && view === navTarget) navLatch?.countDown()
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, value: Int) {
                if (t !== tabs.getOrNull(active)) return
                progress.progress = value
                progress.visibility = if (value in 1..99) View.VISIBLE else View.INVISIBLE
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                t.title = title ?: ""
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                // Kendiliğinden açılan pencereler reklamdır.
                if (!isUserGesture) return false
                val probe = WebView(this@MainActivity)
                probe.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        popup(t, request.url)
                        main.post { v.destroy() }
                        return true
                    }
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = probe
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullView != null) return callback.onCustomViewHidden()
                fullView = view
                fullCallback = callback
                view.setBackgroundColor(Color.BLACK)
                (window.decorView as ViewGroup).addView(view, ViewGroup.LayoutParams(-1, -1))
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                refreshBadges()
            }

            override fun onHideCustomView() = exitFullscreen()
        }

        w.setDownloadListener { url, ua, disposition, mime, _ -> askDownload(url, ua, disposition, mime) }

        w.setOnLongClickListener {
            val hit = w.hitTestResult
            val target = hit.extra
            if (target != null && target.startsWith("http") && hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE) {
                AlertDialog.Builder(this).setTitle(target.take(80))
                    .setItems(arrayOf("Yeni sekmede aç", "Linki kaydet", "Paylaş")) { _, i ->
                        when (i) {
                            0 -> newTab(target)
                            1 -> { Library.add(this, Library.SAVED, target, target); toast("Kaydedildi") }
                            2 -> share(target)
                        }
                    }.show()
                true
            } else false
        }
    }

    private fun popup(from: Tab, url: Uri) {
        if (url.scheme != "http" && url.scheme != "https") return
        if (AdBlock.shouldBlock(url, from.pageHost)) {
            from.blocked++
            refreshBadges()
            return
        }
        val protectedPage = AdBlock.enabled && !AdBlock.isSiteAllowed(from.pageHost)
        if (!protectedPage || url.host == from.pageHost) {
            newTab(url.toString())
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Açılır pencere engellendi")
            .setMessage(url.host)
            .setPositiveButton("Yeni sekmede aç") { _, _ -> newTab(url.toString()) }
            .setNegativeButton("Engelle", null)
            .show()
    }

    private fun exitFullscreen() {
        val v = fullView ?: return
        fullView = null
        (window.decorView as ViewGroup).removeView(v)
        fullCallback?.onCustomViewHidden()
        fullCallback = null
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        refreshBadges()
    }

    private fun applyUa(w: WebView) {
        w.settings.userAgentString = if (desktop)
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
        else defaultUa.replace("; wv", "")
    }

    /** Ana sayfaya kayıtlı linkleri ve son gezilenleri yazar. */
    private fun fillHome(view: WebView) {
        fun json(key: String): String {
            val a = JSONArray()
            Library.list(this, key).take(8).forEach { a.put(JSONObject().put("t", it.title).put("u", it.url)) }
            return a.toString()
        }
        view.evaluateJavascript("window.blackFill && blackFill(${json(Library.SAVED)},${json(Library.HISTORY)})", null)
    }

    // ---------- Oynatıcı ve indirme ----------

    private fun chooseMedia() {
        val found = synchronized(tab.media) { tab.media.entries.map { it.key to it.value } }
        if (found.isEmpty()) return toast("Önce sayfadaki videoyu başlat")
        // Ana HLS listeleri en üstte.
        val sorted = found.sortedBy {
            val u = it.first.lowercase()
            if (u.contains("master")) 0 else if (u.contains(".m3u8") || u.contains(".mpd")) 1 else 2
        }
        val names = sorted.map {
            val u = Uri.parse(it.first)
            "${u.lastPathSegment ?: "video"}\n${u.host}"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Bulunan videolar")
            .setItems(names) { _, i -> openPlayer(sorted[i].first, sorted[i].second.referer, sorted[i].second.origin) }
            .show()
    }

    private fun openPlayer(url: String, referer: String, origin: String?) {
        val subs = synchronized(tab.media) { ArrayList(tab.subs) }
        val i = Intent(this, PlayerActivity::class.java)
            .putExtra("url", url)
            .putExtra("page", tab.url)
            .putExtra("referer", referer)
            .putExtra("origin", origin)
            .putExtra("ua", web.settings.userAgentString)
            .putStringArrayListExtra("subs", subs)
        web.onPause()
        startActivity(i)
    }

    private fun openByLink() {
        askText("Video linkini oynat", "https://…/film.m3u8") { v ->
            if (v.startsWith("http")) openPlayer(v, "", null) else toast("Geçerli bir link yaz")
        }
    }

    private fun askDownload(url: String, ua: String, disposition: String?, mime: String?) {
        if (!url.startsWith("http")) return toast("Bu dosya türü indirilemiyor")
        val name = URLUtil.guessFileName(url, disposition, mime)
        AlertDialog.Builder(this).setTitle("İndirilsin mi?").setMessage(name)
            .setPositiveButton("İndir") { _, _ ->
                if (Build.VERSION.SDK_INT < 29 &&
                    checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), 2)
                    toast("İzin verdikten sonra tekrar dene")
                } else try {
                    val r = DownloadManager.Request(Uri.parse(url))
                        .addRequestHeader("User-Agent", ua)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
                    getSystemService(DownloadManager::class.java).enqueue(r)
                    toast("İndiriliyor")
                } catch (e: Exception) {
                    toast("İndirilemedi: ${e.message}")
                }
            }
            .setNegativeButton("İptal", null).show()
    }

    // ---------- Menüler ----------

    private fun showMenu() {
        val items = arrayOf(
            "☆  Bu sayfayı kaydet", "🔖  Kayıtlı linkler", "🕘  Geçmiş", "🧩  Eklentiler",
            "🎬  Video linkini oynat", "✳  Claude bağlantısı", "🛡  Reklam engelleyici",
            if (desktop) "📱  Mobil görünüm" else "🖥  Masaüstü görünümü", "↗  Paylaş"
        )
        AlertDialog.Builder(this).setItems(items) { _, i ->
            when (i) {
                0 -> if (tab.url.startsWith("http")) {
                    Library.add(this, Library.SAVED, tab.title.ifBlank { tab.url }, tab.url)
                    toast("Kaydedildi")
                } else toast("Kaydedilecek sayfa yok")
                1 -> showLibrary(Library.SAVED, "Kayıtlı linkler")
                2 -> showLibrary(Library.HISTORY, "Geçmiş")
                3 -> showPlugins()
                4 -> openByLink()
                5 -> showClaude()
                6 -> showShield()
                7 -> {
                    desktop = !desktop
                    tabs.forEach { applyUa(it.web) }
                    web.reload()
                }
                8 -> if (tab.url.startsWith("http")) share(tab.url)
            }
        }.show()
    }

    private fun share(url: String) {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Paylaş"))
    }

    private fun showShield() {
        val host = tab.pageHost
        val items = mutableListOf(if (AdBlock.enabled) "Engelleyiciyi tamamen kapat" else "Engelleyiciyi aç")
        if (host.isNotEmpty()) items.add(if (AdBlock.isSiteAllowed(host)) "Bu sitede korumayı aç" else "Bu sitede korumayı kapat")
        items.add("Filtre listelerini güncelle")
        AlertDialog.Builder(this)
            .setTitle("Bu sayfada ${tab.blocked}, bu oturumda ${AdBlock.total.get()} engelleme")
            .setItems(items.toTypedArray()) { _, i ->
                when {
                    i == 0 -> { AdBlock.setEnabled(this, !AdBlock.enabled); web.reload() }
                    i == items.size - 1 -> updateLists(true)
                    else -> { AdBlock.toggleSite(this, host); web.reload() }
                }
            }.show()
    }

    private fun updateLists(show: Boolean) {
        if (show) toast("Listeler indiriliyor…")
        val app = applicationContext
        Thread {
            val result = try { AdBlock.update(app) } catch (e: Exception) { "Güncellenemedi: ${e.message}" }
            if (result.contains("yüklendi")) prefs.edit().putLong("lists_at", System.currentTimeMillis()).apply()
            if (show) main.post { toast(result) }
        }.start()
    }

    /** Alttan açılan panel. Dönen kutuya satırlar eklenir. */
    private fun sheet(title: String, header: View? = null): Pair<Dialog, LinearLayout> {
        val dialog = Dialog(this, android.R.style.Theme_Material_NoActionBar)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(8), dp(8), dp(4)) }
        head.addView(label(title, 18f), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(button("✕", 18f) { dialog.dismiss() })
        box.addView(head)
        if (header != null) box.addView(header)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(4), dp(12), dp(12)) }
        box.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(box)
        dialog.show()
        return dialog to list
    }

    private fun row(title: String, sub: String, trailing: String, onTrailing: () -> Unit, onClick: () -> Unit): View {
        val r = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(CARD, 14)
            setPadding(dp(14), dp(10), dp(4), dp(10))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 15f).apply { maxLines = 1 })
        if (sub.isNotEmpty()) texts.addView(label(sub, 12f, MUTED).apply { maxLines = 2 })
        r.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        r.addView(button(trailing, 16f, onTrailing))
        return r
    }

    private fun action(value: String, onClick: () -> Unit) = label(value, 15f, ACCENT).apply {
        setPadding(dp(16), dp(12), dp(16), dp(12))
        setOnClickListener { onClick() }
    }

    private fun showTabs() {
        val (dialog, list) = sheet("Sekmeler")
        fun render() {
            list.removeAllViews()
            list.addView(action("＋  Yeni sekme") { newTab(null); dialog.dismiss() })
            tabs.forEachIndexed { i, t ->
                val name = if (t.url.startsWith("http")) t.title.ifBlank { t.url } else "Yeni sekme"
                list.addView(row((if (i == active) "● " else "") + name, if (t.url.startsWith("http")) t.url else "", "✕",
                    { closeTab(i); render() }, { selectTab(i); dialog.dismiss() }))
            }
        }
        render()
    }

    private fun showLibrary(key: String, title: String) {
        val search = EditText(this).apply {
            hint = "Ara"
            setHintTextColor(MUTED)
            setTextColor(INK)
            textSize = 14f
            setSingleLine(true)
        }
        val (dialog, list) = sheet(title, search)
        fun render() {
            list.removeAllViews()
            if (key == Library.SAVED) list.addView(action("＋  Link ekle") {
                askText("Link ekle", "https://") { v ->
                    val u = if (v.startsWith("http")) v else "https://$v"
                    Library.add(this, key, u, u)
                    render()
                }
            }) else list.addView(action("Geçmişi temizle") {
                confirm("Tüm geçmiş silinsin mi?") { Library.clear(this, key); render() }
            })
            val q = search.text.toString()
            val items = Library.list(this, key)
                .filter { it.title.contains(q, true) || it.url.contains(q, true) }
                .take(150)
            if (items.isEmpty()) list.addView(label("Kayıt yok", 14f, MUTED).apply { setPadding(dp(16), dp(16), 0, 0) })
            items.forEach { item ->
                val sub = if (key == Library.HISTORY) "${DateFormat.format("dd.MM HH:mm", item.time)} · ${item.url}" else item.url
                list.addView(row(item.title.ifBlank { item.url }, sub, "✕",
                    { Library.remove(this, key, item.url); render() },
                    { dialog.dismiss(); web.loadUrl(item.url) }))
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = render()
            override fun afterTextChanged(s: Editable?) {}
        })
        render()
    }

    private fun showPlugins() {
        val (_, list) = sheet("Eklentiler")
        fun render() {
            list.removeAllViews()
            list.addView(action("＋  Eklenti yaz / yapıştır") { editPlugin(PLUGIN_TEMPLATE) { render() } })
            list.addView(action("⇩  Linkten ekle") { installFromLink { render() } })
            Plugins.all(this).forEach { p ->
                list.addView(row(p.name, p.description + "\n" + p.matches.joinToString(", "), if (p.enabled) "✅" else "⬜",
                    {
                        Plugins.setEnabled(this, p.id, !p.enabled)
                        render()
                        toast("Sayfayı yenileyince uygulanır")
                    },
                    {
                        AlertDialog.Builder(this).setTitle(p.name).setItems(arrayOf("Kodu gör / düzenle", "Sil")) { _, i ->
                            if (i == 0) editPlugin(p.code) { render() }
                            else confirm("${p.name} silinsin mi?") { Plugins.delete(this, p.id); render() }
                        }.show()
                    }))
            }
        }
        render()
    }

    private fun editPlugin(code: String, done: () -> Unit) {
        val box = EditText(this).apply {
            setText(code)
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
            gravity = Gravity.TOP
            minLines = 12
            maxLines = 18
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        AlertDialog.Builder(this).setTitle("Eklenti kodu").setView(box)
            .setPositiveButton("Kaydet ve aç") { _, _ ->
                try {
                    Plugins.save(this, box.text.toString(), true)
                    done()
                } catch (e: Exception) {
                    toast(e.message ?: "Kaydedilemedi")
                }
            }
            .setNegativeButton("İptal", null).show()
    }

    /** İndirilen kod önce gösterilir; kullanıcı onaylamadan kurulmaz. */
    private fun installFromLink(done: () -> Unit) {
        askText("Eklenti linki (.user.js)", "https://raw.githubusercontent.com/…") { v ->
            if (!v.startsWith("https://")) return@askText toast("https:// ile başlayan link yaz")
            // GitHub sayfa linki ham dosya linkine çevrilir.
            val u = if (v.startsWith("https://github.com/") && v.contains("/blob/"))
                v.replaceFirst("github.com", "raw.githubusercontent.com").replaceFirst("/blob/", "/") else v
            Thread {
                try {
                    val con = URL(u).openConnection() as HttpURLConnection
                    con.connectTimeout = 15000
                    con.readTimeout = 20000
                    if (con.responseCode != 200) throw Exception("HTTP ${con.responseCode}")
                    val code = con.inputStream.bufferedReader().use { it.readText() }
                    main.post { editPlugin(code, done) }
                } catch (e: Exception) {
                    main.post { toast("İndirilemedi: ${e.message}") }
                }
            }.start()
        }
    }

    private fun askText(title: String, hint: String, ok: (String) -> Unit) {
        val box = EditText(this).apply { this.hint = hint; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle(title).setView(box)
            .setPositiveButton("Tamam") { _, _ -> ok(box.text.toString().trim()) }
            .setNegativeButton("İptal", null).show()
    }

    private fun confirm(message: String, ok: () -> Unit) {
        AlertDialog.Builder(this).setMessage(message)
            .setPositiveButton("Evet") { _, _ -> ok() }
            .setNegativeButton("Hayır", null).show()
    }

    // ---------- Claude bağlantısı ----------

    private fun showClaude() {
        val box = EditText(this).apply {
            hint = "https://sunucun.onrender.com/mcp/ANAHTAR"
            setText(prefs.getString("link", ""))
            setSingleLine(true)
            textSize = 13f
        }
        AlertDialog.Builder(this)
            .setTitle("Claude bağlantısı")
            .setMessage("Bağlıyken Claude açık sekmeleri görebilir, sayfalarda tıklayıp yazabilir, kod çalıştırabilir ve eklenti ekleyebilir. Adresi kimseyle paylaşma.")
            .setView(box)
            .setPositiveButton("Bağlan") { _, _ ->
                val v = box.text.toString().trim()
                if (ClaudeLink.parse(v) == null) toast("Adres https://…/mcp/ANAHTAR biçiminde olmalı")
                else {
                    prefs.edit().putString("link", v).putBoolean("link_on", true).apply()
                    if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                    startLink()
                }
            }
            .setNeutralButton("Bağlantıyı kes") { _, _ ->
                prefs.edit().putBoolean("link_on", false).apply()
                startLink()
            }
            .setNegativeButton("İptal", null)
            .show()
    }

    private fun startLink() {
        link?.stop()
        link = null
        val service = Intent(this, KeepAliveService::class.java)
        val target = if (prefs.getBoolean("link_on", false)) ClaudeLink.parse(prefs.getString("link", "") ?: "") else null
        if (target == null) {
            stopService(service)
            linkDot.visibility = View.GONE
            return
        }
        linkDot.visibility = View.VISIBLE
        (linkDot.background as GradientDrawable).setColor(MUTED)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        } catch (_: Exception) { }
        var current: ClaudeLink? = null
        current = ClaudeLink(target.first, target.second, { ok ->
            main.post { if (link === current) (linkDot.background as GradientDrawable).setColor(if (ok) GOOD else BAD) }
        }, { action, args -> command(action, args) })
        link = current
        current?.start()
    }

    private fun <T> ui(block: () -> T): T {
        val latch = CountDownLatch(1)
        val out = AtomicReference<Result<T>>()
        main.post {
            out.set(runCatching(block))
            latch.countDown()
        }
        if (!latch.await(10, TimeUnit.SECONDS)) throw Exception("Arayüz yanıt vermedi")
        return out.get().getOrThrow()
    }

    private fun js(body: String): Any? {
        val latch = CountDownLatch(1)
        val out = AtomicReference<String>()
        main.post {
            web.evaluateJavascript("(function(){try{$body\n}catch(e){return 'JS hatası: '+e.message}})()") {
                out.set(it)
                latch.countDown()
            }
        }
        if (!latch.await(15, TimeUnit.SECONDS)) throw Exception("Betik zaman aşımına uğradı")
        return JSONTokener(out.get() ?: "null").nextValue()
    }

    private fun navigate(start: () -> Unit) {
        val latch = CountDownLatch(1)
        ui {
            navTarget = web
            navLatch = latch
            start()
        }
        latch.await(25, TimeUnit.SECONDS)
        navLatch = null
    }

    private fun info() = ui { JSONObject().put("url", tab.url).put("title", tab.title) }

    /** Aracı sunucudan gelen komutlar. Arka plan iş parçacığında çalışır. */
    private fun command(action: String, a: JSONObject): JSONObject {
        fun ok(data: Any?) = JSONObject().put("ok", true).put("data", data ?: JSONObject.NULL)
        fun q(s: String) = JSONObject.quote(s)
        return when (action) {
            "navigate" -> {
                val u = a.getString("url")
                require(u.startsWith("http://") || u.startsWith("https://")) { "Yalnızca http/https" }
                navigate { web.loadUrl(u) }
                ok(info())
            }
            "info" -> ok(info())
            "back" -> {
                if (ui { web.canGoBack() }) navigate { web.goBack() }
                ok(info())
            }
            "text" -> ok(js("return document.body.innerText.slice(0,${a.optInt("max", 20000)})"))
            "links" -> ok(js("return Array.from(document.links).slice(0,${a.optInt("max", 200)}).map(function(l){return {text:(l.innerText||'').trim().slice(0,100),url:l.href}})"))
            "report" -> ok(js("""
                function all(s,f){return Array.from(document.querySelectorAll(s)).slice(0,60).map(f)}
                return {url:location.href,title:document.title,
                  forms:all('form',function(f){return {action:f.action,method:f.method}}),
                  passwordField:!!document.querySelector('input[type=password]'),
                  scripts:all('script[src]',function(s){return s.src}),
                  iframes:all('iframe',function(s){return s.src}),
                  downloads:all('a[download]',function(s){return s.href}),
                  externalHosts:Array.from(new Set(Array.from(document.links).map(function(l){return l.host}).filter(function(h){return h&&h!==location.host}))).slice(0,60)}
            """))
            "click" -> ok(js("""
                var sel=${q(a.optString("selector"))}, txt=${q(a.optString("text"))}.toLowerCase();
                var el=sel?document.querySelector(sel):(txt?Array.from(document.querySelectorAll('a,button,input,[role=button],[onclick]')).find(function(e){return (e.innerText||e.value||'').toLowerCase().indexOf(txt)>=0}):null);
                if(!el)return 'Öğe bulunamadı'; el.scrollIntoView({block:'center'}); el.click(); return 'Tıklandı'
            """))
            "type" -> ok(js("""
                var el=document.querySelector(${q(a.getString("selector"))});
                if(!el)return 'Alan bulunamadı'; el.focus(); el.value=${q(a.getString("text"))};
                el.dispatchEvent(new Event('input',{bubbles:true})); el.dispatchEvent(new Event('change',{bubbles:true}));
                if(${a.optBoolean("submit")}&&el.form){if(el.form.requestSubmit)el.form.requestSubmit();else el.form.submit()}
                return 'Yazıldı'
            """))
            "scroll" -> ok(js("window.scrollBy(0,${a.getInt("dy")}); return window.scrollY"))
            "eval" -> ok(js(a.getString("script")))
            "tabs" -> ok(ui {
                val list = JSONArray()
                tabs.forEachIndexed { i, t ->
                    list.put(JSONObject().put("index", i).put("title", t.title).put("url", t.url).put("active", i == active))
                }
                list
            })
            "new_tab" -> {
                val u = a.optString("url")
                require(u.isEmpty() || u.startsWith("http://") || u.startsWith("https://")) { "Yalnızca http/https" }
                ui { newTab(u.ifEmpty { null }); Unit }
                ok("Sekme açıldı")
            }
            "switch_tab" -> {
                val i = a.getInt("index")
                ui { require(i in tabs.indices) { "Sekme yok" }; selectTab(i) }
                ok(info())
            }
            "close_tab" -> {
                ui { closeTab(a.optInt("index", active)) }
                ok("Kapatıldı")
            }
            "screenshot" -> ok(ui {
                require(web.width > 0 && web.height > 0) { "Görünüm hazır değil" }
                val scale = minOf(1f, 720f / web.width)
                val bmp = Bitmap.createBitmap((web.width * scale).toInt(), (web.height * scale).toInt(), Bitmap.Config.RGB_565)
                val canvas = Canvas(bmp)
                canvas.scale(scale, scale)
                canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
                web.draw(canvas)
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
                Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
            })
            "plugin_list" -> ok(ui {
                val list = JSONArray()
                Plugins.all(this).forEach { list.put(JSONObject().put("name", it.name).put("description", it.description).put("enabled", it.enabled)) }
                list
            })
            "plugin_save" -> {
                val code = a.getString("code")
                // Claude'un eklediği ya da değiştirdiği eklenti, kullanıcı açana kadar çalışmaz.
                ui { Plugins.save(this, code, false); toast("Claude bir eklenti kaydetti. Eklentiler menüsünden inceleyip aç.") }
                ok("Kaydedildi, kapalı durumda. Kullanıcı telefonda açmalı.")
            }
            else -> JSONObject().put("ok", false).put("error", "Bilinmeyen komut: $action")
        }
    }

    companion object {
        private val PLUGIN_TEMPLATE = """
            // ==UserScript==
            // @name         Yeni Eklenti
            // @description  Ne yaptığını yaz
            // @version      1.0
            // @match        https://*
            // @run-at       document-end
            // ==/UserScript==
            Black.toast('Eklenti çalıştı');
        """.trimIndent()
    }
}
