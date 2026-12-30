package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.tools.ViewerAgentVerb
import app.linkpoint.viewer.PendingUriAgentAction
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLargeTypeEnabled
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedInitialsBadge
import app.linkpoint.viewer.ui.components.scaledAvatarSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import kotlin.math.abs

/**
 * Unit and Robolectric Compose tests verifying [scaledAvatarSize], [ThemedInitialsBadge],
 * 200% font-scale unclipped avatar/map-pin badges, and full-height [AdaptiveCompactNavBar]
 * overflow gutters across both overloads.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScaledBadgeAndNavGutterComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun SemanticsNodeInteraction.assertTextUnclipped(label: String) {
        val node = fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)
        assertTrue("Expected GetTextLayoutResult semantics action on $label", action != null)
        val invoked = action?.action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult to populate layout results for $label", invoked && results.isNotEmpty())
        val layout = results.first()
        assertFalse(
            "Expected $label text not to overflow vertically (size=${layout.size})",
            layout.didOverflowHeight,
        )
        assertFalse(
            "Expected $label text not to be ellipsized/truncated (size=${layout.size}, lineRight=${layout.getLineRight(0)})",
            layout.isLineEllipsized(0),
        )
        assertEquals(
            "Expected $label to remain single-line",
            1,
            layout.lineCount,
        )
        assertTrue(
            "Expected $label rendered line width (${layout.getLineRight(0)}) to fit within measured text width (${layout.size.width})",
            layout.getLineRight(0) <= layout.size.width + 0.5f,
        )
    }

    @Test
    fun scaledAvatarSize_preservesBaseAtDefaultAndScalesProportionallyWithClamping() {
        assertEquals(40.dp, scaledAvatarSize(40.dp, 0.85f))
        assertEquals(40.dp, scaledAvatarSize(40.dp, 1.0f))
        assertEquals(60.dp, scaledAvatarSize(40.dp, 1.5f))
        assertEquals(80.dp, scaledAvatarSize(40.dp, 2.0f))
        assertEquals(80.dp, scaledAvatarSize(40.dp, 3.0f))

        assertEquals(20.dp, scaledAvatarSize(20.dp, 1.0f))
        assertEquals(30.dp, scaledAvatarSize(20.dp, 1.5f))
        assertEquals(40.dp, scaledAvatarSize(20.dp, 2.0f))

        assertEquals(48.dp, scaledAvatarSize(48.dp, Float.NaN))
        assertEquals(48.dp, scaledAvatarSize(48.dp, Float.POSITIVE_INFINITY))
        assertEquals(48.dp, scaledAvatarSize(48.dp, Float.NEGATIVE_INFINITY))
        assertEquals(0.dp, scaledAvatarSize((-10).dp, 2.0f))
    }

    @Test
    fun themedInitialsBadge_scalesAcrossFontScalesAndLargeTypeWithoutClipping() {
        var fontScale by mutableFloatStateOf(1.0f)
        var largeTypeEnabled by mutableStateOf(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    CompositionLocalProvider(LocalLargeTypeEnabled provides largeTypeEnabled) {
                        ThemedInitialsBadge(
                            text = "WW",
                            baseSize = 40.dp,
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.testTag("test_initials_badge"),
                            textStyle = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val bounds1x = composeRule.onNodeWithTag("test_initials_badge").getUnclippedBoundsInRoot()
        assertEquals(40f, bounds1x.width.value, 1f)
        assertEquals(40f, bounds1x.height.value, 1f)
        composeRule.onNodeWithText("WW").assertTextUnclipped("ThemedInitialsBadge@1.0x")

        // Large Type mode scales badge even at 1.0x OS font scale
        largeTypeEnabled = true
        composeRule.waitForIdle()
        val boundsLargeType = composeRule.onNodeWithTag("test_initials_badge").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Large Type mode to expand badge past 40dp (was ${boundsLargeType.height})",
            boundsLargeType.height > 40.dp && boundsLargeType.width > 40.dp,
        )
        composeRule.onNodeWithText("WW").assertTextUnclipped("ThemedInitialsBadge@LargeType")

        // 1.5x OS font scale
        largeTypeEnabled = false
        fontScale = 1.5f
        composeRule.waitForIdle()
        val bounds15x = composeRule.onNodeWithTag("test_initials_badge").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 1.5x font scale badge >= 60dp (was ${bounds15x.width} x ${bounds15x.height})",
            bounds15x.width >= 59.dp && bounds15x.height >= 59.dp,
        )
        composeRule.onNodeWithText("WW").assertTextUnclipped("ThemedInitialsBadge@1.5x")

        // 2.0x OS font scale
        fontScale = 2.0f
        composeRule.waitForIdle()
        val bounds2x = composeRule.onNodeWithTag("test_initials_badge").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 2.0x font scale badge >= 80dp (was ${bounds2x.width} x ${bounds2x.height})",
            bounds2x.width >= 79.dp && bounds2x.height >= 79.dp,
        )
        composeRule.onNodeWithText("WW").assertTextUnclipped("ThemedInitialsBadge@2.0x")
    }

    @Test
    fun migratedInitialsBadges_renderUnclippedAt200PercentFontScale() {
        val groupMemberId = UUID(0x1001L, 0x2002L)
        val searchPersonId = UUID(0x3003L, 0x4004L)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Column(modifier = Modifier.width(360.dp)) {
                        GroupMemberCard(
                            agentId = groupMemberId,
                            displayName = "Willow Warden",
                            subtitle = "Officer",
                            isSelf = false,
                            isFriend = true,
                            isConnected = true,
                            canAssignRoles = false,
                            canEject = false,
                            canBan = false,
                            onOpenProfile = {},
                            onSendIm = {},
                            onOfferTeleport = {},
                            onAddFriend = {},
                            onAssignRoles = {},
                            onEject = {},
                            onBan = {},
                        )
                        PeopleSearchResultRow(
                            person = DirPeopleResult(
                                agentId = searchPersonId,
                                firstName = "Morgan",
                                lastName = "Mercer",
                                online = true,
                            ),
                            relationship = PeopleSearchRelationship.NONE,
                            isConnected = true,
                            statusLabel = "Online",
                            friendBadgeLabel = "Friend",
                            offeredBadgeLabel = "Offered",
                            addFriendLabel = "Add",
                            imLabel = "IM",
                            profileLabel = "Profile",
                            onAddFriend = {},
                            onOpenIm = {},
                            onOpenProfile = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("WW", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("WW", useUnmergedTree = true).assertTextUnclipped("GroupMemberCard@2.0x")

        val searchAvatarBounds = composeRule
            .onNodeWithTag("grid_search_people_avatar_$searchPersonId", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PeopleSearchResultRow avatar >= 80dp at 2.0x font scale (was ${searchAvatarBounds.width} x ${searchAvatarBounds.height})",
            searchAvatarBounds.width >= 79.dp && searchAvatarBounds.height >= 79.dp,
        )
        composeRule.onNodeWithText("MM", useUnmergedTree = true).assertTextUnclipped("PeopleSearchResultRow@2.0x")
    }

    @Test
    fun uriAgentActionConfirmSheetMonogram_rendersUnclippedAt200PercentFontScale() {
        val agentActionId = UUID(0x5005L, 0x6006L)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    UriAgentActionConfirmSheet(
                        prompt = PendingUriAgentAction(
                            agentId = agentActionId,
                            verb = ViewerAgentVerb.REQUEST_FRIEND,
                        ),
                        targetName = "Quinn Quasar",
                        currentLocationLabel = "Ahern (128, 128, 25)",
                        onDismiss = {},
                        onConfirm = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("QQ", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("QQ", useUnmergedTree = true).assertTextUnclipped("UriAgentActionConfirmSheet@2.0x")
    }

    @Test
    fun worldMapPhotoMemoryPinTargets_scalesHitTargetAndCentersMultiDigitCountAt200PercentFontScale() {
        var fontScale by mutableFloatStateOf(1.0f)
        val entries = List(128) { idx ->
            SnapshotJournalEntry(
                id = UUID(0x7000L, idx.toLong()),
                contentUri = "content://snapshots/$idx",
                fileName = "snap_$idx.png",
                format = "PNG",
                is360Panorama = false,
                capturedAtEpochMs = 1_700_000_000_000L + idx,
                regionName = "Ahern",
                x = 128,
                y = 128,
                z = 25,
                gridX = 1000,
                gridY = 1000,
            )
        }
        val pin = WorldMapPhotoMemoryPin(
            gridX = 1000,
            gridY = 1000,
            regionName = "Ahern",
            representativeX = 128,
            representativeY = 128,
            representativeZ = 25,
            entries = entries,
        )
        val viewport = WorldMapViewport(
            centerGridX = 1000.5f,
            centerGridY = 1000.5f,
            tileSizePx = 128f,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                LocalReduceMotionPreference provides true,
            ) {
                val density = LocalDensity.current
                val canvasPx = with(density) { 300.dp.roundToPx() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.size(300.dp)) {
                        WorldMapPhotoMemoryPinTargets(
                            pins = listOf(pin),
                            viewport = viewport,
                            canvasSize = IntSize(canvasPx, canvasPx),
                            onSelectPin = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val pin1xBounds = composeRule.onNodeWithTag("world_map_photo_pin_1000_1000").getUnclippedBoundsInRoot()
        val centerX1x = (pin1xBounds.left + pin1xBounds.right) / 2f
        val centerY1x = (pin1xBounds.top + pin1xBounds.bottom) / 2f
        assertEquals(48f, pin1xBounds.width.value, 1f)
        assertEquals(48f, pin1xBounds.height.value, 1f)

        fontScale = 2.0f
        composeRule.waitForIdle()
        val pin2xBounds = composeRule.onNodeWithTag("world_map_photo_pin_1000_1000").getUnclippedBoundsInRoot()
        val centerX2x = (pin2xBounds.left + pin2xBounds.right) / 2f
        val centerY2x = (pin2xBounds.top + pin2xBounds.bottom) / 2f
        assertTrue(
            "Expected scaled map pin hit target >= 96dp at 2.0x font scale (was ${pin2xBounds.width} x ${pin2xBounds.height})",
            pin2xBounds.width >= 95.dp && pin2xBounds.height >= 95.dp,
        )
        assertTrue(
            "Expected scaled map pin center to stay aligned with 1.0x center (1x=($centerX1x,$centerY1x), 2x=($centerX2x,$centerY2x))",
            abs(centerX2x.value - centerX1x.value) <= 2f && abs(centerY2x.value - centerY1x.value) <= 2f,
        )
        val _ = composeRule.onNodeWithText("128", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("128", useUnmergedTree = true).assertTextUnclipped("WorldMapPhotoMemoryPinCount@2.0x")
    }

    @Test
    fun adaptiveCompactNavBar_bothOverloadsMatchParentHeightOnOverflowGuttersAt200PercentFontScale() {
        val tabs = listOf("World", "Chat", "People", "Groups", "Inventory", "Settings")

        // Overload 1: AdaptiveCompactNavBarScope container overload
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(320.dp)) {
                        AdaptiveCompactNavBar(
                            modifier = Modifier.testTag("nav_bar_overload_1"),
                            forceScroll = true,
                        ) {
                            tabs.forEachIndexed { idx, label ->
                                Box(
                                    modifier = Modifier
                                        .adaptiveItemModifier(selected = idx == 0)
                                        .padding(horizontal = 12.dp, vertical = 12.dp)
                                        .testTag("nav_tab_1_$idx"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "$label\nTab",
                                        style = MaterialTheme.typography.labelLarge,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val bar1Bounds = composeRule.onNodeWithTag("nav_bar_overload_1").getUnclippedBoundsInRoot()
        val end1Bounds = composeRule.onNodeWithTag("adaptive_nav_overflow_end").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected AdaptiveCompactNavBar overload 1 row height > 48dp at 2.0x font scale (was ${bar1Bounds.height})",
            bar1Bounds.height > 48.dp,
        )
        assertEquals(bar1Bounds.height.value, end1Bounds.height.value, 1f)

        val _ = composeRule.onNodeWithTag("nav_tab_1_5").performScrollTo()
        composeRule.waitForIdle()
        val start1Bounds = composeRule.onNodeWithTag("adaptive_nav_overflow_start").getUnclippedBoundsInRoot()
        assertEquals(bar1Bounds.height.value, start1Bounds.height.value, 1f)
    }

    @Test
    fun adaptiveCompactNavBar_itemsOverloadMatchesParentHeightOnOverflowGuttersAt200PercentFontScale() {
        val tabs = listOf("World", "Chat", "People", "Groups", "Inventory", "Settings")

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.width(320.dp)) {
                        AdaptiveCompactNavBar(
                            items = tabs,
                            selectedItem = tabs[0],
                            modifier = Modifier.testTag("nav_bar_overload_2"),
                            forceScroll = true,
                        ) { item, itemModifier, _ ->
                            val idx = tabs.indexOf(item)
                            Box(
                                modifier = itemModifier
                                    .padding(horizontal = 12.dp, vertical = 12.dp)
                                    .testTag("nav_tab_2_$idx"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "$item\nTab",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val bar2Bounds = composeRule.onNodeWithTag("nav_bar_overload_2").getUnclippedBoundsInRoot()
        val end2Bounds = composeRule.onNodeWithTag("adaptive_nav_overflow_end").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected AdaptiveCompactNavBar overload 2 row height > 48dp at 2.0x font scale (was ${bar2Bounds.height})",
            bar2Bounds.height > 48.dp,
        )
        assertEquals(bar2Bounds.height.value, end2Bounds.height.value, 1f)

        val _ = composeRule.onNodeWithTag("nav_tab_2_5").performScrollTo()
        composeRule.waitForIdle()
        val start2Bounds = composeRule.onNodeWithTag("adaptive_nav_overflow_start").getUnclippedBoundsInRoot()
        assertEquals(bar2Bounds.height.value, start2Bounds.height.value, 1f)
    }
}
