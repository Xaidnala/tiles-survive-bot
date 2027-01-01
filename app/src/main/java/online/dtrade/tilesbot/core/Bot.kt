package online.dtrade.tilesbot.core

import online.dtrade.tilesbot.core.Vision.find
import online.dtrade.tilesbot.core.Vision.greenButton
import online.dtrade.tilesbot.core.Vision.has
import kotlin.math.abs

enum class TaskState { WAITING, RUNNING, DONE, SKIPPED }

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
    /** Tells the app how far the run is. */
    fun progress(task: String, state: TaskState, note: String = "") {}
    /** mail, quests, search, back, close */
    fun icon(name: String): Icon
}

data class Settings(
    /** Names of the tasks that are switched on, see Bot.TASKS */
    val on: Set<String> = Bot.TASKS.map { it.first }.toSet(),
    /** AUTO, FOOD, WOOD, METAL or GAS */
    val resource: String = "AUTO",
    val maxMarches: Int = 5,
    /** Do Intel only on alliance duel days that give points for it. */
    val intelOnDuelOnly: Boolean = true,
    /** Stamina that Intel must leave over. */
    val keepStamina: Int = 0,
    val recruitAdvanced: Boolean = true,
    val recruitStandard: Boolean = true,
    val arenaFights: Int = 5,
    val maxDonations: Int = 25,
    val barracks: Set<Int> = setOf(1, 2, 3),
    val maxBuilds: Int = 2,
    val seasonSlot: Boolean = true,
    /** Research sections in order of priority. Empty means any unfinished one. */
    val sections: List<String> = emptyList(),
)

/** Ends the run on purpose. */
class BotStop(msg: String) : Exception(msg)

/** One task could not go on; the run continues with the next task. */
class TaskFail(msg: String) : Exception(msg)

class Bot(private val p: Phone, private val cfg: Settings) {

    companion object {
        /** Name to title, in running order. */
        val TASKS = listOf(
            "vip" to "VIP chests", "signin" to "Event sign-in", "recruit" to "Free recruitment",
            "shop" to "Free shop rewards", "mail" to "Mail", "rally" to "Daily rally",
            "research" to "Research", "train" to "Troop training", "build" to "Building", "explore" to "Exploration chest", "arena" to "Arena",
            "honor" to "Honor Expedition", "intel" to "Intel Post", "crates" to "Alliance crates",
            "donate" to "Alliance donations", "gather" to "Gathering", "quests" to "Quests"
        )
        /** These spend a lot of resources, so they start switched off. */
        val OFF_AT_FIRST = setOf("research", "train", "build")
        /** The sections of the research page, in the game's order. */
        val SECTIONS = listOf("Development", "Economic", "Heroes", "Troops", "Intel Post", "Alliance Duel",
            "Special Forces", "Infected Conquest", "Doomsday Express", "Stalwart Power", "Rover Power",
            "Aeronaut Power", "Might of the Ocean")
        private val TIME = Regex("\\d\\d:\\d\\d:\\d\\d")
        /** Stock levels that count as "full" when choosing what to gather. */
        val TARGET = mapOf("WOOD" to 200e6, "FOOD" to 200e6, "METAL" to 50e6, "GAS" to 20e6)
    }

    fun run() {
        p.log("Run started")
        start()
        // The rally goes early so its march is home again before gathering starts; quests go last
        // because the other tasks finish them.
        for ((name, title) in TASKS) if (name in cfg.on) task(name, title) {
            when (name) {
                "vip" -> vip()
                "signin" -> signIn()
                "research" -> research()
                "train" -> train()
                "build" -> build()
                "recruit" -> recruit()
                "shop" -> freeShop()
                "mail" -> mail()
                "rally" -> rally()
                "explore" -> explore()
                "arena" -> arena()
                "honor" -> honor()
                "intel" -> intel()
                "crates" -> crates()
                "donate" -> donate()
                "gather" -> gather()
                "quests" -> quests()
            }
        }
        p.log("Run finished")
    }

