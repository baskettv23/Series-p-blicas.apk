package com.seriesbiblicas.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Profile(val id: String, val name: String, val color: Int, val kids: Boolean, val pin: String) {
    val prefsName: String get() = if (id == "main") "store" else "store_$id"

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("color", color)
        .put("kids", kids).put("pin", pin)

    companion object {
        fun from(o: JSONObject) = Profile(
            o.getString("id"), o.optString("name", "Perfil"), o.optInt("color", Profiles.COLORS[0]),
            o.optBoolean("kids"), o.optString("pin")
        )
    }
}

/** Perfiles: cada uno guarda su propio "Seguir viendo" y sus favoritos. */
object Profiles {
    val COLORS = intArrayOf(
        0xFFD4AF37.toInt(), 0xFF3B82F6.toInt(), 0xFF22C55E.toInt(), 0xFFEF4444.toInt(),
        0xFFA855F7.toInt(), 0xFFF97316.toInt(), 0xFF14B8A6.toInt(), 0xFFEC4899.toInt()
    )

    /** Nombre de la sección del catálogo que ve el perfil de niños. */
    const val KIDS_SECTION = "Para niños"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("profiles", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<Profile> {
        val raw = prefs(ctx).getString("list", null)
        if (raw == null) {
            // Primera vez: perfil principal (con lo que ya tenías guardado) y uno de niños
            val defaults = listOf(
                Profile("main", "Principal", COLORS[0], false, ""),
                Profile("kids", "Niños", COLORS[2], true, "")
            )
            save(ctx, defaults)
            return defaults
        }
        val arr = JSONArray(raw)
        return (0 until arr.length()).map { Profile.from(arr.getJSONObject(it)) }
    }

    private fun save(ctx: Context, list: List<Profile>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs(ctx).edit().putString("list", arr.toString()).apply()
    }

    fun current(ctx: Context): Profile {
        val list = all(ctx)
        val id = prefs(ctx).getString("current", null)
        return list.firstOrNull { it.id == id } ?: list.first()
    }

    fun hasChosen(ctx: Context) = prefs(ctx).contains("current")

    fun setCurrent(ctx: Context, id: String) = prefs(ctx).edit().putString("current", id).apply()

    fun add(ctx: Context, name: String, kids: Boolean, pin: String): Profile {
        val list = all(ctx)
        val color = COLORS.firstOrNull { c -> list.none { it.color == c } } ?: COLORS[list.size % COLORS.size]
        val p = Profile("p" + System.currentTimeMillis(), name, color, kids, pin)
        save(ctx, list + p)
        return p
    }

    fun update(ctx: Context, p: Profile) = save(ctx, all(ctx).map { if (it.id == p.id) p else it })

    fun delete(ctx: Context, id: String) {
        val list = all(ctx).filter { it.id != id }
        if (list.isEmpty()) return
        save(ctx, list)
        ctx.getSharedPreferences(if (id == "main") "store" else "store_$id", Context.MODE_PRIVATE).edit().clear().apply()
        if (prefs(ctx).getString("current", null) == id) setCurrent(ctx, list.first().id)
    }
}
