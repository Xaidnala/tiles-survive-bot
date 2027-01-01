package online.dtrade.tilesbot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.PowerManager
import android.view.Display
import online.dtrade.tilesbot.core.Layout
import android.view.accessibility.AccessibilityEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Screenshots and touches. All methods block; call them from the bot thread. */
class TouchService : AccessibilityService() {
    companion object {
        /** Set by the screenshot test only. */
        internal var pretendReady = false
        val ready get() = instance != null || pretendReady
        @Volatile var instance: TouchService? = null
            private set
    }

    private val executor = Executors.newSingleThreadExecutor()
    private var lastShot = 0L
    private var layout = Layout(0, 0, 720, 1280, 720, 1280)

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; executor.shutdown(); super.onDestroy() }

    /** Current screen in the bot's size (see Layout); taps use the same coordinates. */
    fun screenshot(): Bitmap {
        var error = 0
        repeat(3) {
            // Android allows about one accessibility screenshot per second
            val wait = 1100 - (System.currentTimeMillis() - lastShot)
            if (wait > 0) Thread.sleep(wait)
            val latch = CountDownLatch(1)
            var full: Bitmap? = null
            takeScreenshot(Display.DEFAULT_DISPLAY, executor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    try {
                        val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        full = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hw?.recycle()
                    } finally { result.hardwareBuffer.close(); latch.countDown() }
                }
                override fun onFailure(errorCode: Int) { error = errorCode; latch.countDown() }
            })
            latch.await(8, TimeUnit.SECONDS)
            lastShot = System.currentTimeMillis()
            full?.let { f ->
                val l = Layout.of(f.width, f.height) { x, y -> f.getPixel(x, y) }
                layout = l
                val cut = Bitmap.createBitmap(f, l.left, l.top, l.srcW, l.srcH)
                if (cut !== f) f.recycle()
                val small = Bitmap.createScaledBitmap(cut, l.width, l.height, true)
                if (small !== cut) cut.recycle()
                return small
            }
        }
        throw IllegalStateException("Could not take a screenshot (code $error)")
    }

    private fun gesture(path: Path, ms: Long) {
        val latch = CountDownLatch(1)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build()
        val sent = dispatchGesture(g, object : GestureResultCallback() {
            override fun onCompleted(d: GestureDescription?) { latch.countDown() }
            override fun onCancelled(d: GestureDescription?) { latch.countDown() }
        }, null)
        if (sent) latch.await(ms + 3000, TimeUnit.MILLISECONDS)
    }

    fun tap(x: Int, y: Int) = gesture(Path().apply { moveTo(layout.realX(x), layout.realY(y)) }, 60)

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long) =
        gesture(Path().apply { moveTo(layout.realX(x1), layout.realY(y1)); lineTo(layout.realX(x2), layout.realY(y2)) }, ms)

    fun back() { performGlobalAction(GLOBAL_ACTION_BACK) }
    fun goHome() { performGlobalAction(GLOBAL_ACTION_HOME) }
    fun frontApp(): String? = rootInActiveWindow?.packageName?.toString()

    fun launch(pkg: String): Boolean {
        val i = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
        return true
    }

    /** Turns the screen on. Returns false if a PIN/pattern lock is in the way. */
    fun wake(): Boolean {
        val pm = getSystemService(PowerManager::class.java)
        val km = getSystemService(KeyguardManager::class.java)
        if (!pm.isInteractive) {
            @Suppress("DEPRECATION")
            pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "tilesbot:wake"
            ).acquire(5000)
            Thread.sleep(1000)
        }
        if (km.isKeyguardLocked) {
            if (km.isDeviceSecure) return false
            val s = screenshot() // also sets the layout for this screen
            swipe(s.width / 2, s.height * 9 / 10, s.width / 2, s.height / 4, 300)
            s.recycle()
            Thread.sleep(900)
        }
        return !km.isKeyguardLocked
    }
}
