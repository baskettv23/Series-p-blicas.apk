package com.seriesbiblicas.app

import android.annotation.SuppressLint
import android.app.Activity
import android.app.UiModeManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.URLEncoder

class MainActivity : AppCompatActivity() {

    companion object {
        const val HOME = "https://seriesbiblicas.net/"
    }

    private lateinit var web: WebView
    private lateinit var progress: ProgressBar
    private lateinit var homeScroll: ScrollView
    private lateinit var home: HomeScreen
    private lateinit var profiles: ProfileScreen
    private val kidsMode get() = Profiles.current(this).kids
    private lateinit var sideMenu: View
    private lateinit var content: ViewGroup
    private lateinit var updateBtn: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val injectJs by lazy { assets.open("inject.js").bufferedReader().use { it.readText() } }

    @Volatile private var lastTouch = 0L
    @Volatile private var pageUrl: String = HOME
    private var lastLaunch = 0L
    private var busy = false
    private var menuOpen = false
    private var homeVisible = true
    private var clearHistoryOnLoad = false

    // Serie y episodio que se están viendo
    private var currentSeries: Series? = null
    @Volatile private var lastSeason = ""
    @Volatile private var lastEpisode = ""
    // Acción pendiente cuando termine de cargar la página (siguiente episodio desde "Seguir viendo")
    private var pendingGo: Pair<String, Int>? = null

