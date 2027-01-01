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
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView

@SuppressLint("SetTextI18n", "UseSwitchCompatOrMaterialCode", "BatteryLife")
class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var log: TextView
    private lateinit var recent: TextView
    private lateinit var start: Button
    private lateinit var access: Button
    private lateinit var battery: Button
    private lateinit var update: Button
    private lateinit var note: TextView
    private var release: Updater.Release? = null
    private val prefs by lazy { BotService.prefs(this) }

    private val refresh = object : Runnable {
        override fun run() {
            val ready = TouchService.instance != null
            access.visibility = if (ready) View.GONE else View.VISIBLE
            battery.visibility = if (getSystemService(PowerManager::class.java)
                    .isIgnoringBatteryOptimizations(packageName)) View.GONE else View.VISIBLE
            status.text = if (ready) BotService.status else "Screen control is off"
            start.text = if (BotService.active) "Stop" else "Start"
            start.isEnabled = ready || BotService.active
            val t = BotLog.text()
            if (log.text.toString() != t) {
                log.text = t
                recent.text = t.lineSequence().take(6).joinToString("\n").ifEmpty { "No runs yet" }
            } else if (recent.text.isEmpty()) recent.text = "No runs yet"
            handler.postDelayed(this, 1000)
        }
    }

    private class Tab(val title: String, val icon: Int)
    private val tabs = listOf(
        Tab("Home", R.drawable.tab_home), Tab("Tasks", R.drawable.tab_tasks),
        Tab("Settings", R.drawable.tab_settings), Tab("Log", R.drawable.tab_log)
    )
    private val pages = ArrayList<View>()
    private val buttons = ArrayList<LinearLayout>()
    private var tab = 0

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        BotLog.init(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; fitsSystemWindows = true }
        val frame = FrameLayout(this)
        root.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        for (fill in listOf(::homePage, ::tasksPage, ::settingsPage, ::logPage)) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(24))
            }
            fill(box)
            val page = ScrollView(this).apply { addView(box) }
            pages.add(page)
            frame.addView(page, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(View(this).apply { setBackgroundColor(0x33888888) }, LinearLayout.LayoutParams(-1, dp(1)))
        root.addView(bottomMenu(), LinearLayout.LayoutParams(-1, dp(64)))
        setContentView(root)
        show(b?.getInt("tab") ?: 0)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putInt("tab", tab) }

    private fun bottomMenu() = LinearLayout(this).apply {
        for ((i, t) in tabs.withIndex()) {
            val item = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true; isFocusable = true
                contentDescription = t.title
                val ripple = TypedValue()
                theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
                setBackgroundResource(ripple.resourceId)
                setOnClickListener { show(i) }
                addView(ImageView(context).apply { setImageResource(t.icon) }, LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(TextView(context).apply { text = t.title; textSize = 12f; setPadding(0, dp(4), 0, 0) },
                    LinearLayout.LayoutParams(-2, -2))
            }
            buttons.add(item)
            addView(item, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    private fun show(index: Int) {
        tab = index
        title = if (index == 0) "Tiles Bot" else tabs[index].title
        val on = themeColor(android.R.attr.colorAccent)
        val off = themeColor(android.R.attr.textColorSecondary)
        for (i in tabs.indices) {
            pages[i].visibility = if (i == index) View.VISIBLE else View.GONE
            val c = if (i == index) on else off
            buttons[i].isSelected = i == index
            (buttons[i].getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(c)
            (buttons[i].getChildAt(1) as TextView).setTextColor(c)
        }
    }

    private fun themeColor(attr: Int): Int {
        val a = obtainStyledAttributes(intArrayOf(attr))
        val c = a.getColor(0, 0xFF888888.toInt())
        a.recycle()
        return c
    }

    private fun homePage(box: LinearLayout) {
        status = text("", 24f); box.addView(status)
        start = button("Start") {
            val i = Intent(this, BotService::class.java)
            if (BotService.active) startService(i.setAction(BotService.STOP)) else startForegroundService(i)
        }
        box.addView(start)
        access = button("Turn on screen control") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        box.addView(access)
        battery = button("Allow running in background") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        box.addView(battery)
        box.addView(text("Latest activity", 18f))
        recent = text("", 14f); box.addView(recent)
    }

    private fun tasksPage(box: LinearLayout) {
        val groups = listOf(
            "Free rewards" to listOf("vip" to "VIP chests", "recruit" to "Free hero recruitment",
                "shop" to "Free shop and pass rewards", "mail" to "Collect mail",
                "explore" to "Exploration chest", "quests" to "Claim daily and growth tasks"),
            "Alliance" to listOf("crates" to "Claim crates and gifts", "donate" to "Donate resources to tech"),
            "Fights" to listOf("rally" to "Daily Roaming Infected rally (20 stamina)", "arena" to "Arena, 5 free fights",
                "honor" to "Honor Expedition quick challenge", "intel" to "Intel Post (uses stamina)"),
            "Resources" to listOf("gather" to "Send marches to gather")
        )
        for ((name, items) in groups) {
            box.addView(text(name, 18f))
            for ((key, label) in items) toggle(box, key, label)
        }
    }

    private fun settingsPage(box: LinearLayout) {
        box.addView(text("Schedule", 18f))
        val hours = listOf(0, 2, 4, 6, 8, 10, 12)
        choice(box, "Repeat", hours.map { if (it == 0) "Run once" else "Every $it hours" },
            hours.indexOf(prefs.getInt("hours", 0))) { prefs.edit().putInt("hours", hours[it]).apply() }

        box.addView(text("Intel Post", 18f))
        toggle(box, "intelDuel", "Only on alliance duel days that count Intel missions")

        box.addView(text("Gathering", 18f))
        val kinds = listOf("AUTO", "FOOD", "WOOD", "METAL", "GAS")
        choice(box, "Resource", listOf("Lowest resource", "Food", "Wood", "Metal", "Gas"),
            kinds.indexOf(prefs.getString("resource", "AUTO"))) { prefs.edit().putString("resource", kinds[it]).apply() }
        choice(box, "Marches", (1..6).map { "$it" }, prefs.getInt("marches", 5) - 1) {
            prefs.edit().putInt("marches", it + 1).apply()
        }

        box.addView(text("App", 18f))
        note = text("Version ${Updater.current(this)}", 14f); box.addView(note)
        update = button("Check for updates") { updateTapped() }
        box.addView(update)
    }

    private fun logPage(box: LinearLayout) {
        box.addView(button("Share problem report") { shareReport() })
        box.addView(text("Sends the log and pictures of the last run to an app you choose. The pictures show your game screen.", 13f))
        log = text("", 13f).apply { setTextIsSelectable(true) }
        box.addView(log)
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

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun text(s: String, size: Float) =
        TextView(this).apply { text = s; textSize = size; setPadding(0, dp(12), 0, dp(4)) }
    private fun button(s: String, go: () -> Unit) =
        Button(this).apply { text = s; isAllCaps = false; minHeight = dp(52); setOnClickListener { go() } }

    private fun toggle(box: LinearLayout, key: String, label: String) = box.addView(Switch(this).apply {
        text = label; textSize = 16f; minHeight = dp(48); isChecked = prefs.getBoolean(key, true)
        setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply() }
    })

    private fun choice(box: LinearLayout, label: String, items: List<String>, at: Int, pick: (Int) -> Unit) {
        box.addView(text(label, 16f))
        box.addView(Spinner(this).apply {
            minimumHeight = dp(48)
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
            setSelection(at.coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) = pick(i)
                override fun onNothingSelected(p: AdapterView<*>?) {}
            }
        })
    }
}
