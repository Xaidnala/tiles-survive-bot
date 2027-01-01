package shop.tbot.app

import android.content.Context
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import shop.tbot.app.core.TaskState
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Runs the app's account code against the real server program. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AccountTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val dir = File("build/server-test")
    private val server = File("../server")
    private lateinit var p: Process

    private fun python(vararg a: String) = ProcessBuilder("python3", *a).directory(server).apply {
        environment().putAll(mapOf("DATA_DIR" to dir.absolutePath, "PORT" to "3998", "HOST" to "127.0.0.1", "UPLOAD_KEY" to "k".repeat(40)))
        redirectErrorStream(true); redirectOutput(File(dir.parentFile, "server-test.log"))
    }.start()
    private fun sql(s: String) = assertEquals(0, python("-c", "import server;server.db().execute(\"$s\")").waitFor())

    @Before fun start() {
        dir.deleteRecursively(); dir.mkdirs()
        p = python("server.py")
        Account.SERVER = "http://127.0.0.1:3998"
        for (i in 0..60) try { URL(Account.SERVER + "/health").readText(); break } catch (e: java.io.IOException) { Thread.sleep(100) }
    }
    @After fun stop() { p.destroy(); p.waitFor() }

    private fun refused(job: () -> Unit): Account.Refused = try { job(); throw AssertionError("was allowed") } catch (e: Account.Refused) { e }

    @Test fun wholeLife() {
        val prefs = BotService.prefs(c)
        Account.watch(c)
        Account.signUp(c, "zaid", "password-1")
        assertEquals("pending", refused { Account.logIn(c, "zaid", "password-1") }.kind)
        assertFalse(Account.signedIn(c))
        sql("UPDATE users SET status='active'")
        assertEquals("Wrong name or password", refused { Account.logIn(c, "zaid", "wrong-one") }.message)
        Account.logIn(c, "zaid", "password-1")
        assertTrue(Account.signedIn(c))

        // the first phone sends its settings, and a later change too
        prefs.edit().putBoolean("vip", false).putString("lastRun", "only here").commit()
        assertFalse(Account.sync(c))
        prefs.edit().putBoolean("arena", false).putString("sections", "A|B").commit()
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertFalse(Account.sync(c))
        Account.addRun(c, 1_000_000, listOf(RunState.Item("vip", TaskState.DONE, "ok")))
        Account.sync(c)
        Account.logOut(c)
        assertFalse(Account.signedIn(c))

        // another phone gets them, and keeps what is its own
        prefs.edit().clear().putBoolean("vip", true).putString("lastRun", "other").commit()
        Account.logIn(c, "zaid", "password-1")
        assertTrue(Account.sync(c))
        assertFalse(prefs.getBoolean("vip", true)); assertFalse(prefs.getBoolean("arena", true))
        assertEquals("A|B", prefs.getString("sections", "")); assertEquals("other", prefs.getString("lastRun", ""))
        assertFalse(Account.sync(c))
        assertEquals(listOf("vip"), Account.runs(c).single().items.map { it.key })

        // updates
        assertEquals(404, refused { Updater.latest(c) }.code)
        val apk = ByteArray(300_000) { 7 }.also { it[0] = 'P'.code.toByte(); it[1] = 'K'.code.toByte() }
        (URL(Account.SERVER + "/api/app/upload").openConnection() as HttpURLConnection).run {
            requestMethod = "PUT"; doOutput = true
            setRequestProperty("Authorization", "Bearer " + "k".repeat(40)); setRequestProperty("X-Version", "9.0.1")
            outputStream.use { it.write(apk) }; assertEquals(200, responseCode)
        }
        val r = Updater.latest(c)
        assertEquals("9.0.1", r.version)
        assertArrayEquals(apk, Updater.download(c, r) {}.readBytes())
        assertThrows(java.io.IOException::class.java) { Updater.download(c, r.copy(sha256 = "0")) {} }

        // a blocked account is logged out, and without a server the login stays
        Account.changePassword(c, "password-1", "password-2")
        p.destroy(); p.waitFor()
        try { Account.sync(c); fail() } catch (e: java.io.IOException) { assertFalse(e is Account.Refused) }
        assertTrue(Account.signedIn(c))
        start0()
        sql("DELETE FROM sessions")
        assertEquals(401, refused { Account.sync(c) }.code)
        assertFalse(Account.signedIn(c))
        Account.logIn(c, "zaid", "password-2")
        Account.delete(c, "password-2")
        assertFalse(Account.signedIn(c))
    }

    private fun start0() {
        p = python("server.py")
        for (i in 0..60) try { URL(Account.SERVER + "/health").readText(); break } catch (e: java.io.IOException) { Thread.sleep(100) }
    }
}
