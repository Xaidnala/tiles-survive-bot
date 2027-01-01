package shop.tbot.app

import shop.tbot.app.core.Vision
import shop.tbot.app.core.Word
import shop.tbot.app.core.canon
import shop.tbot.app.core.splitLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Readings that went wrong on a real 1080x2400 phone. */
class RedmiTextTest {
    @Test fun gratesIsCrates() {
        assertTrue(Vision.same(canon("Grates"), canon("Crates")))
        assertFalse(Vision.same(canon("City"), canon("Tech")))
    }

    @Test fun closeMenuLabelsAreSplit() {
        val row = listOf(Word("Backpack", 461, 1566, 561, 1590), Word("Wilderness", 579, 1566, 711, 1590))
        assertEquals(2, splitLine(row).size)
    }
}
