package shop.tbot.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import shop.tbot.app.core.Bot
import shop.tbot.app.core.TaskState
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Opens every page for real and saves a picture of it in build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class ScreensTest {
    /** Tests must never reach the real server. Nothing answers on this port. */
    @org.junit.Before fun noServer() { Account.SERVER = "http://127.0.0.1:9" }

    private fun account(c: android.content.Context) = c.getSharedPreferences("account", android.content.Context.MODE_PRIVATE)

    private fun save(root: View, name: String) {
        val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(b))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        checkTouchSizes(root)
    }

    @Test fun login() {
        RuntimeEnvironment.setQualifiers("w392dp-h873dp-night-xhdpi")
        account(RuntimeEnvironment.getApplication()).edit().clear().commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        save(a.window.decorView, "login")
        val v = ArrayList<View>()
        a.window.decorView.findViewsWithText(v, "Make an account", View.FIND_VIEWS_WITH_TEXT)
        v.first().performClick(); ShadowLooper.idleMainLooper()
        save(a.window.decorView, "signup")
    }

    private fun shoot(name: String, qualifiers: String, font: Float = 1f) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(font)
        account(RuntimeEnvironment.getApplication()).edit().putString("token", "test").putString("name", "zaid").putString("role", "admin").commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper()
        val root = a.window.decorView
        for (tab in listOf("Home", "Tasks", "Settings", "Log")) {
            val found = ArrayList<View>()
            root.findViewsWithText(found, tab, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            found.first { it.contentDescription == tab }.performClick()
            ShadowLooper.idleMainLooper(400, java.util.concurrent.TimeUnit.MILLISECONDS)
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(b))
            File("build/screens").mkdirs()
            File("build/screens/$name-$tab.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
            checkTouchSizes(root)
            if (tab == "Tasks") for (task in listOf("Research", "Intel Post", "Building")) {
                val v = ArrayList<View>()
                root.findViewsWithText(v, task, View.FIND_VIEWS_WITH_TEXT)
                v.first { it.tag == "text" && (it as android.widget.TextView).text.startsWith(task) }.performClick()
                ShadowLooper.idleMainLooper(400, java.util.concurrent.TimeUnit.MILLISECONDS)
                root.draw(Canvas(b))
                File("build/screens/$name-$tab-${task.take(5)}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
                checkTouchSizes(root)
                @Suppress("DEPRECATION") a.onBackPressed()
            }
        }
    }

    private fun checkTouchSizes(v: View) {
        if (v.isShown && v.isClickable && v.width > 0) {
            val min = 48 * v.resources.displayMetrics.density - 1
            assertTrue("too small to tap: $v", v.height >= min && v.width >= min)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) checkTouchSizes(v.getChildAt(i))
    }

    private fun sampleRun() {
        TouchService.pretendReady = true
        BotService.prefs(RuntimeEnvironment.getApplication()).edit().putBoolean("shop", false)
            .putBoolean("research", true).putString("sections", "Stalwart Power|Might of the Ocean|Rover Power").apply()
        RunState.begin(Bot.TASKS.map { it.first })
        for ((i, t) in Bot.TASKS.withIndex()) RunState.set(t.first, when (i) {
            2, 6 -> TaskState.SKIPPED; in 0..11 -> TaskState.DONE; 12 -> TaskState.RUNNING; else -> TaskState.WAITING
        }, when (i) { 2 -> "could not see the gem chest"; 6 -> "All builders are busy"; 7 -> "Stalwart Power: researching SYLVAN WARD II"; else -> "" })
        BotLog.add("Run started"); BotLog.add("VIP chests: done")
        BotLog.add("Free shop rewards: skipped - could not see the gem chest")
    }

    @Test fun dark() { sampleRun(); shoot("dark", "w392dp-h873dp-night-xxhdpi") }
    @Test fun light() { sampleRun(); shoot("light", "w360dp-h640dp-notnight-xhdpi") }
    @Test fun bigText() { sampleRun(); shoot("bigtext", "w360dp-h800dp-night-xhdpi", 1.6f) }
    @Test fun firstStart() { RunState.begin(emptyList()); TouchService.pretendReady = false; shoot("first", "w392dp-h873dp-notnight-xhdpi") }
}
