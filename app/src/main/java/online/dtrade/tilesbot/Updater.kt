package online.dtrade.tilesbot

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Finds and downloads new versions from the repo's GitHub releases. Android checks the signature on install. */
object Updater {
    private const val API = "https://api.github.com/repos/Xaidnala/tiles-survive-bot/releases/latest"

    data class Release(val version: String, val assetUrl: String, val size: Long)
    class NeedsToken(msg: String) : IOException(msg)

    fun current(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "0"

    fun isNewer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    /** Follows redirects itself so the token is only ever sent to api.github.com. */
    private fun open(c: Context, address: String, accept: String): HttpURLConnection {
        val token = BotService.prefs(c).getString("token", "").orEmpty()
        var url = URL(address)
        repeat(5) {
            if (url.protocol != "https") throw IOException("Unsafe download address")
            val h = url.openConnection() as HttpURLConnection
            h.instanceFollowRedirects = false
            h.connectTimeout = 15_000; h.readTimeout = 30_000
            h.setRequestProperty("Accept", accept)
            h.setRequestProperty("User-Agent", "TilesBot")
            if (token.isNotEmpty() && url.host == "api.github.com") h.setRequestProperty("Authorization", "Bearer $token")
            when (val code = h.responseCode) {
                200 -> return h
                301, 302, 303, 307, 308 -> { url = URL(url, h.getHeaderField("Location")); h.disconnect() }
                401, 404 -> throw NeedsToken(
                    if (token.isEmpty()) "The repo is private: a token is needed" else "GitHub did not accept the token")
                403, 429 -> throw IOException("GitHub limit reached or no access, try again later")
                else -> throw IOException("GitHub answered $code")
            }
        }
        throw IOException("Too many redirects")
    }

    fun latest(c: Context): Release {
        val body = open(c, API, "application/vnd.github+json").inputStream.bufferedReader().use { it.readText() }
        val j = JSONObject(body)
        val assets = j.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.getString("name").endsWith(".apk"))
                return Release(j.getString("tag_name").removePrefix("v"), a.getString("url"), a.getLong("size"))
        }
        throw IOException("The newest release has no APK")
    }

    fun download(c: Context, r: Release, progress: (Int) -> Unit): File {
        val f = File(File(c.cacheDir, "share").apply { mkdirs() }, "TilesBot.apk")
        var done = 0L; var shown = -1
        open(c, r.assetUrl, "application/octet-stream").inputStream.use { input ->
            f.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    val pct = (done * 100 / r.size.coerceAtLeast(1)).toInt()
                    if (pct != shown) { shown = pct; progress(pct) }
                }
            }
        }
        if (done != r.size) throw IOException("The download was cut off, try again")
        return f
    }

    fun uri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
}
