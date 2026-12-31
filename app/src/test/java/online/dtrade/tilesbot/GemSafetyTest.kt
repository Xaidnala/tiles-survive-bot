package online.dtrade.tilesbot

import online.dtrade.tilesbot.core.Screen
import online.dtrade.tilesbot.core.Vision
import online.dtrade.tilesbot.core.Word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The donate dialog has a yellow gem button on the left and a green (or grey) one on the right. */
class GemSafetyTest {
    private val gem = Word("Donate", 138, 1018, 280, 1050)
    private val free = Word("Donate", 438, 1018, 580, 1050)

    private fun screen(right: Int, extra: List<Word> = emptyList()) = object : Screen {
        override val width = 720
        override val height = 1280
        override val words = listOf(gem, free) + extra
        override fun rgb(x: Int, y: Int) = if (x < 360) 0xFFC938 else right
    }

    @Test fun picksGreenNeverGems() = assertEquals(free, Vision.greenButton(screen(0x7BD64B), "Donate"))
    @Test fun stopsWhenUsedUp() = assertNull(Vision.greenButton(screen(0xBDBDBD), "Donate"))
    @Test fun refusesPrices() =
        assertNull(Vision.greenButton(screen(0x7BD64B, listOf(Word("$4.99", 480, 985, 540, 1012))), "Donate"))
    @Test fun readsAmounts() = assertEquals(35.54e6, Vision.amount("35.54M")!!, 1.0)
}
