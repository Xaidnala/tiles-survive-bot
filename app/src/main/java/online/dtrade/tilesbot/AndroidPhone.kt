package online.dtrade.tilesbot

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import online.dtrade.tilesbot.core.BotStop
import online.dtrade.tilesbot.core.Icon
import online.dtrade.tilesbot.core.Phone
import online.dtrade.tilesbot.core.Screen
import online.dtrade.tilesbot.core.TaskState
import online.dtrade.tilesbot.core.Word
import online.dtrade.tilesbot.core.splitLine
import java.io.File
import java.util.concurrent.TimeUnit

private class Shot(val bitmap: Bitmap, override val words: List<Word>) : Screen {
    override val width = bitmap.width
    override val height = bitmap.height
    override fun rgb(x: Int, y: Int): Int = bitmap.getPixel(x, y) and 0xFFFFFF
}

class AndroidPhone(private val stop: () -> Boolean) : Phone, AutoCloseable {
    companion object { const val GAME = "com.funplus.ts.global" }

    private val ocr = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private var last: Shot? = null

    private fun service() = TouchService.instance ?: throw BotStop("Screen control was turned off")

    override fun look(): Screen {
        val bmp = service().screenshot()
        val text = Tasks.await(ocr.process(InputImage.fromBitmap(bmp, 0)), 20, TimeUnit.SECONDS)
        val words = text.textBlocks.flatMap { it.lines }.flatMap { l ->
            splitLine(l.elements.mapNotNull { e ->
                e.boundingBox?.let { Word(e.text, it.left, it.top, it.right, it.bottom) }
            })
        }
        last?.bitmap?.recycle()
        return Shot(bmp, words).also { last = it }
    }

    override fun tap(x: Int, y: Int) {
        // Never touch anything outside the game (Play Store payment sheet, browser, other apps)
        if (!gameInFront()) return
        record(x, y)
        service().tap(x, y)
    }

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) {
        if (gameInFront()) service().swipe(x1, y1, x2, y2, ms)
    }

    /** Keeps a small picture of every tap of the last run, for the problem report. */
    private val tapsDir = File(service().filesDir, "report/taps").apply { deleteRecursively(); mkdirs() }
    private var taps = 0
    private fun record(x: Int, y: Int) {
        val s = last ?: return
        if (++taps > 400) return
        val c = s.bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val pen = Paint().apply { color = Color.RED; style = Paint.Style.STROKE; strokeWidth = 6f }
        Canvas(c).drawCircle(x.toFloat(), y.toFloat(), 28f, pen)
        val name = "%03d_%d_%d".format(taps, x, y)
        File(tapsDir, "$name.jpg").outputStream().use { c.compress(Bitmap.CompressFormat.JPEG, 45, it) }
        File(tapsDir, "$name.txt").writeText(s.words.joinToString("\n") { "${it.cx},${it.cy} ${it.text}" })
        c.recycle()
    }

    private val icons = HashMap<String, Icon>()
    override fun icon(name: String): Icon = icons.getOrPut(name) {
        val options = BitmapFactory.Options().apply { inScaled = false }
        val b = service().assets.open("$name.png").use { BitmapFactory.decodeStream(it, null, options)!! }
        Icon(b.width, b.height) { x, y -> b.getPixel(x, y) }
    }

    override fun back() = service().back()

    override fun sleep(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (!stop()) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) return
            Thread.sleep(minOf(left, 200))
        }
    }

    override fun launchGame() {
        if (!service().launch(GAME)) throw BotStop("Tiles Survive is not installed")
    }

    override fun gameInFront() = service().frontApp() == GAME
    override fun log(msg: String) { BotLog.add(msg); RunState.note(msg) }
    override fun progress(task: String, state: TaskState, note: String) = RunState.set(task, state, note)
    override fun stopRequested() = stop()

    override fun saveShot(tag: String) {
        val s = last ?: return
        val dir = File(service().filesDir, "report/problems").apply { mkdirs() }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(19)?.forEach { it.delete() }
        val name = "${System.currentTimeMillis()}-${tag.replace(' ', '_')}"
        File(dir, "$name.jpg").outputStream().use { s.bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        // what the text reader saw, to fix wrong readings
        File(dir, "$name.txt").writeText(s.words.joinToString("\n") { "${it.cx},${it.cy} ${it.text}" })
        log("What I saw: " + s.words.take(12).joinToString(" | ") { it.text })
    }

    override fun close() { ocr.close(); last?.bitmap?.recycle(); last = null }
}
