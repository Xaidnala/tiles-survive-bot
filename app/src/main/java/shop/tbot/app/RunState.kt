package shop.tbot.app

import android.content.Context
import shop.tbot.app.core.Bot
import shop.tbot.app.core.TaskState

/** What the current or last run did, task by task. Shown on the home page and kept after a restart. */
object RunState {
    data class Item(val key: String, val state: TaskState, val note: String)

    private val titles = Bot.TASKS.toMap()
    private var items = listOf<Item>()
    /** Changes with every update, so the page only redraws when it has to. */
    @Volatile var version = 0
        private set

    fun title(key: String) = titles[key] ?: key
    @Synchronized fun all() = items
    @Synchronized fun current() = items.firstOrNull { it.state == TaskState.RUNNING }?.let { title(it.key) }

    private var started = 0L

    @Synchronized fun begin(keys: List<String>) { started = System.currentTimeMillis(); items = keys.map { Item(it, TaskState.WAITING, "") }; version++ }

    @Synchronized fun set(key: String, state: TaskState, note: String) {
        items = items.map { if (it.key == key) it.copy(state = state, note = note.ifEmpty { it.note }) else it }
        version++
    }

    /** The newest log line of the running task becomes its note. */
    @Synchronized fun note(text: String) {
        items = items.map { if (it.state == TaskState.RUNNING) it.copy(note = text) else it }
        version++
    }

    /** A task that was cut off must not look as if it is still running. */
    @Synchronized fun end(c: Context) {
        items = items.map {
            if (it.state == TaskState.RUNNING) it.copy(state = TaskState.SKIPPED, note = "Stopped before it finished") else it
        }
        version++
        BotService.prefs(c).edit().putString("lastRun",
            items.joinToString("\n") { "${it.key}\t${it.state}\t${it.note.replace('\n', ' ').replace('\t', ' ')}" }).apply()
        if (items.isNotEmpty() && started > 0) { Account.addRun(c.applicationContext, started, items); started = 0 }
    }

    @Synchronized fun load(c: Context) {
        if (items.isNotEmpty()) return
        items = BotService.prefs(c).getString("lastRun", "").orEmpty().lines().mapNotNull { line ->
            val p = line.split('\t')
            val s = TaskState.entries.firstOrNull { it.name == p.getOrNull(1) }
            if (p.size == 3 && s != null && p[0] in titles) Item(p[0], s, p[2]) else null
        }
        version++
    }
}
