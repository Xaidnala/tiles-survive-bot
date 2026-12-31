package online.dtrade.tilesbot.core

import online.dtrade.tilesbot.core.Vision.find
import online.dtrade.tilesbot.core.Vision.greenButton
import online.dtrade.tilesbot.core.Vision.has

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
        private val CLOSE_X = listOf(650 to 88, 643 to 120, 661 to 62, 638 to 402, 670 to 693)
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

    fun isHome(s: Screen) =
        listOf("Heroes", "Store", "Backpack").count { has(s, it, minY = 1225) } >= 2

    private fun inTown(s: Screen) = has(s, "Wilderness", minY = 1225)
    private fun inWild(s: Screen) = has(s, "Settlement", minY = 1225)

    /** Handles the screens we recognise. Returns true if it did something. */
    private fun closeSomething(s: Screen): Boolean {
        if (has(s, "another device") || has(s, "logged in elsewhere"))
            throw BotStop("The account was opened on another device - leaving it alone")
        if (has(s, "Welcome back")) greenButton(s, "Confirm")?.let { tap(it, 2500); return true }
        if (has(s, "Update")) find(s, "Later")?.let { tap(it); return true }
        if (has(s, "Quit") || has(s, "Exit game")) find(s, "Cancel")?.let { tap(it); return true }
        val t = find(s, "Tap to close", minY = 1000) ?: find(s, "Tap to continue", minY = 1000)
            ?: find(s, "Tap anywhere to", minY = 1000)
        if (t != null) { tap(t); return true }
        if (Vision.isCream(s, 40, 1207) && Vision.isCream(s, 60, 1207)) { tap(50, 1205); return true }
        CLOSE_X.firstOrNull { Vision.isCloseX(s, it.first, it.second) }?.let { tap(it.first, it.second); return true }
        return false
    }

    private fun start() {
        if (!p.gameInFront()) p.launchGame()
        p.sleep(5000)
        // Loading takes 1-2 minutes. Only touch screens we recognise; never press back while loading.
        repeat(45) {
            if (!p.gameInFront()) { p.launchGame(); p.sleep(6000) }
            val s = look()
            if (s.height !in 1270..1290)
                throw BotStop("This screen shape (720x${s.height}) is not supported yet; the bot is made for 720x1280")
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
            if (!has(s, "Congrats") && !has(s, "Tap to continue", minY = 1000)) return
            tap(360, 1190, 1300)
        }
    }

    private fun town() {
        repeat(3) {
            val s = look()
            if (inTown(s)) return
            if (inWild(s)) tap(650, 1235, 5500) else home(8)
        }
        throw TaskFail("could not open the settlement")
    }

    private fun wild() {
        repeat(3) {
            val s = look()
            if (inWild(s)) return
            if (inTown(s)) tap(650, 1235, 6500) else home(8)
        }
        throw TaskFail("could not open the wilderness")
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
        tap(668, 1050)
        expect("Read & Claim")
        for (x in listOf(493, 358, 224)) { // Reports, System, Alliance
            tap(x, 122, 1300)
            greenButton(look(), "Read & Claim")?.let { tap(it, 2500); closeReward() }
        }
        home(6)
    }

    fun quests() {
        tap(40, 1052)
        expect("Daily")
        claimAll()
        tap(265, 1160, 1500) // Growth tasks tab
        claimAll()
        home(6)
    }

    private fun claimAll() {
        val b = greenButton(look(), "Claim All") ?: return
        tap(b, 2500)
        closeReward()
    }

    private fun openAlliance(tile: String, title: String) {
        tap(283, 1235, 2500)
        val s = expect("Rankings")
        val w = find(s, tile, minY = 560, maxY = 1100) ?: throw TaskFail("no $tile button")
        tap(w, 2200)
        expect(title)
    }

    fun crates() {
        openAlliance("Crates", "Alliance Crate")
        claimAll()
        tap(535, 575, 1500)
        claimAll()
        for (i in 1..30) { // some game versions have no Claim All here
            val b = greenButton(look(), "Claim", exact = true) ?: break
            tap(b, 1000)
            closeReward()
        }
        home(6)
    }

    fun donate() {
        openAlliance("Tech", "Alliance Tech")
        tap(586, 128, 1800)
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
        tap(650, 20)
        val s = expect("Resource Overview")
        val rows = listOf("COAL", "WOOD", "FOOD", "METAL", "GAS")
        val stock = HashMap<String, Double>()
        for (w in s.words) {
            if (w.cx !in 170..310 || w.cy < 460) continue
            val i = Math.round((w.cy - 507) / 112f)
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
    fun marches(s: Screen): Pair<Int, Int>? = s.words
        .filter { it.l < 240 && it.cy in 195..260 }
        .firstNotNullOfOrNull { Regex("(\\d)\\s*/\\s*(\\d)").find(it.text) }
        ?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }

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
        var open = false
        for (i in 1..3) {
            tap(45, 958, 1800)
            val s = look()
            if (greenButton(s, "Search", minY = 1100) != null) { open = true; break }
            // the tap landed on the map while icons were moving
            home(4)
        }
        if (!open) return false

        var label: Word? = null
        for (i in 1..3) {
            label = look().words.firstOrNull { it.cy in 930..980 && it.key == canon(res) && it.cx in 40..690 }
            if (label != null) break
            p.swipe(600, 920, 250, 920, 500); p.sleep(1000)
        }
        val l = label ?: return false
        tap(l.cx, 905, 1200)
        val s = look()
        // Infected tabs do not show this line, so the bot can never start a fight by mistake here.
        if (!has(s, "resource tiles")) return false
        if (lowerLevel) tap(60, 1052, 800)
        val search = greenButton(s, "Search", minY = 1100) ?: return false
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
