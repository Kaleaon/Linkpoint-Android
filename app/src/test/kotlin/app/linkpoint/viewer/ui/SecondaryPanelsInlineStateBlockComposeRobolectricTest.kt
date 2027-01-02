package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Compose Robolectric tests for [StateBlockSurface.CARD] vs [StateBlockSurface.INLINE]
 * and the migrated secondary panel empty states (including one-tap filter/search recovery and
 * domain actions with >= 48dp touch targets).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SecondaryPanelsInlineStateBlockComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stateBlockCardAndInlineSurfacesRenderAtNormalFontScale() {
        verifyCardAndInlineSurface(fontScale = 1.0f)
    }

    @Test
    fun stateBlockCardAndInlineSurfacesRenderAtLargeFontScale() {
        verifyCardAndInlineSurface(fontScale = 1.5f)
    }

    private fun verifyCardAndInlineSurface(fontScale: Float) {
        var cardClicks = 0
        var inlineClicks = 0
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            surface = StateBlockSurface.CARD,
                            icon = LinkpointIcons.World.LandmarkPin,
                            title = "Card Empty",
                            message = "Card empty message",
                            actionLabel = "Card Action",
                            onAction = { cardClicks++ },
                            scrollable = false,
                            primaryActionTestTag = "test_card_cta",
                            messageTestTag = "test_card_msg",
                            modifier = Modifier.testTag("test_card_root"),
                        )
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            surface = StateBlockSurface.INLINE,
                            icon = LinkpointIcons.World.LandmarkPin,
                            title = "Inline Empty",
                            message = "Inline empty message",
                            actionLabel = "Inline Action",
                            onAction = { inlineClicks++ },
                            scrollable = false,
                            primaryActionTestTag = "test_inline_cta",
                            messageTestTag = "test_inline_msg",
                            modifier = Modifier.testTag("test_inline_root"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val cardBounds = composeRule.onNodeWithTag("test_card_root")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inlineBounds = composeRule.onNodeWithTag("test_inline_root")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected INLINE height (${inlineBounds.height}) to be strictly smaller than CARD height (${cardBounds.height}) at fontScale=$fontScale",
            inlineBounds.height < cardBounds.height,
        )

        val politeMatcher = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val _ = composeRule.onNodeWithTag("test_card_msg").assert(politeMatcher)
        val _ = composeRule.onNodeWithTag("test_inline_msg").assert(politeMatcher)

        val _ = composeRule.onNodeWithTag("test_card_cta")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("test_inline_cta")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, cardClicks)
        assertEquals(1, inlineClicks)
    }

    @Test
    fun worldMapLandmarksEmptyStateWiresRefreshAndClearFilterActions() {
        var refreshCalls = 0
        var landmarks by mutableStateOf<List<ResolvedLandmark>>(emptyList())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldMapLandmarksPanel(
                    landmarks = landmarks,
                    onLocateLandmark = {},
                    onTeleportLandmark = {},
                    onRefreshLandmarks = { refreshCalls++ },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_map_landmarks_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_landmarks_empty_refresh")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, refreshCalls)

        // Populate a landmark, then filter to zero matches and clear the filter in one tap.
        landmarks = listOf(
            ResolvedLandmark(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Crystal Plaza",
                description = "",
                regionName = "Ahern",
                gridX = 1000,
                gridY = 1000,
                localX = 128f,
                localY = 128f,
                localZ = 25f,
                status = ResolvedLandmark.Status.RESOLVED,
                isFavorite = false,
            ),
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_map_landmarks_filter_input")
            .performTextInput("zzz_missing")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_map_landmarks_filtered_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_map_landmarks_clear_filter")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Crystal Plaza").assertIsDisplayed()
    }

    @Test
    fun worldGesturesSheetFilteredEmptyStateClearsSearchAndRestoresGestures() {
        val waveId = UUID.randomUUID()
        val assetId = UUID.randomUUID()
        val active = listOf(
            ActiveGesture(
                itemId = waveId,
                assetId = assetId,
                name = "Dance Wave",
                trigger = "/wave",
                replaceWith = "waves",
                steps = listOf(GestureStep.Chat("Hi")),
                loaded = true,
            ),
        )
        val inventory = listOf(
            InventoryItem(
                id = waveId,
                parentId = UUID.randomUUID(),
                name = "Dance Wave",
                assetType = InventoryActionLogic.ASSET_GESTURE,
                invType = 20,
                description = "",
                assetId = assetId,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inventory,
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_gestures_search_input")
            .performTextInput("nonexistent_gesture")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_active_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gestures_inventory_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gestures_active_empty_cta")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Active Gestures (1)").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Inventory Gestures (1)").assertIsDisplayed()
    }

    @Test
    fun inspectAvatarAttachmentsFilteredEmptyStateClearsSearch() {
        var searchQuery by mutableStateOf("missing_hat")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InspectAvatarAttachmentsSheetContent(
                    avatarDisplayName = "Ada Resident",
                    totalArc = 12_000,
                    totalAttachmentCount = 2,
                    severity = AvatarComplexitySeverity.LOW,
                    isConnected = true,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { searchQuery = it },
                    sortMode = InspectAttachmentSortMode.COMPLEXITY,
                    onSelectSortMode = {},
                    items = emptyList(),
                    hasAnyAttachments = true,
                    expandedLocalId = null,
                    onToggleExpand = {},
                    onOpenProfile = { _, _ -> },
                    onDerenderTemp = {},
                    onRequestBlacklist = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inspect_attachments_empty").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inspect_attachments_empty_clear_search")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals("", searchQuery)
    }

    @Test
    fun landWatchdogEmptyStateExposesAddLeasePrimaryAction() {
        var addLeaseClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LandWatchdogPanelContent(
                    leases = emptyList(),
                    nowMs = 1_700_000_000_000L,
                    onAddLeaseClick = { addLeaseClicks++ },
                    onEditLeaseClick = {},
                    onDeleteLeaseClick = {},
                    onTeleportLeaseClick = {},
                    onExportCalendarClick = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("land_watchdog_empty_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("land_watchdog_empty_add_lease")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, addLeaseClicks)
    }
}
