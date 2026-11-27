package app.black.browser

import android.content.Context
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/** Güvenli DNS: WebView'i ve uygulamanın kendi isteklerini (oynatıcı dahil) yerel DNS proxy'sine yönlendirir. */
object SecureDns {
    const val CLOUDFLARE = "https://1.1.1.1/dns-query"
    const val GOOGLE = "https://8.8.8.8/dns-query"

    private val proxy = DnsProxy()
    private var systemSelector: ProxySelector? = null

    fun supported() = WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)

    fun endpoint(c: Context): String = c.getSharedPreferences("dns", Context.MODE_PRIVATE).getString("endpoint", "") ?: ""

    fun save(c: Context, endpoint: String) {
        c.getSharedPreferences("dns", Context.MODE_PRIVATE).edit().putString("endpoint", endpoint).apply()
    }

    fun name(endpoint: String) = when (endpoint) {
        "" -> "Kapalı"
        CLOUDFLARE -> "Cloudflare"
        GOOGLE -> "Google"
        else -> "Özel sunucu"
    }

    /** Kayıtlı ayarı uygular; WebView hazır olunca [done] çağrılır. */
    fun apply(c: Context, done: () -> Unit) {
        if (!supported()) return done()
        val endpoint = endpoint(c)
        val executor = c.mainExecutorCompat()
        val ready = Runnable { done() }
        if (endpoint.isEmpty()) {
            systemSelector?.let { ProxySelector.setDefault(it) }
            systemSelector = null
            proxy.resolver = null
            ProxyController.getInstance().clearProxyOverride(executor, ready)
            return
        }
        proxy.resolver = DohResolver(endpoint)
        val port = proxy.start()
        if (systemSelector == null) systemSelector = ProxySelector.getDefault()
        val local = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> =
                if (uri?.scheme == "http" || uri?.scheme == "https") local else listOf(Proxy.NO_PROXY)

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {}
        })
        ProxyController.getInstance().setProxyOverride(
            ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").build(), executor, ready
        )
    }

    private fun Context.mainExecutorCompat(): java.util.concurrent.Executor {
        val handler = android.os.Handler(mainLooper)
        return java.util.concurrent.Executor { handler.post(it) }
    }
}
