package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhototoolsTurnaroundComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectingTurnaroundModeShowsPresetsBackdropQuickPickAndCaptureSheetAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var captureMode by mutableStateOf(PhototoolsCaptureMode.PHOTO)
        var selectedPreset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
        var selectedBackdrop by mutableStateOf(StudioBackdropMode.WORLD)
        var captureClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxWidth().height(640.dp)) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = CameraRig(),
                        captureMode = captureMode,
                        onSelectCaptureMode = { captureMode = it },
                        selectedTurnaroundPreset = selectedPreset,
                        onSelectTurnaroundPreset = { selectedPreset = it },
                        onSelectStudioBackdrop = { selectedBackdrop = it },
                        onCaptureTurnaround = { captureClicks++ },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_mode_turnaround")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(PhototoolsCaptureMode.TURNAROUND, captureMode)

        val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_lookbook_4")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_vendor_6")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(TurnaroundPreset.VENDOR_6, selectedPreset)

        val _ = composeRule.onNodeWithTag("phototools_turnaround_backdrop_studio_white")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(StudioBackdropMode.STUDIO_WHITE, selectedBackdrop)

        val _ = composeRule.onNodeWithTag("phototools_capture_turnaround")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertEquals(1, captureClicks)
    }

    @Test
    fun rlvaCameraLockBlocksTurnaroundCaptureAndShowsInlineWarning() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lockedRig = CameraRig().apply { cameraUnlockAllowed = false }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.fillMaxWidth().height(640.dp)) {
                    PhototoolsDrawer(
                        host = host,
                        cameraRig = lockedRig,
                        captureMode = PhototoolsCaptureMode.TURNAROUND,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_turnaround_rlva_blocked")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("phototools_capture_turnaround").assertIsNotEnabled()
    }

    @Test
    fun constrainedDeviceClampsToLookbook4Disables6And8TileChipsAndShowsCapNotice() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousTier = host._deviceTier.value
        host._deviceTier.value = DeviceTier.CONSTRAINED

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.fillMaxWidth().height(640.dp)) {
                        PhototoolsDrawer(
                            host = host,
                            cameraRig = CameraRig(),
                            captureMode = PhototoolsCaptureMode.TURNAROUND,
                            selectedTurnaroundPreset = TurnaroundPreset.ORBIT_360_8,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val expectedConstrainedCapDescription = app.getString(FeatureWorldToolsR.string.phototools_turnaround_constrained_cap)
            val hasSelectableGroupAncestor = hasAnyAncestor(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup),
            )
            val _ = composeRule.onNodeWithTag("phototools_turnaround_constrained_cap")
                .performScrollTo()
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_lookbook_4")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertIsSelected()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(hasSelectableGroupAncestor)
            val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_vendor_6")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(hasSelectableGroupAncestor)
                .assert(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.StateDescription,
                        expectedConstrainedCapDescription,
                    ),
                )
            val _ = composeRule.onNodeWithTag("phototools_turnaround_preset_orbit_360_8")
                .performScrollTo()
                .assertIsDisplayed()
                .assertIsNotEnabled()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(hasSelectableGroupAncestor)
                .assert(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.StateDescription,
                        expectedConstrainedCapDescription,
                    ),
                )
            val _ = composeRule.onNodeWithTag("phototools_turnaround_backdrop_world")
                .performScrollTo()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(hasSelectableGroupAncestor)
            val _ = composeRule.onNodeWithTag("phototools_turnaround_format_png")
                .performScrollTo()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(hasSelectableGroupAncestor)
        } finally {
            host._deviceTier.value = previousTier
        }
    }

    @Test
    fun contactSheetStudioSynchronizesCanDismissWithActiveTileRetake() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val tiles = buildTestTiles(TurnaroundPreset.LOOKBOOK_4)
        var retakingTileIndex by mutableStateOf<Int?>(null)
        val canDismissHistory = mutableListOf<Boolean>()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactSheetStudioSheet(
                        host = host,
                        tiles = tiles,
                        preset = TurnaroundPreset.LOOKBOOK_4,
                        studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                        snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                        selectedFormat = SnapshotFormat.PNG,
                        retakingTileIndex = retakingTileIndex,
                        onCanDismissChange = { canDismissHistory += it },
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()
            assertEquals(true, canDismissHistory.lastOrNull())

            retakingTileIndex = 1
            composeRule.waitForIdle()
            assertEquals(false, canDismissHistory.lastOrNull())

            retakingTileIndex = null
            composeRule.waitForIdle()
            assertEquals(true, canDismissHistory.lastOrNull())
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun contactSheetStudioSupportsTileSelectionRetakeSwapLayoutSwitchAndToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        val initialTiles = plan.angles.mapIndexed { idx, angle ->
            val bmp = createBitmap(160, 200, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(
                when (idx) {
                    0 -> Color.rgb(220, 224, 232)
                    1 -> Color.rgb(200, 210, 225)
                    2 -> Color.rgb(180, 195, 215)
                    else -> Color.rgb(210, 215, 220)
                },
            )
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }

        var tiles by mutableStateOf(initialTiles)
        var preset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
        var retakenIndex: Int? = null
        var dismissed = false

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactSheetStudioSheet(
                        host = host,
                        tiles = tiles,
                        preset = preset,
                        studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                        snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                        selectedFormat = SnapshotFormat.PNG,
                        retakingTileIndex = null,
                        onRetakeTile = { retakenIndex = it },
                        onSwapTiles = { a, b -> tiles = ContactSheetComposer.swapTiles(tiles, a, b) },
                        onSelectGridPreset = { preset = it },
                        onDismiss = { dismissed = true },
                    )
                }
            }

            // Default selected tile is Back (index 2) matching mockup; Retake Angle pill is visible
            val _ = composeRule.onNodeWithTag("contact_sheet_retake_tile_2")
                .assertIsDisplayed()
                .performClick()
            assertEquals(2, retakenIndex)

            // Tap tile 0, then swap with tile 1
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_tile_0").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_prompt").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_1").performClick()
            composeRule.waitForIdle()
            assertEquals("Left", tiles[0].label)
            assertEquals("Front", tiles[1].label)

            // Toggle Angle Labels off and back on
            val _ = composeRule.onNodeWithTag("contact_sheet_switch_angle_labels")
                .performScrollTo()
                .assertIsOn()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_switch_angle_labels").assertIsOff()
            composeRule.onNodeWithTag("contact_sheet_tile_label_0").assertDoesNotExist()

            // Switch grid layout to 3x2 Vendor
            val _ = composeRule.onNodeWithTag("contact_sheet_grid_vendor_6")
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(TurnaroundPreset.VENDOR_6, preset)

            // Verify pinned export bar buttons meet 48dp touch targets
            val _ = composeRule.onNodeWithTag("contact_sheet_save_sheet")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("contact_sheet_save_all_frames")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("contact_sheet_upload_sl")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)

            // Close sheet
            val _ = composeRule.onNodeWithTag("contact_sheet_close").performClick()
            assertEquals(true, dismissed)
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun contactSheetVendor6At320dpHasActionBarTargetsHeaderFocusAndFlatFocusableTiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val tiles = buildTestTiles(TurnaroundPreset.VENDOR_6)
        var retakenIndex: Int? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp).height(640.dp)) {
                        ContactSheetStudioSheet(
                            host = host,
                            tiles = tiles,
                            preset = TurnaroundPreset.VENDOR_6,
                            studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                            snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                            selectedFormat = SnapshotFormat.PNG,
                            onRetakeTile = { retakenIndex = it },
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNode(isHeading())
                .assertIsDisplayed()
                .assertIsFocused()

            val retakeNode = composeRule.onNodeWithTag("contact_sheet_retake_tile_2")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
            assertTrue(retakeNode.fetchSemanticsNode().size.width > 0)

            val swapNode = composeRule.onNodeWithTag("contact_sheet_swap_tile_2")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
            assertTrue(swapNode.fetchSemanticsNode().size.width > 0)

            val _ = retakeNode.performClick()
            assertEquals(2, retakenIndex)

            val _ = composeRule.onNodeWithTag("contact_sheet_tile_2").assertIsSelected()
            for (idx in tiles.indices) {
                val tileInteraction = composeRule.onNodeWithTag("contact_sheet_tile_$idx")
                val _ = composeRule.onNode(
                    isFocusable() and hasTestTag("contact_sheet_tile_$idx"),
                ).assertExists()
                val tileSemantics = tileInteraction.fetchSemanticsNode()
                assertFalse(
                    "Tile $idx should not nest clickable descendants",
                    hasClickableDescendant(tileSemantics),
                )
            }
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun contactSheetOrbit360At320dpCompactHeightScrollsCleanlyWith48dpActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val tiles = buildTestTiles(TurnaroundPreset.ORBIT_360_8)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp).height(360.dp)) {
                        ContactSheetStudioSheet(
                            host = host,
                            tiles = tiles,
                            preset = TurnaroundPreset.ORBIT_360_8,
                            studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                            snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                            selectedFormat = SnapshotFormat.PNG,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNode(isHeading()).assertIsFocused()

            val retakeNode = composeRule.onNodeWithTag("contact_sheet_retake_tile_2")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
            assertTrue(retakeNode.fetchSemanticsNode().size.width > 0)

            val swapNode = composeRule.onNodeWithTag("contact_sheet_swap_tile_2")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
            assertTrue(swapNode.fetchSemanticsNode().size.width > 0)

            for (idx in tiles.indices) {
                val tileInteraction = composeRule.onNodeWithTag("contact_sheet_tile_$idx")
                val _ = composeRule.onNode(
                    isFocusable() and hasTestTag("contact_sheet_tile_$idx"),
                ).assertExists()
                assertFalse(
                    "Tile $idx should not nest clickable descendants",
                    hasClickableDescendant(tileInteraction.fetchSemanticsNode()),
                )
            }

            val _ = composeRule.onNodeWithTag("contact_sheet_save_sheet")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun contactSheetStudioExposesHeadingTileRolesSwapStateAndNonNestedActionsInLookbookAndOrbit() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig()
        val swapStateText = app.getString(R.string.contact_sheet_swap_source_state)
        val sheetTitle = app.getString(FeatureSocialR.string.contact_sheet_title)

        fun buildTiles(preset: TurnaroundPreset): List<ContactSheetTile> {
            val plan = TurnaroundCapture.buildPlan(preset, rig.captureRailAnchorPose())
            return plan.angles.map { angle ->
                val bmp = createBitmap(120, 150, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(Color.rgb(200, 210, 220))
                ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
            }
        }

        var preset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
        var tiles by mutableStateOf(buildTiles(TurnaroundPreset.LOOKBOOK_4))

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ContactSheetStudioSheet(
                        host = host,
                        tiles = tiles,
                        preset = preset,
                        studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                        snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                        selectedFormat = SnapshotFormat.PNG,
                        retakingTileIndex = null,
                        onSelectGridPreset = { next ->
                            val previous = tiles
                            preset = next
                            tiles = buildTiles(next)
                            ContactSheetComposer.recycleTiles(previous)
                        },
                        onSwapTiles = { a, b -> tiles = ContactSheetComposer.swapTiles(tiles, a, b) },
                        onDismiss = {},
                    )
                }
            }

            // Sheet heading is focusable and exposes heading semantics
            val _ = composeRule.onNode(isHeading() and hasText(sheetTitle))
                .assertIsDisplayed()
                .assert(isFocusable())

            // Tiles expose Role.Button and selected state; default selected tile is index 2
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_2")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assertIsSelected()
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_0")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assertIsNotSelected()

            // Retake and Swap are sibling buttons (not nested inside tile_2) with >= 48dp touch targets
            val _ = composeRule.onNodeWithTag("contact_sheet_retake_tile_2")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(!hasAnyAncestor(hasTestTag("contact_sheet_tile_2")))
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_tile_2")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(!hasAnyAncestor(hasTestTag("contact_sheet_tile_2")))
                .performClick()
            composeRule.waitForIdle()

            // Active swap state exposes stateDescription, non-color swap badge, and polite prompt
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_2")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, swapStateText))
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_swap_badge_2", useUnmergedTree = true)
                .assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_tile_2")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, swapStateText))
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_prompt")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

            // Switch to 4-column ORBIT_360_8 and verify non-nested 48dp Retake & Swap controls
            val _ = composeRule.onNodeWithTag("contact_sheet_grid_orbit_360_8")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("contact_sheet_retake_tile_2")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(!hasAnyAncestor(hasTestTag("contact_sheet_tile_2")))
            val _ = composeRule.onNodeWithTag("contact_sheet_swap_tile_2")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(!hasAnyAncestor(hasTestTag("contact_sheet_tile_2")))

            // Trigger upload-unavailable inline error and verify assertive alert live region
            val _ = composeRule.onNodeWithTag("contact_sheet_upload_sl").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_inline_status")
                .performScrollTo()
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun contactSheetStudioUsesFullWidthBottomSheetAndUnifiedScrollInTabletopPosture() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        val tiles = plan.angles.mapIndexed { idx, angle ->
            val bmp = createBitmap(160, 200, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.rgb(200 - idx * 10, 210, 220))
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 400, right = 600, bottom = 420),
            isSeparating = true,
        )

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ContactSheetStudioSheet(
                            host = host,
                            tiles = tiles,
                            preset = TurnaroundPreset.LOOKBOOK_4,
                            studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                            snapshotMetadata = SnapshotMetadata(regionName = "Studio"),
                            selectedFormat = SnapshotFormat.PNG,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Lower safe pane is 380dp (< 480dp), so CREATIVE_STUDIO falls back to full-width BOTTOM_SHEET
            val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
            composeRule.onNodeWithTag("adaptive_centered_modal").assertDoesNotExist()

            // Preview tile, controls, and all export actions are reachable via unified vertical scroll
            val _ = composeRule.onNodeWithTag("contact_sheet_tile_0").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_switch_angle_labels").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_save_sheet").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_save_all_frames").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("contact_sheet_upload_sl").performScrollTo().assertIsDisplayed()
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun contactSheetInlineStatusUsesAssertiveForErrorsAndPoliteForSuccess() {
        var isError by mutableStateOf(true)
        var statusText by mutableStateOf("Could not save contact sheet.")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ContactSheetControlsPanel(
                        preset = TurnaroundPreset.LOOKBOOK_4,
                        tiles = emptyList(),
                        showAngleLabels = true,
                        transparentCutout = false,
                        chromaKeyAvailable = false,
                        includePostcardFooter = true,
                        swapSourceIndex = null,
                        inlineStatus = statusText,
                        inlineStatusIsError = isError,
                        controlsEnabled = true,
                        onSelectPreset = {},
                        onShowAngleLabelsChange = {},
                        onTransparentCutoutChange = {},
                        onIncludePostcardFooterChange = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contact_sheet_inline_status")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        isError = false
        statusText = "Saved contact sheet: studio.png"
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contact_sheet_inline_status")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun contactSheetSelectedTileActionBarHandlesEdgeCasesAndRetakingDisabledState() {
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        val singleTile = listOf(
            ContactSheetTile(
                index = plan.angles.first().index,
                label = plan.angles.first().label,
                pose = plan.angles.first(),
                bitmap = createBitmap(120, 150, Bitmap.Config.ARGB_8888),
            ),
        )
        var tiles by mutableStateOf<List<ContactSheetTile>>(emptyList())
        var retakingIndex by mutableStateOf<Int?>(null)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ContactSheetSelectedTileActionBar(
                            tiles = tiles,
                            selectedTileIndex = 0,
                            swapSourceIndex = null,
                            retakingTileIndex = retakingIndex,
                            controlsEnabled = retakingIndex == null,
                            onRetakeTile = {},
                            onToggleSwapTile = {},
                        )
                    }
                }
            }

            // Empty tiles hides the action bar
            composeRule.onNodeWithTag("contact_sheet_selected_tile_actions").assertDoesNotExist()

            // Single tile shows Retake but hides Swap
            tiles = singleTile
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_retake_tile_0")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("contact_sheet_swap_tile_0").assertDoesNotExist()

            // Active retake disables the Retake control
            retakingIndex = 0
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("contact_sheet_retake_tile_0")
                .assertIsNotEnabled()
        } finally {
            ContactSheetComposer.recycleTiles(singleTile)
        }
    }

    @Test
    fun contactSheetPresetChipsExposeRadioRoleAndReflowAt200PercentFontScale() {
        var selectedPreset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        ContactSheetGridSelectorRow(
                            selectedPreset = selectedPreset,
                            enabled = true,
                            onSelectPreset = { selectedPreset = it },
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("contact_sheet_grid_lookbook_4")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("contact_sheet_grid_vendor_6")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("contact_sheet_grid_orbit_360_8")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(TurnaroundPreset.ORBIT_360_8, selectedPreset)
        val _ = composeRule.onNodeWithTag("contact_sheet_grid_orbit_360_8").assertIsSelected()
    }

    @Test
    fun swissGridContactSheetPresetSelectorRendersTextTabsWith48dpTargets() {
        var selectedPreset by mutableStateOf(TurnaroundPreset.LOOKBOOK_4)
        assertEquals(SegStyle.TEXT, LayoutPacks.SWISS.look.seg)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
            ) {
                ContactSheetGridSelectorRow(
                    selectedPreset = selectedPreset,
                    enabled = true,
                    onSelectPreset = { selectedPreset = it },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contact_sheet_grid_selector").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("contact_sheet_grid_lookbook_4")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsSelected()
        val _ = composeRule.onNodeWithTag("contact_sheet_grid_vendor_6")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(TurnaroundPreset.VENDOR_6, selectedPreset)
        val _ = composeRule.onNodeWithTag("contact_sheet_grid_vendor_6").assertIsSelected()
        val _ = composeRule.onNodeWithTag("contact_sheet_grid_lookbook_4").assertIsNotSelected()
    }

    private fun buildTestTiles(preset: TurnaroundPreset): List<ContactSheetTile> {
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(preset, rig.captureRailAnchorPose())
        return plan.angles.mapIndexed { idx, angle ->
            val bmp = createBitmap(160, 200, Bitmap.Config.ARGB_8888)
            val shade = 180 + (idx * 7) % 50
            bmp.eraseColor(Color.rgb(shade, shade, shade))
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
    }

    private fun hasClickableDescendant(node: SemanticsNode): Boolean = node.children.any { child ->
        SemanticsActions.OnClick in child.config || hasClickableDescendant(child)
    }
}
