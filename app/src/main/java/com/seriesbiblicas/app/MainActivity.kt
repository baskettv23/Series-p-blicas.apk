package com.seriesbiblicas.app

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.ViewGroup
import android.widget.EditText
import java.net.URLEncoder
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
    private lateinit var updateBtn: TextView
    private var busy = false
    private lateinit var sideMenu: View
    private lateinit var content: ViewGroup
    private var menuOpen = false
    private val isTv by lazy {
        (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
                packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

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
        findViewById<View>(R.id.navSearch).setOnClickListener { askSearch() }
        findViewById<View>(R.id.navMenu).setOnClickListener { if (menuOpen) closeMenu() else openMenu() }
        setupSideMenu()
        updateBtn = findViewById(R.id.sideUpdate)
        if (savedInstanceState == null) checkUpdates(manual = false)

        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) web.loadUrl(HOME)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    menuOpen -> closeMenu()
                    isTv -> openMenu()
                    web.canGoBack() -> web.goBack()
                    else -> finish()
                }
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
                    updateBtn.text = "⬇  Actualizar •"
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

    // ---------- Menú lateral (Google TV) ----------

    private fun setupSideMenu() {
        sideMenu = findViewById(R.id.sideMenu)
        content = findViewById(R.id.content)
        if (isTv) findViewById<View>(R.id.bottomBar).visibility = View.GONE
        else findViewById<TextView>(R.id.sideHint).text = "Toca fuera del menú para cerrarlo"

        fun item(id: Int, action: () -> Unit) =
            findViewById<View>(id).setOnClickListener { closeMenu(); action() }

        item(R.id.sideBack) { if (web.canGoBack()) web.goBack() }
        item(R.id.sideHome) { web.loadUrl(HOME) }
        item(R.id.sideSeries) { web.loadUrl(HOME + "series/") }
        item(R.id.sideMovies) { web.loadUrl(HOME + "peliculas/") }
        item(R.id.sideBible) { web.loadUrl(HOME + "biblia-en-audio/") }
        item(R.id.sideTeach) { web.loadUrl(HOME + "ensenanzas/") }
        item(R.id.sidePraise) { web.loadUrl(HOME + "alabanzas/") }
        item(R.id.sideDevo) { web.loadUrl(HOME + "devocionales/") }
        item(R.id.sideSearch) { askSearch() }
        item(R.id.sideReload) { web.reload() }
        item(R.id.sideUpdate) { checkUpdates(manual = true) }
        item(R.id.sideExit) { finish() }

        if (isTv) Toast.makeText(this, "Pulsa ATRÁS en el control para abrir el menú", Toast.LENGTH_LONG).show()
    }

    private fun openMenu() {
        menuOpen = true
        sideMenu.visibility = View.VISIBLE
        content.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        val back = findViewById<View>(R.id.sideBack)
        back.visibility = if (web.canGoBack()) View.VISIBLE else View.GONE
        (if (web.canGoBack()) back else findViewById(R.id.sideHome)).requestFocus()
    }

    private fun closeMenu() {
        menuOpen = false
        sideMenu.visibility = View.GONE
        content.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        web.requestFocus()
    }

    private fun askSearch() {
        val input = EditText(this).apply { hint = "Nombre de la serie o película"; setSingleLine() }
        AlertDialog.Builder(this)
            .setTitle("Buscar")
            .setView(input)
            .setPositiveButton("Buscar") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) web.loadUrl(HOME + "?s=" + URLEncoder.encode(q, "UTF-8"))
            }
            .setNegativeButton("Cancelar", null)
            .show()
        input.requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode == KeyEvent.KEYCODE_GUIDE) {
            if (event.action == KeyEvent.ACTION_UP) { if (menuOpen) closeMenu() else openMenu() }
            return true
        }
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
            if (menuOpen) {
                if (e.action == MotionEvent.ACTION_UP) closeMenu()
                return@setOnTouchListener true
            }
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

            override fun onPageCommitVisible(view: WebView, url: String) {
                view.evaluateJavascript(injectJs, null)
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
