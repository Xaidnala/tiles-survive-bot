package online.dtrade.tilesbot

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
import online.dtrade.tilesbot.core.TaskState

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
            // on a tablet the column stays a comfortable width
            val wide = resources.displayMetrics.widthPixels > ui.dp(640)
            val holder = FrameLayout(this)
            holder.addView(box, FrameLayout.LayoutParams(if (wide) ui.dp(600) else MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
            val page = ScrollView(this).apply { addView(holder) }
            pages.add(page)
            frame.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        val bar = bottomMenu()
        root.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.setOnApplyWindowInsetsListener { _, insets ->
            val s = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            frame.setPadding(s.left, s.top, s.right, 0)
            bar.setPadding(s.left, 0, s.right, s.bottom)
            WindowInsets.CONSUMED
        }
        setContentView(root)
        show(b?.getInt("tab") ?: 0, false)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab) }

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
        val on = online.dtrade.tilesbot.core.Bot.TASKS.count { prefs.getBoolean(it.first, true) }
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

    private fun tasksPage(box: LinearLayout) {
        class T(val key: String, val title: String, val sub: String)
        val groups = listOf(
            "Free rewards" to listOf(
                T("vip", "VIP chests", "Daily chest and points"), T("recruit", "Hero recruitment", "Free draws only"),
                T("shop", "Shop and passes", "Free chests and pass rewards"), T("mail", "Mail", "Read and claim every tab"),
                T("explore", "Exploration chest", "Idle rewards"), T("quests", "Quests", "Daily and growth tasks")),
            "Alliance" to listOf(
                T("crates", "Crates and gifts", ""), T("donate", "Tech donations", "Uses metal and other resources")),
            "Fights" to listOf(
                T("rally", "Daily rally", "One Roaming Infected, 20 stamina"), T("arena", "Arena", "5 free fights, weakest opponent"),
                T("honor", "Honor Expedition", "Quick challenge"), T("intel", "Intel Post", "Uses stamina")),
            "Resources" to listOf(T("gather", "Gathering", "Sends your free marches"))
        )
        for ((name, list) in groups) {
            ui.heading(box, name)
            val card = ui.card(box, 8)
            for (t in list) card.addView(ui.toggle(t.title, t.sub, prefs.getBoolean(t.key, true)) {
                prefs.edit().putBoolean(t.key, it).apply()
            })
        }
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

        ui.heading(box, "Intel Post")
        ui.card(box, 8).addView(ui.toggle("Save for the right duel day", "Only play Intel when today's alliance duel gives points for it",
            prefs.getBoolean("intelDuel", true)) { prefs.edit().putBoolean("intelDuel", it).apply() })

        ui.heading(box, "Gathering")
        val g = ui.card(box, 8)
        val kinds = listOf("AUTO", "FOOD", "WOOD", "METAL", "GAS")
        pick(g, "Resource", listOf("Lowest one", "Food", "Wood", "Metal", "Gas"),
            { kinds.indexOf(prefs.getString("resource", "AUTO")) }) { prefs.edit().putString("resource", kinds[it]).apply() }
        pick(g, "Marches", (1..6).map { "$it" }, { prefs.getInt("marches", 5) - 1 }) { prefs.edit().putInt("marches", it + 1).apply() }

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
            runOnUiThread { update.isEnabled = true; if (e is Updater.NeedsToken) askToken() }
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

    private fun askToken() {
        val field = EditText(this).apply {
            hint = "GitHub token"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Private repo")
            .setMessage("GitHub only shows updates of a private repo with a token. Create a fine-grained token for " +
                "tiles-survive-bot with Contents: Read-only and paste it here. It stays on this phone. " +
                "If you make the repo public, no token is needed.")
            .setView(field)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit().putString("token", field.text.toString().trim()).apply()
                say("Checking..."); check()
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun shareReport() = background {
        val zip = Report.make(this)
        runOnUiThread {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip")
                .putExtra(Intent.EXTRA_STREAM, Updater.uri(this, zip))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Share problem report"))
        }
    }

    override fun onResume() { super.onResume(); handler.post(refresh) }
    override fun onPause() { handler.removeCallbacks(refresh); super.onPause() }
}
