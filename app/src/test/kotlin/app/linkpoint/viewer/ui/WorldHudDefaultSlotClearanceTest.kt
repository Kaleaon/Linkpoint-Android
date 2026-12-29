package app.linkpoint.viewer.ui

import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests verifying app-module HUD clearance helpers when gated by [WorldHudDefaultSlotOccupancy]
 * for custom-placed `CHAT_BAR`, `MINIMAP`, and `MACRO_STRIP` clusters.
 */
class WorldHudDefaultSlotClearanceTest {

    @Test
    fun customChatBarDropsPromotedVoiceCaptionBottomPaddingFrom70dpTo12dp() {
        val defaultOccupancy = resolveWorldHudDefaultSlotOccupancy(emptyMap())
        val customOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = mapOf(Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, 0.2f)),
        )

        val defaultPadding = computePromotedVoiceCaptionBottomPadding(
            showChatBar = defaultOccupancy.isChatBarOccupyingDefaultSlot(true),
            chatBarMinHeight = 48.dp,
            measuredChatBarHeight = 58.dp,
            measuredChatClusterHeight = 58.dp,
            extraHudBottomPadding = 0.dp,
        )
        val customShowChatBar = customOccupancy.isChatBarOccupyingDefaultSlot(true)
        val customPadding = computePromotedVoiceCaptionBottomPadding(
            showChatBar = customShowChatBar,
            chatBarMinHeight = 48.dp,
            measuredChatBarHeight = if (customShowChatBar) 58.dp else 0.dp,
            measuredChatClusterHeight = if (customShowChatBar) 58.dp else 0.dp,
            extraHudBottomPadding = 0.dp,
        )

        assertEquals(70.dp, defaultPadding)
        assertEquals(12.dp, customPadding)
    }

    @Test
    fun customMinimapDropsInlineTopClearanceFrom380dpTo66dp() {
        val defaultOccupancy = resolveWorldHudDefaultSlotOccupancy(emptyMap())
        val customOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = mapOf(Hud2dClusterId.MINIMAP to Hud2dClusterPosition(0.2f, 0.5f)),
        )

        val defaultTopClearance = resolveWorldInlineTopClearance(
            hudTopClearance = 66.dp,
            minimapTopClearance = 66.dp,
            activeTopBannerHeightDp = 0.dp,
            minimapVisible = defaultOccupancy.isMinimapOccupyingDefaultSlot(true),
            minimapHeightDp = 306.dp,
        )
        val customTopClearance = resolveWorldInlineTopClearance(
            hudTopClearance = 66.dp,
            minimapTopClearance = 66.dp,
            activeTopBannerHeightDp = 0.dp,
            minimapVisible = customOccupancy.isMinimapOccupyingDefaultSlot(true),
            minimapHeightDp = 306.dp,
        )

        assertEquals(380.dp, defaultTopClearance)
        assertEquals(66.dp, customTopClearance)
    }

    @Test
    fun customMacroStripRemoves64dpInlineBottomPaddingContribution() {
        val defaultOccupancy = resolveWorldHudDefaultSlotOccupancy(emptyMap())
        val customOccupancy = resolveWorldHudDefaultSlotOccupancy(
            activeClusterPositions = mapOf(Hud2dClusterId.MACRO_STRIP to Hud2dClusterPosition(0.5f, 0.2f)),
        )

        val baseBottom = 88.dp
        val defaultInlineBottom = resolveWorldInlineSubViewBottomPadding(
            baseBottomCenterPadding = baseBottom,
            isSeated = false,
            hudMacroStripVisible = defaultOccupancy.isMacroStripOccupyingDefaultSlot(true),
            macroStripBottomPadding = baseBottom,
            macroStripHeight = 56.dp,
        )
        val customInlineBottom = resolveWorldInlineSubViewBottomPadding(
            baseBottomCenterPadding = baseBottom,
            isSeated = false,
            hudMacroStripVisible = customOccupancy.isMacroStripOccupyingDefaultSlot(true),
            macroStripBottomPadding = baseBottom,
            macroStripHeight = 56.dp,
        )

        assertEquals(152.dp, defaultInlineBottom)
        assertEquals(88.dp, customInlineBottom)
        assertEquals(64.dp, defaultInlineBottom - customInlineBottom)
    }
}
