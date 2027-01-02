package shop.tbot.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Switch
import android.widget.Toast
import shop.tbot.app.core.Bot
import shop.tbot.app.core.TaskState

@SuppressLint("SetTextI18n", "UseSwitchCompatOrMaterialCode", "BatteryLife")
class MainActivity : Activity() {
    private class Tab(val title: String, val icon: Int)
    private val tabs = listOf(
        Tab("Home", R.drawable.tab_home), Tab("Tasks", R.drawable.tab_tasks),
        Tab("Settings", R.drawable.tab_settings), Tab("Log", R.drawable.tab_log)
    )
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { BotService.prefs(this) }
    private val ui by lazy { Ui(this) }
    private val pages = ArrayList<View>()
    private val items = ArrayList<LinearLayout>()
    private var tab = 0
    private var seen = ""
    private var release: Updater.Release? = null

    private lateinit var pill: View
    private lateinit var detailHost: FrameLayout
    private lateinit var loginHost: FrameLayout
    private lateinit var menuBar: View
    private lateinit var accountName: TextView
    private lateinit var status: TextView
    private lateinit var detail: TextView
    private lateinit var board: TileBoard
    private lateinit var main: Button
    private lateinit var battery: View
    private lateinit var results: LinearLayout
    private lateinit var resultsTitle: View
    private lateinit var log: TextView
    private lateinit var update: Button
    private lateinit var note: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        BotLog.init(this)
        RunState.load(this)
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val root = ui.column()
        val frame = FrameLayout(this)
        root.addView(frame, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        for ((i, fill) in listOf(::homePage, ::tasksPage, ::settingsPage, ::logPage).withIndex()) {
            val box = ui.column().apply { setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(32)) }
            box.addView(ui.text(if (i == 0) "Tiles Bot" else tabs[i].title, 28f, strong = true).apply {
                isAccessibilityHeading = true; setPadding(ui.dp(4), 0, 0, ui.dp(4))
            })
            fill(box)
            val page = pageOf(box)
            pages.add(page)
            frame.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        detailHost = FrameLayout(this).apply { visibility = View.GONE }
        frame.addView(detailHost, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val bar = bottomMenu()
        root.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val s = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
            frame.setPadding(s.left, s.top, s.right, if (menuBar.visibility == View.GONE) maxOf(s.bottom, keyboard) else 0)
            bar.setPadding(s.left, 0, s.right, s.bottom)
            WindowInsets.CONSUMED
        }
        loginHost = FrameLayout(this)
        frame.addView(loginHost, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        loginHost.setBackgroundColor(ui.color(R.color.ground))
        loginHost.isClickable = true // nothing behind it can be tapped
        menuBar = bar
        setContentView(root)
        Account.watch(this)
        show(b?.getInt("tab") ?: 0, false)
        b?.getString("task")?.let { key -> groups.flatMap { it.second }.firstOrNull { it.key == key }?.let { openTask(it, false) } }
        if (Account.signedIn(this)) hideLogin() else showLogin()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab); out.putString("task", openTask) }

