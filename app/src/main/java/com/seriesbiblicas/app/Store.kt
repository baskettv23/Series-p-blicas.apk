package com.seriesbiblicas.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Un episodio a medias, para la fila "Seguir viendo". */
data class WatchEntry(
    val page: String,       // página de la serie en el sitio
    val title: String,      // nombre de la serie
    val image: String,      // portada
    val season: String,     // "1", "2"… o vacío
    val episode: String,    // "5"… o vacío
    val video: String,      // enlace del video (ok.ru, etc.)
    val position: Long,
    val duration: Long,
    val time: Long
) {
    val label: String
        get() = listOfNotNull(
            season.takeIf { it.isNotBlank() }?.let { "T$it" },
            episode.takeIf { it.isNotBlank() }?.let { "E$it" }
        ).joinToString(" · ")

    fun toJson(): JSONObject = JSONObject().put("page", page).put("title", title).put("image", image)
        .put("season", season).put("episode", episode).put("video", video)
        .put("position", position).put("duration", duration).put("time", time)

    companion object {
        fun from(o: JSONObject) = WatchEntry(
            o.optString("page"), o.optString("title"), o.optString("image"), o.optString("season"),
            o.optString("episode"), o.optString("video"), o.optLong("position"), o.optLong("duration"), o.optLong("time")
        )
    }
}

object Store {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(Profiles.current(ctx).prefsName, Context.MODE_PRIVATE)

    // ---------- Seguir viendo ----------

    fun history(ctx: Context): List<WatchEntry> {
        val arr = JSONArray(prefs(ctx).getString("history", "[]"))
        return (0 until arr.length()).map { WatchEntry.from(arr.getJSONObject(it)) }.sortedByDescending { it.time }
    }

    private fun saveHistory(ctx: Context, list: List<WatchEntry>) {
        val arr = JSONArray()
        list.sortedByDescending { it.time }.take(30).forEach { arr.put(it.toJson()) }
        prefs(ctx).edit().putString("history", arr.toString()).apply()
    }

    /** Una entrada por serie: el último episodio que se vio. */
    fun saveProgress(ctx: Context, e: WatchEntry) {
        val key = e.page.ifBlank { e.video }
        saveHistory(ctx, history(ctx).filter { it.page.ifBlank { it.video } != key } + e)
    }

    fun removeProgress(ctx: Context, pageOrVideo: String) {
        saveHistory(ctx, history(ctx).filter { it.page.ifBlank { it.video } != pageOrVideo })
    }

    // ---------- Favoritos ----------

    fun favorites(ctx: Context): List<Series> {
        val arr = JSONArray(prefs(ctx).getString("favorites", "[]"))
        return (0 until arr.length()).map { Catalog.fromJson(arr.getJSONObject(it)) }
    }

    fun isFavorite(ctx: Context, s: Series) = favorites(ctx).any { it.title == s.title }

    /** Devuelve true si quedó en favoritos. */
    fun toggleFavorite(ctx: Context, s: Series): Boolean {
        val list = favorites(ctx).toMutableList()
        val added = list.none { it.title == s.title }
        if (added) list.add(0, s) else list.removeAll { it.title == s.title }
        val arr = JSONArray()
        list.forEach { arr.put(Catalog.toJson(it)) }
        prefs(ctx).edit().putString("favorites", arr.toString()).apply()
        return added
    }
}
