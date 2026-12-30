package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.View
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import kotlin.math.abs
import kotlin.math.min

@RunWith(RobolectricTestRunner::class)
class BuildStudioUvCanvasComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
    }

    @Test
    fun diffuseNormalAndSpecularCanvasesRenderFallbackChipsAndCollapsibleNumericControls() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()

        // Diffuse Touch UV Canvas, fallback wireframe badge, readout strip, and chips meet 48dp touch floor
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_canvas").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_canvas_fallback_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_readout_strip").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_live_preview_chip").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_lock_aspect_chip").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_snap_rotation_chip").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_snap_repeat_chip").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_reset_button").assertHeightIsAtLeast(48.dp)

        // Collapsible Precise Numeric Controls toggles cleanly
        val _ = composeRule.onNodeWithTag("build_diffuse_numeric_content").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_diffuse_numeric_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("build_diffuse_numeric_content").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("build_diffuse_numeric_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_diffuse_numeric_content").performScrollTo().assertIsDisplayed()

        // Disabling Lock Aspect exposes independent U and V axis drag handles
        assertEquals(0, composeRule.onAllNodesWithTag("build_diffuse_uv_axis_u_handle").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_lock_aspect_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_axis_u_handle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_axis_v_handle").assertIsDisplayed()

        // Bumpiness (Normal UV) and Shininess (Specular UV) also render interactive UV canvases
        val _ = composeRule.onNodeWithTag("build_legacy_channel_bumpiness").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_uv_canvas").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_uv_canvas_fallback_badge").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("build_legacy_channel_shininess").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_legacy_specular_uv_canvas").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_specular_uv_canvas_fallback_badge").assertIsDisplayed()
    }

    @Test
    fun gestureLivePreviewDebouncesCommitsAndCoalescesSingleUndoSnapshot() {
        val state = OfflineBuildStudioState()
        val targetObj = state.createPrim()
        val delegate = OfflineSceneBuildBackend(state)
        var textureCommits = 0
        var recordedUndoSnapshots = 0
        val countingBackend = object : BuildMutationBackend by delegate {
            override fun updateObjectTextureEntry(
                localId: Long,
                textureEntry: TextureEntry,
                onError: (String) -> Unit,
            ): Boolean {
                textureCommits += 1
                return delegate.updateObjectTextureEntry(localId, textureEntry, onError)
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                val extendedFields = remember {
                    BuildStudioExtendedFields(
                        initialFlags = BuildObjectFlagsSnapshot(false, false, false, false),
                        initialSaleType = 0,
                        initialSalePrice = 0,
                        initialTexture = BuildTextureSnapshot.from(targetObj.textures),
                        initialFeatures = BuildFeaturesSnapshot.from(targetObj),
                        initialSnapshot = null,
                    )
                }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = countingBackend,
                        selectedObject = targetObj,
                        effectiveSelectedIds = listOf(targetObj.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = -1,
                        extendedFields = extendedFields,
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = true,
                        readOnlyMsg = "Read only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> recordedUndoSnapshots += 1 },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = BuildMaterialEnvironment.Offline(),
                    )
                }
            }
        }

        // Perform a drag gesture on the Diffuse UV canvas
        val canvas = composeRule.onNodeWithTag("build_diffuse_uv_canvas")
        val _ = canvas.performScrollTo()
        val _ = canvas.performTouchInput { swipeRight() }

        // Advance past the 200 ms debounce window (< 250 ms target)
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitForIdle()

        assertTrue("Expected live preview to commit updated TextureEntry", textureCommits >= 1)
        assertEquals("Expected one coalesced undo snapshot per gesture sequence", 1, recordedUndoSnapshots)
        val updatedOffsetU = state.scene.get(targetObj.localId)?.textures?.default?.offsetU ?: 0f
        assertTrue("Expected offsetU to shift positive after right drag, was $updatedOffsetU", updatedOffsetU > 0.05f)

        // Reset UV restores 1.00 x 1.00 repeat, 0.00 offset, 0 deg rotation
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_reset_button").performScrollTo().performClick()
        composeRule.mainClock.advanceTimeBy(250L)
        composeRule.waitForIdle()

        val resetFace = state.scene.get(targetObj.localId)?.textures?.default
        assertNotNull(resetFace)
        assertEquals(1f, resetFace!!.repeatU, 0.01f)
        assertEquals(1f, resetFace.repeatV, 0.01f)
        assertEquals(0f, resetFace.offsetU, 0.01f)
        assertEquals(0f, resetFace.offsetV, 0.01f)
        assertEquals(0f, resetFace.rotation, 0.01f)
    }

    @Test
    fun pinchGestureUpdatesSynchronizedNumericRepeatFields() {
        val state = OfflineBuildStudioState()
        val targetObj = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                val extendedFields = remember {
                    BuildStudioExtendedFields(
                        initialFlags = BuildObjectFlagsSnapshot(false, false, false, false),
                        initialSaleType = 0,
                        initialSalePrice = 0,
                        initialTexture = BuildTextureSnapshot.from(targetObj.textures),
                        initialFeatures = BuildFeaturesSnapshot.from(targetObj),
                        initialSnapshot = null,
                    )
                }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = backend,
                        selectedObject = targetObj,
                        effectiveSelectedIds = listOf(targetObj.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = -1,
                        extendedFields = extendedFields,
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = true,
                        readOnlyMsg = "Read only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = BuildMaterialEnvironment.Offline(),
                    )
                }
            }
        }

        // Enable 0.25 repeat snap, then pinch inward to increase repeats
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_snap_repeat_chip").performScrollTo().performClick()
        val canvas = composeRule.onNodeWithTag("build_diffuse_uv_canvas")
        val _ = canvas.performScrollTo()
        val _ = canvas.performTouchInput {
            pinch(
                start0 = Offset(width * 0.15f, height * 0.5f),
                end0 = Offset(width * 0.35f, height * 0.5f),
                start1 = Offset(width * 0.85f, height * 0.5f),
                end1 = Offset(width * 0.65f, height * 0.5f),
            )
        }
        composeRule.waitForIdle()

        // Numeric Repeat U field is updated and differs from default 1.00
        val repUNode = composeRule.onNodeWithTag("build_repeat_u")
        val _ = repUNode.performScrollTo()
        val repUText = repUNode.fetchSemanticsNode().config.toString()
        assertFalse("Expected pinch to change Repeat U away from 1.00", repUText.contains("1.00"))
    }

    @Test
    fun readOnlyModeDisablesChipsGesturesAndLivePreviewCommits() {
        val state = OfflineBuildStudioState()
        val targetObj = state.createPrim()
        val delegate = OfflineSceneBuildBackend(state)
        var textureCommits = 0
        val countingBackend = object : BuildMutationBackend by delegate {
            override fun updateObjectTextureEntry(
                localId: Long,
                textureEntry: TextureEntry,
                onError: (String) -> Unit,
            ): Boolean {
                textureCommits += 1
                return delegate.updateObjectTextureEntry(localId, textureEntry, onError)
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                val extendedFields = remember {
                    BuildStudioExtendedFields(
                        initialFlags = BuildObjectFlagsSnapshot(false, false, false, false),
                        initialSaleType = 0,
                        initialSalePrice = 0,
                        initialTexture = BuildTextureSnapshot.from(targetObj.textures),
                        initialFeatures = BuildFeaturesSnapshot.from(targetObj),
                        initialSnapshot = null,
                    )
                }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = countingBackend,
                        selectedObject = targetObj,
                        effectiveSelectedIds = listOf(targetObj.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = -1,
                        extendedFields = extendedFields,
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = false,
                        readOnlyMsg = "Read only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = BuildMaterialEnvironment.Offline(),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_texture_readonly_notice").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_live_preview_chip").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_lock_aspect_chip").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_snap_rotation_chip").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_snap_repeat_chip").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_reset_button").assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("build_diffuse_uv_canvas").performScrollTo().performTouchInput { swipeRight() }
        composeRule.mainClock.advanceTimeBy(300L)
        composeRule.waitForIdle()

        assertEquals(0, textureCommits)
        val customActions = composeRule.onNodeWithTag("build_diffuse_uv_canvas")
            .fetchSemanticsNode()
            .config
            .getOrElse(SemanticsActions.CustomActions) { emptyList() }
        assertTrue("Expected no mutable TalkBack actions in read-only mode", customActions.isEmpty())
    }

    @Test
    fun talkBackCustomActionsAndKeyboardSteppingUpdateUvValues() {
        val state = OfflineBuildStudioState()
        val targetObj = state.createPrim()
        val backend = OfflineSceneBuildBackend(state)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                val extendedFields = remember {
                    BuildStudioExtendedFields(
                        initialFlags = BuildObjectFlagsSnapshot(false, false, false, false),
                        initialSaleType = 0,
                        initialSalePrice = 0,
                        initialTexture = BuildTextureSnapshot.from(targetObj.textures),
                        initialFeatures = BuildFeaturesSnapshot.from(targetObj),
                        initialSnapshot = null,
                    )
                }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = backend,
                        selectedObject = targetObj,
                        effectiveSelectedIds = listOf(targetObj.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = -1,
                        extendedFields = extendedFields,
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = true,
                        readOnlyMsg = "Read only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = BuildMaterialEnvironment.Offline(),
                    )
                }
            }
        }

        val canvasNode = composeRule.onNodeWithTag("build_diffuse_uv_canvas").performScrollTo().fetchSemanticsNode()
        val actions = canvasNode.config[SemanticsActions.CustomActions]
        val actionLabels = actions.map { it.label }.toSet()
        assertTrue(actionLabels.contains("Pan U right"))
        assertTrue(actionLabels.contains("Pan V up"))
        assertTrue(actionLabels.contains("Increase repeat"))
        assertTrue(actionLabels.contains("Decrease repeat"))
        assertTrue(actionLabels.contains("Rotate clockwise"))
        assertTrue(actionLabels.contains("Rotate counterclockwise"))
        assertTrue(actionLabels.contains("Reset UV"))

        // Invoke TalkBack Increase repeat + Rotate clockwise actions
        val _ = actions.first { it.label == "Increase repeat" }.action()
        val _ = actions.first { it.label == "Rotate clockwise" }.action()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_repeat_u").performScrollTo().assertTextContains("1.25")
        val _ = composeRule.onNodeWithTag("build_diffuse_uv_readout_rot").performScrollTo().assertTextContains("15°")

        // Verify keyboard handler helper directly
        var steppedU = 0f
        var steppedRep = 0f
        var steppedRot = 0f
        var resetCalled = false
        assertTrue(
            BuildStudioUvCanvasAccessibility.handleUvCanvasKeyEvent(
                key = Key.DirectionRight,
                type = KeyEventType.KeyDown,
                enabled = true,
                isCaptured = true,
                onStepOffset = { du, _ -> steppedU += du },
                onStepRepeat = { steppedRep += it },
                onStepRotation = { steppedRot += it },
                onReset = { resetCalled = true },
            ),
        )
        assertTrue(
            BuildStudioUvCanvasAccessibility.handleUvCanvasKeyEvent(
                key = Key.Plus,
                type = KeyEventType.KeyDown,
                enabled = true,
                isCaptured = false,
                onStepOffset = { du, _ -> steppedU += du },
                onStepRepeat = { steppedRep += it },
                onStepRotation = { steppedRot += it },
                onReset = { resetCalled = true },
            ),
        )
        assertTrue(
            BuildStudioUvCanvasAccessibility.handleUvCanvasKeyEvent(
                key = Key.E,
                type = KeyEventType.KeyDown,
                enabled = true,
                isCaptured = false,
                onStepOffset = { du, _ -> steppedU += du },
                onStepRepeat = { steppedRep += it },
                onStepRotation = { steppedRot += it },
                onReset = { resetCalled = true },
            ),
        )
        assertTrue(
            BuildStudioUvCanvasAccessibility.handleUvCanvasKeyEvent(
                key = Key.R,
                type = KeyEventType.KeyDown,
                enabled = true,
                isCaptured = false,
                onStepOffset = { du, _ -> steppedU += du },
                onStepRepeat = { steppedRep += it },
                onStepRotation = { steppedRot += it },
                onReset = { resetCalled = true },
            ),
        )
        assertEquals(BuildStudioTextureLogic.UV_OFFSET_STEP, steppedU, 0.0001f)
        assertEquals(BuildStudioTextureLogic.UV_REPEAT_STEP, steppedRep, 0.0001f)
        assertEquals(BuildStudioTextureLogic.UV_ROTATION_STEP_DEG, steppedRot, 0.0001f)
        assertTrue(resetCalled)
    }

    @Test
    fun previewBitmapIsRecycledOnMemoryTrimAndDisposal() {
        val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent())
        val createdBitmaps = mutableListOf<Bitmap>()
        val env = BuildMaterialEnvironment.Offline(
            localTexturePickerDependencies = LocalTexturePickerDependencies(memoryTrimEvents = trimFlow),
            previewBitmapLoader = { _, _ ->
                createBitmap(32, 32).also { val _ = createdBitmaps.add(it) }
            },
        )
        var showCanvas by mutableStateOf(true)
        var texId by mutableStateOf<UUID?>(FaceAppearance.BLANK_ID)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                if (showCanvas) {
                    BuildStudioUvCanvasCard(
                        tagPrefix = "test_uv",
                        textureId = texId,
                        uvTransform = BuildStudioTextureLogic.DEFAULT_UV_TRANSFORM,
                        enabled = true,
                        materialEnv = env,
                        onTransformChange = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertEquals(1, createdBitmaps.size)
        assertFalse(createdBitmaps[0].isRecycled)

        // Memory trim recycles the active preview bitmap
        trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L)
        composeRule.waitForIdle()
        assertTrue("Expected preview bitmap to be recycled on memory trim", createdBitmaps[0].isRecycled)

        // Load a second bitmap and dispose the composable
        texId = UUID.randomUUID()
        composeRule.waitForIdle()
        assertEquals(2, createdBitmaps.size)
        assertFalse(createdBitmaps[1].isRecycled)

        showCanvas = false
        composeRule.waitForIdle()
        assertTrue("Expected preview bitmap to be recycled on disposal", createdBitmaps[1].isRecycled)
    }

    @Test
    fun uvCanvasRegistersCapSafeSystemGestureExclusionAndClearsWhenDisabledOrDismissed() {
        var hostView: View? = null
        var enabled by mutableStateOf(true)
        var showCanvas by mutableStateOf(true)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                if (showCanvas) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        BuildStudioUvCanvasCard(
                            tagPrefix = "test_uv_excl",
                            textureId = null,
                            uvTransform = BuildStudioTextureLogic.DEFAULT_UV_TRANSFORM,
                            enabled = enabled,
                            materialEnv = BuildMaterialEnvironment.Offline(),
                            onTransformChange = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val density = composeRule.density.density
        val canvasNode = composeRule.onNodeWithTag("test_uv_excl_uv_canvas")
        val _ = canvasNode.performScrollTo().assertIsDisplayed()
        val canvasBounds = canvasNode.getUnclippedBoundsInRoot()

        val activeRects = view.systemGestureExclusionRects
        assertEquals("Expected one systemGestureExclusion rect for UV canvas", 1, activeRects.size)
        val activeRect = activeRects.single()
        val canvasHeightPx = (canvasBounds.bottom.value - canvasBounds.top.value) * density
        val expectedHeightPx = min(canvasHeightPx, 200f * density)
        val expectedCenterYPx = ((canvasBounds.top.value + canvasBounds.bottom.value) * 0.5f) * density
        val actualCenterYPx = (activeRect.top + activeRect.bottom) * 0.5f
        assertTrue(
            "UV canvas exclusion height (${activeRect.height() / density}dp) must stay within 200dp cap",
            activeRect.height() / density <= 200.5f,
        )
        assertTrue(
            "UV canvas exclusion height (${activeRect.height()}) should match capped height ($expectedHeightPx)",
            abs(activeRect.height() - expectedHeightPx) <= 2f,
        )
        assertTrue(
            "UV canvas exclusion rect must stay vertically centered (actual=$actualCenterYPx, expected=$expectedCenterYPx)",
            abs(actualCenterYPx - expectedCenterYPx) <= 2f,
        )

        // Exposing the right-edge Repeat U drag handle keeps a single cap-safe rect without double-counting.
        val _ = composeRule.onNodeWithTag("test_uv_excl_uv_lock_aspect_chip").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_uv_excl_uv_axis_u_handle").assertIsDisplayed()
        assertEquals(
            "Expected single cap-safe exclusion rect covering both UV canvas and Repeat U handle",
            1,
            view.systemGestureExclusionRects.size,
        )

        // Disabling the canvas must clear systemGestureExclusion rects.
        composeRule.runOnUiThread { enabled = false }
        composeRule.waitForIdle()
        assertTrue(
            "Disabled UV canvas must clear systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
            view.systemGestureExclusionRects.isEmpty(),
        )

        // Re-enabling restores the exclusion rect, and dismissing clears it.
        composeRule.runOnUiThread { enabled = true }
        composeRule.waitForIdle()
        assertEquals(1, view.systemGestureExclusionRects.size)

        composeRule.runOnUiThread { showCanvas = false }
        composeRule.waitForIdle()
        assertTrue(
            "Dismissed UV canvas must clear systemGestureExclusion rects, found ${view.systemGestureExclusionRects}",
            view.systemGestureExclusionRects.isEmpty(),
        )
    }

    @Test
    fun repeatsPerMeterComputesPerFaceRepeatsAndValidatesInputAcrossLegacyAndPbr() {
        val state = OfflineBuildStudioState()
        val created = state.createPrim()
        val nonCubic = created.copy(scale = Vec3(4f, 2f, 3f))
        state.scene.putForTest(nonCubic)
        val backend = OfflineSceneBuildBackend(state)
        var undoSnapshots = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                val extendedFields = remember {
                    BuildStudioExtendedFields(
                        initialFlags = BuildObjectFlagsSnapshot(false, false, false, false),
                        initialSaleType = 0,
                        initialSalePrice = 0,
                        initialTexture = BuildTextureSnapshot.from(nonCubic.textures),
                        initialFeatures = BuildFeaturesSnapshot.from(nonCubic),
                        initialSnapshot = null,
                    )
                }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = backend,
                        selectedObject = nonCubic,
                        effectiveSelectedIds = listOf(nonCubic.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = -1,
                        extendedFields = extendedFields,
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = true,
                        readOnlyMsg = "Read only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> undoSnapshots += 1 },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = BuildMaterialEnvironment.Offline(),
                    )
                }
            }
        }

        // Diffuse row renders with 48dp Apply touch target
        val _ = composeRule.onNodeWithTag("build_diffuse_repeats_per_meter_row").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_diffuse_repeats_per_meter_apply").assertHeightIsAtLeast(48.dp)

        // Invalid input (0) shows inline error and does not mutate object
        val diffuseInput = composeRule.onNodeWithTag("build_diffuse_repeats_per_meter_input")
        val _ = diffuseInput.performScrollTo()
        diffuseInput.performTextClearance()
        diffuseInput.performTextInput("0")
        val _ = composeRule.onNodeWithTag("build_diffuse_repeats_per_meter_apply").performClick()
        composeRule.waitForIdle()
        assertEquals(0, undoSnapshots)
        assertEquals(1f, state.scene.get(nonCubic.localId)?.textures?.face(0)?.repeatU ?: 1f, 0.01f)

        // Valid input (2.0) on All Faces computes distinct per-face repeats on 4m x 2m x 3m box
        diffuseInput.performTextClearance()
        diffuseInput.performTextInput("2.0")
        val _ = composeRule.onNodeWithTag("build_diffuse_repeats_per_meter_apply").performClick()
        composeRule.waitForIdle()

        assertEquals(1, undoSnapshots)
        val updatedTe = requireNotNull(state.scene.get(nonCubic.localId)?.textures)
        assertEquals(8f, updatedTe.face(0).repeatU, 0.01f)
        assertEquals(4f, updatedTe.face(0).repeatV, 0.01f)
        assertEquals(8f, updatedTe.face(1).repeatU, 0.01f)
        assertEquals(6f, updatedTe.face(1).repeatV, 0.01f)
        assertEquals(4f, updatedTe.face(2).repeatU, 0.01f)
        assertEquals(6f, updatedTe.face(2).repeatV, 0.01f)

        // Normal UV (Bumpiness) channel exposes Repeats per meter and updates Normal Repeat U/V
        val _ = composeRule.onNodeWithTag("build_legacy_channel_bumpiness").performScrollTo().performClick()
        val normInput = composeRule.onNodeWithTag("build_legacy_normal_repeats_per_meter_input")
        val _ = normInput.performScrollTo().assertIsDisplayed()
        normInput.performTextClearance()
        normInput.performTextInput("1.5")
        val _ = composeRule.onNodeWithTag("build_legacy_normal_repeats_per_meter_apply").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_repeat_u").performScrollTo().assertTextContains("6.00")
        val _ = composeRule.onNodeWithTag("build_legacy_normal_repeat_v").performScrollTo().assertTextContains("3.00")

        // Specular UV (Shininess) channel exposes Repeats per meter and updates Specular Repeat U/V
        val _ = composeRule.onNodeWithTag("build_legacy_channel_shininess").performScrollTo().performClick()
        val specInput = composeRule.onNodeWithTag("build_legacy_specular_repeats_per_meter_input")
        val _ = specInput.performScrollTo().assertIsDisplayed()
        specInput.performTextClearance()
        specInput.performTextInput("2.5")
        val _ = composeRule.onNodeWithTag("build_legacy_specular_repeats_per_meter_apply").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_legacy_specular_repeat_u").performScrollTo().assertTextContains("10.00")
        val _ = composeRule.onNodeWithTag("build_legacy_specular_repeat_v").performScrollTo().assertTextContains("5.00")
    }

    @Test
    fun pbrRepeatsPerMeterCommitsTextureScaleWhilePreservingOffsetAndRotation() {
        val state = OfflineBuildStudioState()
        val baseMatId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val baseTexId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val created = state.createPrim()
        val pbrObj = created.copy(
            fullId = UUID.fromString("99999999-8888-4777-8666-555555555555"),
            scale = Vec3(4f, 2f, 3f),
            materialIds = listOf(baseMatId),
        )
        state.scene.putForTest(pbrObj)
        val baseMaterial = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to TextureTransform(
                    offsetU = 0.25f,
                    offsetV = -0.25f,
                    scaleU = 1f,
                    scaleV = 1f,
                    rotation = 0.5f,
                ),
            ),
        )
        val backend = OfflineSceneBuildBackend(state)
        var committedMaterial: GltfMaterial? = null
        val trackingBackend = object : BuildMutationBackend by backend {
            override suspend fun commitFacesMaterialEdit(
                localId: Long,
                objectId: UUID,
                faceIndices: Collection<Int>,
                material: GltfMaterial,
                onError: (String) -> Unit,
            ): Boolean {
                committedMaterial = material
                return backend.commitFacesMaterialEdit(localId, objectId, faceIndices, material, onError)
            }
        }
        val env = BuildMaterialEnvironment.Offline(
            projectBaseMaterialProvider = { id -> if (id == baseMatId) baseMaterial else null },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioPbrSection(
                        backend = trackingBackend,
                        liveObject = pbrObj,
                        faceIdx = 0,
                        faceCount = 6,
                        sceneVersion = 1L,
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        isConnected = true,
                        materialEnv = env,
                        onStatus = { _, _ -> },
                        onSceneVersionRefresh = {},
                    )
                }
            }
        }

        val pbrInput = composeRule.onNodeWithTag("build_pbr_repeats_per_meter_input")
        val _ = pbrInput.performScrollTo().assertIsDisplayed()
        pbrInput.performTextClearance()
        pbrInput.performTextInput("2.0")
        val _ = composeRule.onNodeWithTag("build_pbr_repeats_per_meter_apply").performClick()
        composeRule.waitForIdle()

        val committed = requireNotNull(committedMaterial)
        val transform = requireNotNull(committed.transforms[TextureSlot.BASE_COLOR])
        assertEquals(8f, transform.scaleU, 0.01f)
        assertEquals(4f, transform.scaleV, 0.01f)
        assertEquals(0.25f, transform.offsetU, 0.01f)
        assertEquals(-0.25f, transform.offsetV, 0.01f)
        assertEquals(0.5f, transform.rotation, 0.01f)
    }
}
