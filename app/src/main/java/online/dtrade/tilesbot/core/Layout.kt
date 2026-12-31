package online.dtrade.tilesbot.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Maps any portrait screen to the size the bot thinks in.
 * The bot's picture is at least 720 wide and at least 1280 high: a taller phone gets more height,
 * a tablet gets more width. Solid black bars (camera cut-out, letterbox) are cut off first.
 */
data class Layout(val left: Int, val top: Int, val srcW: Int, val srcH: Int, val width: Int, val height: Int) {
    private val scale = srcW.toFloat() / width
    fun realX(x: Int) = left + x * scale
    fun realY(y: Int) = top + y * scale

    companion object {
        fun of(w: Int, h: Int, rgb: (Int, Int) -> Int): Layout {
            fun dark(c: Int) = ((c shr 16) and 255) < 12 && ((c shr 8) and 255) < 12 && (c and 255) < 12
            fun row(y: Int) = (0 until w step max(1, w / 60)).all { dark(rgb(it, y)) }
            fun col(x: Int) = (0 until h step max(1, h / 90)).all { dark(rgb(x, it)) }
            var t = 0; while (t < h / 4 && row(t)) t++
            var b = h; while (b > h * 3 / 4 && row(b - 1)) b--
            var l = 0; while (l < w / 4 && col(l)) l++
            var r = w; while (r > w * 3 / 4 && col(r - 1)) r--
            // a dark loading screen is not a letterbox
            if (t >= h / 4 || b <= h * 3 / 4 || l >= w / 4 || r <= w * 3 / 4) { t = 0; b = h; l = 0; r = w }
            val cw = r - l; val ch = b - t
            val s = min(cw / 720f, ch / 1280f)
            return Layout(l, t, cw, ch, (cw / s).roundToInt(), (ch / s).roundToInt())
        }
    }
}

/** A small picture of an icon without text. */
class Icon(val w: Int, val h: Int, rgb: (Int, Int) -> Int) {
    private val g = FloatArray(w * h) { gray(rgb(it % w, it / w)) }

    /** Best match (centre) inside the area, also when the icon is drawn a bit smaller or larger. */
    var lastScore = 0f
        private set

    fun find(s: Screen, x0: Int, y0: Int, x1: Int, y1: Int, minScore: Float = 0.84f): Pair<Int, Int>? {
        val ax = max(0, x0); val ay = max(0, y0)
        val aw = min(s.width, x1) - ax; val ah = min(s.height, y1) - ay
        if (aw <= w || ah <= h) return null
        val area = FloatArray(aw * ah) { gray(s.rgb(ax + it % aw, ay + it / aw)) }
        var best = -1f; var at: Pair<Int, Int>? = null
        for (k in SCALES) {
            if (best > 0.95f) break
            val tw = (w * k).toInt(); val th = (h * k).toInt()
            // sample points of the scaled icon, normalised once
            val px = ArrayList<Int>(); val v = ArrayList<Float>()
            for (y in 0 until th step 3) for (x in 0 until tw step 3) {
                px.add(y * aw + x)
                v.add(g[min(h - 1, (y / k).toInt()) * w + min(w - 1, (x / k).toInt())])
            }
            val off = px.toIntArray(); val t = v.toFloatArray(); val n = t.size
            val mean = t.sum() / n
            var tt = 0f
            for (i in 0 until n) { t[i] -= mean; tt += t[i] * t[i] }

            fun score(x: Int, y: Int): Float {
                if (x < 0 || y < 0 || x + tw >= aw || y + th >= ah) return -1f
                val o = y * aw + x
                var sum = 0f; var sq = 0f; var dot = 0f
                for (i in 0 until n) { val p = area[o + off[i]]; sum += p; sq += p * p; dot += p * t[i] }
                val varr = sq - sum * sum / n
                return if (varr < n * 40f) -1f else dot / sqrt(varr * tt)
            }
            for (y in 0 until ah - th step 2) for (x in 0 until aw - tw step 2) {
                if (score(x, y) < minScore - 0.25f) continue
                for (dy in -1..1) for (dx in -1..1) {
                    val c = score(x + dx, y + dy)
                    if (c > best) { best = c; at = (ax + x + dx + tw / 2) to (ay + y + dy + th / 2) }
                }
            }
        }
        lastScore = best
        return if (best >= minScore) at else null
    }

    companion object {
        private val SCALES = floatArrayOf(1f, 0.92f, 1.08f, 0.84f, 1.16f, 1.28f, 1.4f)
        private fun gray(c: Int) =
            0.3f * ((c shr 16) and 255) + 0.59f * ((c shr 8) and 255) + 0.11f * (c and 255)
    }
}
