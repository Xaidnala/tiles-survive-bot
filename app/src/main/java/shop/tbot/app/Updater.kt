package shop.tbot.app

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Gets new versions from the account server. Android also checks the app's signature on install. */
object Updater {
    data class Release(val version: String, val size: Long, val sha256: String)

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

    fun latest(c: Context): Release {
        val j = JSONObject(Account.open(c, "GET", "/api/app/latest").inputStream.bufferedReader().use { it.readText() })
        return Release(j.getString("version"), j.getLong("size"), j.getString("sha256"))
    }

    fun download(c: Context, r: Release, progress: (Int) -> Unit): File {
        val f = File(File(c.cacheDir, "share").apply { mkdirs() }, "TilesBot.apk")
        val sha = MessageDigest.getInstance("SHA-256")
        var done = 0L; var shown = -1
        Account.open(c, "GET", "/api/app/download").inputStream.use { input ->
            f.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); sha.update(buf, 0, n); done += n
                    val pct = (done * 100 / r.size.coerceAtLeast(1)).toInt().coerceAtMost(100)
                    if (pct != shown) { shown = pct; progress(pct) }
                }
            }
        }
        if (sha.digest().joinToString("") { "%02x".format(it) } != r.sha256) {
            f.delete()
            throw IOException("The download was damaged, try again")
        }
        return f
    }

    fun uri(c: Context, f: File): Uri = FileProvider.getUriForFile(c, "${c.packageName}.files", f)
}