    private val isTv by lazy {
        (getSystemService(UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
                packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    private val playerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data?.getBooleanExtra("next", false) == true) {
            playNext(
                data.getStringExtra("page") ?: "",
                data.getStringExtra("season") ?: "",
                data.getStringExtra("episode") ?: ""
            )
        } else if (homeVisible) home.render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        web = findViewById(R.id.web)
        progress = findViewById(R.id.progress)
        homeScroll = findViewById(R.id.homeScroll)
        sideMenu = findViewById(R.id.sideMenu)
        content = findViewById(R.id.content)
        updateBtn = findViewById(R.id.sideUpdate)
        setupWeb()

        home = HomeScreen(
            this, findViewById<LinearLayout>(R.id.homeRoot),
            onSeries = { chooseVersion(it) },
            onSeriesLong = { toggleFavorite(it) },
            onResume = { resume(it) },
            onResumeLong = { askRemove(it) },
            onAction = { a ->
                when (a) {
                    "menu" -> openMenu()
                    "profile" -> profiles.show()
                    "search" -> askSearch()
                    "movies" -> openPage(HOME + "peliculas/")
                    "bible" -> openPage(HOME + "biblia-en-audio/")
                }
            }
        )

        // Barra inferior (celular)
        findViewById<View>(R.id.navHome).setOnClickListener { showHome() }
        findViewById<View>(R.id.navFavs).setOnClickListener {
            showHome()
            if (Store.favorites(this).isEmpty())
                Toast.makeText(this, "Aún no tienes favoritos: mantén pulsada una portada", Toast.LENGTH_LONG).show()
        }
        findViewById<View>(R.id.navMovies).setOnClickListener { openPage(HOME + "peliculas/") }
        findViewById<View>(R.id.navBible).setOnClickListener { openPage(HOME + "biblia-en-audio/") }
        findViewById<View>(R.id.navSearch).setOnClickListener { askSearch() }
        findViewById<View>(R.id.navMenu).setOnClickListener { if (menuOpen) closeMenu() else openMenu() }
        setupSideMenu()
        applyProfileUi()

        profiles = ProfileScreen(this, findViewById(R.id.profileScreen), { onProfileChosen() }) { block ->
            content.descendantFocusability =
                if (block) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_AFTER_DESCENDANTS
        }

        showHome()
        if (savedInstanceState == null) {
            if (Profiles.all(this).size > 1) profiles.show()
            checkUpdates(manual = false)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    menuOpen -> closeMenu()
                    profiles.isShowing && Profiles.hasChosen(this@MainActivity) -> { profiles.hide(); showHome() }
                    profiles.isShowing -> finish()
                    !homeVisible && web.canGoBack() -> web.goBack()
                    !homeVisible -> showHome()
                    isTv -> openMenu()
                    else -> finish()
                }
            }
        })
    }

    // ---------- Navegación ----------

    private fun onProfileChosen() {
        applyProfileUi()
        currentSeries = null
        web.loadUrl("about:blank")
        showHome()
        Toast.makeText(this, "Hola, ${Profiles.current(this).name}", Toast.LENGTH_SHORT).show()
    }

    /** El perfil de niños no ve películas, enseñanzas, búsqueda ni las demás secciones. */
    private fun applyProfileUi() {
        val adult = if (kidsMode) View.GONE else View.VISIBLE
        listOf(
            R.id.sideMovies, R.id.sideBible, R.id.sideTeach, R.id.sidePraise, R.id.sideDevo,
            R.id.sideSearch, R.id.sideUpdate, R.id.navMovies, R.id.navBible, R.id.navSearch
        ).forEach { findViewById<View>(it).visibility = adult }
        findViewById<TextView>(R.id.sideProfile).text = "👤  Cambiar perfil (${Profiles.current(this).name})"
    }

    /** En el perfil de niños solo se puede abrir la sección infantil. */
    private fun kidsAllowed(url: String): Boolean {
        if (!kidsMode) return true
        val norm = url.substringBefore('?').substringBefore('#').trimEnd('/').lowercase()
        return Catalog.sections(this).filter { it.name == Profiles.KIDS_SECTION }
            .flatMap { it.items }.flatMap { it.versions }
            .any { it.url.trimEnd('/').lowercase() == norm }
    }

    private fun showHome() {
        homeVisible = true
        homeScroll.visibility = View.VISIBLE
        home.render()
        homeScroll.post { home.firstFocus?.requestFocus() }
    }

    private fun openPage(url: String, series: Series? = null) {
        if (!kidsAllowed(url)) {
            Toast.makeText(this, "No disponible en el perfil de niños", Toast.LENGTH_SHORT).show(); return
        }
        homeVisible = false
        homeScroll.visibility = View.GONE
        currentSeries = series ?: Catalog.find(this, url)?.first
        lastSeason = ""; lastEpisode = ""
        clearHistoryOnLoad = true
        web.loadUrl(url)
        web.requestFocus()
    }

    private fun chooseVersion(s: Series) {
        if (s.versions.size == 1) { openPage(s.versions[0].url, s); return }
        AlertDialog.Builder(this)
            .setTitle(s.title)
            .setItems(s.versions.map { it.lang }.toTypedArray()) { _, i -> openPage(s.versions[i].url, s) }
            .show()
    }

    private fun toggleFavorite(s: Series) {
        val added = Store.toggleFavorite(this, s)
        Toast.makeText(this, if (added) "★ ${s.title} agregada a favoritos" else "${s.title} quitada de favoritos", Toast.LENGTH_SHORT).show()
        if (homeVisible) home.render()
    }

    private fun askRemove(e: WatchEntry) {
        AlertDialog.Builder(this)
            .setTitle(e.title)
            .setItems(arrayOf("Abrir la serie", "Quitar de Seguir viendo")) { _, i ->
                if (i == 0) openPage(e.page)
                else { Store.removeProgress(this, e.page.ifBlank { e.video }); home.render() }
            }.show()
    }

    /** Reanuda directamente en el reproductor, sin pasar por la web. */
    private fun resume(e: WatchEntry) {
        playerLauncher.launch(
            PlayerActivity.intent(this, e.video, e.page, e.title, e.image, e.season, e.episode)
        )
    }

    /** Siguiente episodio: si la página de la serie está abierta, toca el siguiente número; si no, la abre primero. */
    private fun playNext(page: String, season: String, episode: String) {
        val next = (episode.toIntOrNull() ?: return) + 1
        if (!homeVisible && sameUrl(web.url ?: "", page)) {
            runGo(season, next)
        } else {
            pendingGo = season to next
            openPage(page)
        }
    }

    private fun runGo(season: String, ep: Int) {
        markTouch()
        lastLaunch = 0
        web.evaluateJavascript("window.__sbGo && window.__sbGo(${JSONObject.quote(season)}, $ep)", null)
    }

    private fun sameUrl(a: String, b: String) =
        a.substringBefore('#').trimEnd('/').equals(b.substringBefore('#').trimEnd('/'), true)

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

    // ---------- Menú lateral ----------

    private fun setupSideMenu() {
        if (isTv) findViewById<View>(R.id.bottomBar).visibility = View.GONE
        else findViewById<TextView>(R.id.sideHint).text = "Toca fuera del menú para cerrarlo"

        fun item(id: Int, action: () -> Unit) =
            findViewById<View>(id).setOnClickListener { closeMenu(); action() }

        item(R.id.sideBack) { if (web.canGoBack()) web.goBack() else showHome() }
        item(R.id.sideFav) { currentSeries?.let { toggleFavorite(it) } }
        item(R.id.sideHome) { showHome() }
        item(R.id.sideProfile) { profiles.show() }
        item(R.id.sideSeries) { showHome() }
        item(R.id.sideMovies) { openPage(HOME + "peliculas/") }
        item(R.id.sideBible) { openPage(HOME + "biblia-en-audio/") }
        item(R.id.sideTeach) { openPage(HOME + "ensenanzas/") }
        item(R.id.sidePraise) { openPage(HOME + "alabanzas/") }
        item(R.id.sideDevo) { openPage(HOME + "devocionales/") }
        item(R.id.sideSearch) { askSearch() }
        item(R.id.sideReload) { if (homeVisible) home.render() else web.reload() }
        item(R.id.sideUpdate) { checkUpdates(manual = true) }
        item(R.id.sideExit) { finish() }
    }

    private fun openMenu() {
        menuOpen = true
        sideMenu.visibility = View.VISIBLE
        content.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        val back = findViewById<View>(R.id.sideBack)
        back.visibility = if (homeVisible) View.GONE else View.VISIBLE
        val fav = findViewById<TextView>(R.id.sideFav)
        val s = currentSeries
        if (!homeVisible && s != null) {
            fav.visibility = View.VISIBLE
            fav.text = if (Store.isFavorite(this, s)) "★  Quitar de favoritos" else "☆  Agregar a favoritos"
        } else fav.visibility = View.GONE
        (if (homeVisible) findViewById(R.id.sideHome) else back).requestFocus()
    }

    private fun closeMenu() {
        menuOpen = false
        sideMenu.visibility = View.GONE
        content.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        if (homeVisible) home.firstFocus?.requestFocus() else web.requestFocus()
    }

    private fun askSearch() {
        val input = EditText(this).apply { hint = "Nombre de la serie o película"; setSingleLine() }
        AlertDialog.Builder(this)
            .setTitle("Buscar")
            .setView(input)
            .setPositiveButton("Buscar") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) openPage(HOME + "?s=" + URLEncoder.encode(q, "UTF-8"))
            }
            .setNegativeButton("Cancelar", null)
            .show()
        input.requestFocus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (profiles.isShowing) return super.dispatchKeyEvent(event)
        if (event.keyCode == KeyEvent.KEYCODE_MENU || event.keyCode == KeyEvent.KEYCODE_GUIDE) {
            if (event.action == KeyEvent.ACTION_UP) { if (menuOpen) closeMenu() else openMenu() }
            return true
        }
        if (event.action == KeyEvent.ACTION_UP && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
                    event.keyCode == KeyEvent.KEYCODE_ENTER || event.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
        ) markTouch()
        return super.dispatchKeyEvent(event)
    }

    // ---------- Video → ExoPlayer ----------

    private fun markTouch() {
        lastTouch = SystemClock.elapsedRealtime()
    }

    /** Solo abrimos ExoPlayer si el video aparece justo después de que el usuario tocó algo. */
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
        val s = currentSeries ?: Catalog.find(this, pageUrl)?.first
        val title = s?.title ?: web.title?.substringBefore(" – ")?.substringBefore(" - ") ?: "Series Bíblicas"
        playerLauncher.launch(
            PlayerActivity.intent(this, absolutize(raw), pageUrl, title, s?.image ?: "", lastSeason, lastEpisode)
        )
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

        @JavascriptInterface
        fun episode(ep: String?, season: String?) {
            lastEpisode = ep ?: ""
            lastSeason = season ?: ""
        }

        @JavascriptInterface
        fun goResult(result: String?) {
            if (result == "end") handler.post {
                Toast.makeText(this@MainActivity, "No hay más episodios", Toast.LENGTH_LONG).show()
            }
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
                progress.visibility = if (newProgress < 100 && !homeVisible) View.VISIBLE else View.GONE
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
                if (kidsMode && (!host.endsWith("seriesbiblicas.net") || !kidsAllowed(url))) {
                    Toast.makeText(this@MainActivity, "No disponible en el perfil de niños", Toast.LENGTH_SHORT).show()
                    return true
                }
                if (host.endsWith("seriesbiblicas.net")) return false
                // Enlaces externos: solo si el usuario los tocó (bloquea redirecciones de anuncios)
                return !request.hasGesture()
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                pageUrl = url
                Catalog.find(this@MainActivity, url)?.let { currentSeries = it.first }
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                view.evaluateJavascript(injectJs, null)
            }

            override fun onPageFinished(view: WebView, url: String) {
                view.evaluateJavascript(injectJs, null)
                if (clearHistoryOnLoad && url.startsWith("http")) {
                    clearHistoryOnLoad = false
                    view.clearHistory()
                }
                pendingGo?.let { (season, ep) ->
                    pendingGo = null
                    // Dar tiempo a que la página arme la lista de episodios
                    handler.postDelayed({ runGo(season, ep) }, 2500)
                }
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
