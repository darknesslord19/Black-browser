package app.black.browser

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

/** Film oynatıcı: HLS, DASH, MP4/MKV/WebM; kaldığın yerden devam, altyazı, hız, PiP. */
class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var tools: LinearLayout
    private var resumeKey = ""
    private var position = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val url = intent.getStringExtra("url") ?: return finish()
        val page = intent.getStringExtra("page") ?: ""
        resumeKey = url.substringBefore('?') + "|" + page
        position = savedInstanceState?.getLong("pos")
            ?: getSharedPreferences("resume", MODE_PRIVATE).getLong(resumeKey, 0L)

        view = PlayerView(this).apply {
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            setBackgroundColor(Color.BLACK)
        }

        // Çift dokunma: sol yarı 10 sn geri, sağ yarı 10 sn ileri.
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (view.isControllerFullyVisible) view.hideController() else view.showController()
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val p = player ?: return true
                val forward = e.x > view.width / 2
                p.seekTo((p.currentPosition + if (forward) 10_000 else -10_000).coerceAtLeast(0))
                Toast.makeText(this@PlayerActivity, if (forward) "+10 sn" else "-10 sn", Toast.LENGTH_SHORT).show()
                return true
            }
        })
        view.setOnTouchListener { _, e -> gestures.onTouchEvent(e); true }

        tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        var mode = 0
        val modes = listOf(
            "Sığdır" to AspectRatioFrameLayout.RESIZE_MODE_FIT,
            "Doldur" to AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            "Uzat" to AspectRatioFrameLayout.RESIZE_MODE_FILL
        )
        tools.addView(chip("Sığdır") { b ->
            mode = (mode + 1) % modes.size
            b.text = modes[mode].first
            view.resizeMode = modes[mode].second
        })
        if (canPip()) tools.addView(chip("PiP") { enterPip() })
        tools.addView(chip("Kapat") { finish() })

        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { tools.visibility = it })

        val root = FrameLayout(this)
        root.addView(view)
        root.addView(tools, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        setContentView(root)
        hideSystemUi()
        start(url, page)
    }

    private fun chip(label: String, onClick: (TextView) -> Unit) = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        setBackgroundColor(0x88000000.toInt())
        val d = resources.displayMetrics.density.toInt().coerceAtLeast(1)
        setPadding(14 * d, 10 * d, 14 * d, 10 * d)
        setOnClickListener { onClick(this) }
    }

    private fun start(url: String, page: String) {
        val headers = HashMap<String, String>()
        intent.getStringExtra("referer")?.takeIf { it.startsWith("http") }?.let { headers["Referer"] = it }
        intent.getStringExtra("origin")?.let { headers["Origin"] = it }

        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(headers)
        intent.getStringExtra("ua")?.let { http.setUserAgent(it) }

        // Çerezler her isteğe kendi adresine göre eklenir; başka sunucuya sızmaz.
        val withCookies = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, http)) { spec: DataSpec ->
            val cookie = CookieManager.getInstance().getCookie(spec.uri.toString())
            if (cookie == null) spec else spec.withAdditionalHeaders(mapOf("Cookie" to cookie))
        }

        val item = MediaItem.Builder().setUri(url)
        val path = (Uri.parse(url).path ?: "").lowercase()
        if (path.contains(".m3u8")) item.setMimeType(MimeTypes.APPLICATION_M3U8)
        else if (path.contains(".mpd")) item.setMimeType(MimeTypes.APPLICATION_MPD)

        val subs = intent.getStringArrayListExtra("subs") ?: arrayListOf<String>()
        item.setSubtitleConfigurations(subs.mapIndexed { i, s ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s))
                .setMimeType(if (s.substringBefore('?').lowercase().endsWith(".srt")) MimeTypes.APPLICATION_SUBRIP else MimeTypes.TEXT_VTT)
                .setLabel("Altyazı ${i + 1}")
                .setSelectionFlags(if (i == 0) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        })

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(withCookies))
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build().also { p ->
                view.player = p
                p.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        Toast.makeText(this@PlayerActivity, "Oynatılamadı: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
                    }
                })
                p.setMediaItem(item.build(), position)
                p.prepare()
                p.playWhenReady = true
            }
    }

    private fun savePosition() {
        val p = player ?: return
        val duration = p.duration
        position = p.currentPosition
        // Canlı yayında ya da film bitmek üzereyken kayıt tutulmaz.
        val keep = !p.isCurrentMediaItemLive && position > 5000 && (duration == C.TIME_UNSET || position < duration * 0.95)
        val e = getSharedPreferences("resume", MODE_PRIVATE).edit()
        if (keep) e.putLong(resumeKey, position) else e.remove(resumeKey)
        e.apply()
    }

    private fun canPip() = Build.VERSION.SDK_INT >= 26 &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun enterPip() {
        if (Build.VERSION.SDK_INT >= 26 && canPip()) {
            view.hideController()
            enterPictureInPictureMode(PictureInPictureParams.Builder().build())
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (player?.isPlaying == true) enterPip()
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(inPip, newConfig)
        view.useController = !inPip
        if (inPip) tools.visibility = View.GONE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("pos", player?.currentPosition ?: position)
    }

    override fun onStop() {
        savePosition()
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    @Suppress("DEPRECATION")
    private fun hideSystemUi() {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
    }
}
