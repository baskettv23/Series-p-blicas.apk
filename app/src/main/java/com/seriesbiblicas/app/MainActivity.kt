package com.seriesbiblicas.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    companion object {
        const val HOME = "https://seriesbiblicas.net/"
    }

    private lateinit var web: WebView
    private lateinit var progress: ProgressBar
    private val handler = Handler(Looper.getMainLooper())
    private val injectJs by lazy { assets.open("inject.js").bufferedReader().use { it.readText() } }

    @Volatile private var lastTouch = 0L
    @Volatile private var pageUrl: String = HOME
    private var lastLaunch = 0L
    private lateinit var updateBtn: Button
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        web = findViewById(R.id.web)
        progress = findViewById(R.id.progress)
        setupWeb()

        mapOf(
            R.id.navHome to HOME,
            R.id.navSeries to HOME + "series/",
            R.id.navMovies to HOME + "peliculas/",
            R.id.navBible to HOME + "biblia-en-audio/"
        ).forEach { (id, url) -> findViewById<View>(id).setOnClickListener { web.loadUrl(url) } }
        findViewById<View>(R.id.navReload).setOnClickListener { web.reload() }
        updateBtn = findViewById(R.id.navUpdate)
        updateBtn.setOnClickListener { checkUpdates(manual = true) }
        if (savedInstanceState == null) checkUpdates(manual = false)

        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) web.loadUrl(HOME)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (web.canGoBack()) web.goBack() else finish()
            }
        })
    }

    // ---------- Actualizaciones ----------

    private fun checkUpdates(manual: Boolean) {
        if (busy) return
        busy = true
        val checking = if (manual) AlertDialog.Builder(this)
            .setMessage("Buscando actualizaciones…").setCancelable(false).show() else null
        lifecycleScope.launch {
            val rel = Updater.latest()
            checking?.dismiss()
            busy = false
            if (isFinishing) return@launch
            when {
                rel == null -> if (manual) Toast.makeText(this@MainActivity, "No se pudo comprobar. Revisa tu conexión.", Toast.LENGTH_LONG).show()
                rel.build > Updater.currentBuild -> {
                    updateBtn.text = "Actualizar •"
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Nueva versión ${rel.name}")
                        .setMessage("Tienes la versión ${BuildConfig.VERSION_NAME}." +
                                (if (rel.notes.isNotBlank()) "\n\n${rel.notes.take(600)}" else "") +
                                "\n\n¿Descargar e instalar ahora?")
                        .setPositiveButton("Actualizar") { _, _ -> downloadUpdate(rel) }
                        .setNegativeButton("Más tarde", null)
                        .show()
                }
                manual -> AlertDialog.Builder(this@MainActivity)
                    .setMessage("Ya tienes la última versión (${BuildConfig.VERSION_NAME}).")
                    .setPositiveButton("OK", null).show()
            }
        }
    }

    private fun downloadUpdate(rel: Updater.Release) {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val label = TextView(this).apply { text = "0%"; setTextColor(0xFFFFFFFF.toInt()) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            addView(bar); addView(label)
        }
        val dlg = AlertDialog.Builder(this).setTitle("Descargando ${rel.name}…")
            .setView(box).setCancelable(false).show()
        lifecycleScope.launch {
            val file = Updater.download(this@MainActivity, rel.apkUrl) { pct ->
                bar.progress = pct; label.text = "$pct%"
            }
            dlg.dismiss()
            if (file == null) Toast.makeText(this@MainActivity, "Error al descargar la actualización", Toast.LENGTH_LONG).show()
            else Updater.install(this@MainActivity, file)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) markTouch()
        return super.dispatchKeyEvent(event)
    }

    private fun markTouch() {
        lastTouch = SystemClock.elapsedRealtime()
    }

    /** Solo abrimos ExoPlayer solo si el video aparece justo después de que el usuario tocó algo. */
    private fun userInitiated() = SystemClock.elapsedRealtime() - lastTouch < 8000

    private fun absolutize(u: String): String = when {
        u.startsWith("//") -> "https:$u"
        u.startsWith("/") -> "https://seriesbiblicas.net$u"
        else -> u
    }

    private fun launch(raw: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLaunch < 3000) return
        lastLaunch = now
        lastTouch = 0
        val title = web.title?.substringBefore(" – ")?.substringBefore(" - ")
        PlayerActivity.start(this, absolutize(raw), pageUrl, title)
    }

    inner class Bridge {
        @JavascriptInterface
        fun touch() = markTouch()

        @JavascriptInterface
        fun frame(url: String) {
            if (userInitiated() && VideoHosts.isPlayable(absolutize(url))) handler.post { launch(url) }
        }

        @JavascriptInterface
        fun play(url: String?) {
            if (!url.isNullOrBlank()) handler.post { lastLaunch = 0; launch(url) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility", "JavascriptInterface")
    private fun setupWeb() {
        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = true
            loadWithOverviewMode = true
            useWideViewPort = true
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true)
        web.setBackgroundColor(0xFF0B1626.toInt())
        web.addJavascriptInterface(Bridge(), "SB")
        web.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_UP) markTouch()
            false
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                val scheme = request.url.scheme ?: ""
                if (scheme != "http" && scheme != "https") return true
                if (VideoHosts.isPlayable(url)) {
                    launch(url); return true
                }
                if (AdBlock.isAd(url)) return true
                val host = request.url.host ?: ""
                if (host.endsWith("seriesbiblicas.net")) return false
                // Enlaces externos: solo si el usuario los tocó (bloquea redirecciones de anuncios)
                return !request.hasGesture()
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                pageUrl = url
            }

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(injectJs, null)
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val url = request.url.toString()
                if (AdBlock.isAd(url)) return AdBlock.empty()
                if (!request.isForMainFrame && VideoHosts.isPlayable(url)) {
                    // Nunca dejamos que el video cargue dentro de la página: va a ExoPlayer
                    if (userInitiated()) handler.post { launch(url) }
                    return AdBlock.empty()
                }
                return null
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        web.destroy()
        super.onDestroy()
    }
}
