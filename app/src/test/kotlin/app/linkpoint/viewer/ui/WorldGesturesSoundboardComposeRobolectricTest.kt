package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.GestureSoundboardPack
import app.linkpoint.viewer.data.GestureSoundboardState
import app.linkpoint.viewer.data.GestureTileColor
import app.linkpoint.viewer.data.GestureTileIcon
import app.linkpoint.viewer.data.GestureTileStyle
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldGesturesSoundboardComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun soundboardTileDispatchesButtonTapAudioForTapLongPressAndEnabledCustomAction() {
        val (active, inv) = sampleGestures()
        val waveId = active[0].itemId
        val recordedSounds = mutableListOf<UiInteractionSound>()
        var playedId: UUID? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { recordedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldGesturesSheetContent(
                        activeGestures = active,
                        inventoryGestures = inv,
                        initialMode = WorldGesturesViewMode.SOUNDBOARD,
                        soundboardState = GestureSoundboardState(
                            favoriteIds = listOf(waveId),
                        ),
                        onPlayActive = { playedId = it.itemId },
                        embeddedInSheet = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val waveTile = composeRule.onNodeWithTag("world_gesture_soundboard_tile_$waveId")

        // Single tap dispatches BUTTON_TAP and plays the gesture.
        val _ = waveTile.performClick()
        composeRule.waitForIdle()
        assertEquals(waveId, playedId)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), recordedSounds)

        // Long-press dispatches BUTTON_TAP and opens customization.
        recordedSounds.clear()
        val _ = waveTile.performTouchInput { longClick() }
        composeRule.waitForIdle()
        assertEquals(UiInteractionSound.BUTTON_TAP, recordedSounds.firstOrNull())
        assertEquals(1, recordedSounds.count { it == UiInteractionSound.BUTTON_TAP })
        val _ = composeRule.onNodeWithTag("world_gesture_customize_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gesture_customize_done").performClick()
        composeRule.waitForIdle()

        // Enabled tile exposes a single audio-aware CustomAccessibilityAction.
        recordedSounds.clear()
        val customActions = waveTile.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val matchingCustomizeActions = customActions.filter { it.label == "Customize Dance Wave" }
        assertEquals(1, matchingCustomizeActions.size)
        composeRule.runOnIdle {
            assertTrue(matchingCustomizeActions.single().action())
        }
        composeRule.waitForIdle()
        assertEquals(UiInteractionSound.BUTTON_TAP, recordedSounds.firstOrNull())
        assertEquals(1, recordedSounds.count { it == UiInteractionSound.BUTTON_TAP })
        val _ = composeRule.onNodeWithTag("world_gesture_customize_dialog").assertIsDisplayed()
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

    @Test
    fun quickSoundboardStripScalesChipHeightWithBarMinHeightAndHonors48DpFloor() {
        val (active, _) = sampleGestures()
        val waveId = active[0].itemId
        var barMinHeight by mutableStateOf(67.dp)
        var recessed by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldQuickSoundboardStrip(
                    gestures = active,
                    soundboardState = GestureSoundboardState(
                        favoriteIds = listOf(waveId),
                        quickStripVisible = true,
                    ),
                    onPlayActive = {},
                    onHide = {},
                    barMinHeight = barMinHeight,
                    recessed = recessed,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_quick_soundboard_chip_$waveId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(67.dp)
            .assertWidthIsAtLeast(67.dp)
        val _ = composeRule.onNodeWithTag("world_quick_soundboard_hide")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(67.dp)
            .assertWidthIsAtLeast(67.dp)

        // Sub-48dp barMinHeight (e.g. 0.75x scale) must clamp to 48.dp touch target floor.
        composeRule.runOnUiThread {
            barMinHeight = 36.dp
            recessed = true
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_quick_soundboard_chip_$waveId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun quickSoundboardStripHostSuppressesWithoutMutatingStoredVisibility() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (active, _) = sampleGestures()
        val accountScope = app.host.activeAccountKey()
        val _ = app.host.gestureSoundboardStore.clearAccount(accountScope)
        val _ = app.host.gestureSoundboardStore.setQuickStripVisible(accountScope, true)
        val _ = app.host.gestureSoundboardStore.setFavorite(accountScope, active[0].itemId, true)
        seedActiveGestures(app.host.session, active)

        var suppressed by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldQuickSoundboardStripHost(
                    host = app.host,
                    barMinHeight = 56.dp,
                    suppressed = suppressed,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()

        // Suppressing during 2D HUD edit mode or one-handed mode hides the strip without mutating storage.
        composeRule.runOnUiThread { suppressed = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_quick_soundboard_strip").assertDoesNotExist()
        assertTrue(
            "Suppressing WorldQuickSoundboardStripHost must preserve persisted quickStripVisible",
            app.host.gestureSoundboardStore.load(accountScope).quickStripVisible,
        )

        // Ending suppression restores the strip automatically.
        composeRule.runOnUiThread { suppressed = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_quick_soundboard_strip").assertIsDisplayed()
    }

    @Test
    fun customizeButtonAndCustomActionWorkWhenGesturesDisabledAndExposeFavoriteState() {
        val (active, inv) = sampleGestures()
        val waveId = active[0].itemId
        val danceId = active[1].itemId
        val recordedSounds = mutableListOf<UiInteractionSound>()
        var playedId: UUID? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { recordedSounds += it }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldGesturesSheetContent(
                        activeGestures = active,
                        inventoryGestures = inv,
                        gesturesEnabled = false,
                        initialMode = WorldGesturesViewMode.SOUNDBOARD,
                        soundboardState = GestureSoundboardState(
                            favoriteIds = listOf(waveId),
                        ),
                        onPlayActive = { playedId = it.itemId },
                        embeddedInSheet = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val waveTile = composeRule.onNodeWithTag("world_gesture_soundboard_tile_$waveId")
        val waveNode = waveTile.fetchSemanticsNode()
        assertEquals(
            "Pinned to Favorites",
            waveNode.config[SemanticsProperties.StateDescription],
        )
        val waveCd = waveNode.config[SemanticsProperties.ContentDescription].joinToString(" ")
        assertTrue("Expected play label in contentDescription, got: $waveCd", waveCd.contains("Play Dance Wave"))
        assertFalse("contentDescription should not claim long-press-only customization: $waveCd", waveCd.contains("Long-press"))

        // Non-favorite tile in the active section omits favorite stateDescription.
        val danceTileNode = composeRule
            .onNodeWithTag("world_gesture_soundboard_tile_1_$danceId")
            .fetchSemanticsNode()
        assertFalse(SemanticsProperties.StateDescription in danceTileNode.config)

        // When gesturesEnabled = false, tapping the play surface must not invoke onPlayActive or audio.
        val _ = waveTile.performClick()
        composeRule.waitForIdle()
        assertNull(playedId)
        assertTrue("Disabled tile tap must not emit audio, got $recordedSounds", recordedSounds.isEmpty())

        // Dedicated 48dp customize button still opens customization when gesturesEnabled = false.
        val _ = composeRule.onNodeWithTag("world_gesture_soundboard_customize_$waveId")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gesture_customize_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gesture_customize_done").performClick()
        composeRule.waitForIdle()

        // TalkBack CustomAccessibilityAction on the tile also opens customization and emits BUTTON_TAP when gesturesEnabled = false.
        recordedSounds.clear()
        val customActions = waveTile.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val customizeAction = customActions.firstOrNull { it.label == "Customize Dance Wave" }
        assertNotNull("Expected 'Customize Dance Wave' CustomAccessibilityAction", customizeAction)
        composeRule.runOnIdle {
            assertTrue(customizeAction!!.action())
        }
        composeRule.waitForIdle()
        assertEquals(UiInteractionSound.BUTTON_TAP, recordedSounds.firstOrNull())
        assertEquals(1, recordedSounds.count { it == UiInteractionSound.BUTTON_TAP })
        val _ = composeRule.onNodeWithTag("world_gesture_customize_dialog").assertIsDisplayed()
    }

    @Test
    fun filterStripExposesSelectableGroupNewPackAssistChipAndPoliteEmptyState() {
        val (active, inv) = sampleGestures()
        val waveId = active[0].itemId
        val danceId = active[1].itemId

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    initialMode = WorldGesturesViewMode.SOUNDBOARD,
                    soundboardState = GestureSoundboardState(
                        favoriteIds = listOf(waveId),
                        packs = listOf(GestureSoundboardPack("club", "Club", listOf(danceId))),
                    ),
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val filterGroupNode = composeRule
            .onNodeWithTag("world_gestures_soundboard_filter_group")
            .fetchSemanticsNode()
        assertTrue(
            "Filter chip group should expose SelectableGroup",
            SemanticsProperties.SelectableGroup in filterGroupNode.config,
        )

        val newPackNode = composeRule
            .onNodeWithTag("world_gestures_soundboard_new_pack_chip")
            .fetchSemanticsNode()
        assertFalse(
            "New pack action chip should use AssistChip semantics without Selected state",
            SemanticsProperties.Selected in newPackNode.config,
        )
        assertFalse(
            "New pack chip should stay outside the mutually exclusive filter SelectableGroup",
            newPackNode.parent?.id == filterGroupNode.id,
        )

        // Switching to Recent (empty) shows polite live-region empty state.
        val _ = composeRule.onNodeWithTag("world_gestures_soundboard_filter_recent").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_soundboard_empty")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun quickSoundboardStripUsesAssistChipsWithoutSelectedStateAndPreservesFavoriteState() {
        val (active, _) = sampleGestures()
        val waveId = active[0].itemId
        val danceId = active[1].itemId

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldQuickSoundboardStrip(
                    gestures = active,
                    soundboardState = GestureSoundboardState(
                        favoriteIds = listOf(waveId),
                        quickStripVisible = true,
                    ),
                    onPlayActive = {},
                    onHide = {},
                )
            }
        }
        composeRule.waitForIdle()

        val favChipNode = composeRule.onNodeWithTag("world_quick_soundboard_chip_$waveId").fetchSemanticsNode()
        assertFalse(
            "Quick strip favorite play chip must not announce Selected (AssistChip)",
            SemanticsProperties.Selected in favChipNode.config,
        )
        assertEquals(
            "Pinned to Favorites",
            favChipNode.config[SemanticsProperties.StateDescription],
        )

        val otherChipNode = composeRule.onNodeWithTag("world_quick_soundboard_chip_$danceId").fetchSemanticsNode()
        assertFalse(
            "Quick strip play chip must not announce Selected (AssistChip)",
            SemanticsProperties.Selected in otherChipNode.config,
        )
        assertFalse(SemanticsProperties.StateDescription in otherChipNode.config)
    }

    @Test
    fun customizeDialogExposesSelectableGroupsForTileColorAndIcon() {
        val (active, inv) = sampleGestures()
        val waveId = active[0].itemId

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    initialMode = WorldGesturesViewMode.SOUNDBOARD,
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gesture_soundboard_customize_$waveId").performClick()
        composeRule.waitForIdle()

        val colorGroupNode = composeRule
            .onNodeWithTag("world_gesture_customize_color_group")
            .fetchSemanticsNode()
        assertTrue(
            "Tile color selector should expose SelectableGroup",
            SemanticsProperties.SelectableGroup in colorGroupNode.config,
        )

        val iconGroupNode = composeRule
            .onNodeWithTag("world_gesture_customize_icon_group")
            .fetchSemanticsNode()
        assertTrue(
            "Tile icon selector should expose SelectableGroup",
            SemanticsProperties.SelectableGroup in iconGroupNode.config,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun customizeDialogPackCreationStacksVerticallyAt320dpAnd200PercentFontScale() {
        val (active, inv) = sampleGestures()
        val waveId = active[0].itemId

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    WorldGesturesSheetContent(
                        activeGestures = active,
                        inventoryGestures = inv,
                        initialMode = WorldGesturesViewMode.SOUNDBOARD,
                        embeddedInSheet = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gesture_soundboard_customize_$waveId").performClick()
        composeRule.waitForIdle()

        val inputNode = composeRule.onNodeWithTag("world_gesture_customize_new_pack_input")
        val addBtnNode = composeRule.onNodeWithTag("world_gesture_customize_add_pack_btn")
        val _ = inputNode.performScrollTo()
        val _ = addBtnNode.performScrollTo()
        composeRule.waitForIdle()

        val inputBounds = inputNode.getUnclippedBoundsInRoot()
        val addBtnBounds = addBtnNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Add pack button (${addBtnBounds.top}) to stack below pack input (${inputBounds.bottom}) at 320dp / 2.0x font scale",
            addBtnBounds.top >= inputBounds.bottom,
        )
        assertTrue(
            "Expected Add pack button to keep >= 48dp height, got ${addBtnBounds.height}",
            addBtnBounds.height >= 48.dp,
        )
    }

    @Test
    fun customizeDialogPackDeleteRequiresConfirmationAndCancelKeepsPack() {
        val (active, inv) = sampleGestures()
        val waveId = active[0].itemId
        val danceId = active[1].itemId
        val clubPack = GestureSoundboardPack("club", "Club", listOf(danceId))
        var packs by mutableStateOf(listOf(clubPack))
        val deletedPackIds = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    initialMode = WorldGesturesViewMode.SOUNDBOARD,
                    soundboardState = GestureSoundboardState(
                        favoriteIds = listOf(waveId),
                        packs = packs,
                    ),
                    onDeletePack = { packId ->
                        val _ = deletedPackIds.add(packId)
                        packs = packs.filterNot { it.id == packId }
                    },
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gesture_soundboard_customize_$waveId").performClick()
        composeRule.waitForIdle()

        // Tapping the pack close button opens the destructive confirmation dialog without deleting yet.
        val _ = composeRule.onNodeWithTag("world_gesture_customize_delete_pack_club").performClick()
        composeRule.waitForIdle()
        assertTrue("Pack must not be deleted before confirmation", deletedPackIds.isEmpty())
        val _ = composeRule.onNodeWithTag("world_gesture_customize_delete_pack_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gesture_customize_delete_pack_cancel").assertIsDisplayed()

        // Canceling dismisses the dialog and keeps the pack.
        val _ = composeRule.onNodeWithTag("world_gesture_customize_delete_pack_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_gesture_customize_delete_pack_confirm").assertDoesNotExist()
        assertTrue("Canceling confirmation must keep the pack", deletedPackIds.isEmpty())
        val _ = composeRule.onNodeWithTag("world_gesture_customize_pack_club").assertIsDisplayed()

        // Re-opening and confirming deletes the pack.
        val _ = composeRule.onNodeWithTag("world_gesture_customize_delete_pack_club").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gesture_customize_delete_pack_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_gesture_customize_delete_pack_confirm").assertDoesNotExist()
        assertEquals(listOf("club"), deletedPackIds)
        composeRule.onNodeWithTag("world_gesture_customize_pack_club").assertDoesNotExist()
    }

    @Test
    fun customizeDialogPackDeleteConfirmationClearsWhenPackRemovedExternally() {
        val (active, inv) = sampleGestures()
        val waveId = active[0].itemId
        val danceId = active[1].itemId
        val clubPack = GestureSoundboardPack("club", "Club", listOf(danceId))
        var packs by mutableStateOf(listOf(clubPack))
        val deletedPackIds = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    initialMode = WorldGesturesViewMode.SOUNDBOARD,
                    soundboardState = GestureSoundboardState(
                        favoriteIds = listOf(waveId),
                        packs = packs,
                    ),
                    onDeletePack = { packId -> val _ = deletedPackIds.add(packId) },
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gesture_soundboard_customize_$waveId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gesture_customize_delete_pack_club").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gesture_customize_delete_pack_confirm").assertIsDisplayed()

        // If packs updates and removes the pending pack while the confirmation dialog is open, dismiss automatically.
        composeRule.runOnUiThread { packs = emptyList() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_gesture_customize_delete_pack_confirm").assertDoesNotExist()
        assertTrue("External removal must not invoke onDeletePack", deletedPackIds.isEmpty())
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedActiveGestures(session: ViewerSession, gestures: List<ActiveGesture>) {
        val field = ViewerSession::class.java.getDeclaredField("_activeGestures")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<List<ActiveGesture>>
        flow.value = gestures
    }
}
