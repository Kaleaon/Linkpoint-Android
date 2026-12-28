package app.linkpoint.viewer.ui

import android.content.Context
import android.view.SurfaceView
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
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

    private class FakeMarqueeRenderer(
        var marqueeResultIds: List<Long> = emptyList(),
    ) : BuildStudioViewportRenderer {
        override val gizmoState: StateFlow<ProjectedGizmoState> = MutableStateFlow(ProjectedGizmoState())

        override fun attach(surfaceView: SurfaceView) = Unit
        override fun setPaused(paused: Boolean) = Unit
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
        ): List<Long> = marqueeResultIds
        override fun trimMemory(tier: MemoryTrimTier) = Unit
        override fun invalidateGpuCaches(
            flushTextures: Boolean,
            flushGeometry: Boolean,
            flushMedia: Boolean,
        ) = Unit
        override fun applyDeviceTier(tier: DeviceTier) = Unit
        override fun destroy() = Unit
    }

    private fun makeObjectTransformDirty(newPosX: String = "42.5") {
        val posX = composeRule.onNodeWithTag("build_pos_x")
        val _ = posX.performScrollTo()
        posX.performTextClearance()
        posX.performTextInput(newPosX)
        composeRule.waitForIdle()
    }

    @Test
    fun viewportEditLinkedToggleGuardsUnsavedObjectEdits() {
        val state = OfflineBuildStudioState()
        val root = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(10f, 10f, 22f))
        val child = state.createPrim(preset = OfflinePrimShapePreset.SPHERE, position = Vec3(12f, 10f, 22f))
        assertTrue(OfflineSceneBuildBackend(state).linkObjects(listOf(child.localId, root.localId)))
        state.toggleEditLinked(true)
        state.selectPrim(child.localId)
        assertTrue(state.editLinkedEnabled)
        assertEquals(listOf(child.localId), state.selectedLocalIds)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        makeObjectTransformDirty("77.25")

        // Tapping viewport bar Edit Linked toggle opens discard dialog without mutating state.
        val _ = composeRule.onNodeWithTag("offline_build_edit_linked_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertTrue(state.editLinkedEnabled)
        assertEquals(listOf(child.localId), state.selectedLocalIds)

        // Cancel preserves draft and Edit Linked state.
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        assertTrue(state.editLinkedEnabled)
        assertEquals(listOf(child.localId), state.selectedLocalIds)
        val _ = composeRule.onNodeWithTag("build_pos_x").performScrollTo().assertTextContains("77.25")

        // Discard resets draft and toggles Edit Linked off (promoting child to root).
        val _ = composeRule.onNodeWithTag("offline_build_edit_linked_toggle").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertFalse(state.editLinkedEnabled)
        assertEquals(listOf(root.localId), state.selectedLocalIds)
    }

    @Test
    fun undoRedoCreatePrimAndTopDeleteGuardUnsavedEdits() {
        val state = OfflineBuildStudioState()
        val prim1 = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(10f, 10f, 22f))
        val prim2 = state.createPrim(preset = OfflinePrimShapePreset.SPHERE, position = Vec3(14f, 10f, 22f))
        val _ = state.undo() // creates redo entry while keeping prim1 + undo entry
        state.selectPrim(prim1.localId)
        assertTrue(state.canUndo)
        assertTrue(state.canRedo)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        makeObjectTransformDirty("55.0")
        val primCountBefore = state.primsSnapshot().size

        // 1. Undo prompts, Cancel does not mutate.
        val _ = composeRule.onNodeWithTag("offline_build_undo_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(primCountBefore, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_pos_x").performScrollTo().assertTextContains("55.0")

        // 2. Redo prompts, Cancel does not mutate; Confirm discards and executes redo.
        val _ = composeRule.onNodeWithTag("offline_build_redo_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(primCountBefore, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(primCountBefore + 1, state.primsSnapshot().size)
        assertTrue(state.primsSnapshot().any { it.localId == prim2.localId })

        // 3. Quick-create prim prompts, Cancel preserves draft, Discard creates prim.
        makeObjectTransformDirty("61.5")
        val countBeforeCreate = state.primsSnapshot().size
        val _ = composeRule.onNodeWithTag("offline_build_create_prim_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(countBeforeCreate, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_pos_x").performScrollTo().assertTextContains("61.5")

        val _ = composeRule.onNodeWithTag("offline_build_create_prim_button").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(countBeforeCreate + 1, state.primsSnapshot().size)

        // 4. Top delete button prompts, Cancel preserves prim and draft, Discard deletes prim.
        makeObjectTransformDirty("88.0")
        val countBeforeDelete = state.primsSnapshot().size
        val _ = composeRule.onNodeWithTag("offline_build_delete_prim_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(countBeforeDelete, state.primsSnapshot().size)
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_pos_x").performScrollTo().assertTextContains("88.0")

        val _ = composeRule.onNodeWithTag("offline_build_delete_prim_button").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(countBeforeDelete - 1, state.primsSnapshot().size)
    }

    @Test
    fun viewportMarqueeSelectionGuardsUnsavedEdits() {
        val state = OfflineBuildStudioState()
        val prim1 = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(10f, 10f, 22f))
        val prim2 = state.createPrim(preset = OfflinePrimShapePreset.SPHERE, position = Vec3(14f, 10f, 22f))
        state.selectPrim(prim1.localId)
        state.toggleBoxSelect(true)
        val renderer = FakeMarqueeRenderer(marqueeResultIds = listOf(prim2.localId))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    preFlightEvaluator = { _: Context, backend: RenderEngineBackend, _: FilamentGraphicsApi ->
                        BuildStudioPreFlightDecision(
                            activeBackend = backend,
                            activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                            fallbackReason = null,
                        )
                    },
                    rendererFactory = { _, _ -> renderer },
                )
            }
        }

        makeObjectTransformDirty("33.5")

        val surface = composeRule.onNodeWithTag("offline_build_studio_3d_surface")
        val _ = surface.performTouchInput {
            swipe(
                start = Offset(20f, 20f),
                end = Offset(180f, 140f),
                durationMillis = 120L,
            )
        }
        composeRule.waitForIdle()

        // Marquee selection prompts before mutating selection.
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(listOf(prim1.localId), state.selectedLocalIds)

        // Cancel keeps prim1 selected and draft intact.
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(prim1.localId), state.selectedLocalIds)
        val _ = composeRule.onNodeWithTag("build_pos_x").performScrollTo().assertTextContains("33.5")

        // Swipe again and confirm Discard -> marquee selection applies prim2.
        val _ = surface.performTouchInput {
            swipe(
                start = Offset(20f, 20f),
                end = Offset(180f, 140f),
                durationMillis = 120L,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(prim2.localId), state.selectedLocalIds)
    }

    @Test
    fun shapeTabDirtyStateGuardsTabSwitchDismissAndClearsOnApplyOrDiscard() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(10f, 10f, 22f))
        var exitCount = 0
        var registeredGuard: (() -> Boolean)? = null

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

        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Adjust buffered Hollow slider without tapping Apply.
        val _ = composeRule.onNodeWithTag("build_shape_slider_hollow").performScrollTo()
        val _ = composeRule.onNodeWithTag("build_shape_slider_hollow")
            .onChildren()
            .filterToOne(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(0.45f) }
        composeRule.waitForIdle()

        // Switching to Object tab prompts discard dialog.
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").assertIsSelected()
        assertEquals(0f, state.scene.get(prim.localId)?.params?.profileHollow ?: -1f, 0.001f)

        // Confirming discard on Edit Linked toggle resets buffered shape draft cleanly.
        val _ = composeRule.onNodeWithTag("offline_build_edit_linked_toggle").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Now switching tabs runs with no dialog because discard cleared the shape draft.
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").assertIsSelected()

        // Return to Shape tab, adjust Hollow slider, tap Apply -> clears dirty flag immediately.
        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_shape_slider_hollow").performScrollTo()
        val _ = composeRule.onNodeWithTag("build_shape_slider_hollow")
            .onChildren()
            .filterToOne(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            .performSemanticsAction(SemanticsActions.SetProgress) { val _ = it(0.45f) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_apply_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(0.45f, state.scene.get(prim.localId)?.params?.profileHollow ?: -1f, 0.01f)

        // Subsequent tab switch runs with no prompt.
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").assertIsSelected()

        // Docked-tool dismiss guard prompts when Shape sculpt draft is dirty and exits cleanly on Discard.
        val _ = composeRule.onNodeWithTag("offline_build_tab_shape").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_prim_preset_sculpted").performScrollTo().performClick()
        composeRule.waitForIdle()
        val sculptUuid = composeRule.onNodeWithTag("build_sculpt_map_uuid")
        val _ = sculptUuid.performScrollTo()
        sculptUuid.performTextInput("11111111-2222-3333-4444-555555555555")
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            assertFalse(requireNotNull(registeredGuard).invoke())
        }
        composeRule.waitForIdle()
        assertEquals(0, exitCount)
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, exitCount)
    }

    @Test
    fun textureTabDirtyStateGuardsFaceSwitchTabSwitchAndClearsOnApply() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(10f, 10f, 22f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Modify repeat U without applying.
        val repU = composeRule.onNodeWithTag("build_repeat_u")
        val _ = repU.performScrollTo()
        repU.performTextClearance()
        repU.performTextInput("3.50")
        composeRule.waitForIdle()

        // Face switch prompts before changing face index.
        val _ = composeRule.onNodeWithTag("build_face_2").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        assertEquals(OfflineBuildStudioState.ALL_FACES_INDEX, state.selectedFaceIndex)

        // Cancel preserves buffered repeat U and face index.
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        assertEquals(OfflineBuildStudioState.ALL_FACES_INDEX, state.selectedFaceIndex)
        val _ = composeRule.onNodeWithTag("build_repeat_u").performScrollTo().assertTextContains("3.50")

        // Confirm Discard on face switch resets fields and updates selectedFaceIndex.
        val _ = composeRule.onNodeWithTag("build_face_2").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(2, state.selectedFaceIndex)
        val _ = composeRule.onNodeWithTag("build_repeat_u").performScrollTo().assertTextContains("1.00")

        // Edit repeat U on Face 2 and Apply -> clears dirty flag immediately.
        val repUFace2 = composeRule.onNodeWithTag("build_repeat_u")
        val _ = repUFace2.performScrollTo()
        repUFace2.performTextClearance()
        repUFace2.performTextInput("2.25")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_apply_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(2.25f, state.scene.get(prim.localId)?.textures?.face(2)?.repeatU ?: 0f, 0.01f)

        // Subsequent tab switch runs without any confirmation prompt.
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").assertIsSelected()
    }

    @Test
    fun mediaTabDirtyStateGuardsFaceSwitchTabSwitchDismissAndClearsOnApply() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(preset = OfflinePrimShapePreset.BOX, position = Vec3(10f, 10f, 22f))
        var exitCount = 0
        var registeredGuard: (() -> Boolean)? = null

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

        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_texture_mode_media").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Enter unapplied media home URL.
        val urlField = composeRule.onNodeWithTag("build_media_home_url")
        val _ = urlField.performScrollTo()
        urlField.performTextInput("https://example.org/media")
        composeRule.waitForIdle()

        // Tab switch prompts; Cancel keeps URL intact.
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_studio_discard_cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_media_home_url").performScrollTo().assertTextContains("https://example.org/media")

        // Face switch prompts; Discard resets and switches face.
        val _ = composeRule.onNodeWithTag("build_face_1").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, state.selectedFaceIndex)

        // Enter URL on Face 1 and tap Apply -> clears dirty flag immediately.
        val urlFace1 = composeRule.onNodeWithTag("build_media_home_url")
        val _ = urlFace1.performScrollTo()
        urlFace1.performTextInput("https://example.org/face1")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_media_apply").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("https://example.org/face1", state.scene.get(prim.localId)?.mediaEntries?.get(1)?.homeUrl)

        // Subsequent tab switch runs with no prompt.
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("build_studio_discard_confirm").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("offline_build_tab_object").assertIsSelected()

        // Return to Texture (Media mode persists), edit URL, and verify dismiss guard completes cleanly on Discard.
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_texture_mode_media").performScrollTo().performClick()
        composeRule.waitForIdle()
        val urlAgain = composeRule.onNodeWithTag("build_media_home_url")
        val _ = urlAgain.performScrollTo()
        urlAgain.performTextInput("/draft")
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            assertFalse(requireNotNull(registeredGuard).invoke())
        }
        composeRule.waitForIdle()
        assertEquals(0, exitCount)
        val _ = composeRule.onNodeWithTag("build_studio_discard_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, exitCount)
    }
}
