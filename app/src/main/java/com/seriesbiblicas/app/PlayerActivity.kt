package com.seriesbiblicas.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.app.Activity
import android.view.KeyEvent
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
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlayerActivity : AppCompatActivity() {

    companion object {
        fun intent(
            ctx: Context, url: String, page: String, title: String, image: String,
            season: String, episode: String
        ): Intent = Intent(ctx, PlayerActivity::class.java)
            .putExtra("url", url)
            .putExtra("referer", page)
            .putExtra("title", title)
            .putExtra("image", image)
            .putExtra("season", season)
            .putExtra("episode", episode)

        private val SPEEDS = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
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
    private var seriesTitle = ""
    private var image = ""
    private var season = ""
    private var episode = ""
    private var speedIndex = 2
    private var resizeIndex = 0
    private var countdown = 0
    private lateinit var seekInfo: TextView
    private lateinit var nextBox: View
    private lateinit var nextText: TextView

    private val hasNext get() = episode.toIntOrNull() != null && !referer.isNullOrBlank()

    private val periodicSave = object : Runnable {
        override fun run() {
            savePosition()
            handler.postDelayed(this, 15_000)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (countdown <= 0) { goNext(); return }
            nextText.text = "Siguiente episodio (${nextLabel()}) en $countdown…"
            countdown--
            handler.postDelayed(this, 1000)
        }
    }

    private val hideSeek = Runnable { seekInfo.visibility = View.GONE }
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
        seriesTitle = intent.getStringExtra("title") ?: ""
        image = intent.getStringExtra("image") ?: ""
        season = intent.getStringExtra("season") ?: ""
        episode = intent.getStringExtra("episode") ?: ""

        playerView = findViewById(R.id.playerView)
        loading = findViewById(R.id.loading)
        status = findViewById(R.id.status)
        btnWeb = findViewById(R.id.btnWeb)
        topBar = findViewById(R.id.topBar)
        qualityBtn = findViewById(R.id.quality)
        sniffer = findViewById(R.id.sniffer)
        seekInfo = findViewById(R.id.seekInfo)
        nextBox = findViewById(R.id.nextBox)
        nextText = findViewById(R.id.nextText)
        val label = listOfNotNull(
            season.takeIf { it.isNotBlank() }?.let { "Temporada $it" },
            episode.takeIf { it.isNotBlank() }?.let { "Episodio $it" }
        ).joinToString(" · ")
        findViewById<TextView>(R.id.title).text = if (label.isBlank()) seriesTitle else "$seriesTitle  ·  $label"

        val btnNext = findViewById<TextView>(R.id.btnNext)
        if (hasNext) btnNext.visibility = View.VISIBLE
        btnNext.setOnClickListener { goNext() }
        val btnSpeed = findViewById<TextView>(R.id.btnSpeed)
        btnSpeed.setOnClickListener { chooseSpeed(btnSpeed) }
        val btnResize = findViewById<TextView>(R.id.btnResize)
        btnResize.setOnClickListener { cycleResize(btnResize) }
        findViewById<View>(R.id.nextNow).setOnClickListener { goNext() }
        findViewById<View>(R.id.nextCancel).setOnClickListener {
            handler.removeCallbacks(tick); nextBox.visibility = View.GONE; playerView.showController()
        }
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        qualityBtn.setOnClickListener { chooseQuality() }
        btnWeb.setOnClickListener { openWeb() }
        playerView.keepScreenOn = true
        playerView.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v ->
            topBar.visibility = v
            if (v == View.VISIBLE && currentFocus?.let { it === playerView || it.parent === topBar } != false) focusPlayPause()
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

        val p = player ?: ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build().also {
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
            if (state == Player.STATE_ENDED) {
                prefs.edit().remove(srcUrl).apply()
                Store.removeProgress(this@PlayerActivity, referer?.takeIf { it.isNotBlank() } ?: srcUrl)
                if (hasNext) showNextCountdown()
            }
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
        if (d > 0 && pos > 10_000 && pos < d - 30_000) {
            prefs.edit().putLong(srcUrl, pos).apply()
            Store.saveProgress(
                this, WatchEntry(
                    referer ?: "", seriesTitle, image, season, episode, srcUrl, pos, d, System.currentTimeMillis()
                )
            )
        }
    }

    // ---------- Siguiente episodio ----------

    private fun nextLabel() = "E${(episode.toIntOrNull() ?: 0) + 1}"

    private fun showNextCountdown() {
        countdown = 10
        nextBox.visibility = View.VISIBLE
        playerView.hideController()
        findViewById<View>(R.id.nextNow).requestFocus()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun goNext() {
        handler.removeCallbacks(tick)
        savePosition()
        setResult(
            Activity.RESULT_OK, Intent()
                .putExtra("next", true)
                .putExtra("page", referer)
                .putExtra("season", season)
                .putExtra("episode", episode)
        )
        finish()
    }

    // ---------- Velocidad, tamaño de imagen y adelantar/retroceder ----------

    private fun chooseSpeed(btn: TextView) {
        val labels = SPEEDS.map { if (it == 1f) "Normal (1x)" else "${it}x" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Velocidad")
            .setSingleChoiceItems(labels, speedIndex) { d, i ->
                speedIndex = i
                player?.setPlaybackSpeed(SPEEDS[i])
                btn.text = if (SPEEDS[i] == 1f) "1x" else "${SPEEDS[i]}x"
                d.dismiss()
            }.show()
    }

    private fun cycleResize(btn: TextView) {
        val modes = listOf(
            AspectRatioFrameLayout.RESIZE_MODE_FIT to "⤢ Ajustar",
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM to "⤢ Zoom",
            AspectRatioFrameLayout.RESIZE_MODE_FILL to "⤢ Estirar"
        )
        resizeIndex = (resizeIndex + 1) % modes.size
        playerView.resizeMode = modes[resizeIndex].first
        btn.text = modes[resizeIndex].second
    }

    private fun seekBy(ms: Long) {
        val p = player ?: return
        val target = (p.currentPosition + ms).coerceAtLeast(0L).let { if (p.duration > 0) it.coerceAtMost(p.duration) else it }
        p.seekTo(target)
        seekInfo.text = (if (ms > 0) "⏩ +${ms / 1000} s   " else "⏪ −${-ms / 1000} s   ") + fmt(target)
        seekInfo.visibility = View.VISIBLE
        handler.removeCallbacks(hideSeek)
        handler.postDelayed(hideSeek, 1200)
    }

    private fun togglePause() {
        val p = player ?: return
        if (p.isPlaying || (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING)) p.pause()
        else {
            if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            p.play()
        }
        showPauseState()
    }

    private fun showPauseState() {
        val p = player ?: return
        seekInfo.text = if (p.playWhenReady) "▶  Reproduciendo" else "⏸  En pausa   " + fmt(p.currentPosition)
        seekInfo.visibility = View.VISIBLE
        handler.removeCallbacks(hideSeek)
        handler.postDelayed(hideSeek, if (p.playWhenReady) 900 else 2500)
    }

    private fun focusPlayPause() {
        playerView.post {
            (playerView.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)
                ?: playerView.findViewById(androidx.media3.ui.R.id.exo_play))?.requestFocus()
        }
    }

    private fun fmt(ms: Long): String {
        val t = ms / 1000
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val p = player
        // Teclas de reproducción del control: siempre pausan / reanudan
        if (p != null && nextBox.visibility != View.VISIBLE) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) togglePause()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (event.action == KeyEvent.ACTION_DOWN) { p.pause(); showPauseState() }
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    if (event.action == KeyEvent.ACTION_DOWN) { p.play(); showPauseState() }
                    return true
                }
            }
        }
        val controllerHidden = !playerView.isControllerFullyVisible && nextBox.visibility != View.VISIBLE
        // OK con los controles ocultos: pausa / reanuda al instante y muestra los controles
        if (controllerHidden && p != null && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                togglePause()
                playerView.showController()
                focusPlayPause()
            }
            return true
        }
        if (controllerHidden && player != null && event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> { seekBy(-10_000); return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { seekBy(10_000); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { seekBy(30_000); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { seekBy(-30_000); return true }
            }
        }
        return super.dispatchKeyEvent(event)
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

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(periodicSave)
        handler.postDelayed(periodicSave, 15_000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(periodicSave)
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
