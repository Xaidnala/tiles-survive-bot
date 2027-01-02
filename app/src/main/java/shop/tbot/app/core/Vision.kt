package shop.tbot.app.core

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

/** True when the texts differ by at most one wrong, missing or extra letter. */
fun almost(a: String, b: String): Boolean {
    if (a == b) return true
    if (kotlin.math.abs(a.length - b.length) > 1) return false
    var i = 0
    while (i < a.length && i < b.length && a[i] == b[i]) i++
    return a.drop(i + 1) == b.drop(i + 1) || a.drop(i + 1) == b.drop(i) || a.drop(i) == b.drop(i + 1)
}

/** Joins the words of one text line, but starts a new entry at every wide gap (separate buttons). */
fun splitLine(parts: List<Word>): List<Word> {
    val out = ArrayList<Word>()
    for (w in parts.sortedBy { it.l }) {
        val p = out.lastOrNull()
        if (p != null && w.l - p.r < 0.6f * maxOf(w.b - w.t, p.b - p.t))
            out[out.size - 1] = Word(p.text + " " + w.text, p.l, minOf(p.t, w.t), w.r, maxOf(p.b, w.b))
        else out.add(w)
    }
    return out
}

/** "Barracks 1 Nuclear Level 2", "Oil Refinery -1 Lv.23" or "Power Plant Lvl 32" without the level. */
fun withoutLevel(text: String) = text.replace(Regex("\\s*\\b(nuclear\\s*level|level|lvl|lv)\\b?[\\s.]*[0-9lIO]+\\s*$", RegexOption.IGNORE_CASE), "").trim()

/** The same building. The number must match, because "Barracks 1" and "Barracks 2" differ by only one letter. */
fun sameBuilding(wanted: String, seen: String): Boolean {
    fun split(s: String): Pair<String, String> {
        val m = Regex("^(.*?)[\\s-]*([1-9lI|])$").find(s.trim())?.takeIf { it.groupValues[2][0].isDigit() || Regex("[\\s-][lI|]$").containsMatchIn(s.trim()) }
            ?: return canon(s) to ""
        return canon(m.groupValues[1]) to m.groupValues[2].replace(Regex("[lI|]"), "1")
    }
    val (a, n) = split(wanted); val (b, m) = split(seen)
    return (n.isEmpty() || n == m) && Vision.same(b, a) // "Barracks" means any of them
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

    /** A blue "go and fix this" button with arrows, which the game shows next to everything an upgrade still needs. */
    fun isMissing(s: Screen, y: Int): Boolean {
        var n = 0
        for (x in s.width / 2 + 208..s.width / 2 + 290 step 4) for (dy in -12..12 step 4) {
            val c = ch(s, x, y + dy) ?: continue
            if (abs(c[0] - 80) < 28 && abs(c[1] - 182) < 26 && abs(c[2] - 243) < 24) n++
        }
        return n >= 20
    }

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
            w.cy >= minY && (if (exact) same(w.key, k) else w.key.contains(k) || same(w.key, k)) && isGreenAround(s, w) && noPrice(s, w)
        }
    }

    /** No amount of real money close to this text. */
    fun noPrice(s: Screen, w: Word) =
        s.words.none { money.containsMatchIn(it.text) && abs(it.cx - w.cx) < 180 && abs(it.cy - w.cy) < 60 }

    /** The same label, allowing one misread letter in longer words ("Grates" for "Crates"). */
    fun same(a: String, b: String) = if (b.length >= 5) almost(a, b) else a == b

    /** X positions of the small red dots in a horizontal band. */
    fun redDots(s: Screen, y0: Int, y1: Int): List<Int> {
        val out = ArrayList<Int>()
        var first = -1; var last = -100
        fun close() { if (first >= 0 && last - first in 6..27) out.add((first + last) / 2); first = -1 }
        for (x in 0 until s.width step 3) {
            val red = (y0..y1 step 3).any { y -> ch(s, x, y)?.let { it[0] > 205 && it[1] < 90 && it[2] < 70 } ?: false }
            if (red) { if (x - last > 6) { close(); first = x }; last = x }
        }
        close()
        return out
    }

    /** The edge of an unlocked tech. Locked ones are grey. */
    fun isTeal(s: Screen, x: Int, y: Int): Boolean {
        val c = ch(s, x, y) ?: return false
        return c[2] - c[0] > 60 && c[1] - c[0] > 50
    }

    /** The cream colour of an opened shop tab. */
    fun isOpenTab(s: Screen, x: Int, y: Int): Boolean {
        val c = ch(s, x, y) ?: return false
        return c[0] > 225 && c[1] > 205 && c[2] > 170
    }

    /** The game's red "something to collect" dot inside the area. */
    fun redDot(s: Screen, x0: Int, y0: Int, x1: Int, y1: Int): Boolean {
        var n = 0
        for (x in x0..x1 step 3) for (y in y0..y1 step 3) {
            val c = ch(s, x, y) ?: continue
            if (c[0] > 205 && c[1] < 90 && c[2] < 70) n++
        }
        return n >= 14
    }

    private fun isGreenAround(s: Screen, w: Word): Boolean {
        val points = listOf(
            w.l - 8 to w.cy, w.r + 8 to w.cy, w.l - 14 to w.cy, w.r + 14 to w.cy,
            w.l - 20 to w.cy, w.r + 20 to w.cy, w.cx to w.b + 8, w.l to w.b + 8, w.r to w.b + 8,
            w.l to w.t - 8, w.r to w.t - 8
        )
        return points.count { isGreen(s, it.first, it.second) } >= 4
    }

    /** Centre of the skill tile that has the green "recommended" thumbs-up badge. */
    fun recommendedSkill(s: Screen): Pair<Int, Int>? {
        var best = 0
        var at: Pair<Int, Int>? = null
        for (x0 in s.width / 2 - 300..s.width / 2 + 200 step 8) for (y0 in 240..s.height - 220 step 8) {
            var n = 0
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
