package com.seriesbiblicas.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/** Busca la última versión publicada en GitHub Releases, la descarga y la instala. */
object Updater {
    private const val REPO = "baskettv23/Series-p-blicas.apk"

    data class Release(val build: Int, val name: String, val apkUrl: String, val notes: String)

    val currentBuild: Int get() = BuildConfig.VERSION_CODE

    suspend fun latest(): Release? = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$REPO/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "SeriesBiblicas-App")
                .build()
            val body = Resolver.client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null }
                ?: return@withContext null
            val json = JSONObject(body)
            val tag = json.optString("tag_name")
            val build = tag.substringAfterLast('.').toIntOrNull() ?: return@withContext null
            val assets = json.optJSONArray("assets") ?: return@withContext null
            var apk: String? = null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk")) {
                    apk = a.optString("browser_download_url"); break
                }
            }
            if (apk.isNullOrBlank()) null
            else Release(build, tag.removePrefix("v"), apk, json.optString("body", ""))
        } catch (e: Exception) {
            null
        }
    }

    suspend fun download(ctx: Context, url: String, onProgress: (Int) -> Unit): File? = withContext(Dispatchers.IO) {
        try {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            val file = File(dir, "SeriesBiblicas.apk")
            val req = Request.Builder().url(url).header("User-Agent", "SeriesBiblicas-App").build()
            Resolver.client.newCall(req).execute().use { resp ->
                val body = resp.body ?: return@withContext null
                if (!resp.isSuccessful) return@withContext null
                val total = body.contentLength()
                var done = 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    file.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            if (total > 0) {
                                val pct = (done * 100 / total).toInt()
                                if (pct != lastPct) {
                                    lastPct = pct
                                    withContext(Dispatchers.Main) { onProgress(pct) }
                                }
                            }
                        }
                    }
                }
            }
            file
        } catch (e: Exception) {
            null
        }
    }

    fun install(ctx: Context, file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(ctx, "Permite instalar apps de esta fuente y vuelve a tocar Actualizar", Toast.LENGTH_LONG).show()
            try {
                ctx.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                Toast.makeText(ctx, "Activa 'Orígenes desconocidos' en los ajustes", Toast.LENGTH_LONG).show()
            }
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(ctx, "No se pudo abrir el instalador", Toast.LENGTH_LONG).show()
        }
    }
}