    /** On a tablet the column stays a comfortable width. */
    private fun pageOf(box: View): ScrollView {
        val wide = resources.displayMetrics.widthPixels > ui.dp(640)
        val holder = FrameLayout(this)
        holder.addView(box, FrameLayout.LayoutParams(if (wide) ui.dp(600) else MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        return ScrollView(this).apply { addView(holder) }
    }

    // ---------- bottom menu ----------

    private fun bottomMenu() = FrameLayout(this).apply {
        setBackgroundColor(ui.color(R.color.card))
        pill = View(context).apply { background = ui.round(ui.color(R.color.leaf_wash), 16) }
        addView(pill, FrameLayout.LayoutParams(ui.dp(60), ui.dp(32)).apply { topMargin = ui.dp(10) })
        val row = LinearLayout(context)
        for ((i, t) in tabs.withIndex()) {
            val item = ui.column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                minimumHeight = ui.dp(72)
                setPadding(0, ui.dp(14), 0, ui.dp(8))
                isClickable = true; isFocusable = true
                contentDescription = t.title
                setOnClickListener { show(i, true) }
                addView(ImageView(context).apply { setImageResource(t.icon) }, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
                addView(ui.text(t.title, 12f, strong = true), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = ui.dp(6) })
            }
            items.add(item)
            row.addView(item, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        addView(row, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        row.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) movePill(false) }
    }

    private fun movePill(animate: Boolean) {
        val item = items[tab]
        if (item.width == 0) return
        val x = item.left + (item.width - ui.dp(60)) / 2f
        if (animate) pill.animate().translationX(x).setDuration(250).setInterpolator(Ui.TRAVEL).start()
        else pill.translationX = x
    }

    private fun show(index: Int, animate: Boolean) {
        if (openTask != null) closeTask()
        val same = index == tab && animate
        tab = index
        for (i in tabs.indices) {
            pages[i].visibility = if (i == index) View.VISIBLE else View.GONE
            items[i].isSelected = i == index
            val c = ui.color(if (i == index) R.color.leaf else R.color.ink_soft)
            (items[i].getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(c)
            (items[i].getChildAt(1) as TextView).setTextColor(c)
        }
        movePill(animate)
        if (same) (pages[index] as ScrollView).smoothScrollTo(0, 0)
        else if (animate) { pages[index].alpha = 0f; pages[index].animate().alpha(1f).setDuration(150).start() }
    }

    // ---------- home ----------

    private fun homePage(box: LinearLayout) {
        val hero = ui.card(box)
        hero.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20))
        status = ui.text("", 24f, strong = true); hero.addView(status)
        detail = ui.text("", 14f, R.color.ink_soft).apply { setPadding(0, ui.dp(4), 0, 0) }; hero.addView(detail)
        board = TileBoard(this)
        hero.addView(board, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(16) })
        main = ui.button("", true) { mainTapped() }
        hero.addView(main, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(20) })