    private fun task(key: String, name: String, body: () -> Unit) {
        p.progress(key, TaskState.RUNNING)
        try {
            if (!home(12)) throw TaskFail("could not reach the main screen")
            body()
            p.progress(key, TaskState.DONE)
            p.log("$name: done")
        } catch (e: TaskFail) {
            p.progress(key, TaskState.SKIPPED, e.message.orEmpty())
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
    internal fun menu(s: Screen): Map<String, Word> {
        val names = listOf("Exploration", "Heroes", "Alliance", "Store", "Backpack", "Settlement", "Wilderness")
        val found = s.words.filter { it.cy > s.height * 85 / 100 }.flatMap { w ->
            val one = names.firstOrNull { almost(canon(it), w.key) }
            if (one != null) return@flatMap listOf(one to w)
            // Neighbouring labels are sometimes read as one text: "Backpack Wilderness----"
            val inside = names.filter { w.key.contains(canon(it)) }
            if (inside.size < 2 || inside.sumOf { canon(it).length } < w.key.length - 2) return@flatMap emptyList()
            inside.map { n ->
                val k = canon(n); val i = w.key.indexOf(k); val px = (w.r - w.l).toFloat() / w.key.length
                n to Word(n, (w.l + i * px).toInt(), w.t, (w.l + (i + k.length) * px).toInt(), w.b)
            }
        }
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
        for (i in 1..3) { // a speech bubble can cover an icon for a few seconds
            val at = p.icon(name).find(look(), x.first, y.first, x.last, y.last)
            if (at != null) { tap(at.first, at.second); return }
            p.sleep(2500)
        }
        throw TaskFail("could not see the $name icon")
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
        p.icon("back").find(s, 0, s.height * 78 / 100, s.width / 2, s.height)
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
        // the page opens on whichever tab was used last, so open all three
        for (name in listOf("Season", "Growth", "Daily")) {
            val t = lowest(look(), name) ?: lowest(s, name) ?: continue
            tap(t, 1500)
            claimAll()
            for (i in 1..12) { // some finished tasks stay behind with their own button
                val b = greenButton(look(), "Claim", exact = true) ?: break
                tap(b, 1500); p.log("Claimed a $name task"); closeReward()
            }
        }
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
        val w = s.words.filter { Vision.same(it.key, canon(tile)) && it.cy > 300 }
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
        while (n < cfg.maxDonations) {
            val b = greenButton(look(), "Donate") ?: break
            tap(b, 500); n++
        }
        p.log("Donated $n times")
        home(8)
    }

    // ---------- free rewards ----------

    fun vip() {
        val h = look()
        tap(find(h, "VIP", maxY = 170) ?: throw TaskFail("no VIP button"))
        val s = expect("VIP Benefits")
        greenButton(s, "Claim", exact = true)?.let { tap(it); p.log("Claimed the VIP chest"); closeReward() }
        // The points chest has no text, so it is only opened while it shows its red dot.
        val t = look()
        val title = find(t, "VIP Benefits") ?: return
        val x = t.width / 2 + 266; val y = title.cy - 88
        if (Vision.redDot(t, x + 10, y - 50, x + 55, y - 10)) { tap(x, y); p.log("Claimed VIP points"); closeReward() }
    }

    fun recruit() {
        val h = look()
        tapIcon("recruit", h.width / 2..h.width, h.height / 2..h.height - 90)
        expect("Hero Recruitment")
        for (tab in listOf("Advanced", "Standard")) {
            if (!(if (tab == "Advanced") cfg.recruitAdvanced else cfg.recruitStandard)) continue
            val s = look()
            val t = s.words.firstOrNull { almost(it.key, canon(tab)) && it.cy > s.height * 85 / 100 } ?: continue
            tap(t, 2200)
            // Paid draws are yellow. A free one is green and says so.
            val free = greenButton(look(), "Free") ?: continue
            tap(free, 8000)
            p.log("$tab: free recruitment")
            // Never press Skip here: "Recruit again" appears at the same place.
            for (i in 1..12) {
                val r = look()
                if (has(r, "Recruitment Result")) break
                find(r, "Tap to", minY = r.height * 70 / 100)?.let { tap(it) }
                p.sleep(2500)
            }
            val r = look()
            if (!has(r, "Recruitment Result")) throw TaskFail("the result did not appear")
            closeSomething(r)
        }
    }

    fun freeShop() {
        val h = look()
        val gems = h.words.filter { it.cx > h.width - 160 && it.cy in 60..190 && Regex("[0-9][KMB]?$").containsMatchIn(it.text.trim()) }
            .maxByOrNull { it.cy } ?: throw TaskFail("could not see the gem chest")
        tap(gems, 2500)
        expect("In-App Purchase")
        // Everything at the top sits lower on phones with a camera cut-out.
        val inset = (gems.cy - 104).coerceIn(0, 140)
        collectHere(inset)
        // A tab with something free has a red dot, so the sale-only tabs are never opened.
        for (i in 1..2) { p.swipe(150, 65 + inset, look().width - 120, 65 + inset, 500); p.sleep(900) }
        var opened = 0
        for (part in 1..6) {
            val tried = HashSet<Int>()
            while (opened < 10) {
                val s = look()
                val dot = Vision.redDots(s, 8 + inset, 34 + inset).firstOrNull { x ->
                    x in 130..s.width - 85 && tried.none { abs(it - x) < 20 } && !Vision.isOpenTab(s, x - 155, 30 + inset)
                } ?: break
                tried.add(dot); opened++
                tap(dot - 85, 65 + inset, 2000)
                collectHere(inset)
            }
            val before = look().words.filter { it.cy in 50 + inset..100 + inset }.map { it.key }
            p.swipe(look().width - 120, 65 + inset, 200, 65 + inset, 500); p.sleep(900)
            val after = look()
            if (after.words.filter { it.cy in 50 + inset..100 + inset }.map { it.key } == before) break
        }
        if (opened == 0) p.log("No free tabs in the shop")
        home(6)
    }

    /** Takes what is free on the open shop page. */
    private fun collectHere(inset: Int) {
        for (i in 1..3) {
            val c = greenButton(look(), "Collect") ?: break
            tap(c, 2500); p.log("Collected a pass reward"); closeReward()
        }
        val s = look()
        s.words.firstOrNull { it.key == "FREE" && it.cy - inset in 200..480 && Vision.noPrice(s, it) }
            ?.let { tap(it.cx, it.cy - 33, 2000); p.log("Opened a free chest"); closeReward() }
    }

    fun signIn() {
        val h = look()
        val inset = ((find(h, "VIP", maxY = 170)?.cy ?: 69) - 69).coerceIn(0, 140)
        val e = h.words.firstOrNull { Vision.same(it.key, canon("Events")) && it.cx > h.width / 2 && it.cy < h.height / 2 }
            ?: throw TaskFail("no Events button")
        tap(e.cx, e.cy - 30, 2500)
        var tab: Word? = null
        for (i in 1..8) {
            val s = look()
            tab = s.words.firstOrNull { Vision.same(it.key, canon("Sign-In")) && it.cy < 110 + inset }
            if (tab != null) break
            p.swipe(s.width - 120, 65 + inset, 120, 65 + inset, 500); p.sleep(900)
        }
        tap(tab ?: throw TaskFail("no Sign-In page"), 2200)
        expect("Days Signed")
        var got = 0
        // today's square: its red dot sits at the top right corner
        val s = look()
        for (y in 470 + inset..s.height - 200 step 20) {
            val dot = Vision.redDots(s, y, y + 26).firstOrNull() ?: continue
            tap(dot - 57, y + 75, 2000); closeReward(); got++
            break
        }
        // the 7, 15 and 22 day gifts
        val t = look()
        Vision.redDots(t, 258 + inset, 292 + inset).firstOrNull()?.let { tap(it - 45, 318 + inset, 2000); closeReward(); got++ }
        p.log(if (got > 0) "Collected $got sign-in reward(s)" else "Already signed in today")
    }

    // ---------- growing the settlement ----------

    /** Opens one of the three lists at the top left of the settlement. */
    private fun openList(icon: String, title: String): Screen {
        town()
        val h = look()
        tapIcon(icon, 0..h.width / 4, 120..h.height / 2)
        return expect(title)
    }

    /** The label under a round button that appears around a building. */
    private fun roundButton(s: Screen, label: String): Word? =
        if (menu(s).isNotEmpty()) null else s.words.firstOrNull { it.key == canon(label) }

    fun train() {
        var started = 0
        for (n in cfg.barracks.sorted()) {
            val s = openList("train", "Troop Training")
            val row = s.words.firstOrNull { Vision.same(it.key, canon("Barracks $n")) || it.key == canon("Barracks$n") }
            val busy = row == null || s.words.any { it.cy - row.cy in 20..65 && TIME.containsMatchIn(it.text) }
            // On a busy row the arrow opens the Speedup window, so it is never touched.
            val free = row != null && s.words.any { it.cy - row.cy in 20..65 && (it.key.startsWith("COMP") || it.key.startsWith(canon("Idle"))) }
            if (busy || !free) { home(6); continue }
            tap(s.width / 2 + 234, row!!.cy + 21, 4000)
            for (i in 1..4) {
                val b = look()
                if (has(b, "Troop Capacity")) break
                if (roundButton(b, "Speedup") != null) break
                val t = roundButton(b, "Train")
                if (t != null) tap(t.cx, t.cy - 55, 3000)
                else tap(b.width / 2 + 8, b.height / 2 - 100, 2500) // collects finished troops, then opens the buttons
            }
            if (has(look(), "Troop Capacity")) {
                val go = greenButton(look(), "Train", exact = true)
                if (go != null) { tap(go, 2500); started++; p.log("Barracks $n: training started") }
            }
            if (!home(8)) throw TaskFail("could not leave the barracks")
        }
        p.log(if (started > 0) "Started training in $started barracks" else "All chosen barracks are busy")
    }

    fun build() {
        var started = 0
        for (i in 1..cfg.maxBuilds) {
            val s = openList("build", "Construction")
            val idle = s.words.filter { it.key.startsWith(canon("Idle")) }.filter { w ->
                cfg.seasonSlot || s.words.none { has(it, "Season") && w.cy - it.cy in 20..65 }
            }.minByOrNull { it.cy }
            if (idle == null) { if (started == 0) p.log("All builders are busy"); home(6); break }
            tap(s.width / 2 + 234, idle.cy - 22, 4500) // jumps to the building the game suggests
            val b = look()
            val up = roundButton(b, "Upgrade")
            if (up == null || roundButton(b, "Speedup") != null) { home(8); throw TaskFail("the game suggested no building") }
            val name = b.words.filter { up.cy - it.cy in 180..320 && it.text.length > 3 }.maxByOrNull { it.r - it.l }?.text ?: "building"
            tap(up.cx, up.cy - 57, 3000)
            val go = greenButton(look(), "Upgrade", exact = true)
            if (go == null) { home(8); throw TaskFail("$name needs more resources or another building first") }
            tap(go, 3000)
            started++
            p.log("Upgrading $name")
            if (!home(8)) throw TaskFail("could not get back to the settlement")
        }
    }

    private fun has(w: Word, label: String) = w.key.contains(canon(label))

    fun research() {
        for (slot in 1..2) {
            val s = openList("research", "Research Slots")
            val idle = s.words.firstOrNull { it.key.startsWith(canon("Idle")) }
            if (idle == null) {
                val next = s.words.mapNotNull { Regex("(\\d+d )?\\d\\d:\\d\\d:\\d\\d").find(it.text)?.value }.minWithOrNull(
                    compareBy({ it.contains("d") }, { it }))
                p.log("Both labs are busy" + if (next != null) ", next one free in $next" else "")
                home(6)
                return
            }
            // never press a button that says Speed up
            if (s.words.any { it.cx > s.width / 2 + 100 && abs(it.cy - idle.cy) < 50 && it.key.contains("SPEED") }) {
                home(6); throw TaskFail("could not find the free lab's button")
            }
            tap(s.width / 2 + 191, idle.cy, 4000)
            openTechs()
            if (!startResearch()) { home(10); throw TaskFail("nothing in the chosen sections can be researched now") }
            if (!home(10)) throw TaskFail("could not leave the research page")
        }
    }

    private fun openTechs() {
        for (i in 1..6) {
            val s = look()
            if (has(s, "Settlement Techs")) return
            val r = roundButton(s, "Research")
            val lab = s.words.firstOrNull { it.key == "IABI" || it.key == "IAB2" }
            when {
                r != null -> tap(r.cx, r.cy - 57, 3500)
                lab != null -> tap(lab.cx, lab.cy + 12, 3000)
                menu(s).isEmpty() && techNodes(s).isNotEmpty() -> closeSomething(s) // a section was open
                else -> tap(s.width / 2 + 8, s.height / 2 - 100, 3000)
            }
        }
        if (!has(look(), "Settlement Techs")) throw TaskFail("could not open the research page")
    }

    /** The "3/10" labels of a research section, without the two lab slots at the bottom. */
    private fun techNodes(s: Screen): List<Pair<Word, Pair<Int, Int>>> = s.words.mapNotNull { w ->
        if (w.cy > s.height - 150) return@mapNotNull null
        Regex("^(\\d{1,2})/(\\d{1,2})$").find(w.text.trim())?.let { w to (it.groupValues[1].toInt() to it.groupValues[2].toInt()) }
    }

    private fun startResearch(): Boolean {
        val wanted = cfg.sections.ifEmpty { SECTIONS }
        for (section in wanted) {
            // start every search from the top of the page
            for (i in 1..2) { val s = look(); p.swipe(s.width / 2, s.height * 35 / 100, s.width / 2, s.height * 80 / 100, 400); p.sleep(900) }
            var card: Word? = null
            for (i in 1..4) {
                val s = look()
                if (!has(s, "Settlement Techs")) throw TaskFail("lost the research page")
                val w = s.words.firstOrNull { Vision.same(it.key, canon(section)) && it.cy in 180..s.height - 140 }
                if (w != null) {
                    val maxed = s.words.any { Vision.same(it.key, canon("Maxed")) && w.cy - it.cy in 25..75 && abs(it.cx - w.cx) < 70 }
                    if (maxed) { if (cfg.sections.isNotEmpty()) p.log("$section is already maxed") } else card = w
                    break
                }
                p.swipe(s.width / 2, s.height * 75 / 100, s.width / 2, s.height * 35 / 100, 900); p.sleep(1300)
            }
            val c = card ?: continue
            tap(c.cx, c.cy - 110, 3000)
            if (researchIn(section)) return true
            closeSomething(look()) // back to the sections
            p.sleep(800)
        }
        return false
    }

    private fun researchIn(section: String): Boolean {
        for (part in 1..3) {
            val s = look()
            val open = techNodes(s).filter { (w, n) ->
                n.first < n.second && (Vision.isTeal(s, w.cx - 50, w.cy - 70) || Vision.isTeal(s, w.cx + 50, w.cy - 70)) &&
                    s.words.none { it.cy - w.cy in 15..50 && abs(it.cx - w.cx) < 90 && TIME.containsMatchIn(it.text) }
            }.sortedBy { it.first.cy }
            for ((w, _) in open.take(5)) {
                tap(w.cx, w.cy - 65, 2300)
                val d = look()
                val go = greenButton(d, "Research", exact = true)
                if (go != null) {
                    val name = d.words.filter { it.cy < go.cy - 500 }.maxByOrNull { it.b - it.t }?.text ?: "a tech"
                    tap(go, 2500)
                    p.log("$section: researching $name")
                    return true
                }
                if (techNodes(d).none { it.first.text == w.text }) closeSomething(d)
            }
            // the page opens at the newest techs; older unfinished ones are above
            p.swipe(s.width / 2, s.height * 35 / 100, s.width / 2, s.height * 75 / 100, 800); p.sleep(1300)
        }
        p.log("$section: nothing available now")
        return false
    }

    // ---------- fights ----------

    private fun openExploration(): Screen {
        val nav = menu(look())["Exploration"] ?: throw TaskFail("no Exploration button")
        tap(nav.cx, nav.cy - 24, 3000)
        return expect("Honor")
    }

    private fun mode(s: Screen, label: String): Word? =
        s.words.filter { Vision.same(it.key, canon(label)) && it.cy > s.height * 90 / 100 }.minByOrNull { it.cx }

    fun explore() {
        val s = openExploration()
        val c = greenButton(s, "Claim", exact = true) ?: return
        tap(c)
        greenButton(look(), "Receive")?.let { tap(it); p.log("Collected the exploration chest"); closeReward() }
    }

    /** Waits for a fight to end. Returns true for a victory, null when it took too long. */
    private fun fight(): Boolean? {
        for (i in 1..70) {
            val s = look()
            val t = find(s, "Tap anywhere to continue", minY = s.height * 70 / 100)
                ?: find(s, "Tap to continue", minY = s.height * 70 / 100)
            if (t != null) {
                val won = has(s, "Victory")
                tap(t, 3500)
                return won
            }
            p.sleep(3000)
        }
        return null
    }

    fun arena() {
        val s = openExploration()
        tap(mode(s, "Arena") ?: throw TaskFail("no Arena button"), 3500)
        var fights = 0
        while (fights < cfg.arenaFights) {
            var list = look()
            if (!has(list, "Challenge List")) {
                val b = greenButton(list, "Challenge", exact = true) ?: break
                tap(b, 2500)
                list = expect("Challenge List")
            }
            // Only free attempts: more attempts would cost tickets or gems.
            val left = list.words.filter { it.cy < list.height * 45 / 100 }
                .firstNotNullOfOrNull { Regex("(\\d)\\s*/\\s*5").find(it.text) }?.groupValues?.get(1)?.toInt()
                ?: throw TaskFail("could not read the arena attempts")
            if (left == 0) break
            val buttons = list.words.filter { Vision.same(it.key, canon("Challenge")) && it.cx > list.width / 2 }
            val rows = buttons.mapNotNull { b ->
                list.words.filter { abs(it.cy - 25 - b.cy) < 22 && it.cx < b.l - 40 }
                    .mapNotNull { w -> Regex("[0-9.,]+\\s*[KMB]").find(w.text)?.let { Vision.amount(it.value.replace(" ", "")) } }
                    .firstOrNull()?.let { b to it }
            }
            val pick = rows.minByOrNull { it.second } ?: throw TaskFail("could not read the opponents")
            tap(pick.first, 5000)
            val start = greenButton(look(), "Start", exact = true) ?: throw TaskFail("the fight did not open")
            tap(start, 12000)
            val won = fight() ?: throw TaskFail("the fight did not end")
            fights++
            p.log("Arena fight $fights: ${if (won) "won" else "lost"}")
        }
        p.log("Arena fights: $fights")
    }

    fun honor() {
        val s = openExploration()
        val b = s.words.filter { Vision.same(it.key, canon("Expedition")) && it.cy > s.height * 90 / 100 }.minByOrNull { it.cy }
            ?: throw TaskFail("no Honor Expedition button")
        tap(b, 4000)
        for (city in 1..4) {
            if (!has(look(), "Reset in")) throw TaskFail("could not see the expedition")
            val select = greenButton(look(), "Select", exact = true)
            if (select != null) {
                tap(select, 2800)
                val quick = greenButton(look(), "Quick", minY = look().height * 3 / 4)
                if (quick != null) {
                    tap(quick, 2800)
                    // the first tap sometimes only closes a hint
                    greenButton(look(), "Quick Challenge")?.let { tap(it, 2800) }
                    greenButton(look(), "Start", exact = true)?.let { tap(it, 4000) }
                    for (i in 1..30) {
                        val r = look()
                        val ok = greenButton(r, "Confirm")
                        if (ok != null) { tap(ok, 2500); p.log("Expedition stages cleared"); break }
                        val skip = r.words.firstOrNull { it.key == canon("Skip") && it.cy > r.height * 85 / 100 }
                        if (skip != null) tap(skip, 2500) else p.sleep(2500)
                    }
                }
                // back from the stage map to the city page
                if (!has(look(), "Reset in")) { closeSomething(look()); p.sleep(1500) }
                if (isHome(look())) return
            }
            val c = look()
            tap(c.width / 2 + 240, find(c, "Rules")?.let { it.cy - 145 } ?: 110, 2000) // next city
        }
    }

    /** Reads today's alliance duel page. Returns false when Intel gives no points or no duel is running. */
    private fun duelCountsIntel(): Boolean {
        val h = look()
        val at = p.icon("duel").find(h, h.width / 2, 120, h.width, h.height * 60 / 100)
        if (at == null) { p.log("No alliance duel icon today"); return false }
        tap(at.first, at.second, 3000)
        expect("Complete these tasks")
        var found = false
        for (i in 1..4) { // the task list is longer than the screen
            val s = look()
            val head = find(s, "Complete these tasks") ?: break
            val row = s.words.firstOrNull { it.cy > head.cy + 20 && it.key.contains(canon("Intel Mission")) }
            if (row != null) {
                val points = s.words.firstOrNull { it.cx > row.r && abs(it.cy - row.cy) < 20 && it.text.contains('+') }
                p.log("Duel today counts Intel missions ${points?.text ?: ""}")
                found = true
                break
            }
            p.swipe(s.width / 2, head.cy + 330, s.width / 2, head.cy + 80, 600); p.sleep(1200)
        }
        if (!home(6)) throw TaskFail("could not leave the duel page")
        return found
    }

    fun intel() {
        if (cfg.intelOnDuelOnly && !duelCountsIntel()) {
            p.log("Intel saved for a duel day that counts it")
            return
        }
        wild()
        val h = look()
        tapIcon("intel", 0..h.width / 3, h.height / 2..h.height - 90)
        expect("Intel Post")
        for (round in 1..8) {
            greenButton(look(), "Claim All")?.let { tap(it, 3500); closeReward() }
            val s = look()
            val quick = greenButton(s, "Quick Complete") ?: break
            val cost = s.words.firstOrNull { abs(it.cx - quick.cx) < 60 && quick.cy - it.cy in 15..60 }
                ?.text?.filter(Char::isDigit)?.toIntOrNull()
            val stamina = s.words.filter { it.cy < 70 && it.cx > s.width / 2 + 180 }
                .firstNotNullOfOrNull { it.text.trim().toIntOrNull() }
            // Without enough stamina the game offers to buy some, so do not even open that.
            if (cost == null || stamina == null || cost > stamina - cfg.keepStamina) {
                p.log("Intel stopped: needs ${cost ?: "?"} stamina, has ${stamina ?: "?"}" +
                    if (cfg.keepStamina > 0) ", keeping ${cfg.keepStamina}" else "")
                break
            }
            tap(quick, 3500)
            p.log("Intel tasks completed for $cost stamina")
            closeReward()
        }
        greenButton(look(), "Claim All")?.let { tap(it, 3000); closeReward() }
    }

    fun rally() {
        wild()
        marches(look())?.let { if (it.first >= it.second) throw TaskFail("all marches are busy") }
        val base = openSearch() ?: throw TaskFail("the search panel did not open")
        val target = look().words.firstOrNull {
            it.key.contains(canon("Roaming Infected")) && base.cy - it.cy in 200..310
        } ?: throw TaskFail("no Roaming Infected in the list")
        tap(target.cx, target.cy - 45, 1200)
        val search = greenButton(look(), "Search", minY = look().height / 2) ?: throw TaskFail("no Search button")
        tap(search, 5000)
        val s = look()
        val info = find(s, "First Kill Reward")
        if (info == null || !Regex("[0Oo]\\s*/\\s*[1Il]").containsMatchIn(info.text)) {
            p.log("Today's first kill reward is already taken or not shown")
            return
        }
        tap(greenButton(s, "Rally", exact = true) ?: throw TaskFail("no Rally button"), 4500)
        var r = look()
        if (!has(r, "Rally Duration")) { p.sleep(2500); r = look() }
        val launch = greenButton(r, "Launch", exact = true) ?: throw TaskFail("the rally window did not open")
        if (!has(r, "troops are stronger")) { p.log("The enemy is stronger - no rally started"); return }
        tap(launch, 3500)
        p.log("Rally started")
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

    /** Opens the search panel of the wilderness and returns its Search button. */
    private fun openSearch(): Word? {
        for (i in 1..3) {
            val h = look()
            val at = p.icon("search").find(h, 0, h.height / 2, h.width / 3, h.height - 90)
            if (at != null) tap(at.first, at.second)
            val s = look()
            greenButton(s, "Search", minY = s.height / 2)?.let { return it }
            // the tap landed on the map while icons were moving
            home(4)
        }
        return null
    }

    private fun sendOne(res: String, lowerLevel: Boolean): Boolean {
        fun button(s: Screen) = greenButton(s, "Search", minY = s.height / 2)
        // everything in this panel is placed from its Search button
        val base = openSearch() ?: return false

        var label: Word? = null
        for (i in 1..3) {
            val s = look()
            label = s.words.firstOrNull {
                Vision.same(it.key, canon(res)) && base.cy - it.cy in 200..310 && it.cx in 40..s.width - 30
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
