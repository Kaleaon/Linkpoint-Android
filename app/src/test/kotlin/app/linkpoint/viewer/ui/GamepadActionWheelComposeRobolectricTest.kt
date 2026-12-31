package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.viewer.input.ActionWheelActivationMode
import app.linkpoint.viewer.input.ActionWheelCategory
import app.linkpoint.viewer.input.ActionWheelState
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GamepadActionWheelComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testStrings(): ActionWheelStrings = ActionWheelStrings(
        title = "Action Wheel",
        backLabel = "Back",
        cancelLabel = "Cancel",
        rlvaLockedLabel = "Blocked by RLVa",
        categoryLabels = mapOf(
            ActionWheelCategory.GESTURES to "Gestures",
            ActionWheelCategory.OUTFITS to "Outfits",
            ActionWheelCategory.CAMERA_PRESETS to "Camera",
            ActionWheelCategory.LANDMARKS to "Landmarks",
            ActionWheelCategory.QUICK_TOOLS to "Quick Tools",
            ActionWheelCategory.VOICE to "Voice",
            ActionWheelCategory.SIT_STAND to "Sit / Stand",
            ActionWheelCategory.AUDIO_MUTE to "Audio",
        ),
        sitLabel = "Sit",
        standLabel = "Stand",
        muteAudioLabel = "Mute Audio",
        unmuteAudioLabel = "Unmute Audio",
        muteMicLabel = "Mute Mic",
        unmuteMicLabel = "Unmute Mic",
        voicePanelLabel = "Voice Panel",
        openAllTemplate = "Open %1\$s",
        cameraDefaultLabel = "Default Cam",
        cameraRearLabel = "Rear View",
        cameraFrontLabel = "Front View",
        cameraLeftLabel = "Left Side",
        cameraRightLabel = "Right Side",
        teleportHomeLabel = "Teleport Home",
        toolPhototoolsLabel = "Phototools",
        toolQuickPrefsLabel = "Quick Prefs",
        toolBuildLabel = "Build Studio",
        toolAoLabel = "Anim Overrider",
        toolGesturesLabel = "Gestures",
        toolOutfitsLabel = "Outfits",
        toolPlacesLabel = "Places",
        toolToolsLabel = "Tools Menu",
    )

    @Test
    fun topLevelWheelRendersAll8SlicesAndDispatchesSelectedSlice() {
        val strings = testStrings()
        val slices = resolveActionWheelTopSlices(
            slots = ActionWheelCategory.DEFAULT_SLOTS,
            isSeated = false,
            masterMuted = false,
            micMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, slices.size)

        var selected: ActionWheelSliceSpec? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GamepadActionWheelContent(
                    wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 2),
                    activeCategory = null,
                    activationMode = ActionWheelActivationMode.HOLD,
                    slices = slices,
                    strings = strings,
                    onSelectSlice = { selected = it },
                    onBackOrClose = {},
                )
            }
        }

        composeRule.onNodeWithTag("gamepad_action_wheel_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("gamepad_action_wheel_ring").assertIsDisplayed()
        composeRule.onNodeWithTag("gamepad_action_wheel_hub").assertIsDisplayed()
        for (i in 0 until 8) {
            composeRule.onNodeWithTag("gamepad_action_wheel_slice_$i").assertIsDisplayed().assertIsEnabled()
        }

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_4").performClick()
        assertEquals(ActionWheelSliceTarget.OpenCategory(ActionWheelCategory.QUICK_TOOLS), selected?.target)
    }

    @Test
    fun subRingResolversCapAt8ItemsAndDispatchExpectedTargets() {
        val strings = testStrings()
        val gestures = (1..10).map { i ->
            ActiveGesture(
                itemId = UUID.randomUUID(),
                assetId = UUID.randomUUID(),
                name = "Wave $i",
                trigger = "/wave$i",
            )
        }
        val gestureSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.GESTURES,
            gestures = gestures,
            outfits = emptyList(),
            cameraBookmarks = emptyList(),
            landmarks = emptyList(),
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, gestureSlices.size)
        assertTrue(gestureSlices.first().target is ActionWheelSliceTarget.PlayGesture)
        assertEquals(ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.GESTURES), gestureSlices.last().target)

        val outfits = (1..10).map { i ->
            InventoryFolder(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Outfit $i",
                typeDefault = 47,
                version = 1,
            )
        }
        val outfitSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.OUTFITS,
            gestures = emptyList(),
            outfits = outfits,
            cameraBookmarks = emptyList(),
            landmarks = emptyList(),
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, outfitSlices.size)
        assertTrue(outfitSlices.first().target is ActionWheelSliceTarget.WearOutfit)

        val bookmarks = (1..4).map { i ->
            CameraBookmark(id = "bm_$i", name = "Shot $i", yaw = 0f, pitch = 0.2f, distance = 3f)
        }
        val cameraSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.CAMERA_PRESETS,
            gestures = emptyList(),
            outfits = emptyList(),
            cameraBookmarks = bookmarks,
            landmarks = emptyList(),
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, cameraSlices.size)
        assertTrue(cameraSlices.first().target is ActionWheelSliceTarget.ApplyCameraBookmark)

        val landmarks = (1..10).map { i ->
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Plaza $i",
                assetType = 3,
                invType = 3,
                assetId = UUID.randomUUID(),
                description = "",
            )
        }
        val landmarkSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.LANDMARKS,
            gestures = emptyList(),
            outfits = emptyList(),
            cameraBookmarks = emptyList(),
            landmarks = landmarks,
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, landmarkSlices.size)
        assertTrue(landmarkSlices.first().target is ActionWheelSliceTarget.TeleportLandmark)
        assertTrue(landmarkSlices.any { it.target == ActionWheelSliceTarget.TeleportHome })

        val quickToolSlices = resolveActionWheelSubSlices(
            category = ActionWheelCategory.QUICK_TOOLS,
            gestures = emptyList(),
            outfits = emptyList(),
            cameraBookmarks = emptyList(),
            landmarks = emptyList(),
            micMuted = false,
            isSeated = false,
            masterMuted = false,
            rlva = ActionWheelRlvaPolicy(),
            strings = strings,
        )
        assertEquals(8, quickToolSlices.size)
        assertTrue(quickToolSlices.any { it.target == ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.PHOTOTOOLS) })
        assertTrue(quickToolSlices.any { it.target == ActionWheelSliceTarget.ToggleTool(ActiveWorldTool.QUICK_PREFS) })
    }

    @Test
    fun rlvaRestrictionsDisableRestrictedSlicesAndShowBlockedLabel() {
        val strings = testStrings()
        val rlva = ActionWheelRlvaPolicy(
            gesturesBlocked = true,
            outfitsBlocked = true,
            landmarksBlocked = true,
            sitBlocked = true,
            unsitBlocked = false,
        )
        val slices = resolveActionWheelTopSlices(
            slots = ActionWheelCategory.DEFAULT_SLOTS,
            isSeated = false,
            masterMuted = false,
            micMuted = false,
            rlva = rlva,
            strings = strings,
        )
        assertFalse(slices[0].enabled) // Gestures (@sendgesture=n)
        assertFalse(slices[1].enabled) // Outfits (@showinv=n)
        assertTrue(slices[2].enabled) // Camera Presets
        assertFalse(slices[3].enabled) // Landmarks (@tplm=n)
        assertFalse(slices[6].enabled) // Sit/Stand (@sit=n & @sitground=n)
        assertTrue(slices[7].enabled) // Audio Mute

        var dispatchedCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GamepadActionWheelContent(
                    wheelState = ActionWheelState(isOpen = true, highlightedSliceIndex = 0),
                    activeCategory = null,
                    activationMode = ActionWheelActivationMode.TOGGLE,
                    slices = slices,
                    strings = strings,
                    onSelectSlice = { dispatchedCount++ },
                    onBackOrClose = {},
                )
            }
        }

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_0").assertIsNotEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_1").assertIsNotEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_3").assertIsNotEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_6").assertIsNotEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_2").assertIsEnabled()
        composeRule.onNodeWithTag("gamepad_action_wheel_slice_7").assertIsEnabled()
        composeRule.onNodeWithText("Blocked by RLVa").assertIsDisplayed()

        composeRule.onNodeWithTag("gamepad_action_wheel_slice_0").performClick()
        assertEquals(0, dispatchedCount)
    }
}
