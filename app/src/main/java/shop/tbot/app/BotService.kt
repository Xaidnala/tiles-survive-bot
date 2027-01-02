package shop.tbot.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import shop.tbot.app.core.Bot
import shop.tbot.app.core.BotStop
import shop.tbot.app.core.Settings
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Runs the routine once, or again every few hours, until Stop is pressed. */
class BotService : Service() {
    companion object {
        const val STOP = "stop"
        /** Runs just this one task, once. */
        const val ONLY = "only"
        private const val CHANNEL = "bot"
        @Volatile var status = "Stopped"
            private set
        @Volatile var active = false
            private set

        fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

        fun isOn(c: Context, task: String) = prefs(c).getBoolean(task, task !in Bot.OFF_AT_FIRST)

        fun sections(c: Context): List<String> =
            prefs(c).getString("sections", "").orEmpty().split('|').filter { it in Bot.SECTIONS }

        /** Starts with the Power Plant. An empty text means the person chose none. */
        fun buildings(c: Context): List<String> =
            prefs(c).getString("buildings", "Power Plant").orEmpty().split('|').filter { it in Bot.BUILDINGS }

        fun settings(c: Context) = prefs(c).run {
            Settings(
                on = Bot.TASKS.map { it.first }.filter { isOn(c, it) }.toSet(),
                resource = getString("resource", "AUTO")!!, maxMarches = getInt("marches", 5),
                intelOnDuelOnly = getBoolean("intelDuel", true), keepStamina = getInt("keepStamina", 0),
                recruitAdvanced = getBoolean("recruitAdvanced", true), recruitStandard = getBoolean("recruitStandard", true),
                arenaFights = getInt("arenaFights", 5), maxDonations = getInt("maxDonations", 25),
                barracks = (1..3).filter { getBoolean("barracks$it", true) }.toSet(),
                maxBuilds = getInt("maxBuilds", 2), seasonSlot = getBoolean("seasonSlot", true),
                sections = sections(c), buildings = buildings(c)
            )
        }
    }

    @Volatile private var stop = false
    private var worker: Thread? = null
    private var only: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        BotLog.init(this)
        if (intent?.action == STOP) {
            stop = true
            if (worker == null) stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(1, notification("Starting"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, notification("Starting"))
        if (worker == null) {
            stop = false
            active = true
            only = intent?.getStringExtra(ONLY)
            worker = Thread({ loop() }, "bot").apply { start() }
        }
        return START_NOT_STICKY
    }

    private fun loop() {
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tilesbot:run")
        lock.acquire()
        try {
            while (!stop) {
                show("Playing")
                val keepOn = oneRun()
                val hours = prefs(this).getInt("hours", 0)
                if (!keepOn || stop || hours == 0 || only != null) break
                val next = System.currentTimeMillis() + hours * 3_600_000L
                show("Next run " + SimpleDateFormat("HH:mm", Locale.US).format(Date(next)))
                while (!stop && System.currentTimeMillis() < next) Thread.sleep(2000)
            }
        } finally {
            lock.release()
            active = false
            status = "Stopped"
            worker = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Returns false when the schedule should end too. */
    private fun oneRun(): Boolean {
        val touch = TouchService.instance
        if (touch == null) { BotLog.add("Turn on screen control first"); return false }
        try {
            if (!touch.wake()) { BotLog.add("Phone is locked with a PIN or pattern - run skipped"); return true }
            @Suppress("DEPRECATION")
            val screen = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "tilesbot:screen")
            screen.acquire(60 * 60_000L)
            try {
                val cfg = settings(this).let { s -> only?.let { s.copy(on = setOf(it)) } ?: s }
                RunState.begin(Bot.TASKS.map { it.first }.filter { it in cfg.on })
                AndroidPhone { stop }.use { Bot(it, cfg).run() }
            } finally { if (screen.isHeld) screen.release() }
            touch.goHome()
        } catch (e: BotStop) {
            BotLog.add(e.message ?: "Stopped")
        } catch (e: Exception) {
            BotLog.add("Error: ${e.javaClass.simpleName} ${e.message}")
        } finally { RunState.end(this) }
        return true
    }

    private fun show(text: String) {
        status = text
        getSystemService(NotificationManager::class.java).notify(1, notification(text))
    }

    private fun notification(text: String): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Bot status", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stopIt = PendingIntent.getService(
            this, 1, Intent(this, BotService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val icon = Icon.createWithResource(this, android.R.drawable.ic_media_pause)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Tiles Bot").setContentText(text)
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(icon, "Stop", stopIt).build())
            .build()
    }
}
