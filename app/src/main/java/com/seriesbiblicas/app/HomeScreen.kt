package com.seriesbiblicas.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import coil.load

/** Pantalla de inicio propia: filas de portadas al estilo Netflix, pensada para el control de la TV. */
class HomeScreen(
    private val ctx: Context,
    private val root: LinearLayout,
    private val onSeries: (Series) -> Unit,
    private val onSeriesLong: (Series) -> Unit,
    private val onResume: (WatchEntry) -> Unit,
    private val onResumeLong: (WatchEntry) -> Unit,
    private val onAction: (String) -> Unit
) {
    private val gold = 0xFFD4AF37.toInt()
    private val navy = 0xFF0B1626.toInt()
    private val card = 0xFF16263D.toInt()
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    var firstFocus: View? = null
        private set

    fun render() {
        root.removeAllViews()
        firstFocus = null
        root.addView(header())

        val history = Store.history(ctx)
        if (history.isNotEmpty()) row("Seguir viendo", history.map { resumeCard(it) })

        val favs = Store.favorites(ctx)
        if (favs.isNotEmpty()) row("★ Mis favoritos", favs.map { seriesCard(it) })

        val kids = Profiles.current(ctx).kids
        Catalog.sections(ctx)
            .filter { !kids || it.name == Profiles.KIDS_SECTION }
            .forEach { s -> row(s.name, s.items.map { seriesCard(it) }) }

        root.addView(TextView(ctx).apply {
            text = "Mantén pulsada una portada para agregarla a favoritos"
            setTextColor(0x88FFFFFF.toInt()); textSize = 13f
            setPadding(dp(24), dp(12), dp(24), dp(32))
        })
    }

    // ---------- Encabezado con accesos rápidos ----------

    private fun header(): View {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(4))
        }
        box.addView(TextView(ctx).apply {
            text = "Series Bíblicas"
            setTextColor(gold); textSize = 24f; setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val chips = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; isFocusable = false }
        val chipRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val prof = Profiles.current(ctx)
        val actions = mutableListOf("👤 ${prof.name}" to "profile", "☰ Menú" to "menu")
        if (!prof.kids) actions += listOf("🔍 Buscar" to "search", "🎬 Películas" to "movies", "📖 Biblia" to "bible")
        actions.forEach { (label, action) ->
            chipRow.addView(TextView(ctx).apply {
                text = label
                textSize = 15f
                setTextColor(Color.WHITE)
                isFocusable = true
                isClickable = true
                setPadding(dp(16), dp(8), dp(16), dp(8))
                background = chipBg(false)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = dp(8) }
                setOnFocusChangeListener { v, f ->
                    v.background = chipBg(f); (v as TextView).setTextColor(if (f) navy else Color.WHITE)
                }
                setOnClickListener { onAction(action) }
            })
        }
        chips.addView(chipRow)
        box.addView(chips)
        return box
    }

    private fun chipBg(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(20).toFloat()
        setColor(if (focused) gold else card)
        setStroke(dp(1), gold)
    }

    // ---------- Filas ----------

    private fun row(title: String, cards: List<View>) {
        root.addView(TextView(ctx).apply {
            text = title
            setTextColor(Color.WHITE); textSize = 19f; setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(24), dp(18), dp(24), dp(8))
        })
        val scroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            isFocusable = false
            clipToPadding = false
            clipChildren = false
        }
        val line = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(18), dp(6), dp(18), dp(10))
            clipChildren = false
            clipToPadding = false
        }
        cards.forEach { line.addView(it) }
        scroll.addView(line)
        root.addView(scroll)
        if (firstFocus == null) firstFocus = cards.firstOrNull()
    }

    private fun baseCard(image: String, title: String, subtitle: String?, progress: Int?): LinearLayout {
        val w = dp(220)
        val h = dp(124)
        val c = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isClickable = true
            isLongClickable = true
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(w + dp(6), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(10) }
            background = cardBg(false)
        }
        val frame = FrameLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(w, h) }
        // Título de respaldo por si la imagen no carga
        frame.addView(TextView(ctx).apply {
            text = title; gravity = Gravity.CENTER; setTextColor(gold); textSize = 16f
            setBackgroundColor(card); setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        })
        if (image.isNotBlank()) frame.addView(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            load(image) { crossfade(true) }
        })
        if (subtitle != null) frame.addView(TextView(ctx).apply {
            text = subtitle; textSize = 13f; setTextColor(navy); setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply { setColor(gold); cornerRadius = dp(6).toFloat() }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START).apply { setMargins(dp(6), dp(6), 0, 0) }
        })
        if (progress != null) frame.addView(ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; this.progress = progress
            progressTintList = android.content.res.ColorStateList.valueOf(gold)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6), Gravity.BOTTOM)
        })
        c.addView(frame)
        c.addView(TextView(ctx).apply {
            text = title; setTextColor(Color.WHITE); textSize = 14f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(6), dp(4), dp(2))
        })
        c.setOnFocusChangeListener { v, f ->
            v.background = cardBg(f)
            v.animate().scaleX(if (f) 1.07f else 1f).scaleY(if (f) 1.07f else 1f).setDuration(120).start()
            v.elevation = if (f) dp(8).toFloat() else 0f
        }
        return c
    }

    private fun cardBg(focused: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(10).toFloat()
        setColor(if (focused) 0x33D4AF37 else Color.TRANSPARENT)
        if (focused) setStroke(dp(3), gold)
    }

    private fun seriesCard(s: Series): View {
        val langs = s.versions.map { it.lang.substringBefore(" (") }.distinct()
        val sub = if (langs.size == 1) langs[0] else "${s.versions.size} idiomas"
        return baseCard(s.image, s.title, sub, null).apply {
            setOnClickListener { onSeries(s) }
            setOnLongClickListener { onSeriesLong(s); true }
        }
    }

    private fun resumeCard(e: WatchEntry): View {
        val pct = if (e.duration > 0) (e.position * 100 / e.duration).toInt() else 0
        return baseCard(e.image, e.title, e.label.ifBlank { "Continuar" }, pct).apply {
            setOnClickListener { onResume(e) }
            setOnLongClickListener { onResumeLong(e); true }
        }
    }
}
