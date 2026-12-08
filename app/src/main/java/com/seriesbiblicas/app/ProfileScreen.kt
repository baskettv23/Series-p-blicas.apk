package com.seriesbiblicas.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog

/** Pantalla "¿Quién está viendo?" para escoger, crear y editar perfiles. */
class ProfileScreen(
    private val ctx: Context,
    private val root: FrameLayout,
    private val onChosen: (Profile) -> Unit,
    private val blockBehind: (Boolean) -> Unit
) {
    private val gold = 0xFFD4AF37.toInt()
    private val navy = 0xFF0B1626.toInt()
    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    private var editing = false
    var isShowing = false
        private set

    fun show() {
        isShowing = true
        editing = false
        root.visibility = View.VISIBLE
        blockBehind(true)
        render()
    }

    fun hide() {
        isShowing = false
        root.visibility = View.GONE
        blockBehind(false)
    }

    private fun render() {
        root.removeAllViews()
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        col.addView(TextView(ctx).apply {
            text = if (editing) "Administrar perfiles" else "¿Quién está viendo?"
            setTextColor(Color.WHITE); textSize = 30f; setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(28))
        })

        val scroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; isFocusable = false; clipChildren = false }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(12), dp(24), dp(12))
            clipChildren = false
        }
        var first: View? = null
        val current = if (Profiles.hasChosen(ctx)) Profiles.current(ctx).id else null
        Profiles.all(ctx).forEach { p ->
            val card = avatar(p.name.take(1).uppercase(), p.name, p.color, p.kids, p.pin.isNotBlank(), editing)
            card.setOnClickListener { if (editing) edit(p) else choose(p) }
            card.setOnLongClickListener { edit(p); true }
            row.addView(card)
            if (first == null || p.id == current) first = card
        }
        if (Profiles.all(ctx).size < 8) {
            val add = avatar("+", "Agregar", 0xFF22344F.toInt(), false, false, false)
            add.setOnClickListener { edit(null) }
            row.addView(add)
        }
        scroll.addView(row)
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        col.addView(TextView(ctx).apply {
            text = if (editing) "✓  Listo" else "✎  Administrar perfiles"
            textSize = 17f; setTextColor(Color.WHITE)
            isFocusable = true; isClickable = true
            setPadding(dp(22), dp(10), dp(22), dp(10))
            background = pill(false)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(30) }
            setOnFocusChangeListener { v, f -> v.background = pill(f); (v as TextView).setTextColor(if (f) navy else Color.WHITE) }
            setOnClickListener { editing = !editing; render() }
        })
        root.addView(col)
        root.post { first?.requestFocus() }
    }

    private fun pill(f: Boolean) = GradientDrawable().apply {
        cornerRadius = dp(24).toFloat(); setColor(if (f) gold else 0xFF16263D.toInt()); setStroke(dp(1), gold)
    }

    private fun avatar(initial: String, name: String, color: Int, kids: Boolean, locked: Boolean, editMark: Boolean): View {
        val size = dp(120)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true; isClickable = true; isLongClickable = true
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(size + dp(40), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = dp(8); marginEnd = dp(8) }
        }
        val circle = FrameLayout(ctx).apply { layoutParams = LinearLayout.LayoutParams(size, size) }
        val face = TextView(ctx).apply {
            text = if (editMark) "✎" else initial
            gravity = Gravity.CENTER; textSize = 50f; setTextColor(Color.WHITE); setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        circle.addView(face)
        if (kids || locked) circle.addView(TextView(ctx).apply {
            text = if (kids) "NIÑOS" else "🔒"
            textSize = 12f; setTextColor(navy); setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(8).toFloat() }
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        })
        card.addView(circle)
        val label = TextView(ctx).apply {
            text = name; textSize = 18f; setTextColor(0xFFBBBBBB.toInt()); gravity = Gravity.CENTER
            maxLines = 1; setPadding(0, dp(10), 0, 0)
        }
        card.addView(label)
        card.setOnFocusChangeListener { v, f ->
            v.animate().scaleX(if (f) 1.12f else 1f).scaleY(if (f) 1.12f else 1f).setDuration(120).start()
            (face.background as GradientDrawable).setStroke(if (f) dp(4) else 0, Color.WHITE)
            label.setTextColor(if (f) Color.WHITE else 0xFFBBBBBB.toInt())
        }
        return card
    }

    private fun choose(p: Profile) {
        if (p.pin.isBlank()) { done(p); return }
        val input = pinField("PIN de ${p.name}")
        AlertDialog.Builder(ctx)
            .setTitle("🔒 ${p.name}")
            .setView(wrap(input))
            .setPositiveButton("Entrar") { _, _ ->
                if (input.text.toString() == p.pin) done(p)
                else Toast.makeText(ctx, "PIN incorrecto", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
        input.requestFocus()
    }

    private fun done(p: Profile) {
        Profiles.setCurrent(ctx, p.id)
        hide()
        onChosen(p)
    }

    private fun pinField(hintText: String) = EditText(ctx).apply {
        hint = hintText
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        filters = arrayOf(InputFilter.LengthFilter(4))
    }

    private fun wrap(vararg views: View) = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(8), dp(22), 0)
        views.forEach { addView(it) }
    }

    /** Crear (p == null) o editar un perfil. Si tiene PIN, se pide antes de editarlo. */
    private fun edit(p: Profile?) {
        if (p != null && p.pin.isNotBlank()) {
            val check = pinField("PIN actual")
            AlertDialog.Builder(ctx).setTitle("🔒 Editar ${p.name}").setView(wrap(check))
                .setPositiveButton("Seguir") { _, _ ->
                    if (check.text.toString() == p.pin) editForm(p)
                    else Toast.makeText(ctx, "PIN incorrecto", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null).show()
            check.requestFocus()
        } else editForm(p)
    }

    private fun editForm(p: Profile?) {
        val name = EditText(ctx).apply { hint = "Nombre"; setSingleLine(); setText(p?.name ?: "") }
        val kids = CheckBox(ctx).apply {
            text = "Perfil de niños (solo series infantiles)"; isChecked = p?.kids ?: false
        }
        val pin = pinField("PIN de 4 números (opcional)").apply { setText(p?.pin ?: "") }
        val b = AlertDialog.Builder(ctx)
            .setTitle(if (p == null) "Nuevo perfil" else "Editar perfil")
            .setView(wrap(name, kids, pin))
            .setPositiveButton("Guardar") { _, _ ->
                val n = name.text.toString().trim().ifBlank { "Perfil" }.take(14)
                val code = pin.text.toString()
                if (code.isNotEmpty() && code.length != 4) {
                    Toast.makeText(ctx, "El PIN debe tener 4 números", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (p == null) Profiles.add(ctx, n, kids.isChecked, code)
                else Profiles.update(ctx, p.copy(name = n, kids = kids.isChecked, pin = code))
                render()
            }
            .setNegativeButton("Cancelar", null)
        if (p != null && Profiles.all(ctx).size > 1) b.setNeutralButton("Eliminar") { _, _ ->
            AlertDialog.Builder(ctx)
                .setMessage("¿Eliminar el perfil ${p.name}? Se borran su Seguir viendo y sus favoritos.")
                .setPositiveButton("Eliminar") { _, _ -> Profiles.delete(ctx, p.id); render() }
                .setNegativeButton("Cancelar", null).show()
        }
        b.show()
        name.requestFocus()
    }
}
