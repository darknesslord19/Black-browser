package app.black.browser

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.print.PrintAttributes
import android.print.PrintManager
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
import android.widget.ImageView
import android.widget.Switch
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

    private class Tab(val web: WebView, val incognito: Boolean = false) {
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
    private lateinit var backButton: ImageView
    private lateinit var forwardButton: ImageView
    private lateinit var starButton: ImageView
    private lateinit var incognitoBadge: ImageView
    private lateinit var playButton: TextView
    private lateinit var findBar: LinearLayout
    private lateinit var findBox: EditText
    private lateinit var findCount: TextView

    private var fullView: View? = null
    private var fullCallback: WebChromeClient.CustomViewCallback? = null
    private var defaultUa = ""
    private var desktop = false
    private var lastBridgeCall = 0L
    private var pendingSource: String? = null
    private var lockView: View? = null
    private var locked = false
    private var skipNextLock = false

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
        // İlk sayfa, DNS ayarı uygulandıktan sonra yüklenir.
        val first = newTab(null, load = false)
        val address = intent?.dataString?.takeIf { it.startsWith("http") } ?: HOME
        SecureDns.apply(applicationContext) { if (first in tabs) first.web.loadUrl(address) }
        startLink()
        // Filtre listeleri üç günde bir yenilenir.
        if (System.currentTimeMillis() - prefs.getLong("lists_at", 0) > 3 * 86_400_000L) updateLists(false)
        if (AppLock.enabled(this)) { locked = true; showLockScreen() }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        intent?.dataString?.takeIf { it.startsWith("http") }?.let { newTab(it) }
    }

    override fun onResume() {
        super.onResume()
        tabs.forEach { it.web.onResume() }
        if (locked) showLockScreen()
    }

    override fun onStop() {
        super.onStop()
        if (AppLock.enabled(this) && !skipNextLock) locked = true
        skipNextLock = false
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
            locked -> moveTaskToBack(true)
            findBar.visibility == View.VISIBLE -> hideFind()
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

    private fun iconButton(res: Int, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(res)
        imageTintList = ColorStateList.valueOf(INK)
        scaleType = ImageView.ScaleType.CENTER
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun buildUi() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(BG) }

        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(4))
        }
        shield = button("0", 13f) { showShield() }.apply {
            compoundDrawablePadding = dp(4)
            setPadding(dp(8), 0, dp(10), 0)
        }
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
        incognitoBadge = iconButton(R.drawable.ic_incognito) {
            toast("Gizli sekme: geçmişe yazmaz. Çerezler diğer sekmelerle ortak (Android sınırı).")
        }.apply {
            visibility = View.GONE
            imageTintList = ColorStateList.valueOf(ACCENT)
        }
        top.addView(incognitoBadge, LinearLayout.LayoutParams(dp(30), dp(48)))
        top.addView(urlBox, LinearLayout.LayoutParams(0, -2, 1f))
        starButton = iconButton(R.drawable.ic_star) { toggleSaveCurrent() }
        top.addView(starButton, LinearLayout.LayoutParams(dp(40), dp(48)))
        top.addView(linkDot, LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginStart = dp(8) })
        top.addView(iconButton(R.drawable.ic_refresh) { web.reload() }, LinearLayout.LayoutParams(dp(44), dp(48)))

        findBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(CARD, 0)
            setPadding(dp(10), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        findBox = EditText(this).apply {
            hint = "Sayfada ara"
            setHintTextColor(MUTED)
            setTextColor(INK)
            textSize = 14f
            setSingleLine(true)
            background = rounded(BG, 16, LINE)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> web.findNext(true); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    if (s.isNullOrEmpty()) { web.clearMatches(); findCount.text = "0/0" } else web.findAllAsync(s.toString())
                }
            })
        }
        findCount = label("0/0", 12f, MUTED).apply { setPadding(dp(8), 0, dp(8), 0) }
        findBar.addView(findBox, LinearLayout.LayoutParams(0, -2, 1f))
        findBar.addView(findCount)
        findBar.addView(button("‹", 20f) { web.findNext(false) })
        findBar.addView(button("›", 20f) { web.findNext(true) })
        findBar.addView(button("✕", 16f) { hideFind() })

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
        backButton = iconButton(R.drawable.ic_back) { if (web.canGoBack()) web.goBack() }
        forwardButton = iconButton(R.drawable.ic_forward) { if (web.canGoForward()) web.goForward() }
        tabCount = label("1", 12f).apply {
            gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = rounded(Color.TRANSPARENT, 7, INK)
        }
        val tabsButton = FrameLayout(this).apply {
            contentDescription = "Sekmeler"
            addView(tabCount, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
            setOnClickListener { showTabs() }
        }
        listOf<View>(
            backButton,
            forwardButton,
            iconButton(R.drawable.ic_home) { web.loadUrl(HOME) },
            tabsButton,
            iconButton(R.drawable.ic_menu) { showMenu() }
        ).forEach { bottom.addView(it, LinearLayout.LayoutParams(0, dp(54), 1f)) }

        root.addView(top)
        root.addView(findBar)
        root.addView(progress, LinearLayout.LayoutParams(-1, dp(2)))
        root.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bottom)
        setContentView(root)
    }

    private fun refreshChrome() {
        if (tabs.isEmpty()) return
        if (!urlBox.hasFocus()) urlBox.setText(if (tab.url.startsWith("http")) tab.url else "")
        tabCount.text = "${tabs.size}"
        backButton.alpha = if (web.canGoBack()) 1f else 0.35f
        forwardButton.alpha = if (web.canGoForward()) 1f else 0.35f
        val saved = tab.url.startsWith("http") && Library.list(this, Library.SAVED).any { it.url == tab.url }
        starButton.imageTintList = ColorStateList.valueOf(if (saved) ACCENT else MUTED)
        incognitoBadge.visibility = if (tab.incognito) View.VISIBLE else View.GONE
        refreshBadges()
    }

    private fun showFind() {
        findBar.visibility = View.VISIBLE
        findBox.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(findBox, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideFind() {
        findBar.visibility = View.GONE
        findBox.setText("")
        web.clearMatches()
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(findBox.windowToken, 0)
    }

    /** Üst çubuktaki yıldıza basınca geçerli sayfayı kayıtlı linklere ekler ya da kaldırır. */
    private fun toggleSaveCurrent() {
        if (!tab.url.startsWith("http")) return toast("Kaydedilecek sayfa yok")
        val already = Library.list(this, Library.SAVED).any { it.url == tab.url }
        if (already) {
            Library.remove(this, Library.SAVED, tab.url)
            toast("Kayıttan kaldırıldı")
        } else {
            Library.add(this, Library.SAVED, tab.title.ifBlank { tab.url }, tab.url)
            toast("Kaydedildi")
        }
        refreshChrome()
    }

    private fun refreshBadges() {
        if (tabs.isEmpty()) return
        val on = AdBlock.enabled && !AdBlock.isSiteAllowed(tab.pageHost)
        shield.text = if (on) "${tab.blocked}" else "Kapalı"
        shield.setTextColor(if (on) GOOD else BAD)
        val shieldIcon = getDrawable(R.drawable.ic_shield)!!.mutate()
        shieldIcon.setTint(if (on) GOOD else BAD)
        shieldIcon.setBounds(0, 0, dp(20), dp(20))
        shield.setCompoundDrawables(shieldIcon, null, null, null)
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

    private fun newTab(url: String?, load: Boolean = true, incognito: Boolean = false): Tab {
        val t = Tab(WebView(this), incognito)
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
        if (findBar.visibility == View.VISIBLE) hideFind()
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

        // Yalnızca uygulamanın kendi ana sayfasından çağrılabilir; başka bir site çağıramaz.
        @JavascriptInterface
        fun removeSaved(url: String) {
            main.post { if (tab.url == HOME) Library.remove(this@MainActivity, Library.SAVED, url) }
        }

        @JavascriptInterface
        fun promptAddSaved() {
            main.post {
                if (tab.url != HOME) return@post
                askText("Link ekle", "https://") { v ->
                    val url = if (v.startsWith("http")) v else "https://$v"
                    Library.add(this@MainActivity, Library.SAVED, url, url)
                    fillHome(web)
                }
            }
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
        w.setFindListener { active2, total, _ ->
            if (t === tabs.getOrNull(active)) findCount.text = "${if (total > 0) active2 + 1 else 0}/$total"
        }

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
                        if (request.hasGesture()) try { skipNextLock = true; startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (_: Exception) { }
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
                    if (!t.incognito) Library.add(this@MainActivity, Library.HISTORY, view.title ?: url, url)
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
                Sheet(this, "Bağlantı", target)
                    .item(R.drawable.ic_open, "Yeni sekmede aç") { newTab(target) }
                    .item(R.drawable.ic_bookmark, "Linki kaydet") { Library.add(this, Library.SAVED, target, target); toast("Kaydedildi") }
                    .item(R.drawable.ic_share, "Paylaş") { share(target) }
                    .show()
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
        Sheet(this, "Açılır pencere engellendi", "Bu sayfa şu adresi açmak istedi: ${url.host}")
            .buttons("Engelle", "Yine de aç", { newTab(url.toString()) }) { }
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
        val sheet = Sheet(this, "Bulunan videolar", "Oynatmak istediğini seç")
        sorted.forEach { (address, media) ->
            val u = Uri.parse(address)
            sheet.item(R.drawable.ic_play, u.lastPathSegment ?: "video", u.host ?: "") {
                openPlayer(address, media.referer, media.origin)
            }
        }
        sheet.show()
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
        skipNextLock = true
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
        Sheet(this, "Dosya indirilsin mi?", name)
            .buttons("İndir") {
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
            .show()
    }

    // ---------- Menüler ----------

    private fun showMenu() {
        val onPage = tab.url.startsWith("http")
        val blockerOn = AdBlock.enabled && !AdBlock.isSiteAllowed(tab.pageHost)
        Sheet(this, "Menü", if (onPage) tab.pageHost else "Black Browser")
            .tiles(
                Triple(R.drawable.ic_star, "Kaydet", {
                    if (tab.url.startsWith("http")) {
                        Library.add(this, Library.SAVED, tab.title.ifBlank { tab.url }, tab.url)
                        toast("Kaydedildi")
                    } else toast("Kaydedilecek sayfa yok")
                }),
                Triple(R.drawable.ic_share, "Paylaş", {
                    if (tab.url.startsWith("http")) share(tab.url) else toast("Paylaşılacak sayfa yok")
                }),
                Triple(if (desktop) R.drawable.ic_phone else R.drawable.ic_desktop, if (desktop) "Mobil" else "Masaüstü", {
                    desktop = !desktop
                    tabs.forEach { applyUa(it.web) }
                    web.reload()
                })
            )
            .item(R.drawable.ic_search, "Sayfada bul") { showFind() }
            .item(R.drawable.ic_incognito, "Gizli sekme aç") { newTab(null, incognito = true) }
            .item(R.drawable.ic_play, "Video linkleri", "${synchronized(tab.media) { tab.media.size }} link bulundu") { showVideoLinks() }
            .item(R.drawable.ic_download, "Sayfayı indir", "HTML kaynağı ya da PDF") { showSavePage() }
            .item(R.drawable.ic_bookmark, "Kayıtlı linkler") { showLibrary(Library.SAVED, "Kayıtlı linkler") }
            .item(R.drawable.ic_history, "Geçmiş") { showLibrary(Library.HISTORY, "Geçmiş") }
            .item(R.drawable.ic_puzzle, "Eklentiler", "${Plugins.all(this).count { it.enabled }} eklenti açık") { showPlugins() }
            .item(R.drawable.ic_play, "Video linkini oynat") { openByLink() }
            .item(R.drawable.ic_shield, "Reklam engelleyici", if (blockerOn) "Açık" else "Kapalı",
                if (blockerOn) GOOD else BAD) { showShield() }
            .item(R.drawable.ic_globe, "Güvenli DNS", SecureDns.name(SecureDns.endpoint(this))) { showDns() }
            .item(R.drawable.ic_lock, "Uygulama kilidi", if (AppLock.enabled(this)) "Açık" else "Kapalı",
                if (AppLock.enabled(this)) GOOD else MUTED) { showAppLock() }
            .item(R.drawable.ic_spark, "Claude bağlantısı", if (prefs.getBoolean("link_on", false)) "Etkin" else "Kapalı") { showClaude() }
            .show()
    }

    private fun showDns() {
        if (!SecureDns.supported()) {
            toast("Android System WebView güncel değil, bu özellik desteklenmiyor")
            return
        }
        val current = SecureDns.endpoint(this)
        val sheet = Sheet(this, "Güvenli DNS",
            "Site adlarını şifreli olarak çözer. VPN değildir: IP adresini gizlemez, her engeli aşmaz.")
        fun option(title: String, sub: String, value: String) {
            val selected = current == value
            sheet.item(R.drawable.ic_globe, if (selected) "✓  $title" else title, sub, if (selected) GOOD else ACCENT) { setDns(value) }
        }
        option("Kapalı", "Telefonun DNS ayarı kullanılır", "")
        option("Cloudflare", "1.1.1.1", SecureDns.CLOUDFLARE)
        option("Google", "8.8.8.8", SecureDns.GOOGLE)
        val custom = current.isNotEmpty() && current != SecureDns.CLOUDFLARE && current != SecureDns.GOOGLE
        sheet.item(R.drawable.ic_edit, if (custom) "✓  Özel sunucu" else "Özel sunucu",
            if (custom) current else "Kendi DoH adresin", if (custom) GOOD else ACCENT) {
            askText("Özel DoH adresi", "https://sunucu/dns-query") { v ->
                if (v.startsWith("https://")) setDns(v) else toast("Adres https:// ile başlamalı")
            }
        }
        sheet.show()
    }

    private fun setDns(endpoint: String) {
        SecureDns.save(this, endpoint)
        SecureDns.apply(applicationContext) {
            web.reload()
            if (endpoint.isEmpty()) toast("Güvenli DNS kapatıldı")
        }
        if (endpoint.isEmpty()) return
        // Sunucuya ulaşılabildiği denenir; ulaşılamazsa sayfalar açılmaz.
        Thread {
            val message = try {
                DohResolver(endpoint).resolve("example.com")
                "Güvenli DNS çalışıyor"
            } catch (e: Exception) {
                "DNS sunucusuna ulaşılamadı. Başka sunucu seç ya da kapat."
            }
            main.post { toast(message) }
        }.start()
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("link", text))
        toast("Kopyalandı")
    }

    /** Ağ trafiğinden yakalanan video linkleri (gömülü oynatıcılardan gelenler dahil). */
    private fun showVideoLinks() {
        val found = synchronized(tab.media) { tab.media.entries.map { it.key to it.value } }
        if (found.isEmpty()) return toast("Link bulunamadı. Sayfadaki videoyu başlatıp tekrar bak.")
        val sheet = Sheet(this, "Video linkleri", "${found.size} link. İşlem için birine dokun.")
        if (found.size > 1) sheet.item(R.drawable.ic_share, "Tümünü kopyala") { copy(found.joinToString("\n") { it.first }) }
        found.forEach { (address, media) ->
            sheet.item(R.drawable.ic_play, Uri.parse(address).lastPathSegment ?: "video", address) {
                Sheet(this, "Video linki", address)
                    .item(R.drawable.ic_play, "Kendi oynatıcında aç") { openPlayer(address, media.referer, media.origin) }
                    .item(R.drawable.ic_bookmark, "Linki kopyala") { copy(address) }
                    .item(R.drawable.ic_share, "Paylaş") { share(address) }
                    .show()
            }
        }
        sheet.show()
    }

    private fun showSavePage() {
        if (!tab.url.startsWith("http")) return toast("Önce bir sayfa aç")
        Sheet(this, "Sayfayı indir", tab.title.ifBlank { tab.url })
            .item(R.drawable.ic_download, "HTML kaynağı olarak", "Sayfanın şu anki kodu (.html)") { saveSource() }
            .item(R.drawable.ic_download, "PDF olarak", "Açılan ekranda \"PDF olarak kaydet\" seç") { savePdf() }
            .show()
    }

    private fun fileName(): String =
        tab.title.ifBlank { tab.pageHost }.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().take(60).ifEmpty { "sayfa" }

    private fun saveSource() {
        val name = fileName()
        web.evaluateJavascript(
            "(function(){var d=document.doctype;return (d?new XMLSerializer().serializeToString(d)+'\\n':'')+document.documentElement.outerHTML})()"
        ) { result ->
            val source = JSONTokener(result ?: "null").nextValue() as? String
            if (source == null) toast("Sayfa kaynağı alınamadı")
            else {
                pendingSource = source
                // Kayıt yerini kullanıcı seçer; depolama izni gerekmez.
                val pick = Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/html")
                    .putExtra(Intent.EXTRA_TITLE, "$name.html")
                try {
                    skipNextLock = true
                    startActivityForResult(pick, REQUEST_SOURCE)
                } catch (_: Exception) {
                    toast("Dosya seçici açılamadı")
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SOURCE) return
        val source = pendingSource
        pendingSource = null
        val target = data?.data
        if (resultCode != RESULT_OK || target == null) return
        if (source == null) return toast("Kaydedilemedi, tekrar dene")
        try {
            contentResolver.openOutputStream(target)!!.use { it.write(source.toByteArray()) }
            toast("HTML kaydedildi")
        } catch (e: Exception) {
            toast("Kaydedilemedi: ${e.message}")
        }
    }

    private fun savePdf() {
        val name = fileName()
        try {
            skipNextLock = true
            getSystemService(PrintManager::class.java)
                .print(name, web.createPrintDocumentAdapter(name), PrintAttributes.Builder().build())
        } catch (e: Exception) {
            toast("PDF oluşturulamadı: ${e.message}")
        }
    }

    private fun share(url: String) {
        skipNextLock = true
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url), "Paylaş"))
    }

    private fun showShield() {
        val host = tab.pageHost
        val sheet = Sheet(this, "Reklam engelleyici", "Bu sayfada ${tab.blocked}, bu oturumda ${AdBlock.total.get()} engelleme")
        sheet.item(R.drawable.ic_power, if (AdBlock.enabled) "Engelleyiciyi kapat" else "Engelleyiciyi aç", "Tüm siteler için",
            if (AdBlock.enabled) BAD else GOOD) {
            AdBlock.setEnabled(this, !AdBlock.enabled)
            web.reload()
        }
        if (host.isNotEmpty()) {
            val allowed = AdBlock.isSiteAllowed(host)
            sheet.item(R.drawable.ic_shield, if (allowed) "Bu sitede korumayı aç" else "Bu sitede korumayı kapat", host) {
                AdBlock.toggleSite(this, host)
                web.reload()
            }
        }
        sheet.item(R.drawable.ic_refresh, "Filtre listelerini güncelle", "Güncel kuralları indirir") { updateLists(true) }
        sheet.show()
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

    /** Yazısız, yan yana iki büyük ikon düğmesi (yeni sekme / gizli sekme). */
    private fun iconTileRow(vararg items: Pair<Int, () -> Unit>): View {
        val row = LinearLayout(this)
        items.forEachIndexed { i, (res, onClick) ->
            val tile = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                background = rounded(CARD, 16)
                setPadding(0, dp(16), 0, dp(16))
                setOnClickListener { onClick() }
            }
            tile.addView(ImageView(this).apply {
                setImageResource(res)
                imageTintList = ColorStateList.valueOf(INK)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }, LinearLayout.LayoutParams(dp(26), dp(26)))
            row.addView(tile, LinearLayout.LayoutParams(0, dp(56), 1f).apply { if (i > 0) marginStart = dp(10) })
        }
        return row
    }

    /** İkon + iki satırlık etiket; yan yana eşit genişlikte kutular (ör. Eklentiler ekranının üst satırı). */
    private fun labeledTileRow(vararg items: Triple<Int, String, () -> Unit>): View {
        val row = LinearLayout(this)
        items.forEachIndexed { i, (res, text, onClick) ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = rounded(CARD, 16)
                setPadding(dp(6), dp(14), dp(6), dp(12))
                setOnClickListener { onClick() }
            }
            tile.addView(ImageView(this).apply {
                setImageResource(res)
                imageTintList = ColorStateList.valueOf(INK)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { bottomMargin = dp(8) })
            tile.addView(label(text, 12.5f).apply { gravity = Gravity.CENTER })
            row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(10) })
        }
        return row
    }

    private fun showTabs() {
        val (dialog, list) = sheet("Sekmeler")
        fun render() {
            list.removeAllViews()
            list.addView(
                iconTileRow(
                    R.drawable.ic_plus to { newTab(null); dialog.dismiss() },
                    R.drawable.ic_incognito to { newTab(null, incognito = true); dialog.dismiss() }
                ),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
            )
            tabs.forEachIndexed { i, t ->
                val base = if (t.url.startsWith("http")) t.title.ifBlank { t.url } else "Yeni sekme"
                val name = (if (i == active) "● " else "") + (if (t.incognito) "🕶 " else "") + base
                list.addView(row(name, if (t.url.startsWith("http")) t.url else "", "✕",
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
            list.addView(
                labeledTileRow(
                    Triple(R.drawable.ic_store, "Hazır\nEklentiler") { showGallery() },
                    Triple(R.drawable.ic_plus, "Eklenti\nYaz / Ekle") { editPlugin(PLUGIN_TEMPLATE) { render() } },
                    Triple(R.drawable.ic_download, "Linkten\nEkle") { installFromLink { render() } }
                ),
                LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
            )
            Plugins.all(this).forEach { p ->
                val card = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    background = rounded(CARD, 14)
                    setPadding(dp(14), dp(12), dp(10), dp(12))
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
                    setOnClickListener {
                        Sheet(this@MainActivity, p.name, p.description)
                            .item(R.drawable.ic_edit, "Kodu gör / düzenle") { editPlugin(p.code) { render() } }
                            .item(R.drawable.ic_trash, "Sil", tint = BAD) {
                                confirm("${p.name} silinsin mi?") { Plugins.delete(this@MainActivity, p.id); render() }
                            }
                            .show()
                    }
                }
                val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                texts.addView(label(p.name, 15f))
                texts.addView(label(p.description + "\n" + p.matches.joinToString(", "), 12f, MUTED).apply { maxLines = 3 })
                card.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                card.addView(Switch(this).apply {
                    isChecked = p.enabled
                    setOnCheckedChangeListener { _, checked ->
                        Plugins.setEnabled(this@MainActivity, p.id, checked)
                        toast("Sayfayı yenileyince uygulanır")
                        main.post { render() }
                    }
                })
                list.addView(card)
            }
        }
        render()
    }

    private fun editPlugin(code: String, done: () -> Unit) {
        val sheet = Sheet(this, "Eklenti kodu", "Yalnızca okuyup güvendiğin kodu kaydet")
        val box = sheet.input("// ==UserScript==", code, code = true)
        sheet.buttons("Kaydet ve aç") {
            try {
                Plugins.save(this, box.text.toString(), true)
                done()
            } catch (e: Exception) {
                toast(e.message ?: "Kaydedilemedi")
                editPlugin(box.text.toString(), done)
            }
        }.show()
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
        val sheet = Sheet(this, title)
        val box = sheet.input(hint)
        sheet.buttons("Tamam") { ok(box.text.toString().trim()) }.show()
    }

    private fun confirm(message: String, ok: () -> Unit) {
        Sheet(this, "Emin misin?", message).buttons("Evet", onPrimary = ok).show()
    }

    // ---------- Uygulama kilidi ----------

    private fun showAppLock() {
        val hasPin = AppLock.hasPin(this)
        val on = AppLock.enabled(this)
        val sheet = Sheet(this, "Uygulama kilidi", "Uygulama arka plandan dönünce PIN sorulur.")
        sheet.item(R.drawable.ic_lock, if (!hasPin) "PIN belirle" else if (on) "Kilidi kapat" else "Kilidi aç",
            if (hasPin) "PIN kayıtlı" else "Henüz PIN yok", if (on) GOOD else ACCENT) {
            when {
                !hasPin -> setupPin()
                on -> { AppLock.setEnabled(this, false); toast("Kilit kapatıldı") }
                else -> { AppLock.setEnabled(this, true); toast("Kilit açıldı") }
            }
        }
        if (hasPin) {
            sheet.item(R.drawable.ic_edit, "PIN değiştir") { setupPin() }
            sheet.item(R.drawable.ic_trash, "PIN'i kaldır", tint = BAD) {
                confirm("PIN silinsin ve kilit kapansın mı?") { AppLock.clear(this); toast("Kilit kaldırıldı") }
            }
        }
        sheet.show()
    }

    private fun setupPin() {
        val sheet = Sheet(this, "PIN belirle", "4-6 haneli rakam, uygulamayı açmak için kullanılır")
        val box = sheet.input("PIN")
        box.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        sheet.buttons("Kaydet") {
            val v = box.text.toString()
            if (v.length !in 4..6 || !v.all { it.isDigit() }) {
                toast("4-6 haneli rakam gir")
                setupPin()
            } else {
                AppLock.setPin(this, v)
                toast("Kilit kuruldu")
            }
        }.show()
    }

    /** Dekoru kaplayan tam ekran kilit katmanı; uygulamanın kendi ekranları (PlayerActivity, yazdırma, dosya seçici vb.) için önceden skipNextLock=true verilir. */
    private fun showLockScreen() {
        if (lockView != null) return
        val box = FrameLayout(this).apply { setBackgroundColor(BG) }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
        }
        panel.addView(label("🔒", 40f).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(8)) })
        panel.addView(label("Black Browser kilitli", 16f).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(20)) })
        val err = label("", 13f, BAD).apply { gravity = Gravity.CENTER }
        val pin = EditText(this).apply {
            hint = "PIN"
            setHintTextColor(MUTED)
            setTextColor(INK)
            textSize = 18f
            gravity = Gravity.CENTER
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            background = rounded(CARD, 14, LINE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        fun tryUnlock() {
            if (AppLock.check(this, pin.text.toString())) {
                locked = false
                (window.decorView as ViewGroup).removeView(lockView)
                lockView = null
            } else {
                err.text = "Yanlış PIN"
                pin.text.clear()
            }
        }
        pin.setOnEditorActionListener { _, _, _ -> tryUnlock(); true }
        panel.addView(pin, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        panel.addView(err, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        panel.addView(label("Aç", 16f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = rounded(ACCENT, 24)
            setPadding(0, dp(14), 0, dp(14))
            setOnClickListener { tryUnlock() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        box.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        lockView = box
        (window.decorView as ViewGroup).addView(box, ViewGroup.LayoutParams(-1, -1))
    }

    // ---------- Eklenti galerisi ----------

    private fun showGallery() {
        val (_, list) = sheet("Eklenti galerisi")
        list.addView(label("Yükleniyor…", 13f, MUTED))
        Thread {
            try {
                val url = "https://raw.githubusercontent.com/darknesslord19/Black-browser/main/plugins/manifest.json"
                val con = URL(url).openConnection() as HttpURLConnection
                con.connectTimeout = 15000
                con.readTimeout = 20000
                if (con.responseCode != 200) throw Exception("HTTP ${con.responseCode}")
                val text = con.inputStream.bufferedReader().use { it.readText() }
                val arr = JSONArray(text)
                main.post {
                    list.removeAllViews()
                    if (arr.length() == 0) list.addView(label("Galeri boş", 13f, MUTED))
                    val installed = Plugins.all(this).map { it.name }.toSet()
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val name = o.getString("name")
                        val file = o.getString("file")
                        val already = name in installed
                        list.addView(row(name, o.optString("description"), if (already) "✓" else "⇩", {
                            if (!already) installGalleryItem(file) { showGallery() }
                        }) {
                            installGalleryItem(file) { showGallery() }
                        })
                    }
                }
            } catch (e: Exception) {
                main.post {
                    list.removeAllViews()
                    list.addView(label("Yüklenemedi: ${e.message}", 13f, BAD))
                }
            }
        }.start()
    }

    /** İndirilen kod kurulmadan önce editPlugin ile gösterilir, kullanıcı onaylamadan kaydedilmez. */
    private fun installGalleryItem(file: String, done: () -> Unit) {
        Thread {
            try {
                val url = "https://raw.githubusercontent.com/darknesslord19/Black-browser/main/plugins/$file"
                val con = URL(url).openConnection() as HttpURLConnection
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

    // ---------- Claude bağlantısı ----------

    private fun showClaude() {
        val sheet = Sheet(this, "Claude bağlantısı",
            "Bağlıyken Claude sekmeleri görür, tıklar, yazar, kod çalıştırır ve eklenti ekler. Adresi kimseyle paylaşma.")
        val box = sheet.input("https://sunucun.onrender.com/mcp/ANAHTAR", prefs.getString("link", "") ?: "")
        sheet.buttons("Bağlan", "Bağlantıyı kes", {
            prefs.edit().putBoolean("link_on", false).apply()
            startLink()
        }) {
            val v = box.text.toString().trim()
            if (ClaudeLink.parse(v) == null) toast("Adres https://…/mcp/ANAHTAR biçiminde olmalı")
            else {
                prefs.edit().putString("link", v).putBoolean("link_on", true).apply()
                if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                startLink()
            }
        }.show()
    }

    /** Bağlantı açıkken telefon pili uygulamayı arka planda uyutursa bağlantı sessizce kopar. */
    private fun askBatteryExemption() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            if (pm.isIgnoringBatteryOptimizations(packageName) || prefs.getBoolean("bat_asked", false)) return
            prefs.edit().putBoolean("bat_asked", true).apply()
            skipNextLock = true
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (_: Exception) { }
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
        askBatteryExemption()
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
            "history_list" -> ok(ui {
                val list = JSONArray()
                Library.list(this, Library.HISTORY).take(a.optInt("max", 100)).forEach {
                    list.put(JSONObject().put("title", it.title).put("url", it.url).put("time", it.time))
                }
                list
            })
            "history_clear" -> {
                // Telefonda ☰ > Geçmiş'ten de görülebilir; gizli bir iz bırakmaz.
                ui { Library.clear(this, Library.HISTORY); toast("Claude geçmişi temizledi") }
                ok("Geçmiş temizlendi")
            }
            "saved_list" -> ok(ui {
                val list = JSONArray()
                Library.list(this, Library.SAVED).take(a.optInt("max", 200)).forEach {
                    list.put(JSONObject().put("title", it.title).put("url", it.url))
                }
                list
            })
            "saved_add" -> {
                val url = a.getString("url")
                require(url.startsWith("http://") || url.startsWith("https://")) { "Yalnızca http/https" }
                ui {
                    Library.add(this, Library.SAVED, a.optString("title").ifBlank { url }, url)
                    toast("Claude bir link kaydetti")
                }
                ok("Kaydedildi")
            }
            "saved_remove" -> {
                val url = a.getString("url")
                ui { Library.remove(this, Library.SAVED, url) }
                ok("Kaldırıldı")
            }
            else -> JSONObject().put("ok", false).put("error", "Bilinmeyen komut: $action")
        }
    }

    companion object {
        private const val REQUEST_SOURCE = 41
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
