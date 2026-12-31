package online.dtrade.tilesbot.core

import online.dtrade.tilesbot.core.Vision.find
import online.dtrade.tilesbot.core.Vision.greenButton
import online.dtrade.tilesbot.core.Vision.has
import kotlin.math.abs

interface Phone {
    fun look(): Screen
    fun tap(x: Int, y: Int)
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long)
    fun back()
    fun sleep(ms: Long)
    fun launchGame()
    fun gameInFront(): Boolean
    fun log(msg: String)
    /** Keep a picture of the current screen so a problem can be looked at later. */
    fun saveShot(tag: String)
    fun stopRequested(): Boolean
    /** mail, quests, search, back, close */
    fun icon(name: String): Icon
}

data class Settings(
    val mail: Boolean = true,
    val quests: Boolean = true,
    val crates: Boolean = true,
    val donate: Boolean = true,
    val gather: Boolean = true,
    /** AUTO, FOOD, WOOD, METAL or GAS */
    val resource: String = "AUTO",
    val maxMarches: Int = 5,
)

/** Ends the run on purpose. */
class BotStop(msg: String) : Exception(msg)

/** One task could not go on; the run continues with the next task. */
class TaskFail(msg: String) : Exception(msg)

class Bot(private val p: Phone, private val cfg: Settings) {

    companion object {
        /** Stock levels that count as "full" when choosing what to gather. */
        val TARGET = mapOf("WOOD" to 200e6, "FOOD" to 200e6, "METAL" to 50e6, "GAS" to 20e6)
    }

    fun run() {
        p.log("Run started")
        start()
        if (cfg.mail) task("Mail") { mail() }
        if (cfg.quests) task("Quests") { quests() }
        if (cfg.crates) task("Alliance crates") { crates() }
        if (cfg.donate) task("Alliance donations") { donate() }
        if (cfg.gather) task("Gathering") { gather() }
        if (cfg.quests && cfg.donate) task("Quests again") { quests() }
        p.log("Run finished")
    }

    private fun task(name: String, body: () -> Unit) {
        try {
            if (!home(12)) throw TaskFail("could not reach the main screen")
            body()
            p.log("$name: done")
        } catch (e: TaskFail) {
            p.log("$name: skipped - ${e.message}")
            p.saveShot(name)
        }
    }

    // ---------- basics ----------

    private fun look(): Screen {
        if (p.stopRequested()) throw BotStop("Stopped by you")
        return p.look()
    }

    private fun tap(x: Int, y: Int, wait: Long = 1800) {
        if (p.stopRequested()) throw BotStop("Stopped by you")
        p.tap(x, y)
        p.sleep(wait)
    }

    private fun tap(w: Word, wait: Long = 1800) = tap(w.cx, w.cy, wait)

    /**
     * The main menu's labels. Chat lines sit right above the menu and also contain words like
     * "Alliance" or "Settlement", so a label only counts when it is the whole text and in the
     * same row as the other menu labels.
     */
    private fun menu(s: Screen): Map<String, Word> {
        val names = listOf("Exploration", "Heroes", "Alliance", "Store", "Backpack", "Settlement", "Wilderness")
        val found = s.words.filter { it.cy > s.height * 85 / 100 }
            .mapNotNull { w -> names.firstOrNull { almost(canon(it), w.key) }?.let { it to w } }
        val row = found.map { (_, w) -> found.filter { abs(it.second.cy - w.cy) <= 14 } }
            .maxWithOrNull(compareBy({ r -> r.map { it.first }.distinct().size }, { r -> r.first().second.cy }))
            ?: return emptyMap()
        if (row.map { it.first }.distinct().size < 3) return emptyMap()
        val m = row.toMap().toMutableMap()
        val a = m["Heroes"]; val b = m["Store"]
        if ("Alliance" !in m && a != null && b != null) // it sits exactly between these two
            m["Alliance"] = Word("Alliance", (a.l + b.l) / 2, a.t, (a.r + b.r) / 2, a.b)
        return m
    }

    fun isHome(s: Screen) = menu(s).isNotEmpty()

    private fun townButton(s: Screen) = menu(s)["Settlement"]
    private fun wildButton(s: Screen) = menu(s)["Wilderness"]

    private fun tapIcon(name: String, x: IntRange, y: IntRange) {
        val at = p.icon(name).find(look(), x.first, y.first, x.last, y.last)
            ?: throw TaskFail("could not see the $name icon")
        tap(at.first, at.second)
    }

