package com.seriesbiblicas.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

data class Stream(val label: String, val url: String, val headers: Map<String, String>, val hls: Boolean)

/** Convierte un enlace de reproductor incrustado en enlaces de video que ExoPlayer puede abrir. */
object Resolver {
    const val UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun normalize(u: String): String = if (u.startsWith("//")) "https:$u" else u

    fun isHls(url: String) = url.lowercase().contains(".m3u8")

    private fun isDirect(url: String): Boolean {
        val p = url.lowercase().substringBefore('?')
        return p.endsWith(".m3u8") || p.endsWith(".mp4") || p.endsWith(".mkv") || p.endsWith(".webm")
    }

    suspend fun resolve(raw: String, referer: String?): List<Stream> = withContext(Dispatchers.IO) {
        val url = normalize(raw.trim())
        try {
            when {
                url.contains("ok.ru/") -> okru(url)
                url.contains("drive.google.com") || url.contains("docs.google.com") -> drive(url)
                url.contains("dailymotion.com") || url.contains("dai.ly") -> dailymotion(url)
                isDirect(url) -> {
                    val h = mutableMapOf("User-Agent" to UA)
                    if (!referer.isNullOrBlank()) h["Referer"] = referer
                    listOf(Stream("Original", url, h, isHls(url)))
                }
                else -> emptyList()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun get(url: String, headers: Map<String, String>): String {
        val b = Request.Builder().url(url)
        headers.forEach { (k, v) -> b.header(k, v) }
        client.newCall(b.build()).execute().use { r -> return r.body?.string() ?: "" }
    }

    private fun unescape(s: String) = s
        .replace("&quot;", "\"").replace("&#34;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun okru(url: String): List<Stream> {
        val id = Regex("ok\\.ru/(?:videoembed|video|live)/(\\d+)").find(url)?.groupValues?.get(1) ?: return emptyList()
        val headers = mapOf("User-Agent" to UA, "Referer" to "https://ok.ru/", "Origin" to "https://ok.ru")
        val html = get("https://ok.ru/videoembed/$id", headers)
        val opts = Regex("data-options=\"([^\"]+)\"").findAll(html)
            .map { unescape(it.groupValues[1]) }
            .firstOrNull { it.contains("flashvars") } ?: return emptyList()
        val flash = JSONObject(opts).optJSONObject("flashvars") ?: return emptyList()
        var metaStr = flash.optString("metadata", "")
        if (metaStr.isBlank()) {
            val mu = flash.optString("metadataUrl", "")
            if (mu.isNotBlank()) {
                val dec = URLDecoder.decode(mu, "UTF-8")
                metaStr = get(if (dec.startsWith("/")) "https://ok.ru$dec" else dec, headers)
            }
        }
        if (metaStr.isBlank()) return emptyList()
        val meta = JSONObject(metaStr)

        val labels = mapOf(
            "ultra" to "2160p", "quad" to "1440p", "full" to "1080p", "hd" to "720p",
            "sd" to "480p", "low" to "360p", "lowest" to "240p", "mobile" to "144p"
        )
        val order = labels.keys.toList()
        val mp4 = mutableListOf<Pair<String, String>>()
        val vids = meta.optJSONArray("videos")
        if (vids != null) for (i in 0 until vids.length()) {
            val v = vids.getJSONObject(i)
            val u = v.optString("url")
            if (u.isNotBlank()) mp4.add(v.optString("name") to u)
        }
        mp4.sortBy { order.indexOf(it.first).let { i -> if (i < 0) 99 else i } }

        val out = mutableListOf<Stream>()
        val hls = meta.optString("hlsManifestUrl", "").ifBlank { meta.optString("ondemandHls", "") }
        if (hls.isNotBlank()) out.add(Stream("Auto", normalize(hls), headers, true))
        mp4.forEach { (n, u) -> out.add(Stream(labels[n] ?: n, normalize(u), headers, false)) }
        return out
    }

    private fun drive(url: String): List<Stream> {
        val id = Regex("(?:/d/|id=)([\\w-]{20,})").find(url)?.groupValues?.get(1) ?: return emptyList()
        val direct = "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
        return listOf(Stream("Google Drive", direct, mapOf("User-Agent" to UA), false))
    }

    private fun dailymotion(url: String): List<Stream> {
        val id = Regex("(?:video[/=]|dai\\.ly/)([a-zA-Z0-9]+)").find(url)?.groupValues?.get(1) ?: return emptyList()
        val headers = mapOf("User-Agent" to UA, "Referer" to "https://www.dailymotion.com/")
        val json = JSONObject(get("https://www.dailymotion.com/player/metadata/video/$id", headers))
        val m3u8 = json.optJSONObject("qualities")?.optJSONArray("auto")?.optJSONObject(0)?.optString("url")
        return if (m3u8.isNullOrBlank()) emptyList() else listOf(Stream("Auto", m3u8, headers, true))
    }
}
