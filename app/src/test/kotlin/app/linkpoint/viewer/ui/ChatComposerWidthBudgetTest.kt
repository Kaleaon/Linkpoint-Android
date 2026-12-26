package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatComposerWidthBudgetTest {
    @Test
    fun pressPhoneWithThreeSecondaryActionsRequiresCompactOverflow() {
        val threshold = chatComposerCompactWidthThreshold(
            secondaryActionCount = 3,
            hasLeadingControl = true,
            horizontalPadding = 6.dp,
            horizontalSpacing = 6.dp,
        )
        assertEquals(442.dp, threshold)
        assertTrue(412.dp < threshold)
    }

    @Test
    fun optionalFourthAndFifthActionsReserveAdditionalSlots() {
        val four = chatComposerCompactWidthThreshold(4, true, 6.dp, 6.dp)
        val five = chatComposerCompactWidthThreshold(5, true, 6.dp, 6.dp)
        assertEquals(496.dp, four)
        assertEquals(550.dp, five)
        assertTrue(480.dp < four)
        assertTrue(600.dp >= five)
    }

    @Test
    fun smallActionSetKeepsExistingCompactBreakpoint() {
        assertEquals(400.dp, chatComposerCompactWidthThreshold(1, false, 6.dp, 6.dp))
        assertEquals(400.dp, chatComposerCompactWidthThreshold(1, true, 6.dp, 6.dp))
    }
}
