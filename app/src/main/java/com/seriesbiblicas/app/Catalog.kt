package com.seriesbiblicas.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Version(val lang: String, val url: String)
data class Series(val title: String, val image: String, val versions: List<Version>)
data class Section(val name: String, val items: List<Series>)

/** Catálogo de series (assets/catalog.json). */
object Catalog {
    private var sections: List<Section>? = null

    fun sections(ctx: Context): List<Section> {
        sections?.let { return it }
        val arr = JSONArray(ctx.assets.open("catalog.json").bufferedReader().use { it.readText() })
        val out = (0 until arr.length()).map { i ->
            val s = arr.getJSONObject(i)
            val items = s.getJSONArray("items")
            Section(s.getString("s"), (0 until items.length()).map { j -> parse(items.getJSONObject(j)) })
        }
        sections = out
        return out
    }

    private fun parse(o: JSONObject): Series {
        val v = o.getJSONArray("v")
        return Series(o.getString("t"), o.optString("img"), (0 until v.length()).map { k ->
            val p = v.getJSONArray(k)
            val slug = p.getString(1)
            Version(p.getString(0), if (slug.startsWith("http")) slug else "${MainActivity.HOME}$slug/")
        })
    }

    private fun norm(u: String) = u.lowercase().substringBefore('?').substringBefore('#').trimEnd('/')

    /** Busca la serie (y el idioma) a la que pertenece una página del sitio. */
    fun find(ctx: Context, pageUrl: String): Pair<Series, Version>? {
        val n = norm(pageUrl)
        for (s in sections(ctx)) for (item in s.items) for (v in item.versions)
            if (norm(v.url) == n) return item to v
        return null
    }

    fun toJson(s: Series): JSONObject = JSONObject()
        .put("t", s.title).put("img", s.image)
        .put("v", JSONArray().apply { s.versions.forEach { put(JSONArray().put(it.lang).put(it.url)) } })

    fun fromJson(o: JSONObject): Series = parse(o)
}
