package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveThemedTextFieldShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatComposerWidthBudgetTest {
    private fun resolveLook(pack: LayoutPack) = run {
        val palette = Palettes.ALL.first()
        val scheme = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack)
        LookResolver.resolve(pack, scheme, extra)
    }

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
    fun chatComposerInputShapeDelegatesToMultilineInputShapeForLcarsAndKeepsRectangleShapeForPipBoy() {
        val lcarsPack = LayoutPacks.LCARS
        val lcarsLook = resolveLook(lcarsPack)
        val lcarsExplicitShape = resolveChatComposerInputShape(
            isPipBoy = lcarsPack.navChrome == NavChrome.PIP_BOY,
        )
        assertNull(lcarsExplicitShape)
        val lcarsResolvedShape = resolveThemedTextFieldShape(
            look = lcarsLook,
            explicitShape = lcarsExplicitShape,
            singleLine = false,
            minLines = 1,
            maxLines = 4,
        )
        assertEquals(LcarsChromeTokens.Default.multilineInputShape, lcarsResolvedShape)
        assertNotEquals(LcarsChromeTokens.Default.inputShape, lcarsResolvedShape)
        assertNotEquals(LayoutPacks.shapesFor(lcarsPack).medium, lcarsResolvedShape)

        val pipBoyPack = LayoutPacks.PIP_BOY
        val pipBoyLook = resolveLook(pipBoyPack)
        assertNotEquals(RectangleShape, pipBoyLook.inputShape)
        val pipBoyExplicitShape = resolveChatComposerInputShape(
            isPipBoy = pipBoyPack.navChrome == NavChrome.PIP_BOY,
        )
        assertEquals(RectangleShape, pipBoyExplicitShape)
        assertEquals(
            RectangleShape,
            resolveThemedTextFieldShape(
                look = pipBoyLook,
                explicitShape = pipBoyExplicitShape,
                singleLine = false,
                minLines = 1,
                maxLines = 4,
            ),
        )

        for (pack in LayoutPacks.ALL.filter { it.navChrome != NavChrome.PIP_BOY && it.look.card != CardStyle.CAP }) {
            val look = resolveLook(pack)
            val explicitShape = resolveChatComposerInputShape(isPipBoy = false)
            assertNull("${pack.key} should delegate to resolveThemedTextFieldShape", explicitShape)
            assertEquals(
                "${pack.key} ChatComposer shape must remain standard inputShape",
                look.inputShape,
                resolveThemedTextFieldShape(
                    look = look,
                    explicitShape = explicitShape,
                    singleLine = false,
                    minLines = 1,
                    maxLines = 4,
                ),
            )
        }
    }
}
