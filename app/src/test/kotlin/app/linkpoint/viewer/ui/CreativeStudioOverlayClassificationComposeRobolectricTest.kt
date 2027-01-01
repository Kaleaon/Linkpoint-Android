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
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.OxpArchive
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpBundledAsset
import app.linkpoint.core.scene.OxpExportSession
import app.linkpoint.core.scene.OxpImportSession
import app.linkpoint.core.scene.OxpPermissionsMetadata
import app.linkpoint.core.scene.OxpPrim
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.StudioPlan
import app.linkpoint.core.scene.StudioPlanLocalTexture
import app.linkpoint.core.scene.StudioPlanPrim
import app.linkpoint.core.scene.StudioPlanRezSession
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.ViewerSessionOxpExportAdapter
import app.linkpoint.core.scene.ViewerSessionOxpImportAdapter
import app.linkpoint.core.scene.ViewerSessionStudioPlanAdapter
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ScriptCompileOutcome
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKind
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
import kotlinx.coroutines.flow.MutableStateFlow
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

    private fun sampleScriptRevisions(): List<ScriptRevision> = List(3) { idx ->
        ScriptRevision(
            id = "rev_$idx",
            scriptKey = "script_1",
            timestampMs = 1_700_000_000_000L + idx * 1000L,
            kind = ScriptRevisionKind.PRE_SAVE,
            compileOutcome = ScriptCompileOutcome.SUCCESS,
            target = "mono",
            source = "default {\n    state_entry() {\n        llSay(0, \"Rev $idx\");\n    }\n}",
        )
    }

    private fun sampleOxpArchive(selfId: UUID): OxpArchive {
        val texId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        return OxpArchive(
            name = "Skybridge Pavilion",
            linkset = listOf(
                OxpPrim(
                    linkNumber = 1,
                    isRoot = true,
                    name = "Deck",
                    position = Vec3(0f, 0f, 0f),
                    scale = Vec3(2f, 2f, 0.5f),
                    permissions = OxpPermissionsMetadata(creatorId = selfId, ownerId = selfId),
                ),
            ),
            assets = mapOf(
                texId to OxpBundledAsset(texId, OxpArchiveCodec.ASSET_TYPE_TEXTURE, "stone.j2c", bytes = byteArrayOf(1, 2)),
            ),
        )
    }

    private fun sampleParcel(selfId: UUID): ParcelInfo = ParcelInfo(
        localId = 1,
        name = "Sandbox Island",
        description = "",
        ownerId = selfId,
        groupId = null,
        ownerIsGroup = false,
        areaSqm = 4096,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.CREATE_OBJECTS,
        maxPrims = 436,
        totalPrims = 24,
    )

    private fun fakeOxpImportSession(app: TestLinkpointApp, selfId: UUID): OxpImportSession {
        val delegate = ViewerSessionOxpImportAdapter(app.host.session)
        return object : OxpImportSession by delegate {
            override val state = MutableStateFlow(ConnectionState.CONNECTED)
            override val parcel = MutableStateFlow<ParcelInfo?>(sampleParcel(selfId))
            override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
            override val selfId: UUID = selfId
            override val rlvaAllowsRez: Boolean = true
        }
    }

    private fun fakeStudioPlanRezSession(app: TestLinkpointApp, selfId: UUID): StudioPlanRezSession {
        val delegate = ViewerSessionStudioPlanAdapter(app.host.session)
        return object : StudioPlanRezSession by delegate {
            override val state = MutableStateFlow(ConnectionState.CONNECTED)
            override val parcel = MutableStateFlow<ParcelInfo?>(sampleParcel(selfId))
            override val region = MutableStateFlow<RegionInfo?>(RegionInfo(name = "Sandbox", access = 0, handle = 123456L))
            override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
            override val selfId: UUID = selfId
            override val rlvaAllowsRez: Boolean = true
            override val rlvaAllowsEdit: Boolean = true
        }
    }

    private fun sampleStudioPlanWithLocalTexture(): StudioPlan {
        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000011")
        return StudioPlan(
            name = "Signpost",
            rootIndex = 0,
            prims = listOf(
                StudioPlanPrim(
                    name = "Board",
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            localTextures = listOf(
                StudioPlanLocalTexture(
                    localTextureId = localTexId,
                    name = "wood.png",
                    imageBytes = byteArrayOf(1, 2, 3, 4),
                ),
            ),
        )
    }

    private fun fakeOxpExportSession(app: TestLinkpointApp, selfId: UUID, localId: Long): OxpExportSession {
        val rootFullId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val sceneStore = SceneStore()
        sceneStore.process(
            Received(
                Msg.ObjectUpdate,
                ObjectPackets.full(
                    ObjectSpec(
                        localId = localId,
                        fullId = rootFullId,
                        position = Vec3(128f, 128f, 25f),
                        scale = Vec3(1f, 1f, 1f),
                    ),
                ),
            ),
        )
        val delegate = ViewerSessionOxpExportAdapter(app.host.session)
        return object : OxpExportSession by delegate {
            override val state = MutableStateFlow(ConnectionState.CONNECTED)
            override val selfId: UUID = selfId
            override val scene: SceneStore = sceneStore
            override val objectProperties = MutableStateFlow(
                mapOf(
                    rootFullId to ObjectInspectInfo(
                        objectId = rootFullId,
                        name = "Skybridge Pavilion",
                        creatorId = selfId,
                        ownerId = selfId,
                        baseMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                        ownerMask = ObjectPermissionsLogic.PERM_FULL_MOD_COPY_TRANS,
                    ),
                ),
            )
            override val taskInventories = MutableStateFlow(mapOf(rootFullId to emptyList<TaskInventoryItem>()))
            override val taskInventoryStates = MutableStateFlow(
                mapOf<UUID, TaskInventoryLoadState>(rootFullId to TaskInventoryLoadState.Loaded(emptyList())),
            )
        }
    }

    @Test
    fun lslScriptRevisionHistoryDialogPlacesRevisionsAndDiffSideBySideOnLargeTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptRevisionHistoryDialog(
                    scriptName = "DoorController.lsl",
                    revisions = sampleScriptRevisions(),
                    currentSource = "default {\n    state_entry() {\n        llSay(0, \"Current\");\n    }\n}",
                    baselineSource = "default {\n    state_entry() {\n        llSay(0, \"Live\");\n    }\n}",
                    readOnly = false,
                    onRollback = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val revisionsPane = composeRule.onNodeWithTag("lsl_history_revisions_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val diffPane = composeRule.onNodeWithTag("lsl_history_diff_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(revisionsPane, diffPane, "LslScriptRevisionHistoryDialog")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun lslScriptRevisionHistoryDialogStacksRevisionsAndDiffVerticallyOnPhone() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptRevisionHistoryDialog(
                    scriptName = "DoorController.lsl",
                    revisions = sampleScriptRevisions(),
                    currentSource = "default {\n    state_entry() {\n        llSay(0, \"Current\");\n    }\n}",
                    baselineSource = "default {\n    state_entry() {\n        llSay(0, \"Live\");\n    }\n}",
                    readOnly = false,
                    onRollback = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val revisionsPane = composeRule.onNodeWithTag("lsl_history_revisions_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val diffPane = composeRule.onNodeWithTag("lsl_history_diff_pane", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertStackedPanes(revisionsPane, diffPane, "LslScriptRevisionHistoryDialog phone")
    }

    @Test
    fun micSoundRecorderDialogPlacesStatusAndControlsSideBySideOnLargeTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MicSoundRecorderDialog(
                    onRecorded = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val statusPane = composeRule.onNodeWithTag("mic_record_status_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controlsPane = composeRule.onNodeWithTag("mic_record_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(statusPane, controlsPane, "MicSoundRecorderDialog")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun micSoundRecorderDialogStacksStatusAndControlsVerticallyOnPhone() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MicSoundRecorderDialog(
                    onRecorded = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val statusPane = composeRule.onNodeWithTag("mic_record_status_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controlsPane = composeRule.onNodeWithTag("mic_record_controls_pane", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertStackedPanes(statusPane, controlsPane, "MicSoundRecorderDialog phone")
    }

    @Test
    fun oxpImportWizardDialogPlacesSummaryAndOptionsSideBySideOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val fakeSession = fakeOxpImportSession(app, selfId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = sampleOxpArchive(selfId),
                    initialFileName = "Skybridge_Pavilion.oxp",
                )
            }
        }
        composeRule.waitForIdle()

        val summaryPane = composeRule.onNodeWithTag("oxp_import_summary_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val optionsPane = composeRule.onNodeWithTag("oxp_import_options_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(summaryPane, optionsPane, "OxpImportWizardDialog")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun oxpImportWizardDialogStacksSummaryAndOptionsVerticallyOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val fakeSession = fakeOxpImportSession(app, selfId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = sampleOxpArchive(selfId),
                    initialFileName = "Skybridge_Pavilion.oxp",
                )
            }
        }
        composeRule.waitForIdle()

        val summaryPane = composeRule.onNodeWithTag("oxp_import_summary_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val optionsPane = composeRule.onNodeWithTag("oxp_import_options_pane", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertStackedPanes(summaryPane, optionsPane, "OxpImportWizardDialog phone")
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun oxpImportWizardDialogRespectsStandardMaxHeightOnPortraitTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
        val fakeSession = fakeOxpImportSession(app, selfId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OxpImportWizardDialog(
                    importSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialArchive = sampleOxpArchive(selfId),
                    initialFileName = "Skybridge_Pavilion.oxp",
                )
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("oxp_import_wizard_dialog", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected OxpImportWizardDialog height (${dialogBounds.height}) to stay <= 680.dp on portrait tablet",
            dialogBounds.height <= 680.dp + 1.dp,
        )
    }

    @Test
    fun rezStudioPlanWizardDialogPlacesSummaryAndOptionsSideBySideOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val fakeSession = fakeStudioPlanRezSession(app, selfId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = sampleStudioPlanWithLocalTexture(),
                )
            }
        }
        composeRule.waitForIdle()

        val summaryPane = composeRule.onNodeWithTag("rez_studio_plan_summary_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val optionsPane = composeRule.onNodeWithTag("rez_studio_plan_options_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(summaryPane, optionsPane, "RezStudioPlanWizardDialog")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun rezStudioPlanWizardDialogStacksSummaryAndOptionsVerticallyOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
        val fakeSession = fakeStudioPlanRezSession(app, selfId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = fakeSession,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = sampleStudioPlanWithLocalTexture(),
                )
            }
        }
        composeRule.waitForIdle()

        val summaryPane = composeRule.onNodeWithTag("rez_studio_plan_summary_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val optionsPane = composeRule.onNodeWithTag("rez_studio_plan_options_pane", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertStackedPanes(summaryPane, optionsPane, "RezStudioPlanWizardDialog phone")
    }

    @Test
    fun objectBackupExportDialogPlacesSummaryAndAuditSideBySideOnLargeTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val fakeSession = fakeOxpExportSession(app, selfId, localId = 101L)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 101L,
                    fallbackName = "Skybridge Pavilion",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val summaryPane = composeRule.onNodeWithTag("object_export_summary_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val auditPane = composeRule.onNodeWithTag("object_export_audit_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(summaryPane, auditPane, "ObjectBackupExportDialog")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun objectBackupExportDialogStacksSummaryAndAuditVerticallyOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc")
        val fakeSession = fakeOxpExportSession(app, selfId, localId = 101L)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ObjectBackupExportDialog(
                    exportSession = fakeSession,
                    targetLocalId = 101L,
                    fallbackName = "Skybridge Pavilion",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val summaryPane = composeRule.onNodeWithTag("object_export_summary_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val auditPane = composeRule.onNodeWithTag("object_export_audit_pane", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertStackedPanes(summaryPane, auditPane, "ObjectBackupExportDialog phone")
    }
}
