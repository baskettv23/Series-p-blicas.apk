package com.seriesbiblicas.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        fun start(ctx: Context, url: String, referer: String?, title: String?) {
            ctx.startActivity(
                Intent(ctx, PlayerActivity::class.java)
                    .putExtra("url", url)
                    .putExtra("referer", referer)
                    .putExtra("title", title)
            )
        }
    }

    private lateinit var playerView: PlayerView
    private lateinit var loading: ProgressBar
    private lateinit var status: TextView
    private lateinit var btnWeb: Button
    private lateinit var topBar: View
    private lateinit var qualityBtn: TextView
    private lateinit var sniffer: WebView

    private var player: ExoPlayer? = null
    private var streams: List<Stream> = emptyList()
    private var current = 0
    private var sniffed = false
    @Volatile private var sniffDone = false
    private var snifferUa = Resolver.UA

    private lateinit var srcUrl: String
    private var referer: String? = null
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences("resume", MODE_PRIVATE) }

    private val sniffTimeout = Runnable {
        if (!sniffDone) {
            sniffDone = true
            sniffer.stopLoading()
            fail()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)
        srcUrl = Resolver.normalize(intent.getStringExtra("url") ?: run { finish(); return })
        referer = intent.getStringExtra("referer")

        playerView = findViewById(R.id.playerView)
        loading = findViewById(R.id.loading)
        status = findViewById(R.id.status)
        btnWeb = findViewById(R.id.btnWeb)
        topBar = findViewById(R.id.topBar)
        qualityBtn = findViewById(R.id.quality)
        sniffer = findViewById(R.id.sniffer)
        findViewById<TextView>(R.id.title).text = intent.getStringExtra("title") ?: ""
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        qualityBtn.setOnClickListener { chooseQuality() }
        btnWeb.setOnClickListener { openWeb() }
        playerView.keepScreenOn = true
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            topBar.visibility = v
        })
        hideSystemUi()

        // YouTube no permite ExoPlayer: se abre en el reproductor web interno (sin navegador)
        if (VideoHosts.isYoutube(srcUrl)) {
            openWeb(); finish(); return
        }

        setStatus("Buscando video…")
        lifecycleScope.launch {
            val found = Resolver.resolve(srcUrl, referer)
            if (isFinishing || isDestroyed) return@launch
            if (found.isEmpty()) sniff() else {
                streams = found
                play(0, savedPosition())
            }
        }
    }

    private fun setStatus(text: String?) {
        status.text = text ?: ""
        status.visibility = if (text == null) View.GONE else View.VISIBLE
        if (text != null) loading.visibility = View.VISIBLE
    }

    private fun play(index: Int, position: Long) {
        current = index
        val s = streams[index]
        qualityBtn.visibility = if (streams.size > 1) View.VISIBLE else View.GONE
        qualityBtn.text = "⚙ ${s.label}"

        val headers = s.headers.toMutableMap()
        val ua = headers.remove("User-Agent") ?: Resolver.UA
        val dataSource = DefaultHttpDataSource.Factory()
            .setUserAgent(ua)
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(20000)
            .setReadTimeoutMs(30000)
        val itemBuilder = MediaItem.Builder().setUri(s.url)
        if (s.hls) itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
        val source = DefaultMediaSourceFactory(dataSource).createMediaSource(itemBuilder.build())

        val p = player ?: ExoPlayer.Builder(this).build().also {
            player = it
            playerView.player = it
            it.addListener(listener)
        }
        p.setMediaSource(source, position)
        p.prepare()
        p.playWhenReady = true
        setStatus(null)
        loading.visibility = View.VISIBLE
        playerView.requestFocus()
    }

    private val listener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            loading.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
            if (state == Player.STATE_ENDED) prefs.edit().remove(srcUrl).apply()
        }

        override fun onPlayerError(error: PlaybackException) {
            val pos = player?.currentPosition ?: 0L
            when {
                current + 1 < streams.size -> {
                    setStatus("Probando otra calidad…")
                    play(current + 1, pos)
                }
                !sniffed -> sniff()
                else -> fail()
            }
        }
    }

    /** Plan B: abre el reproductor incrustado en un WebView oculto y captura el enlace .m3u8/.mp4 real. */
    @SuppressLint("SetJavaScriptEnabled")
    private fun sniff() {
        sniffed = true
        sniffDone = false
        player?.stop()
        setStatus("Extrayendo video…")
        val target = srcUrl.replace("ok.ru/video/", "ok.ru/videoembed/")
        with(sniffer.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
        }
        snifferUa = sniffer.settings.userAgentString ?: Resolver.UA
        CookieManager.getInstance().setAcceptThirdPartyCookies(sniffer, true)

        sniffer.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url.toString()
                if (AdBlock.isAd(u)) return AdBlock.empty()
                val p = u.lowercase().substringBefore('?')
                if (!sniffDone && (u.lowercase().contains(".m3u8") || p.endsWith(".mp4"))) {
                    sniffDone = true
                    val hdr = HashMap<String, String>()
                    request.requestHeaders?.forEach { (k, v) ->
                        when (k.lowercase()) {
                            "referer" -> hdr["Referer"] = v
                            "origin" -> hdr["Origin"] = v
                        }
                    }
                    if (!hdr.containsKey("Referer")) hdr["Referer"] = target
                    hdr["User-Agent"] = snifferUa
                    CookieManager.getInstance().getCookie(u)?.let { hdr["Cookie"] = it }
                    handler.post { onSniffed(u, hdr) }
                    return AdBlock.empty()
                }
                return null
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                AdBlock.isAd(request.url.toString()) || !request.isForMainFrame

            override fun onPageFinished(view: WebView, url: String) {
                autoPlayInSniffer(0)
            }
        }
        sniffer.loadUrl(target, mapOf("Referer" to (referer ?: MainActivity.HOME)))
        handler.removeCallbacks(sniffTimeout)
        handler.postDelayed(sniffTimeout, 30000)
    }

    private fun autoPlayInSniffer(attempt: Int) {
        if (sniffDone || attempt > 8 || isDestroyed) return
        sniffer.evaluateJavascript(
            "(function(){var v=document.querySelector('video');if(v){v.muted=true;try{v.play()}catch(e){}}" +
                    "var b=document.querySelector('.vjs-big-play-button,.jw-icon-display,.plyr__control--overlaid,.html5-vpl_panel_play,[class*=play-button],[class*=playButton],button[aria-label*=lay]');" +
                    "if(b)b.click();})()", null
        )
        handler.postDelayed({ autoPlayInSniffer(attempt + 1) }, 2000)
    }

    private fun onSniffed(url: String, headers: Map<String, String>) {
        handler.removeCallbacks(sniffTimeout)
        sniffer.stopLoading()
        sniffer.loadUrl("about:blank")
        streams = listOf(Stream("Auto", url, headers, Resolver.isHls(url)))
        play(0, savedPosition())
    }

    private fun fail() {
        loading.visibility = View.GONE
        status.text = "No se pudo reproducir este video con ExoPlayer."
        status.visibility = View.VISIBLE
        btnWeb.visibility = View.VISIBLE
        btnWeb.requestFocus()
    }

    private fun openWeb() {
        startActivity(
            Intent(this, WebPlayerActivity::class.java)
                .putExtra("url", srcUrl)
                .putExtra("referer", referer)
        )
    }

    private fun chooseQuality() {
        if (streams.size < 2) return
        AlertDialog.Builder(this)
            .setTitle("Calidad")
            .setItems(streams.map { it.label }.toTypedArray()) { _, i -> play(i, player?.currentPosition ?: 0L) }
            .show()
    }

    private fun savedPosition(): Long = prefs.getLong(srcUrl, 0L)

    private fun savePosition() {
        val p = player ?: return
        val d = p.duration
        val pos = p.currentPosition
        if (d > 0 && pos > 10_000 && pos < d - 30_000) prefs.edit().putLong(srcUrl, pos).apply()
    }

    private fun hideSystemUi() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).let {
            it.hide(WindowInsetsCompat.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    override fun onPause() {
        super.onPause()
        savePosition()
        player?.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        if (::sniffer.isInitialized) sniffer.destroy()
        super.onDestroy()
    }
}
