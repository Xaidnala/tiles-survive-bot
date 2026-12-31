package online.dtrade.tilesbot

import online.dtrade.tilesbot.core.Word
import online.dtrade.tilesbot.core.almost
import online.dtrade.tilesbot.core.splitLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTest {
    @Test fun menuLabelsAreSplitButButtonTextIsNot() {
        val menu = listOf(Word("Heroes", 134, 1248, 206, 1270), Word("Alliance", 242, 1248, 326, 1270))
        assertEquals(listOf("Heroes", "Alliance"), splitLine(menu).map { it.text })
        val button = listOf(Word("CLAIM", 256, 1020, 370, 1050), Word("ALL", 380, 1020, 464, 1050))
        assertEquals(listOf("CLAIM ALL"), splitLine(button).map { it.text })
    }

    @Test fun oneWrongLetterIsFine() {
        assertTrue(almost("HEROES", "HERCES"))
        assertTrue(almost("STORE", "STOR"))
        assertFalse(almost("STORE", "SHARE"))
    }

    @Test fun versionsCompareAsNumbers() {
        assertTrue(Updater.isNewer("1.0.10", "1.0.9"))
        assertFalse(Updater.isNewer("1.0.3", "1.0.3"))
        assertFalse(Updater.isNewer("1.0.2", "1.0.3"))
    }
}
