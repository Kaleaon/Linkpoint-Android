package app.linkpoint.viewer.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.data.GestureSoundboardPack
import app.linkpoint.viewer.data.GestureSoundboardState
import app.linkpoint.viewer.data.GestureTileColor
import app.linkpoint.viewer.data.GestureTileIcon
import app.linkpoint.viewer.data.GestureTileStyle
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class WorldGesturesSoundboardComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleGestures(): Pair<List<ActiveGesture>, List<InventoryItem>> {
        val waveId = UUID.randomUUID()
        val danceId = UUID.randomUUID()
        val clapId = UUID.randomUUID()
        val active = listOf(
            ActiveGesture(
                itemId = waveId,
                assetId = UUID.randomUUID(),
                name = "Dance Wave",
                trigger = "/wave",
                steps = listOf(GestureStep.Chat("Hi!")),
                loaded = true,
            ),
            ActiveGesture(
                itemId = danceId,
                assetId = UUID.randomUUID(),
                name = "Club Spin",
                trigger = "/spin",
                steps = listOf(GestureStep.Chat("Spin!")),
                loaded = true,
            ),
        )
        val inv = listOf(
            InventoryItem(
                id = clapId,
                parentId = UUID.randomUUID(),
                name = "Quiet Clap",
                assetType = InventoryActionLogic.ASSET_GESTURE,
                invType = 20,
                description = "Gentle applause",
                assetId = UUID.randomUUID(),
            ),
        )
        return active to inv
    }

    @Test
    fun soundboardGridTapPlaysActiveGestureAndLongPressTogglesFavorite() {
        val (active, inv) = sampleGestures()
        val waveId = active[0].itemId
        val danceId = active[1].itemId
        var playedId: UUID? = null
        var toggledFavoriteId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    initialMode = WorldGesturesViewMode.SOUNDBOARD,
                    soundboardState = GestureSoundboardState(
                        favoriteIds = listOf(waveId),
                        packs = listOf(GestureSoundboardPack("club", "Club", listOf(danceId))),
                        tileStyles = mapOf(
                            waveId to GestureTileStyle(GestureTileColor.PRIMARY, GestureTileIcon.GESTURE_HAND),
                        ),
                    ),
                    onPlayActive = { playedId = it.itemId },
                    onToggleFavorite = { toggledFavoriteId = it },
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_soundboard_grid").assertIsDisplayed()
        val waveTile = composeRule.onNodeWithTag("world_gesture_soundboard_tile_$waveId")
        val _ = waveTile
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals(waveId, playedId)

        // Long-press opens customization dialog and toggles favorite state.
        val _ = waveTile.performTouchInput { longClick() }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gesture_customize_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gesture_customize_toggle_favorite")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(waveId, toggledFavoriteId)
    }

    @Test
    fun listModeSearchFiltersActiveAndInventoryGestures() {
        val (active, inv) = sampleGestures()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    initialMode = WorldGesturesViewMode.LIST,
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_gestures_search_input").performTextInput("Spin")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Active Gestures (1)").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Club Spin").assertIsDisplayed()
        composeRule.onNodeWithText("Dance Wave").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Inventory Gestures (0)").assertIsDisplayed()
    }

    @Test
    fun quickSoundboardStripRenders48dpChipsAndFiresGestureOnTap() {
        val (active, _) = sampleGestures()
        val waveId = active[0].itemId
        var playedId: UUID? = null
        var hidden = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldQuickSoundboardStrip(
                    gestures = active,
                    soundboardState = GestureSoundboardState(
                        favoriteIds = listOf(waveId),
                        quickStripVisible = true,
                    ),
                    onPlayActive = { playedId = it.itemId },
                    onHide = { hidden = true },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_quick_soundboard_chip_$waveId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals(waveId, playedId)

        val _ = composeRule.onNodeWithTag("world_quick_soundboard_hide").performClick()
        assertTrue(hidden)
    }
}