    /** Handles the screens we recognise. Returns true if it did something. */
    private fun closeSomething(s: Screen): Boolean {
        if (has(s, "another device") || has(s, "logged in elsewhere"))
            throw BotStop("The account was opened on another device - leaving it alone")
        if (has(s, "Welcome back")) greenButton(s, "Confirm")?.let { tap(it, 2500); return true }
        if (has(s, "Update")) find(s, "Later")?.let { tap(it); return true }
        if (has(s, "Quit") || has(s, "Exit game")) find(s, "Cancel")?.let { tap(it); return true }
        val low = s.height * 70 / 100
        val t = find(s, "Tap to close", minY = low) ?: find(s, "Tap to continue", minY = low)
            ?: find(s, "Tap anywhere to", minY = low)
        if (t != null) { tap(t); return true }
        p.icon("back").find(s, 0, s.height * 85 / 100, s.width / 2, s.height)
            ?.let { tap(it.first, it.second); return true }
        p.icon("close").find(s, s.width / 2, 0, s.width, s.height * 65 / 100)
            ?.let { tap(it.first, it.second); return true }
        return false
    }

    private fun start() {
        if (!p.gameInFront()) p.launchGame()
        p.sleep(5000)
        // Loading takes 1-2 minutes. Only touch screens we recognise; never press back while loading.
        repeat(45) {
            if (!p.gameInFront()) { p.launchGame(); p.sleep(6000) }
            val s = look()
            if (s.width > s.height) throw BotStop("Turn the phone upright (portrait) and start again")
            if (isHome(s)) {
                // sale pop-ups appear a moment after the main screen
                p.sleep(3000)
                if (home(12)) { p.log("Game is open"); return }
            } else if (!closeSomething(s)) p.sleep(4000)
        }
        p.saveShot("start")
        throw BotStop("The game did not reach the main screen")
    }

    private fun home(rounds: Int): Boolean {
        repeat(rounds) {
            if (!p.gameInFront()) { p.launchGame(); p.sleep(6000) }
            val s = look()
            if (isHome(s)) return true
            if (!closeSomething(s)) { p.back(); p.sleep(1500) }
        }
        return false
    }

    private fun closeReward() {
        repeat(4) {
            val s = look()
            val t = find(s, "Tap to continue", minY = s.height / 2)
            if (t != null) tap(t, 1300)
            else if (has(s, "Congrats")) tap(s.width / 2, s.height - 90, 1300)
            else return
        }
    }

    private fun town() = go("settlement", { wildButton(it) }, { townButton(it) })
    private fun wild() = go("wilderness", { townButton(it) }, { wildButton(it) })

    /** The big button bottom right always names the other place. */
    private fun go(name: String, there: (Screen) -> Word?, button: (Screen) -> Word?) {
        repeat(3) {
            val s = look()
            if (there(s) != null) return
            val b = button(s)
            if (b != null) tap(b.cx, b.cy - 24, 6000) else home(8)
        }
        throw TaskFail("could not open the $name")
    }

    private fun expect(title: String): Screen {
        repeat(3) {
            val s = look()
            if (has(s, title)) return s
            p.sleep(1200)
        }
        throw TaskFail("\"$title\" did not open")
    }

    // ---------- tasks ----------

    fun mail() {
        val h = look()
        tapIcon("mail", h.width / 2..h.width, h.height / 2..h.height - 90)
        expect("Read & Claim")
        for ((tab, dx) in listOf("Reports" to 133, "System" to -2, "Alliance" to -136)) {
            val s = look()
            val top = find(s, "Mail", maxY = 260)?.cy ?: 30
            // the news ticker can cover a tab's name; then use its place under the title
            val w = s.words.firstOrNull { it.key == canon(tab) && it.cy in top + 40..top + 150 }
            tap(w?.cx ?: (s.width / 2 + dx), w?.cy ?: (top + 92), 1300)
            greenButton(look(), "Read & Claim")?.let { tap(it, 2500); p.log("Collected $tab mail"); closeReward() }
        }
        home(6)
    }

    fun quests() {
        val h = look()
        tapIcon("quests", 0..h.width / 3, h.height / 2..h.height - 90)
        val s = expect("Daily")
        claimAll()
        (lowest(look(), "Growth") ?: lowest(s, "Growth"))?.let { tap(it, 1500); claimAll() }
        home(6)
    }

    private fun lowest(s: Screen, label: String) =
        s.words.filter { it.key.contains(canon(label)) }.maxByOrNull { it.cy }

    private fun claimAll() {
        val b = greenButton(look(), "Claim All") ?: return
        p.log("Claimed all")
        tap(b, 2500)
        closeReward()
    }

    private fun openAlliance(tile: String, title: String) {
        val h = look()
        val nav = menu(h)["Alliance"] ?: throw TaskFail("no Alliance button")
        tap(nav.cx, nav.cy - 24, 2500)
        val s = expect("Rankings")
        // the notice board above the tiles is free text, so take the lowest match
        val w = s.words.filter { it.key.contains(canon(tile)) && it.cy > 300 && it.text.length < tile.length + 5 }
            .maxByOrNull { it.cy } ?: throw TaskFail("no $tile button")
        tap(w, 2200)
        expect(title)
    }

    fun crates() {
        openAlliance("Crates", "Alliance Crate")
        claimAll()
        val gift = look().words.filter { it.key.contains(canon("Alliance Gift")) }.minByOrNull { it.cy }
        if (gift != null) { tap(gift, 1500); claimAll() }
        for (i in 1..30) { // some game versions have no Claim All here
            val b = greenButton(look(), "Claim", exact = true) ?: break
            tap(b, 1000)
            closeReward()
        }
        home(6)
    }

