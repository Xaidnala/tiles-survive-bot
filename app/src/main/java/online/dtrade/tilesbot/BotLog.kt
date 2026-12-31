package online.dtrade.tilesbot

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object BotLog {
    private var file: File? = null
    private val lines = ArrayDeque<String>()

    @Synchronized fun init(c: Context) {
        if (file != null) return
        file = File(c.filesDir, "log.txt").also { f -> if (f.exists()) lines.addAll(f.readLines().takeLast(500)) }
    }

    @Synchronized fun add(msg: String) {
        lines.addLast(SimpleDateFormat("dd MMM HH:mm:ss", Locale.US).format(Date()) + "  " + msg)
        while (lines.size > 500) lines.removeFirst()
        file?.writeText(lines.joinToString("\n"))
    }

    @Synchronized fun text() = lines.reversed().joinToString("\n")
}
