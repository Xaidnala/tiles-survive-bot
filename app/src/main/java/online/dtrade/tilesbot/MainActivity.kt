package online.dtrade.tilesbot

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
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
    private lateinit var start: Button
    private lateinit var access: Button
    private lateinit var battery: Button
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
            if (log.text.toString() != t) log.text = t
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        BotLog.init(this)
        val pad = dp(20)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        status = text("", 24f); box.addView(status)
        access = button("Turn on screen control") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        box.addView(access)
        battery = button("Allow running in background") {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        }
        box.addView(battery)
        start = button("Start") {
            val i = Intent(this, BotService::class.java)
            if (BotService.active) startService(i.setAction(BotService.STOP)) else startForegroundService(i)
        }
        box.addView(start)

        box.addView(text("Tasks", 18f))
        toggle(box, "mail", "Collect mail")
        toggle(box, "quests", "Claim daily and growth tasks")
        toggle(box, "crates", "Claim alliance crates and gifts")
        toggle(box, "donate", "Donate resources to alliance tech")
        toggle(box, "gather", "Send marches to gather")

        choice(box, "Gather", listOf("Lowest resource", "Food", "Wood", "Metal", "Gas"),
            listOf("AUTO", "FOOD", "WOOD", "METAL", "GAS").indexOf(prefs.getString("resource", "AUTO"))) {
            prefs.edit().putString("resource", listOf("AUTO", "FOOD", "WOOD", "METAL", "GAS")[it]).apply()
        }
        choice(box, "Marches", (1..6).map { "$it" }, prefs.getInt("marches", 5) - 1) {
            prefs.edit().putInt("marches", it + 1).apply()
        }
        val hours = listOf(0, 2, 4, 6, 8, 10, 12)
        choice(box, "Repeat", hours.map { if (it == 0) "Run once" else "Every $it hours" },
            hours.indexOf(prefs.getInt("hours", 0))) { prefs.edit().putInt("hours", hours[it]).apply() }

        box.addView(text("Log", 18f))
        log = text("", 13f).apply { setTextIsSelectable(true) }
        box.addView(log)
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(box) })

        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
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
