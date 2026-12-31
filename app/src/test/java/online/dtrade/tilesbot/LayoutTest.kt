package online.dtrade.tilesbot

import online.dtrade.tilesbot.core.Layout
import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutTest {
    private fun size(w: Int, h: Int) = Layout.of(w, h) { _, _ -> 0x336699 }.let { it.width to it.height }

    @Test fun commonScreens() {
        assertEquals(720 to 1280, size(720, 1280))
        assertEquals(720 to 1600, size(1080, 2400))
        assertEquals(720 to 1560, size(1440, 3120))
        assertEquals(960 to 1280, size(1536, 2048)) // tablet: more width, same height
    }

    @Test fun blackCutoutBarIsRemovedAndTapsStillLand() {
        val l = Layout.of(1080, 2400) { _, y -> if (y < 90) 0 else 0x336699 }
        assertEquals(90, l.top)
        assertEquals(90f, l.realY(0), 0.01f)
        assertEquals(1080f, l.realX(l.width), 0.01f)
    }

    @Test fun darkLoadingScreenIsNotCropped() =
        assertEquals(720 to 1600, Layout.of(1080, 2400) { _, _ -> 0 }.let { it.width to it.height })
}
