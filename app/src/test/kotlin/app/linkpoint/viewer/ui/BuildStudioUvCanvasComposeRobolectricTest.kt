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
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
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
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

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
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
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
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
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
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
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
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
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

        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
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
    fun flipTogglesNegateRepeatsUpdateActiveStateAndSyncAcrossLegacyChannels() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Diffuse Flip H & Flip V meet 48dp minimum height and start off
        val diffuseFlipH = composeRule.onNodeWithTag("build_diffuse_flip_h")
        val diffuseFlipV = composeRule.onNodeWithTag("build_diffuse_flip_v")
        val _ = diffuseFlipH.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsOff()
        val _ = diffuseFlipV.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsOff()

        // Tapping Flip H negates Repeat U and marks Flip H active
        val _ = diffuseFlipH.performClick()
        composeRule.waitForIdle()
        val _ = diffuseFlipH.assertIsOn()
        val _ = composeRule.onNodeWithTag("build_repeat_u").performScrollTo().assertTextContains("-1.00", substring = true)

        // Tapping Flip V negates Repeat V and marks Flip V active
        val _ = diffuseFlipV.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = diffuseFlipV.assertIsOn()
        val _ = composeRule.onNodeWithTag("build_repeat_v").performScrollTo().assertTextContains("-1.00", substring = true)

        // Tapping Flip H again restores positive Repeat U and clears active state
        val _ = diffuseFlipH.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = diffuseFlipH.assertIsOff()
        val _ = composeRule.onNodeWithTag("build_repeat_u").performScrollTo().assertTextContains("1.00", substring = true)

        // Normal channel Flip H/V and Sync with Diffuse UV preserve signed repeats
        val _ = composeRule.onNodeWithTag("build_legacy_channel_bumpiness").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val normalFlipH = composeRule.onNodeWithTag("build_legacy_normal_flip_h")
        val normalFlipV = composeRule.onNodeWithTag("build_legacy_normal_flip_v")
        val _ = normalFlipH.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsOff()
        val _ = normalFlipV.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsOff()

        val _ = normalFlipH.performClick()
        composeRule.waitForIdle()
        val _ = normalFlipH.assertIsOn()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_repeat_u").performScrollTo().assertTextContains("-1.00", substring = true)

        val _ = composeRule.onNodeWithTag("build_legacy_normal_sync_uv").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = normalFlipH.performScrollTo().assertIsOff()
        val _ = normalFlipV.assertIsOn()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_repeat_v").performScrollTo().assertTextContains("-1.00", substring = true)

        // Specular channel Flip V negates Repeat V and updates active state
        val _ = composeRule.onNodeWithTag("build_legacy_channel_shininess").performScrollTo().performClick()
        val specularFlipV = composeRule.onNodeWithTag("build_legacy_specular_flip_v")
        val _ = specularFlipV.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertIsOff()
        val _ = specularFlipV.performClick()
        composeRule.waitForIdle()
        val _ = specularFlipV.assertIsOn()
        val _ = composeRule.onNodeWithTag("build_legacy_specular_repeat_v").performScrollTo().assertTextContains("-1.00", substring = true)
    }

    @Test
    fun repeatsPerMeterAppliesPerFaceOnAllFacesRejectsInvalidInputAndUpdatesNormalAndPbr() {
        val state = OfflineBuildStudioState()
        val created = state.createPrim()
        val materialId = UUID.fromString("a4f8c210-9b3e-41d2-8f7a-2c1e90b4d312")
        val baseTexId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val targetObj = created.copy(
            scale = Vec3(4f, 2f, 1f),
            materialIds = listOf(materialId),
        )
        state.scene.putObject(targetObj)
        val delegate = OfflineSceneBuildBackend(state)
        var committedPbrDoc: GltfMaterial? = null
        var recordedUndoSnapshots = 0
        val backend = object : BuildMutationBackend by delegate {
            override suspend fun commitFacesMaterialEdit(
                localId: Long,
                objectId: UUID,
                faceIndices: Collection<Int>,
                material: GltfMaterial,
                onError: (String) -> Unit,
            ): Boolean {
                committedPbrDoc = material
                return true
            }
        }
        val baseMat = GltfMaterial(
            textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to TextureTransform(
                    offsetU = 0.25f,
                    offsetV = 0.1f,
                    scaleU = 1f,
                    scaleV = 1f,
                    rotation = 0.5f,
                ),
            ),
        )
        val materialEnv = BuildMaterialEnvironment.Offline(
            projectBaseMaterialProvider = { baseMat },
        )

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
                        capabilities = mapOf(BuildStudioTextureLogic.MODIFY_MATERIAL_PARAMS_CAP to "https://sim/cap"),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = true,
                        readOnlyMsg = "Read only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> recordedUndoSnapshots += 1 },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = materialEnv,
                    )
                }
            }
        }

        // 1. Invalid Repeats per meter input does not mutate object
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_UV_OFFSETS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val diffuseRpm = composeRule.onNodeWithTag("build_diffuse_repeats_per_meter")
        val diffuseApply = composeRule.onNodeWithTag("build_diffuse_repeats_per_meter_apply")
        val _ = diffuseApply.performScrollTo().assertHeightIsAtLeast(48.dp)
        diffuseRpm.performScrollTo().performTextClearance()
        diffuseRpm.performTextInput("0")
        val _ = diffuseApply.performClick()
        composeRule.waitForIdle()
        assertEquals(0, recordedUndoSnapshots)
        assertEquals(1f, state.scene.get(targetObj.localId)!!.textures!!.face(0).repeatU, 1e-4f)

        // 2. Valid Repeats per meter (2.00) with All Faces computes distinct per-face repeats
        diffuseRpm.performScrollTo().performTextClearance()
        diffuseRpm.performTextInput("2.00")
        val _ = diffuseApply.performClick()
        composeRule.waitForIdle()
        assertEquals(1, recordedUndoSnapshots)
        val updatedTe = state.scene.get(targetObj.localId)!!.textures!!
        assertEquals(8f, updatedTe.face(0).repeatU, 1e-4f)
        assertEquals(4f, updatedTe.face(0).repeatV, 1e-4f)
        assertEquals(8f, updatedTe.face(1).repeatU, 1e-4f)
        assertEquals(2f, updatedTe.face(1).repeatV, 1e-4f)
        assertEquals(4f, updatedTe.face(2).repeatU, 1e-4f)
        assertEquals(2f, updatedTe.face(2).repeatV, 1e-4f)

        // 3. Normal UV card Repeats per meter updates Normal Repeat U/V
        val _ = composeRule.onNodeWithTag("build_legacy_channel_bumpiness").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val normRpm = composeRule.onNodeWithTag("build_legacy_normal_repeats_per_meter")
        normRpm.performScrollTo().performTextClearance()
        normRpm.performTextInput("3.00")
        val _ = composeRule.onNodeWithTag("build_legacy_normal_repeats_per_meter_apply").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_repeat_u").performScrollTo().assertTextContains("12.00")
        val _ = composeRule.onNodeWithTag("build_legacy_normal_repeat_v").performScrollTo().assertTextContains("6.00")

        // 4. PBR Repeats per meter commits MaterialEdit.TextureScale while preserving offset and rotation
        val _ = composeRule.onNodeWithTag("build_texture_mode_pbr").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_PBR_PARAMETERS))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val pbrRpm = composeRule.onNodeWithTag("build_pbr_repeats_per_meter")
        pbrRpm.performScrollTo().performTextClearance()
        pbrRpm.performTextInput("2.00")
        val _ = composeRule.onNodeWithTag("build_pbr_repeats_per_meter_apply").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNotNull("Expected PBR TextureScale edit to commit", committedPbrDoc)
        val pbrTf = committedPbrDoc!!.transforms[TextureSlot.BASE_COLOR]!!
        assertEquals(8f, pbrTf.scaleU, 1e-4f)
        assertEquals(4f, pbrTf.scaleV, 1e-4f)
        assertEquals(0.25f, pbrTf.offsetU, 1e-4f)
        assertEquals(0.1f, pbrTf.offsetV, 1e-4f)
        assertEquals(0.5f, pbrTf.rotation, 1e-4f)
    }
}
