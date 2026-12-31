package online.dtrade.tilesbot

import android.content.Context
import android.os.Build
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** One zip with the log and the pictures of the last run. */
object Report {
    fun make(c: Context): File {
        val zip = File(File(c.cacheDir, "share").apply { mkdirs() }, "TilesBot-report.zip")
        val dir = File(c.filesDir, "report")
        ZipOutputStream(zip.outputStream()).use { z ->
            val m = c.resources.displayMetrics
            z.putNextEntry(ZipEntry("log.txt"))
            z.write(("Tiles Bot ${Updater.current(c)}, ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, " +
                "${m.widthPixels}x${m.heightPixels}\n\n" + BotLog.text()).toByteArray())
            z.closeEntry()
            dir.walkTopDown().filter { it.isFile }.forEach { f ->
                z.putNextEntry(ZipEntry(f.relativeTo(dir).path))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
        return zip
    }
}
