package app.linkpoint.viewer.ui

import android.content.Context
import android.view.SurfaceView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.BuildStudioPreFlightDecision
import app.linkpoint.viewer.world.BuildStudioViewportRenderer
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.StudioRenderSettings
import app.linkpoint.viewer.world.shared.MarqueeSelectionRect
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineBuildStudioEditGuardComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
        host.savedAccounts.value = emptyList()
    }

    private class MarqueeStubRenderer(
        var marqueeIds: List<Long> = emptyList(),
    ) : BuildStudioViewportRenderer {
        override val gizmoState: StateFlow<ProjectedGizmoState> = MutableStateFlow(ProjectedGizmoState())
        override fun attach(surfaceView: SurfaceView) = Unit
        override fun setPaused(paused: Boolean) = Unit
        override fun updateSettings(settings: StudioRenderSettings) = Unit
        override fun updateCamera(next: BuildStudioCameraState) = Unit
        override fun setLightingPreset(preset: DressingRoomLightingPreset) = Unit
        override fun markSceneGeometryDirty() = Unit
        override fun markSceneTransformsDirty() = Unit
        override fun configureGizmo(config: ViewportGizmoConfig) = Unit
        override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) = Unit
        override fun onGizmoGrabDown(xPx: Float, yPx: Float, toolType: Int): Boolean = false
        override fun onGizmoGrabMove(xPx: Float, yPx: Float) = Unit
        override fun onGizmoGrabUp(xPx: Float, yPx: Float) = Unit
        override fun onGizmoGrabCancel() = Unit
        override fun pickAtPixels(xPx: Float, yPx: Float): PickHit? = null
        override fun selectInMarqueePixels(
            rect: MarqueeSelectionRect,
            candidateFilter: ((SimObject, Vec3) -> Boolean)?,
        ): List<Long> = marqueeIds
        override fun trimMemory(tier: MemoryTrimTier) = Unit
        override fun invalidateGpuCaches(flushTextures: Boolean, flushGeometry: Boolean, flushMedia: Boolean) = Unit
        override fun applyDeviceTier(tier: DeviceTier) = Unit
        override fun destroy() = Unit
    }

    private val filamentSupportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision =
        { _, backend, _ ->
            BuildStudioPreFlightDecision(
                activeBackend = backend,
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                fallbackReason = null,
            )
        }

    private fun dirtyObjectPosX(value: String = "42.5") {
        val posX = composeRule.onNodeWithTag("build_pos_x")
        val _ = posX.performScrollTo()
        posX.performTextClearance()
        posX.performTextInput(value)
        composeRule.waitForIdle()
    }

    @Test
    fun viewportEditLinkedToggleIsGuardedWhenObjectEditsAreUnsaved() {
        val state = OfflineBuildStudioState()
        val root = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val child = state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
        state.selectPrim(child.localId)
        state.toggleSelectPrim(root.localId)
        assertTrue(OfflineSceneBuildBackend(state = state).linkObjects(listOf(child.localId, root.localId)))
        state.toggleEditLinked(true)
        state.selectPrim(child.localId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        dirtyObjectPosX("33.5")

        // Tap viewport bar Edit Linked toggle -> prompts instead of promoting child to root
        val editLinkedToggle = composeRule.onNodeWithTag("offline_build_edit_linked_toggle")
        val _ = editLinkedToggle.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertTrue(state.editLinkedEnabled)
        assertEquals(child.localId, state.primarySelectedId)

        // Cancel keeps Edit Linked on and unsaved transform intact
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        assertTrue(state.editLinkedEnabled)
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("33.5")

        // Confirm discard disables Edit Linked and promotes selection to root
        val _ = editLinkedToggle.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertFalse(state.editLinkedEnabled)
        assertEquals(root.localId, state.primarySelectedId)
    }

    @Test
    fun undoRedoCreatePrimAndTopDeleteAreGuardedWhenEditsAreUnsaved() {
        val state = OfflineBuildStudioState()
        val prim1 = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val prim2 = state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
        state.selectPrim(prim1.localId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // 1. Header Undo is guarded
        dirtyObjectPosX("19.5")
        val undoBtn = composeRule.onNodeWithTag("offline_build_undo_button")
        val _ = undoBtn.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(2, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(2, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("19.5")

        // Confirm Undo -> undoes creation of prim2
        val _ = undoBtn.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(1, state.primsSnapshot().size)
        assertTrue(state.canRedo)

        // 2. Header Redo is guarded
        dirtyObjectPosX("21.5")
        val redoBtn = composeRule.onNodeWithTag("offline_build_redo_button")
        val _ = redoBtn.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(1, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(1, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("21.5")

        val _ = redoBtn.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(2, state.primsSnapshot().size)

        // 3. Quick-create prim button is guarded
        dirtyObjectPosX("25.5")
        val createBtn = composeRule.onNodeWithTag("offline_build_create_prim_button")
        val _ = createBtn.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(2, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(2, state.primsSnapshot().size)

        val _ = createBtn.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(3, state.primsSnapshot().size)

        // 4. Top delete button is guarded
        dirtyObjectPosX("29.5")
        val deleteBtn = composeRule.onNodeWithTag("offline_build_delete_prim_button")
        val _ = deleteBtn.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(3, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(3, state.primsSnapshot().size)

        val _ = deleteBtn.performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(2, state.primsSnapshot().size)
        assertTrue(prim2.localId in state.primsSnapshot().map { it.localId })
    }

    @Test
    fun createTabDeleteIsGuardedWhenUnsavedEditsExist() {
        val state = OfflineBuildStudioState()
        val prim1 = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val _ = state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
        state.selectPrim(prim1.localId)
        val backend = OfflineSceneBuildBackend(state = state)
        lateinit var guardRef: OfflineBuildStudioObjectEditGuard

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                val selectedPrim = state.primarySelectedPrim()
                val guard = rememberOfflineBuildStudioObjectEditGuard(
                    state = state,
                    selectedPrim = selectedPrim,
                    posSizeDecimals = 3,
                    rotDecimals = 1,
                    onRequestExit = null,
                )
                guardRef = guard
                if (guard.pendingDiscardAction != null) {
                    OfflineBuildStudioDiscardEditsDialog(
                        onConfirm = guard.confirmDiscard,
                        onDismiss = guard.dismissDiscard,
                    )
                }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = backend,
                        selectedObject = selectedPrim,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = state.selectedLocalIds.toList(),
                        rootLocalId = state.primarySelectedId,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {
                            guard.runGuardedAction {
                                val _ = state.deleteSelectedPrimsWithResult()
                            }
                        },
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        // Mark shape dirty via guard, then tap Create tab Delete -> prompts and blocks deletion
        composeRule.runOnUiThread {
            guardRef.onBufferedShapeDirtyChange(true)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_delete").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(2, state.primsSnapshot().size)

        // Cancel keeps prim intact
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(2, state.primsSnapshot().size)

        // Confirm clears dirty state and executes delete
        val _ = composeRule.onNodeWithTag("build_delete").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(1, state.primsSnapshot().size)
        assertFalse(guardRef.hasUnsavedEdits)
    }

    @Test
    fun marqueeSelectIsGuardedWhenObjectEditsAreUnsaved() {
        val state = OfflineBuildStudioState()
        val prim1 = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        val prim2 = state.createPrim(preset = OfflinePrimShapePreset.SPHERE)
        state.selectPrim(prim1.localId)
        state.toggleBoxSelect(true)
        val stubRenderer = MarqueeStubRenderer(marqueeIds = listOf(prim2.localId))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    preFlightEvaluator = filamentSupportedPreFlight,
                    rendererFactory = { _, _ -> stubRenderer },
                )
            }
        }

        dirtyObjectPosX("51.5")

        val surface = composeRule.onNodeWithTag("offline_build_studio_3d_surface")
        val _ = surface.performTouchInput {
            swipe(
                start = Offset(20f, 20f),
                end = Offset(120f, 120f),
                durationMillis = 100L,
            )
        }
        composeRule.waitForIdle()

        // Marquee selection prompts discard dialog and does not change selection yet
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(listOf(prim1.localId), state.selectedLocalIds)

        // Cancel preserves selection and buffered transform
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(prim1.localId), state.selectedLocalIds)
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("51.5")

        // Second marquee drag + Confirm applies marquee selection
        val _ = surface.performTouchInput {
            swipe(
                start = Offset(20f, 20f),
                end = Offset(120f, 120f),
                durationMillis = 100L,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(prim2.localId), state.selectedLocalIds)
    }

    @Test
    fun shapeTabDirtyStateGuardsTabSwitchDismissAndClearsOnApply() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)
        var registeredGuard: (() -> Boolean)? = null
        var exitCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDockedToolDismissGuardRegistrar provides { guard ->
                    registeredGuard = guard
                    {
                        if (registeredGuard === guard) {
                            registeredGuard = null
                        }
                    }
                },
            ) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    OfflineBuildStudioScreen(
                        state = state,
                        onRequestExit = { exitCount++ },
                    )
                }
            }
        }

        // Open Shape tab: clean initially, switching away does not prompt
        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()

        // Return to Shape tab and select Circle hollow shape without tapping Apply
        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_hollow_shape_circle").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Switching tabs prompts discard dialog
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").assertIsSelected()

        // Confirming discard resets draft and switches to Object tab
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").assertIsSelected()
        assertEquals(0, state.primarySelectedPrim()!!.params.profileCurve and BuildStudioShapeLogic.HOLLOW_SHAPE_MASK)

        // Return to Shape tab, modify hollow shape, and tap Apply -> clears dirty flag immediately
        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_hollow_shape_circle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_apply_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            PrimHollowShape.CIRCLE.bits,
            state.primarySelectedPrim()!!.params.profileCurve and BuildStudioShapeLogic.HOLLOW_SHAPE_MASK,
        )

        // Dismiss guard and tab switch now run with no prompt
        composeRule.runOnUiThread {
            assertTrue(requireNotNull(registeredGuard).invoke())
        }
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        assertEquals(0, exitCount)
    }

    @Test
    fun textureTabDirtyStateGuardsTabSwitchFaceSwitchAndClearsOnApply() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // Open Texture tab -> initially clean
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()

        // Return to Texture tab and select Planar mapping without tapping Apply
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_legacy_mapping_planar").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Switching face index prompts discard dialog
        val _ = composeRule.onNodeWithTag("build_face_1").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(OfflineBuildStudioState.ALL_FACES_INDEX, state.selectedFaceIndex)

        // Switching tabs prompts discard dialog
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").assertIsSelected()

        // Tapping Apply commits planar mapping and clears dirty state
        val _ = composeRule.onNodeWithTag("build_apply_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(FaceAppearance.TEX_GEN_PLANAR, state.primarySelectedPrim()!!.textures!!.default.texGen)

        // Switching face and switching tabs now run with no prompt
        val _ = composeRule.onNodeWithTag("build_face_1").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        assertEquals(1, state.selectedFaceIndex)

        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
    }

    @Test
    fun mediaSectionDirtyStateGuardsTabSwitchFaceSwitchAndClearsOnApply() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim(preset = OfflinePrimShapePreset.BOX)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // Open Texture -> Media mode
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_texture_mode_media").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Initially clean: switching tabs does not prompt
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()

        // Return to Texture -> Media and enter a URL without tapping Apply
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_texture_mode_media").performScrollTo().performClick()
        composeRule.waitForIdle()
        val urlField = composeRule.onNodeWithTag("build_media_home_url")
        val _ = urlField.performScrollTo()
        urlField.performTextInput("https://example.com/media")
        composeRule.waitForIdle()

        // Face switch prompts and Cancel keeps URL intact
        val _ = composeRule.onNodeWithTag("build_face_1").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(OfflineBuildStudioState.ALL_FACES_INDEX, state.selectedFaceIndex)
        val _ = composeRule.onNodeWithTag("build_media_home_url").assertTextContains("https://example.com/media")

        // Tab switch prompts and Cancel keeps us on Texture tab
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").assertIsSelected()

        // Apply commits media and clears dirty flag immediately
        val _ = composeRule.onNodeWithTag("build_media_apply").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(state.primarySelectedPrim()!!.mediaEntries.isNotEmpty())

        // Subsequent tab switch runs without confirmation dialog
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
    }
}
