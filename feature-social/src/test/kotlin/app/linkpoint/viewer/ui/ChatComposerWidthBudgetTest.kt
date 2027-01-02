package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

    @Test
    fun chatComposerInputShapeUsesLookInputShapeForLcarsAndKeepsRectangleShapeForPipBoy() {
        val lcarsPack = LayoutPacks.LCARS
        val lcarsLookInputShape = LookResolver.inputShapeFor(lcarsPack)
        assertEquals(LcarsChromeTokens.Default.inputShape, lcarsLookInputShape)
        assertEquals(
            LcarsChromeTokens.Default.inputShape,
            resolveChatComposerInputShape(
                isPipBoy = lcarsPack.navChrome == NavChrome.PIP_BOY,
                lookInputShape = lcarsLookInputShape,
            ),
        )
        assertNotEquals(
            LayoutPacks.shapesFor(lcarsPack).medium,
            resolveChatComposerInputShape(
                isPipBoy = false,
                lookInputShape = lcarsLookInputShape,
            ),
        )

        val pipBoyPack = LayoutPacks.PIP_BOY
        val pipBoyLookInputShape = LookResolver.inputShapeFor(pipBoyPack)
        assertNotEquals(RectangleShape, pipBoyLookInputShape)
        assertEquals(
            RectangleShape,
            resolveChatComposerInputShape(
                isPipBoy = pipBoyPack.navChrome == NavChrome.PIP_BOY,
                lookInputShape = pipBoyLookInputShape,
            ),
        )

        val polishedInputShape = LookResolver.inputShapeFor(LayoutPacks.POLISHED)
        assertEquals(
            polishedInputShape,
            resolveChatComposerInputShape(isPipBoy = false, lookInputShape = polishedInputShape),
        )
    }
}
