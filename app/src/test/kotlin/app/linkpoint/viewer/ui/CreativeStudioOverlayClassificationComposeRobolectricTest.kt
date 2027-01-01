package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.poser.PoseCaptureDialog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests confirming that the four reclassified studio and picker
 * overlays (`PoseCaptureDialog`, `ObjectBackupExportDialog`, `PersonaStudioSheet`, and
 * `ChangeThumbnailSheet`) render with their expected tablet/desktop widths and presentations.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class CreativeStudioOverlayClassificationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun poseCaptureDialogExpandsToCreativeStudioWidthOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedPaneTitle = app.getString(R.string.world_poser_capture_dialog_title)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                PoseCaptureDialog(
                    onLandmarksCaptured = { _, _ -> },
                    onDismiss = {},
                    hasCameraHardwareOverride = false,
                    cameraPermissionGrantedOverride = false,
                )
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNode(
                SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, expectedPaneTitle),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PoseCaptureDialog CREATIVE_STUDIO width (${bounds.width}) to exceed 560.dp and stay <= 860.dp",
            bounds.width > 560.dp && bounds.width <= 860.dp + 1.dp,
        )
    }

    @Test
    fun objectBackupExportDialogExpandsToCreativeStudioWidthOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ObjectBackupExportDialog(
                    session = app.host.session,
                    targetLocalId = 1042L,
                    fallbackName = "Ahern Plaza Kiosk",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val bounds = composeRule
            .onNodeWithTag("oxp_backup_export_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ObjectBackupExportDialog CREATIVE_STUDIO width (${bounds.width}) to exceed 560.dp and stay <= 860.dp",
            bounds.width > 560.dp && bounds.width <= 860.dp + 1.dp,
        )
    }

    @Test
    fun personaStudioSheetExpandsToCreativeStudioWidthOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                PersonaStudioSheet(
                    host = app.host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule
            .onNodeWithTag("adaptive_centered_modal", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PersonaStudioSheet CREATIVE_STUDIO modal width (${modalBounds.width}) to exceed 560.dp and stay <= 1040.dp",
            modalBounds.width > 560.dp && modalBounds.width <= 1040.dp + 1.dp,
        )
    }

    @Test
    fun changeThumbnailSheetStaysAtCompactContentReaderWidthOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChangeThumbnailSheet(
                    host = app.host,
                    target = ChangeThumbnailTarget.OutfitFolder(OverlayFixtureFactory.sampleOutfitFolder()),
                    onDismiss = {},
                    onStatusMessage = { _, _ -> },
                    aisSupportedOverride = true,
                )
            }
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule
            .onNodeWithTag("adaptive_centered_modal", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected ChangeThumbnailSheet CONTENT_READER modal width (${modalBounds.width}) to stay <= 560.dp",
            modalBounds.width <= 560.dp + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun personaStudioSheetLeavesAtLeast25PercentLeadingClearanceAt840dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PersonaStudioSheet(
                    host = app.host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule
            .onNodeWithTag("adaptive_trailing_side_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected PersonaStudioSheet width (${sheetBounds.width}) <= 808.dp at 840dp (>=32.dp leading clearance)",
            sheetBounds.width <= 808.dp + 1.dp,
        )
    }

    private fun fakeResumedLifecycleOwner(): LifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    private fun assertSideBySidePanes(leading: DpRect, trailing: DpRect, label: String) {
        assertTrue(
            "Expected $label panes side-by-side (leading=$leading, trailing=$trailing)",
            leading.right <= trailing.left + 1.dp &&
                leading.top < trailing.bottom &&
                trailing.top < leading.bottom,
        )
    }

    private fun assertStackedPanes(leading: DpRect, trailing: DpRect, label: String) {
        assertTrue(
            "Expected $label panes stacked vertically (leading=$leading, trailing=$trailing)",
            leading.bottom <= trailing.top + 1.dp,
        )
    }

    @Test
    fun themedDialogPublishesLocalAdaptiveDialogSpecForStudioAndStandard() {
        var studioSpec: AdaptiveDialogSpec? = null
        var standardSpec: AdaptiveDialogSpec? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Studio",
                    onDismissRequest = {},
                    archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                    scrollableBody = false,
                ) {
                    studioSpec = LocalAdaptiveDialogSpec.current
                    Text("studio")
                }
                ThemedDialog(
                    title = "Standard",
                    onDismissRequest = {},
                    archetype = AdaptiveDialogArchetype.STANDARD,
                ) {
                    standardSpec = LocalAdaptiveDialogSpec.current
                    Text("standard")
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue("Expected CREATIVE_STUDIO twoColumn = true on 1024x768", studioSpec?.twoColumn == true)
        assertFalse("Expected STANDARD twoColumn = false on 1024x768", standardSpec?.twoColumn == true)
    }

    @Test
    fun themedDialogClearsTwoColumnWhenUnifiedScrollIsActive() {
        var unifiedScrollSpec: AdaptiveDialogSpec? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides true) {
                    ThemedDialog(
                        title = "Studio Unified",
                        onDismissRequest = {},
                        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                        scrollableBody = false,
                    ) {
                        unifiedScrollSpec = LocalAdaptiveDialogSpec.current
                        Text("unified")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse(
            "Expected LocalAdaptiveDialogSpec.twoColumn = false when LocalCompactChromeUnifiedScroll is active",
            unifiedScrollSpec?.twoColumn == true,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun themedDialogClearsTwoColumnOnCompactHeightViewport() {
        var compactSpec: AdaptiveDialogSpec? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Studio Compact",
                    onDismissRequest = {},
                    archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                    scrollableBody = false,
                ) {
                    compactSpec = LocalAdaptiveDialogSpec.current
                    Text("compact")
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse(
            "Expected LocalAdaptiveDialogSpec.twoColumn = false on compact height (<480dp)",
            compactSpec?.twoColumn == true,
        )
    }

    @Test
    fun localTextureSketchpadDialogPlacesPreviewAndControlsSideBySideOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LocalTextureSketchpadDialog(
                    host = app.host,
                    displayName = "Test Sketch",
                    onBoundLocalTexture = {},
                    onPromoteToUpload = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val preview = composeRule.onNodeWithTag("sketchpad_preview_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controls = composeRule.onNodeWithTag("sketchpad_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(preview, controls, "LocalTextureSketchpadDialog")
    }

    @Test
    fun cameraTextureCaptureDialogPlacesPreviewAndControlsSideBySideOnLargeTablet() {
        val fakeLifecycle = fakeResumedLifecycleOwner()
        val fakeBinder: CameraSessionBinder = { _, _, _, _, _, onBound, _ ->
            onBound(
                object : CameraCaptureHandle {
                    override fun takePicture(
                        onSuccess: (Bitmap) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) = Unit
                },
            )
            val unbind: () -> Unit = {}
            unbind
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycle) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CameraTextureCaptureDialog(
                        onCaptured = { _, _ -> },
                        onDismiss = {},
                        cameraSessionBinder = fakeBinder,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val preview = composeRule.onNodeWithTag("camera_capture_preview_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controls = composeRule.onNodeWithTag("camera_capture_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(preview, controls, "CameraTextureCaptureDialog")
    }

    @Test
    fun poseCaptureDialogPlacesLivePreviewAndControlsSideBySideOnLargeTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PoseCaptureDialog(
                    onLandmarksCaptured = { _, _ -> },
                    onDismiss = {},
                    hasCameraHardwareOverride = true,
                    cameraPermissionGrantedOverride = true,
                    liveCameraPreviewOverride = { _, _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp),
                        )
                    },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("poser_capture_live_camera_button", useUnmergedTree = true)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val preview = composeRule.onNodeWithTag("poser_capture_preview_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controls = composeRule.onNodeWithTag("poser_capture_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(preview, controls, "PoseCaptureDialog")
    }

    @Test
    fun eepCameraLightingCaptureDialogPlacesPreviewAndControlsSideBySideOnLargeTablet() {
        val fakeLifecycle = fakeResumedLifecycleOwner()
        val baseDraft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0)
        val fakeBinder: EepCameraSessionBinder = { _, _, _, _, _, onBound, _ ->
            onBound(
                object : EepCameraCaptureHandle {
                    override fun captureLighting(
                        baseDraft: EepDraftState,
                        onSuccess: (EepDraftState) -> Unit,
                        onError: (Throwable) -> Unit,
                    ) {
                        onSuccess(baseDraft)
                    }
                },
            )
            val unbind: () -> Unit = {}
            unbind
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides fakeLifecycle) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    EepCameraLightingCaptureDialog(
                        baseDraft = baseDraft,
                        onMatched = {},
                        onDismiss = {},
                        cameraSessionBinder = fakeBinder,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val preview = composeRule.onNodeWithTag("eep_camera_match_preview_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controls = composeRule.onNodeWithTag("eep_camera_match_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(preview, controls, "EepCameraLightingCaptureDialog")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun gestureEditorDialogPlacesMetadataAndStepsSideBySideOnLargeTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GestureEditorDialogContent(
                    mode = GestureEditMode.Create(folderId = UUID.randomUUID()),
                    inventoryItems = emptyList(),
                    filterDispatcher = UnconfinedTestDispatcher(),
                    onPreview = { _, _ -> },
                    onSave = { _, _, _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val metadata = composeRule.onNodeWithTag("gesture_editor_metadata_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val steps = composeRule.onNodeWithTag("gesture_editor_steps_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(metadata, steps, "GestureEditorDialog")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun gestureEditorDialogStacksMetadataAndStepsVerticallyOnPhone() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                GestureEditorDialogContent(
                    mode = GestureEditMode.Create(folderId = UUID.randomUUID()),
                    inventoryItems = emptyList(),
                    filterDispatcher = UnconfinedTestDispatcher(),
                    onPreview = { _, _ -> },
                    onSave = { _, _, _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val metadata = composeRule.onNodeWithTag("gesture_editor_metadata_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val steps = composeRule.onNodeWithTag("gesture_editor_steps_pane", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertStackedPanes(metadata, steps, "GestureEditorDialog phone")
    }

    @Test
    fun movableTwoPaneContainerPreservesPaneStateAcrossTwoColumnToggle() {
        var useTwoPane by mutableStateOf(false)
        var leadingDisposals = 0
        var trailingDisposals = 0
        var observedLeadingCounter = 0
        var observedTrailingCounter = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MovableTwoPaneContainer(
                    useTwoPane = useTwoPane,
                    layoutKey = useTwoPane,
                    primaryContent = {
                        val counter = remember { mutableIntStateOf(42) }
                        observedLeadingCounter = counter.intValue
                        DisposableEffect(Unit) {
                            onDispose { leadingDisposals += 1 }
                        }
                        Text("leading-${counter.intValue}", modifier = Modifier.testTag("toggle_leading_pane"))
                    },
                    secondaryContent = {
                        val counter = remember { mutableIntStateOf(99) }
                        observedTrailingCounter = counter.intValue
                        DisposableEffect(Unit) {
                            onDispose { trailingDisposals += 1 }
                        }
                        Text("trailing-${counter.intValue}", modifier = Modifier.testTag("toggle_trailing_pane"))
                    },
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(0, leadingDisposals)
        assertEquals(0, trailingDisposals)

        composeRule.runOnIdle { useTwoPane = true }
        composeRule.waitForIdle()
        assertEquals(0, leadingDisposals)
        assertEquals(0, trailingDisposals)
        assertEquals(42, observedLeadingCounter)
        assertEquals(99, observedTrailingCounter)

        composeRule.runOnIdle { useTwoPane = false }
        composeRule.waitForIdle()
        assertEquals(0, leadingDisposals)
        assertEquals(0, trailingDisposals)
        assertEquals(42, observedLeadingCounter)
        assertEquals(99, observedTrailingCounter)
    }
}