        battery = ui.card(box).also { c ->
            c.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(20))
            c.addView(ui.text(ui.twoLines("Keep scheduled runs alive", "Android may stop the bot in the background until you allow it."), 16f))
            c.addView(ui.button("Allow background use", false) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12) })
        }

        ui.heading(box, "Last run")
        resultsTitle = box.getChildAt(box.childCount - 1)
        results = ui.card(box, 8)
    }

    private fun mainTapped() {
        val i = Intent(this, BotService::class.java)
        when {
            BotService.active -> startService(i.setAction(BotService.STOP))
            !TouchService.ready -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            else -> startForegroundService(i)
        }
    }

    private val refresh = object : Runnable {
        override fun run() { redraw(); handler.postDelayed(this, 1000) }
    }

    private fun redraw() {
        val active = BotService.active; val ready = TouchService.ready
        battery.visibility = if (getSystemService(PowerManager::class.java)
                .isIgnoringBatteryOptimizations(packageName)) View.GONE else View.VISIBLE
        val t = BotLog.text()
        val now = "$active $ready ${BotService.status} ${RunState.version} ${t.length} ${t.take(60)} ${prefs.all.hashCode()}"
        if (now == seen) return
        seen = now

        val run = RunState.all()
        val done = run.count { it.state == TaskState.DONE }
        val skipped = run.count { it.state == TaskState.SKIPPED }
        val playing = RunState.current()
        val hours = prefs.getInt("hours", 0)
        val on = Bot.TASKS.count { BotService.isOn(this, it.first) }
        status.text = when {
            active && playing != null -> playing
            active -> if (BotService.status == "Playing") "Opening the game" else BotService.status
            !ready -> "One step to set up"
            else -> "Ready"
        }
        detail.text = when {
            active && BotService.status == "Playing" -> "$done of ${run.size} tasks done" + if (skipped > 0) ", $skipped skipped" else ""
            !ready && !active -> "Switch on Tiles Bot control so it can see the game and tap."
            else -> ((if (on == 1) "1 task" else "$on tasks") + if (hours == 0) ", runs once" else ", every $hours hours") +
                if (run.isEmpty()) "" else "\nTiles show the last run: $done of ${run.size} done"
        }
        board.show(run.map { it.state }.ifEmpty { List(on) { TaskState.WAITING } })
        main.text = if (active) "Stop" else if (!ready) "Turn on screen control" else "Start"

        resultsTitle.visibility = if (run.isEmpty()) View.GONE else View.VISIBLE
        results.visibility = resultsTitle.visibility
        results.removeAllViews()
        for (r in run) results.addView(resultRow(r))
        log.text = styledLog(t)
    }

    private fun resultRow(r: RunState.Item) = LinearLayout(this).apply {
        setPadding(0, ui.dp(12), 0, ui.dp(12))
        val (word, c) = when (r.state) {
            TaskState.DONE -> "Done" to R.color.leaf
            TaskState.SKIPPED -> "Skipped" to R.color.amber
            TaskState.RUNNING -> "Playing" to R.color.leaf
            TaskState.WAITING -> "Waiting" to R.color.ink_soft
        }
        addView(ui.text(ui.twoLines(RunState.title(r.key), r.note.replaceFirstChar(Char::uppercase)), 16f).apply { setLineSpacing(0f, 1.1f) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(ui.text(word, 14f, c, true), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = ui.dp(16); topMargin = ui.dp(2) })
    }

    // ---------- tasks ----------

    /** One task as the person sees it. Its options are on its own page. */
    private class Task(val key: String, val title: String, val sub: String, val about: String)

    private val groups = listOf(
        "Free rewards" to listOf(
            Task("vip", "VIP chests", "Daily chest and points", "Opens the free VIP chest and collects the daily VIP points."),
            Task("signin", "Event sign-in", "Daily gift in Events", "Collects today's sign-in gift, and the 7, 15 and 22 day gifts when they are ready."),
            Task("recruit", "Hero recruitment", "Free draws only", "Uses free draws. Tickets and gems are never spent."),
            Task("shop", "Shop and passes", "Free chests and pass rewards", "Opens only shop tabs with a red dot and takes what is free there."),
            Task("mail", "Mail", "Read and claim every tab", "Reads and claims Reports, System and Alliance mail. Nothing is deleted."),
            Task("explore", "Exploration chest", "Idle rewards", "Collects the rewards that built up in Exploration."),
            Task("quests", "Quests", "Season, growth and daily", "Claims finished tasks in all three tabs. It runs last, so the other tasks count.")),
        "Grow your settlement" to listOf(
            Task("research", "Research", "Uses resources", "Starts research in every free lab. Unlocked techs are taken from top to bottom. Gems and speedups are never used."),
            Task("train", "Troop training", "Uses resources", "Collects finished troops and starts the highest level again in every free barracks."),
            Task("build", "Building", "Uses resources", "Upgrades the buildings you choose. When one needs another building first, the bot reads that in the game and upgrades it first. Gems and speedups are never used."),
            Task("gather", "Gathering", "Sends your free marches", "Sends free marches to the highest level resource tiles.")),
        "Alliance" to listOf(
            Task("crates", "Crates and gifts", "Claims them all", "Claims Infected Power Crates and Alliance Gifts."),
            Task("donate", "Tech donations", "Uses metal and other resources", "Donates to the skill your alliance recommends. The gem button is never used.")),
        "Fights" to listOf(
            Task("rally", "Daily rally", "One Roaming Infected, 20 stamina", "Starts one rally a day while the first kill reward is open, and only when your troops are stronger."),
            Task("arena", "Arena", "Free fights, weakest opponent", "Fights the weakest opponent on the list. Extra attempts are never bought."),
            Task("honor", "Honor Expedition", "Quick challenge", "Runs the quick challenge in every city."),
            Task("intel", "Intel Post", "Uses stamina", "Claims finished missions and quick completes the rest. Stamina is never bought."))
    )

    private val subs = HashMap<String, TextView>()

    private fun tasksPage(box: LinearLayout) {
        for ((name, list) in groups) {
            ui.heading(box, name)
            val card = ui.card(box, 8)
            for (t in list) card.addView(ui.taskRow(t.title, summary(t), BotService.isOn(this, t.key), { setOn(t.key, it) }) { openTask(t) }
                .also { subs[t.key] = it.findViewWithTag("text") })
        }
    }

    private fun setOn(key: String, on: Boolean) = prefs.edit().putBoolean(key, on).apply()

    /** The line under a task's name: what is chosen on its page, or what it does. */
    private fun summary(t: Task): String {
        fun n(k: String, d: Int) = prefs.getInt(k, d)
        return when (t.key) {
            "research" -> BotService.sections(this).let { if (it.isEmpty()) "Any unfinished section" else it.joinToString(", ") }
            "train" -> (1..3).filter { prefs.getBoolean("barracks$it", true) }
                .let { if (it.isEmpty()) "No barracks chosen" else if (it.size == 3) "All barracks" else "Barracks " + it.joinToString(" and ") }
            "build" -> BotService.buildings(this).let { if (it.isEmpty()) "What the game suggests" else it.joinToString(", ") + " and what they need" }
            "gather" -> kindNames[kinds.indexOf(prefs.getString("resource", "AUTO")).coerceAtLeast(0)] + ", ${n("marches", 5)} marches"
            "donate" -> "Up to ${n("maxDonations", 25)} donations"
            "arena" -> n("arenaFights", 5).let { if (it == 1) "1 free fight" else "Up to $it free fights" }
            "intel" -> if (prefs.getBoolean("intelDuel", true)) "Only on duel days that count it" else "Every run"
            else -> t.sub
        }
    }

    private val kinds = listOf("AUTO", "FOOD", "WOOD", "METAL", "GAS")
    private val kindNames = listOf("Lowest resource", "Food", "Wood", "Metal", "Gas")
    private var openTask: String? = null

    private fun openTask(t: Task, animate: Boolean = true) {
        openTask = t.key
        val box = ui.column().apply { setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(32)) }
        box.addView(ui.back("Tasks") { closeTask() }, LinearLayout.LayoutParams(WRAP_CONTENT, ui.dp(48)))
        box.addView(ui.text(t.title, 28f, strong = true).apply { isAccessibilityHeading = true; setPadding(ui.dp(4), 0, 0, 0) })
        box.addView(ui.text(t.about, 16f, R.color.ink_soft).apply { setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(4)); setLineSpacing(0f, 1.15f) })
        ui.card(box).addView(ui.toggle("Use in every run", "", BotService.isOn(this, t.key)) { setOn(t.key, it) })
        options(t.key, box)
        box.addView(ui.button("Run only this now", true) {
            when {
                BotService.active -> Toast.makeText(this, "Stop the current run first", Toast.LENGTH_SHORT).show()
                !TouchService.ready -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                else -> { closeTask(); show(0, true); startForegroundService(Intent(this, BotService::class.java).putExtra(BotService.ONLY, t.key)) }
            }
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(24) })
        val page = pageOf(box)
        detailHost.removeAllViews()
        detailHost.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        detailHost.visibility = View.VISIBLE
        pages[1].visibility = View.GONE
        if (animate) {
            page.alpha = 0f; page.translationX = ui.dp(24).toFloat()
            page.animate().alpha(1f).translationX(0f).setDuration(250).setInterpolator(Ui.TRAVEL).start()
        }
    }

    private fun closeTask() {
        openTask = null
        detailHost.visibility = View.GONE
        detailHost.removeAllViews()
        if (tab == 1) { pages[1].visibility = View.VISIBLE; pages[1].alpha = 0f; pages[1].animate().alpha(1f).setDuration(150).start() }
        // the switch and the summary may have changed on the task's own page
        for ((_, list) in groups) for (t in list) subs[t.key]?.let { v ->
            v.text = ui.twoLines(t.title, summary(t))
            (v.parent as View).findViewWithTag<Switch>("switch").isChecked = BotService.isOn(this, t.key)
        }
    }

    @Deprecated("Used on every supported Android version")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (openTask != null) closeTask() else super.onBackPressed()
    }

    private fun flag(card: LinearLayout, key: String, title: String, sub: String = "") =
        card.addView(ui.toggle(title, sub, prefs.getBoolean(key, true)) { setOn(key, it) })

    private fun number(card: LinearLayout, key: String, title: String, values: List<Int>, start: Int, label: (Int) -> String = { "$it" }) =
        pick(card, title, values.map(label), { values.indexOf(prefs.getInt(key, start)) }) { prefs.edit().putInt(key, values[it]).apply() }

    private fun options(key: String, box: LinearLayout) {
        fun card(title: String) = run { ui.heading(box, title); ui.card(box, 8) }
        when (key) {
            "recruit" -> card("Draws").let { flag(it, "recruitAdvanced", "Advanced", "One free draw a day"); flag(it, "recruitStandard", "Standard", "Five free draws a day, one per run") }
            "train" -> card("Barracks").let { c -> for (n in 1..3) flag(c, "barracks$n", "Barracks $n") }
            "build" -> {
                rankedCard(box, "Buildings to upgrade", "Tap buildings in the order you want. Required buildings are added by themselves. " +
                    "If resources run short, the bot saves them for the first building. With none chosen, it takes what the game suggests.",
                    Bot.BUILDINGS, "buildings") { BotService.buildings(this) }
                card("Options").let {
                    number(it, "maxBuilds", "Upgrades per run", (1..5).toList(), 2)
                    flag(it, "seasonSlot", "Use the season slot", "Season buildings are removed when the season ends")
                }
            }
            "gather" -> card("Options").let { c ->
                pick(c, "Resource", kindNames, { kinds.indexOf(prefs.getString("resource", "AUTO")) }) { prefs.edit().putString("resource", kinds[it]).apply() }
                number(c, "marches", "Marches", (1..6).toList(), 5)
            }
            "donate" -> number(card("Options"), "maxDonations", "Donations per run", listOf(5, 10, 15, 20, 25), 25)
            "arena" -> number(card("Options"), "arenaFights", "Fights per run", (1..5).toList(), 5)
            "intel" -> card("Options").let {
                flag(it, "intelDuel", "Save for the right duel day", "Only when today's alliance duel gives points for it")
                number(it, "keepStamina", "Stamina to keep", listOf(0, 20, 40, 60, 80, 100), 0) { n -> if (n == 0) "None" else "$n" }
            }
            "research" -> rankedCard(box, "Sections to upgrade", "Tap sections in the order you want. With none chosen, the bot takes any unfinished one. Maxed sections are skipped.",
                Bot.SECTIONS, "sections") { BotService.sections(this) }
        }
    }

    /** Things in the order they were chosen; the number shows which one goes first. */
    private fun rankedCard(box: LinearLayout, title: String, about: String, all: List<String>, key: String, read: () -> List<String>) {
        ui.heading(box, title)
        box.addView(ui.text(about, 14f, R.color.ink_soft).apply { setPadding(ui.dp(20), ui.dp(4), ui.dp(20), 0); setLineSpacing(0f, 1.15f) })
        val card = ui.card(box, 8)
        // chosen ones first; fixed while the page is open, so nothing jumps under the finger
        val shown = read().let { it + (all - it.toSet()) }
        fun draw() {
            card.removeAllViews()
            val chosen = read()
            for (name in shown) {
                val at = chosen.indexOf(name)
                card.addView(ui.ranked(name, if (at < 0) 0 else at + 1) {
                    val now = read()
                    prefs.edit().putString(key, (if (name in now) now - name else now + name).joinToString("|")).apply()
                    draw()
                })
            }
        }
        draw()
    }

    // ---------- settings ----------

    private fun pick(card: LinearLayout, title: String, options: List<String>, at: () -> Int, save: (Int) -> Unit) {
        card.addView(ui.choice(title, options[at().coerceAtLeast(0)]) { value ->
            AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(options.toTypedArray(), at()) { d, i -> save(i); value.text = options[i]; d.dismiss() }
                .setNegativeButton("Cancel", null).show()
        })
    }

    private fun settingsPage(box: LinearLayout) {
        ui.heading(box, "Schedule")
        val hours = listOf(0, 2, 4, 6, 8, 10, 12)
        pick(ui.card(box, 8), "Repeat", hours.map { if (it == 0) "Run once" else "Every $it hours" },
            { hours.indexOf(prefs.getInt("hours", 0)) }) { prefs.edit().putInt("hours", hours[it]).apply() }

        ui.heading(box, "Account")
        val acc = ui.card(box, 8)
        acc.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(20))
        accountName = ui.text("", 16f); acc.addView(accountName)
        fun add(label: String, go: () -> Unit) = acc.addView(ui.button(label, false, go),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12) })
        if (Account.isAdmin(this)) add("Manage people") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Account.SERVER + "/admin"))) }
        add("Change password") { changePassword() }
        add("Log out") { if (stopFirst()) return@add; work({ Account.logOut(this) }) { showLogin() } }
        add("Delete account") { deleteAccount() }

        ui.heading(box, "App")
        val a = ui.card(box, 8)
        a.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(20))
        note = ui.text("Version ${Updater.current(this)}", 16f); a.addView(note)
        update = ui.button("Check for updates", false) { updateTapped() }
        a.addView(update, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12) })
    }

    // ---------- log ----------

    private fun logPage(box: LinearLayout) {
        val c = ui.card(box)
        c.setPadding(ui.dp(20), ui.dp(16), ui.dp(20), ui.dp(20))
        c.addView(ui.text(ui.twoLines("Something went wrong?", "The report has this log and a picture of every tap. The pictures show your game screen."), 16f))
        c.addView(ui.button("Share problem report", false) { shareReport() },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12) })
        ui.card(box).addView(ui.choice("Runs on all your phones", "") { showRuns() })
        log = ui.text("", 14f).apply {
            setTextIsSelectable(true); setLineSpacing(0f, 1.25f); fontFeatureSettings = "tnum"
            setPadding(ui.dp(4), ui.dp(20), ui.dp(4), 0)
        }
        box.addView(log)
    }

    private fun styledLog(t: String): CharSequence {
        if (t.isBlank()) return "No runs yet. Start one from Home and its steps appear here."
        val out = SpannableStringBuilder()
        for (line in t.lineSequence()) {
            val at = out.length
            out.append(line).append('\n')
            val time = Regex("^\\d\\d \\w{3} [\\d:]{8}").find(line)
            if (time != null) out.setSpan(ForegroundColorSpan(ui.color(R.color.ink_soft)), at, at + time.value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val bad = when { line.contains("Error:") -> R.color.ember; line.contains("skipped") -> R.color.amber; else -> 0 }
            if (bad != 0) out.setSpan(ForegroundColorSpan(ui.color(bad)), at + (time?.value?.length ?: 0), out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return out
    }

    // ---------- updates ----------

    private fun background(work: () -> Unit) = Thread {
        try { work() } catch (e: Exception) {
            say(e.message ?: "Update failed")
            runOnUiThread { update.isEnabled = true; if (!Account.signedIn(this)) showLogin() }
        }
    }.start()

    private fun say(s: String) = runOnUiThread { note.text = s }

    private fun updateTapped() {
        update.isEnabled = false
        val r = release
        if (r == null) { say("Checking..."); check(); return }
        if (!packageManager.canRequestPackageInstalls()) {
            update.isEnabled = true
            say("Allow Tiles Bot to install updates, then come back and tap again")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            return
        }
        background {
            val apk = Updater.download(this, r) { say("Downloading $it%") }
            runOnUiThread {
                update.isEnabled = true
                note.text = "Downloaded ${r.version}. Confirm the install."
                startActivity(Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Updater.uri(this, apk), "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        }
    }

    private fun check() = background {
        val r = Updater.latest(this)
        runOnUiThread {
            update.isEnabled = true
            val now = Updater.current(this)
            if (Updater.isNewer(r.version, now)) {
                release = r; update.text = "Update to ${r.version}"; note.text = "Version $now. New version available."
            } else note.text = "Version $now is the newest"
        }
    }

    // ---------- account ----------

    /** Does the work off the main thread, then [done], or shows what went wrong in [error] or a short message. */
    private fun work(job: () -> Unit, error: ((Exception) -> Unit)? = null, done: () -> Unit) {
        Thread {
            try { job(); runOnUiThread { if (!isDestroyed) done() } } catch (e: Exception) {
                val shown = if (e is java.io.IOException) e else Exception("Something went wrong, try again")
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    error?.invoke(shown) ?: Toast.makeText(this, shown.message, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun stopFirst(): Boolean {
        if (BotService.active) Toast.makeText(this, "Stop the current run first", Toast.LENGTH_SHORT).show()
        return BotService.active
    }

    private fun hideLogin() {
        loginHost.visibility = View.GONE; loginHost.removeAllViews()
        menuBar.visibility = View.VISIBLE
        accountName.text = ui.twoLines(Account.name(this), "Your task settings are the same on every phone you log in to")
        window.decorView.requestApplyInsets()
    }

    private fun showLogin(signUp: Boolean = false, name: String = "", message: String = "", good: Boolean = false) {
        val box = ui.column().apply { setPadding(ui.dp(16), ui.dp(48), ui.dp(16), ui.dp(32)) }
        box.addView(ui.text("Tiles Bot", 28f, strong = true).apply { isAccessibilityHeading = true; setPadding(ui.dp(4), 0, 0, 0) })
        box.addView(ui.text(if (signUp) "Make an account. You can log in as soon as it has been approved." else "Log in to use your settings on this phone.",
            16f, R.color.ink_soft).apply { setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(4)); setLineSpacing(0f, 1.15f) })
        val card = ui.card(box)
        card.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20))
        val user = ui.field(card, "Name", View.AUTOFILL_HINT_USERNAME, false).apply { setText(name) }
        val pass = ui.field(card, if (signUp) "Password, at least 8 characters" else "Password", View.AUTOFILL_HINT_PASSWORD, true)
        val again = if (signUp) ui.field(card, "Same password again", View.AUTOFILL_HINT_PASSWORD, true) else null
        val note = ui.text(message, 14f, if (good) R.color.leaf else R.color.ember).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE; setPadding(0, ui.dp(12), 0, 0)
            visibility = if (message.isEmpty()) View.GONE else View.VISIBLE
        }
        card.addView(note)
        fun say(s: String) { note.text = s; note.setTextColor(ui.color(R.color.ember)); note.visibility = View.VISIBLE }
        lateinit var go: Button
        go = ui.button(if (signUp) "Sign up" else "Log in", true) {
            val n = user.text.toString().trim(); val p = pass.text.toString()
            when {
                n.isEmpty() || p.isEmpty() -> say("Fill in your name and password")
                signUp && p.length < 8 -> say("Use at least 8 characters for the password")
                again != null && again.text.toString() != p -> say("The two passwords are not the same")
                else -> {
                    go.isEnabled = false; go.text = if (signUp) "Signing up..." else "Logging in..."
                    fun failed(e: Exception) { go.isEnabled = true; go.text = if (signUp) "Sign up" else "Log in"; say(e.message.orEmpty()) }
                    if (signUp) work({ Account.signUp(this, n, p) }, ::failed) {
                        showLogin(false, n, "Signed up. Log in here after your account has been approved.", true)
                    } else work({ Account.logIn(this, n, p); try { Account.sync(this) } catch (e: java.io.IOException) { /* next time */ } }, ::failed) { recreate() }
                }
            }
        }
        card.addView(go, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(20) })
        box.addView(ui.button(if (signUp) "I have an account" else "Make an account", false) { showLogin(!signUp, user.text.toString()) },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = ui.dp(12) })
        if (signUp) box.addView(ui.text("Most games don't allow automation. An account that uses a bot can be banned. Never use your game password here.",
            14f, R.color.ink_soft).apply { setPadding(ui.dp(4), ui.dp(20), ui.dp(4), 0); setLineSpacing(0f, 1.15f) })
        loginHost.removeAllViews()
        loginHost.addView(pageOf(box), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        loginHost.visibility = View.VISIBLE
        menuBar.visibility = View.GONE
        window.decorView.requestApplyInsets()
    }

    /** A dialog with password fields that stays open when the server says no. */
    private fun passwordDialog(title: String, text: String, labels: List<String>, button: String, job: (List<String>) -> Unit, done: () -> Unit) {
        val box = ui.column().apply { setPadding(ui.dp(24), ui.dp(8), ui.dp(24), 0) }
        if (text.isNotEmpty()) box.addView(ui.text(text, 14f, R.color.ink_soft))
        val fields = labels.map { ui.field(box, it, View.AUTOFILL_HINT_PASSWORD, true) }
        val note = ui.text("", 14f, R.color.ember).apply { setPadding(0, ui.dp(8), 0, 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        box.addView(note)
        val d = AlertDialog.Builder(this).setTitle(title).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(button, null).setNegativeButton("Cancel", null).show()
        val ok = d.getButton(AlertDialog.BUTTON_POSITIVE)
        ok.setOnClickListener {
            ok.isEnabled = false
            work({ job(fields.map { it.text.toString() }) }, { ok.isEnabled = true; note.text = it.message }) { d.dismiss(); done() }
        }
    }

    private fun changePassword() = passwordDialog("Change password", "Your other phones will be logged out.",
        listOf("Current password", "New password, at least 8 characters"), "Change", { Account.changePassword(this, it[0], it[1]) }) {
        Toast.makeText(this, "Password changed", Toast.LENGTH_SHORT).show()
    }

    private fun deleteAccount() {
        if (stopFirst()) return
        passwordDialog("Delete account?", "This removes your account, saved settings and runs from the server. It cannot be undone.",
            listOf("Password"), "Delete", { Account.delete(this, it[0]) }) { showLogin() }
    }

    private fun showRuns() {
        val wait = Toast.makeText(this, "Loading runs", Toast.LENGTH_SHORT).apply { show() }
        var runs = listOf<Account.Run>()
        work({ runs = Account.runs(this) }) {
            wait.cancel()
            val day = java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.US)
            val lines = runs.map { r ->
                ui.twoLines(day.format(java.util.Date(r.started)) + "  " + r.device,
                    "${r.items.count { it.state == TaskState.DONE }} of ${r.items.size} done" +
                        r.items.filter { it.state == TaskState.SKIPPED }.let { s -> if (s.isEmpty()) "" else ", skipped " + s.joinToString(", ") { RunState.title(it.key) } })
            }
            val b = AlertDialog.Builder(this).setTitle("Runs on all your phones").setPositiveButton("Close", null)
            if (lines.isEmpty()) b.setMessage("No runs yet. Finished runs from every phone appear here.")
            else b.setItems(lines.toTypedArray(), null)
            b.show()
        }
    }

    /** Settings from another phone, and a check that this account may still be used. */
    private fun syncAccount() {
        if (!Account.signedIn(this)) return
        var changed = false
        work({ changed = Account.sync(this) }, { e ->
            if (e is Account.Refused && !BotService.active) {
                if (e.code == 401) showLogin(message = e.message.orEmpty())
                else if (e.kind == "blocked") showLogin(message = "This account is blocked")
            } // without internet everything keeps working
        }) { if (changed && !BotService.active) recreate() }
    }

    private fun shareReport() = background {
        val zip = Report.make(this)
        runOnUiThread {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, Updater.uri(this, zip))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share problem report"))
        }
    }

    override fun onResume() { super.onResume(); handler.post(refresh); syncAccount() }
    override fun onPause() { handler.removeCallbacks(refresh); syncAccount(); super.onPause() }
}
