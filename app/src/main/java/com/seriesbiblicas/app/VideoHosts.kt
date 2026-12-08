package com.seriesbiblicas.app

import android.net.Uri
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object VideoHosts {
    private val embedHosts = listOf(
        "streamtape", "voe.sx", "filemoon", "dood", "mixdrop", "uqload", "streamwish",
        "vidhide", "mp4upload", "vidmoly", "vk.com/video_ext", "rumble.com/embed",
        "archive.org/embed", "player.vimeo.com/video/"
    )
    private val okRx = Regex("ok\\.ru/(videoembed|video|live)/\\d+")
    private val ytRx = Regex("(youtube\\.com/(embed|watch|shorts)|youtube-nocookie\\.com/embed|youtu\\.be/)")

    fun isPlayable(raw: String): Boolean {
        val url = raw.lowercase()
        if (!(url.startsWith("http") || url.startsWith("//"))) return false
        val path = url.substringBefore('?').substringBefore('#')
        if (path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".mkv") || path.endsWith(".webm")) return true
        if (okRx.containsMatchIn(url)) return true
        if (url.contains("drive.google.com/file/d/") || url.contains("docs.google.com/file/d/")) return true
        if (isYoutube(url)) return true
        if (url.contains("dailymotion.com/embed/video") || url.contains("dailymotion.com/video/")) return true
        if (path.endsWith(".js") || path.endsWith(".css") || path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".woff2")) return false
        return embedHosts.any { url.contains(it) }
    }

    fun isYoutube(url: String) = ytRx.containsMatchIn(url.lowercase())

    fun youtubeId(url: String): String? =
        Regex("(?:embed/|watch\\?v=|youtu\\.be/|shorts/|[?&]v=)([A-Za-z0-9_-]{11})").find(url)?.groupValues?.get(1)
}

object AdBlock {
    private val hosts = listOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "popads.net", "popcash.net", "propellerads.com", "adsterra.com", "exoclick.com", "juicyads.com",
        "onclickads.net", "adcash.com", "hilltopads.net", "mgid.com", "taboola.com", "outbrain.com",
        "a-ads.com", "monetag.com", "profitablegatecpm.com", "highperformanceformat.com",
        "effectivegatecpm.com", "revcontent.com", "clickadu.com", "adnxs.com", "amazon-adsystem.com",
        // widgets de chat / ayuda
        "tawk.to", "crisp.chat", "tidio.co", "tidiochat.com", "jivosite.com", "chatra.io", "livechatinc.com",
        "smartsupp.com", "zopim.com", "getbutton.io", "chaty.app", "elfsight.com"
    )

    fun isAd(url: String): Boolean {
        val h = try { Uri.parse(url).host ?: "" } catch (e: Exception) { "" }
        return hosts.any { h == it || h.endsWith(".$it") }
    }

    fun empty() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
}
