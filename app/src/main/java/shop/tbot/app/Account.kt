package shop.tbot.app

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Talks to the account server. Everything that uses the network must run off the main thread. */
object Account {
    @androidx.annotation.VisibleForTesting var SERVER = "https://t-bot.shop"

    /** The server answered, but said no. */
    class Refused(val code: Int, val kind: String, msg: String) : IOException(msg)

    data class Run(val device: String, val started: Long, val items: List<RunState.Item>)

    /** Kept apart from the bot's settings, so a login is never part of what is synced. */
    private fun store(c: Context) = c.getSharedPreferences("account", Context.MODE_PRIVATE)
    /** Settings that belong to this phone only. */
    private val LOCAL = setOf("lastRun", "token")

    fun signedIn(c: Context) = store(c).contains("token")
    fun name(c: Context) = store(c).getString("name", "").orEmpty()
    fun isAdmin(c: Context) = store(c).getString("role", "") == "admin"

    private fun device() = "${Build.MANUFACTURER.replaceFirstChar(Char::uppercase)} ${Build.MODEL}".take(40)

    fun open(c: Context, method: String, path: String, body: JSONObject? = null): HttpURLConnection {
        val h = URL(SERVER + path).openConnection() as HttpURLConnection
        h.requestMethod = method
        h.instanceFollowRedirects = false // the login must never follow to another address
        h.connectTimeout = 15_000; h.readTimeout = 30_000
        store(c).getString("token", null)?.let { h.setRequestProperty("Authorization", "Bearer $it") }
        if (body != null) {
            h.doOutput = true
            h.setRequestProperty("Content-Type", "application/json")
            h.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = try { h.responseCode } catch (e: IOException) { throw IOException("Could not reach the server. Check your internet.") }
        if (code in 200..299) return h
        val said = try { JSONObject(h.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()) } catch (e: Exception) { JSONObject() }
        if (code == 401 && said.optString("kind") == "login") forget(c)
        throw Refused(code, said.optString("kind", "error"), said.optString("error", "The server is not working right now"))
    }

    private fun call(c: Context, method: String, path: String, body: JSONObject? = null) =
        JSONObject(open(c, method, path, body).inputStream.bufferedReader().use { it.readText() })

    fun signUp(c: Context, name: String, password: String) {
        call(c, "POST", "/api/signup", JSONObject().put("name", name).put("password", password))
    }

    fun logIn(c: Context, name: String, password: String) {
        val r = call(c, "POST", "/api/login", JSONObject().put("name", name).put("password", password).put("device", device()))
        store(c).edit().clear().putString("token", r.getString("token")).putString("name", r.getString("name"))
            .putString("role", r.getString("role")).apply()
    }

    fun logOut(c: Context) {
        try { call(c, "POST", "/api/logout", JSONObject()) } catch (e: IOException) { /* logged out on this phone anyway */ }
        forget(c)
    }

    fun changePassword(c: Context, old: String, new: String) { call(c, "POST", "/api/password", JSONObject().put("old", old).put("new", new)) }

    fun delete(c: Context, password: String) { call(c, "POST", "/api/delete", JSONObject().put("password", password)); forget(c) }

    private fun forget(c: Context) = store(c).edit().clear().apply()

    // ---------- settings on every phone ----------

    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    @Volatile private var applying = false

    /** Remembers that a setting was changed here, so it is sent the next time [sync] runs. */
    fun watch(c: Context) {
        if (listener != null) return
        val app = c.applicationContext
        listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (!applying && key != null && key !in LOCAL) store(app).edit().putBoolean("dirty", true).apply()
        }.also { BotService.prefs(app).registerOnSharedPreferenceChangeListener(it) }
    }

    /** Sends changes made here, or takes newer ones. Returns true when settings on this phone changed. */
    @Synchronized fun sync(c: Context): Boolean {
        if (!signedIn(c)) return false
        sendRuns(c)
        val prefs = BotService.prefs(c)
        val first = !store(c).contains("rev")
        val there = call(c, "GET", "/api/me")
        val rev = there.getInt("rev")
        store(c).edit().putString("role", there.getString("role")).apply()
        // a phone that just logged in takes the account's settings instead of overwriting them
        if (rev > 0 && (first || (rev > store(c).getInt("rev", 0) && !store(c).getBoolean("dirty", false)))) {
            val r = call(c, "GET", "/api/settings")
            val data = r.getJSONObject("data")
            applying = true
            try {
                val e = prefs.edit()
                for (k in prefs.all.keys) if (k !in LOCAL) e.remove(k)
                for (k in data.keys()) if (k !in LOCAL) when (val v = data.get(k)) {
                    is Boolean -> e.putBoolean(k, v)
                    is Int -> e.putInt(k, v)
                    is String -> e.putString(k, v)
                }
                e.commit()
            } finally { applying = false }
            store(c).edit().putInt("rev", r.getInt("rev")).putBoolean("dirty", false).apply()
            return true
        }
        if (first || store(c).getBoolean("dirty", false)) {
            store(c).edit().putBoolean("dirty", false).apply()
            try {
                val data = JSONObject()
                for ((k, v) in prefs.all) if (k !in LOCAL && v != null) data.put(k, v)
                val r = call(c, "PUT", "/api/settings", JSONObject().put("data", data))
                store(c).edit().putInt("rev", r.getInt("rev")).apply()
            } catch (e: IOException) { store(c).edit().putBoolean("dirty", true).apply(); throw e }
        }
        return false
    }

    // ---------- runs on every phone ----------

    private fun waiting(c: Context) = File(c.filesDir, "runs").apply { mkdirs() }

    /** Saves a finished run. It is sent at once, or later when there is no internet. */
    fun addRun(c: Context, started: Long, items: List<RunState.Item>) {
        if (!signedIn(c)) return
        val list = JSONArray()
        for (i in items) list.put(JSONObject().put("key", i.key).put("state", i.state.name).put("note", i.note.take(200)))
        val id = UUID.randomUUID().toString()
        File(waiting(c), "$started-$id.json").writeText(JSONObject().put("id", id).put("device", device())
            .put("started", started / 1000).put("items", list).toString())
        waiting(c).listFiles()?.sortedByDescending { it.name }?.drop(20)?.forEach { it.delete() }
        Thread { try { sendRuns(c) } catch (e: IOException) { /* sync sends it later */ } }.start()
    }

    @Synchronized private fun sendRuns(c: Context) {
        for (f in waiting(c).listFiles()?.sortedBy { it.name }.orEmpty()) {
            try { call(c, "POST", "/api/runs", JSONObject(f.readText())) } catch (e: Refused) {
                if (e.code != 400) throw e // a run the server cannot read is dropped
            } catch (e: org.json.JSONException) { /* cut off while writing: drop it */ }
            f.delete()
        }
    }

    fun runs(c: Context): List<Run> {
        val a = call(c, "GET", "/api/runs").getJSONArray("runs")
        return (0 until a.length()).map { n ->
            val r = a.getJSONObject(n); val l = r.getJSONArray("items")
            Run(r.getString("device"), r.getLong("started") * 1000, (0 until l.length()).mapNotNull { i ->
                val o = l.getJSONObject(i)
                val s = shop.tbot.app.core.TaskState.entries.firstOrNull { it.name == o.getString("state") } ?: return@mapNotNull null
                RunState.Item(o.getString("key"), s, o.getString("note"))
            })
        }
    }
}
