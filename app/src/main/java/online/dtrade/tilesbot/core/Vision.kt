package online.dtrade.tilesbot.core

import kotlin.math.abs

/** One line of text read from the screen, in 720-wide image pixels. */
data class Word(val text: String, val l: Int, val t: Int, val r: Int, val b: Int) {
    val cx get() = (l + r) / 2
    val cy get() = (t + b) / 2
    val key = canon(text)
}

/** Upper-case, letters/digits only, with look-alike characters merged (0/O, 1/I/L). */
fun canon(s: String): String = buildString {
    for (c in s.uppercase()) when (c) {
        '0' -> append('O')
        '1', 'L', '|' -> append('I')
        in 'A'..'Z', in '2'..'9' -> append(c)
    }
}

interface Screen {
    val width: Int
    val height: Int
    val words: List<Word>
    /** 0xRRGGBB */
    fun rgb(x: Int, y: Int): Int
}

object Vision {
    private fun ch(s: Screen, x: Int, y: Int): IntArray? {
        if (x < 0 || y < 0 || x >= s.width || y >= s.height) return null
        val c = s.rgb(x, y)
        return intArrayOf((c shr 16) and 255, (c shr 8) and 255, c and 255)
    }

    /** The game's "free / normal resources" button colour, about (123,214,75). Gem buttons are yellow. */
    fun isGreen(s: Screen, x: Int, y: Int): Boolean {
        val c = ch(s, x, y) ?: return false
        return abs(c[0] - 123) < 32 && abs(c[1] - 214) < 32 && abs(c[2] - 75) < 38
    }

    fun isCream(s: Screen, x: Int, y: Int): Boolean {
        val c = ch(s, x, y) ?: return false
        return c[0] > 222 && c[1] > 212 && c[2] > 170
    }

    /** A white X: bright centre, darker just left, right, above and below it. */
    fun isCloseX(s: Screen, x: Int, y: Int): Boolean =
        isCream(s, x, y) && listOf(x - 16 to y, x + 16 to y, x to y - 16, x to y + 16)
            .count { !isCream(s, it.first, it.second) } == 4

    fun find(s: Screen, label: String, minY: Int = 0, maxY: Int = 9999): Word? {
        val k = canon(label)
        return s.words.firstOrNull { it.cy in minY..maxY && it.key.contains(k) }
    }

    fun has(s: Screen, label: String, minY: Int = 0, maxY: Int = 9999) = find(s, label, minY, maxY) != null

    private val money = Regex("[$€£¥]|\\b(USD|MVR|EUR)\\b", RegexOption.IGNORE_CASE)

    /**
     * Finds a button by its text, but only if the button around the text is green and shows no price.
     * This is the bot's spending guard: every action button goes through here.
     */
    fun greenButton(s: Screen, label: String, exact: Boolean = false, minY: Int = 0): Word? {
        val k = canon(label)
        return s.words.firstOrNull { w ->
            w.cy >= minY && (if (exact) w.key == k else w.key.contains(k)) && isGreenAround(s, w) &&
                s.words.none { money.containsMatchIn(it.text) && abs(it.cx - w.cx) < 180 && abs(it.cy - w.cy) < 60 }
        }
    }

    private fun isGreenAround(s: Screen, w: Word): Boolean {
        val points = listOf(
            w.l - 14 to w.cy, w.r + 14 to w.cy, w.l - 20 to w.cy, w.r + 20 to w.cy,
            w.cx to w.b + 8, w.l to w.b + 8
        )
        return points.count { isGreen(s, it.first, it.second) } >= 3
    }

    /** Centre of the skill tile that has the green "recommended" thumbs-up badge. */
    fun recommendedSkill(s: Screen): Pair<Int, Int>? {
        var best = 0
        var at: Pair<Int, Int>? = null
        for (x0 in listOf(122, 438)) for (y0 in 296..1000 step 8) {
            var n = 0
            // frame of the badge only: its middle is the white hand
            for (dx in 0 until 60 step 4) for (dy in 0 until 44 step 4) {
                val c = ch(s, x0 + dx, y0 + dy) ?: continue
                if (c[1] > 140 && c[1] - c[0] > 60 && c[1] - c[2] > 50) n++
            }
            if (n > best) { best = n; at = (x0 + 78) to (y0 + 64) }
        }
        return if (best >= 45) at else null
    }

    /** "35.54M" -> 35540000 */
    fun amount(text: String): Double? {
        val m = Regex("^([0-9][0-9.,]*)\\s*([KMB]?)$", RegexOption.IGNORE_CASE).find(text.trim()) ?: return null
        val n = m.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        return n * when (m.groupValues[2].uppercase()) { "K" -> 1e3; "M" -> 1e6; "B" -> 1e9; else -> 1.0 }
    }
}
