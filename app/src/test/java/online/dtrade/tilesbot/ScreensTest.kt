package online.dtrade.tilesbot

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import online.dtrade.tilesbot.core.Bot
import online.dtrade.tilesbot.core.TaskState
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
    private fun shoot(name: String, qualifiers: String, font: Float = 1f) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        RuntimeEnvironment.setFontScale(font)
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
        BotService.prefs(RuntimeEnvironment.getApplication()).edit().putBoolean("shop", false).apply()
        RunState.begin(Bot.TASKS.map { it.first })
        for ((i, t) in Bot.TASKS.withIndex()) RunState.set(t.first, when (i) {
            2, 6 -> TaskState.SKIPPED; in 0..8 -> TaskState.DONE; 9 -> TaskState.RUNNING; else -> TaskState.WAITING
        }, when (i) { 2 -> "could not see the gem chest"; 6 -> "could not read the arena attempts"; 8 -> "Duel today counts Intel missions +93750"; else -> "" })
        BotLog.add("Run started"); BotLog.add("VIP chests: done")
        BotLog.add("Free shop rewards: skipped - could not see the gem chest")
    }

    @Test fun dark() { sampleRun(); shoot("dark", "w392dp-h873dp-night-xxhdpi") }
    @Test fun light() { sampleRun(); shoot("light", "w360dp-h640dp-notnight-xhdpi") }
    @Test fun bigText() { sampleRun(); shoot("bigtext", "w360dp-h800dp-night-xhdpi", 1.6f) }
    @Test fun firstStart() { RunState.begin(emptyList()); TouchService.pretendReady = false; shoot("first", "w392dp-h873dp-notnight-xhdpi") }
}