    fun donate() {
        openAlliance("Tech", "Alliance Tech")
        val t = look()
        val title = find(t, "Alliance Tech", maxY = 260)?.cy ?: 26
        val tab = find(t, "Alliance Skills", maxY = title + 160)
        tap(tab?.cx ?: (t.width / 2 + 226), tab?.cy ?: (title + 100), 1800)
        val at = Vision.recommendedSkill(look()) ?: throw TaskFail("no recommended skill found")
        tap(at.first, at.second, 1800)
        expect("Donation Chances")
        var n = 0
        // The gem Donate button is yellow and the used-up one is grey, so neither can match here.
        while (n < 25) {
            val b = greenButton(look(), "Donate") ?: break
            tap(b, 500); n++
        }
        p.log("Donated $n times")
        home(8)
    }

    // ---------- gathering ----------

    fun chooseResource(): String {
        if (cfg.resource != "AUTO") return cfg.resource
        town()
        val h = look()
        val bar = h.words.filter { it.cy < 170 && it.cx > h.width - 160 && Regex("[0-9][KMB]$").containsMatchIn(it.text.trim()) }
            .minByOrNull { it.cy } ?: throw TaskFail("could not see the resource bar")
        tap(bar)
        val s = expect("Resource Overview")
        val head = find(s, "Stock") ?: throw TaskFail("could not read the resource list")
        val rows = listOf("COAL", "WOOD", "FOOD", "METAL", "GAS")
        val stock = HashMap<String, Double>()
        for (w in s.words) {
            if (abs(w.cx - head.cx) > 80 || w.cy < head.cy + 40) continue
            val i = Math.round((w.cy - head.cy - 87) / 112f)
            val a = Vision.amount(w.text)
            if (a != null && i in rows.indices) stock[rows[i]] = a
        }
        home(6)
        val pick = TARGET.keys.filter { it in stock }.minByOrNull { stock[it]!! / TARGET[it]!! }
            ?: throw TaskFail("could not read the resource list")
        p.log("Lowest resource: $pick")
        return pick
    }

    /** Marches in use, or null when the counter is not shown. */
    fun marches(s: Screen): Pair<Int, Int>? {
        val title = s.words.firstOrNull { it.key.startsWith("MARCHES") && it.l < 140 } ?: return null
        return s.words.filter { abs(it.cy - title.cy) < 22 && it.l < 280 }
            .firstNotNullOfOrNull { Regex("(\\d)\\s*/\\s*(\\d)").find(it.text) }
            ?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
    }

    fun gather() {
        val res = chooseResource()
        wild()
        var sent = 0
        var misses = 0
        while (sent < cfg.maxMarches && misses < 3) {
            val m = marches(look())
            if (m != null && (m.first >= m.second || m.first >= cfg.maxMarches)) {
                p.log("Marches busy ${m.first}/${m.second}")
                break
            }
            if (sendOne(res, lowerLevel = misses > 0)) { sent++; misses = 0 } else misses++
            if (!home(6)) throw TaskFail("lost the map")
            wild()
        }
        p.log("Sent $sent march(es) to $res")
    }

    private fun sendOne(res: String, lowerLevel: Boolean): Boolean {
        fun button(s: Screen) = greenButton(s, "Search", minY = s.height / 2)
        var open: Word? = null
        for (i in 1..3) {
            val h = look()
            val at = p.icon("search").find(h, 0, h.height / 2, h.width / 3, h.height - 90)
            if (at != null) tap(at.first, at.second)
            open = button(look())
            if (open != null) break
            // the tap landed on the map while icons were moving
            home(4)
        }
        // everything in this panel is placed from its Search button
        val base = open ?: return false

        var label: Word? = null
        for (i in 1..3) {
            val s = look()
            label = s.words.firstOrNull {
                it.key == canon(res) && base.cy - it.cy in 200..310 && it.cx in 40..s.width - 30
            }
            if (label != null) break
            p.swipe(s.width - 120, base.cy - 290, s.width - 470, base.cy - 290, 500); p.sleep(1000)
        }
        val l = label ?: return false
        tap(l.cx, l.cy - 45, 1200)
        val s = look()
        // Infected tabs do not show this line, so the bot can never start a fight by mistake here.
        if (!has(s, "resource tiles")) return false
        if (lowerLevel) tap(base.cx - 299, base.cy - 158, 800)
        val search = button(look()) ?: return false
        tap(search, 7000)

        var g: Word? = null
        for (i in 1..3) { g = greenButton(look(), "Gather", exact = true); if (g != null) break; p.sleep(1500) }
        if (g == null) return false
        tap(g, 2300)
        val march = greenButton(look(), "March", exact = true) ?: return false
        tap(march, 3500)
        return !has(look(), "Troops Load")
    }
}
