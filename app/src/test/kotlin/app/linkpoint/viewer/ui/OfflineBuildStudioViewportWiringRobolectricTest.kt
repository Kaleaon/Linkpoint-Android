package app.linkpoint.viewer.ui

import android.content.Context
import android.view.SurfaceView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.PickHit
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
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class OfflineBuildStudioViewportWiringRobolectricTest {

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

    private class RecordingBuildStudioRenderer(
        var nextPickHit: PickHit? = null,
    ) : BuildStudioViewportRenderer {
        override val gizmoState: StateFlow<ProjectedGizmoState> = MutableStateFlow(ProjectedGizmoState())
        val appliedTiers = ArrayList<DeviceTier>()
        val trimmedTiers = ArrayList<MemoryTrimTier>()
        val appliedCameras = ArrayList<BuildStudioCameraState>()
        val appliedLightingPresets = ArrayList<DressingRoomLightingPreset>()
        val configuredGizmos = ArrayList<ViewportGizmoConfig>()
        var geometryDirtyCalls: Int = 0
        var transformDirtyCalls: Int = 0
        var destroyCount: Int = 0
        var lastCallbacks: ViewportGizmoCallbacks? = null

        override fun attach(surfaceView: SurfaceView) = Unit

        override fun setPaused(paused: Boolean) = Unit

        override fun updateCamera(next: BuildStudioCameraState) {
            val _ = appliedCameras.add(next)
        }

        override fun setLightingPreset(preset: DressingRoomLightingPreset) {
            val _ = appliedLightingPresets.add(preset)
        }

        override fun markSceneGeometryDirty() {
            geometryDirtyCalls++
        }

        override fun markSceneTransformsDirty() {
            transformDirtyCalls++
        }

        override fun configureGizmo(config: ViewportGizmoConfig) {
            val _ = configuredGizmos.add(config)
        }

        override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) {
            lastCallbacks = callbacks
        }

        override fun onGizmoGrabDown(xPx: Float, yPx: Float, toolType: Int): Boolean = false

        override fun onGizmoGrabMove(xPx: Float, yPx: Float) = Unit

        override fun onGizmoGrabUp(xPx: Float, yPx: Float) = Unit

        override fun onGizmoGrabCancel() = Unit

        override fun pickAtPixels(xPx: Float, yPx: Float): PickHit? = nextPickHit

        override fun trimMemory(tier: MemoryTrimTier) {
            val _ = trimmedTiers.add(tier)
        }

        override fun applyDeviceTier(tier: DeviceTier) {
            val _ = appliedTiers.add(tier)
        }

        override fun destroy() {
            destroyCount++
        }
    }

    private val filamentSupportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision =
        { _, backend, _ ->
            BuildStudioPreFlightDecision(
                activeBackend = backend,
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                fallbackReason = null,
            )
        }

    @Test
    fun companionHubMountsDockedViewportInBuildStudioTab() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = Grid.AGNI.key,
                    currentResidentName = "",
                    onConnectAndTeleport = { _, _ -> },
                    initialTab = OfflineHubTab.BUILD_STUDIO,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_studio_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_studio_viewport").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_viewport_controls").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_inspector_pane").assertIsDisplayed()
    }

    @Test
    fun viewportPickingGizmoUndoCameraFramingLightingAndFallbackWorkEndToEnd() {
        val state = OfflineBuildStudioState()
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()
        var showScreen by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                if (showScreen) {
                    OfflineBuildStudioScreen(
                        state = state,
                        host = host,
                        preFlightEvaluator = filamentSupportedPreFlight,
                        rendererFactory = { _, _ ->
                            RecordingBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                        },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        val renderer = createdRenderers.first()
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_split_compact").assertIsDisplayed()

        // Create two prims: camera frames each newly created prim and geometry dirty version increments.
        val createButton = composeRule.onNodeWithTag("offline_build_create_prim_button")
        val _ = createButton.performClick()
        val _ = createButton.performClick()
        composeRule.waitForIdle()

        val prims = state.primsSnapshot()
        assertEquals(2, prims.size)
        val firstPrim = prims[0]
        val secondPrim = prims[1]
        assertTrue("Creating prims must mark geometry dirty", renderer.geometryDirtyCalls >= 2)
        assertEquals(
            "Camera should frame newly created second prim without clamping X at 128",
            secondPrim.position.x,
            renderer.appliedCameras.last().target.x,
            1e-3f,
        )

        // Tap 3D surface to ray-pick firstPrim -> updates selection and highlights matching chip.
        renderer.nextPickHit = PickHit(
            obj = firstPrim,
            distance = 3f,
            worldPoint = firstPrim.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = firstPrim.fullId,
        )
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").performTouchInput {
            click(center)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(firstPrim.localId), state.selectedLocalIds)
        val chip = composeRule.onNodeWithTag("offline_build_prim_chip_${firstPrim.localId}")
        val _ = chip.performScrollTo()
        val _ = chip.assertIsSelected()

        // Focus Selection frames firstPrim; Reset View resets camera.
        val focusButton = composeRule.onNodeWithTag("offline_build_viewport_focus_selection")
        val _ = focusButton.assertHeightIsAtLeast(48.dp)
        val _ = focusButton.performClick()
        composeRule.waitForIdle()
        assertEquals(firstPrim.position.x, renderer.appliedCameras.last().target.x, 1e-3f)

        val resetButton = composeRule.onNodeWithTag("offline_build_viewport_reset_camera")
        val _ = resetButton.assertHeightIsAtLeast(48.dp)
        val _ = resetButton.performClick()
        composeRule.waitForIdle()
        assertEquals(BuildStudioCameraState.DEFAULT_YAW_DEG, renderer.appliedCameras.last().yawDeg, 1e-3f)

        // Lighting preset menu forwards selected preset to renderer.
        val lightingButton = composeRule.onNodeWithTag("offline_build_viewport_lighting_preset")
        val _ = lightingButton.assertHeightIsAtLeast(48.dp)
        val _ = lightingButton.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_viewport_lighting_rim_drama").performClick()
        composeRule.waitForIdle()
        assertEquals(DressingRoomLightingPreset.RIM_DRAMA, renderer.appliedLightingPresets.last())

        // Gizmo drag updates prim transform live and Undo reverts the drag in one step.
        val callbacks = renderer.lastCallbacks
        assertNotNull(callbacks)
        val movedPos = Vec3(firstPrim.position.x + 2.5f, firstPrim.position.y, firstPrim.position.z)
        composeRule.runOnUiThread {
            callbacks!!.onBuildTransformApply(
                listOf(GizmoBuildTransformUpdate(localId = firstPrim.localId, position = movedPos)),
                true,
                mapOf(firstPrim.localId to firstPrim.position),
            )
        }
        composeRule.waitForIdle()
        assertEquals(movedPos.x, state.scene.get(firstPrim.localId)!!.position.x, 1e-4f)
        assertTrue("Gizmo drag must mark transforms dirty", renderer.transformDirtyCalls >= 1)

        val undoButton = composeRule.onNodeWithTag("offline_build_undo_button")
        val _ = undoButton.performScrollTo()
        val _ = undoButton.performClick()
        composeRule.waitForIdle()
        assertEquals(firstPrim.position.x, state.scene.get(firstPrim.localId)!!.position.x, 1e-4f)

        // Normal memory trim forwards to renderer without destroying it.
        composeRule.runOnUiThread {
            host.trimMemory(MemoryTrimTier.NORMAL)
        }
        composeRule.waitForIdle()
        assertTrue(renderer.trimmedTiers.contains(MemoryTrimTier.NORMAL))
        assertEquals(0, renderer.destroyCount)

        // 2D/3D toggle switches cleanly to 2D fallback card and back.
        val toggleMode = composeRule.onNodeWithTag("offline_build_viewport_toggle_mode")
        val _ = toggleMode.assertHeightIsAtLeast(48.dp)
        val _ = toggleMode.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_viewport_fallback_card").assertIsDisplayed()
        assertTrue(renderer.destroyCount >= 1)

        // Toggling back restores 3D surface; disposing screen destroys the active renderer.
        val _ = toggleMode.performClick()
        composeRule.waitForIdle()
        assertEquals(2, createdRenderers.size)
        val secondRenderer = createdRenderers[1]
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()

        composeRule.runOnUiThread {
            showScreen = false
        }
        composeRule.waitForIdle()
        assertEquals(1, secondRenderer.destroyCount)
    }

    @Test
    fun aggressiveHostTrimSwitchesDockedViewportTo2DFallback() {
        val state = OfflineBuildStudioState()
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    preFlightEvaluator = filamentSupportedPreFlight,
                    rendererFactory = { _, _ ->
                        RecordingBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                    },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()

        composeRule.runOnUiThread {
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        }
        composeRule.waitForIdle()

        assertTrue(createdRenderers.first().destroyCount >= 1)
        val _ = composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_viewport_fallback_card").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun expandedWidthRendersSideBySideSplitPaneLayout() {
        val state = OfflineBuildStudioState()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    preFlightEvaluator = filamentSupportedPreFlight,
                    rendererFactory = { _, _ -> RecordingBuildStudioRenderer() },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_inspector_pane").assertIsDisplayed()
    }

    @Test
    fun backendMutationsTriggerExpectedRendererDirtyHooks() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    preFlightEvaluator = filamentSupportedPreFlight,
                    rendererFactory = { _, _ ->
                        RecordingBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                    },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        val renderer = createdRenderers.first()

        // Backend rezPrim marks scene geometry dirty without marking transforms dirty.
        val geoBeforeRez = renderer.geometryDirtyCalls
        val transformBeforeRez = renderer.transformDirtyCalls
        composeRule.runOnUiThread {
            assertTrue(backend.rezPrim(PrimPreset.BOX))
        }
        composeRule.waitForIdle()
        assertEquals(geoBeforeRez + 1, renderer.geometryDirtyCalls)
        assertEquals(transformBeforeRez, renderer.transformDirtyCalls)

        val prim = state.primarySelectedPrim()!!

        // Backend shape edit marks scene geometry dirty only.
        val geoBeforeShape = renderer.geometryDirtyCalls
        val transformBeforeShape = renderer.transformDirtyCalls
        composeRule.runOnUiThread {
            assertTrue(
                backend.updateObjectShape(
                    prim.localId,
                    prim.params.copy(profileHollow = 0.5f),
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(geoBeforeShape + 1, renderer.geometryDirtyCalls)
        assertEquals(transformBeforeShape, renderer.transformDirtyCalls)

        // Backend transform edit marks scene transforms dirty without rebuilding geometry.
        val geoBeforeTransform = renderer.geometryDirtyCalls
        val transformBeforeTransform = renderer.transformDirtyCalls
        composeRule.runOnUiThread {
            assertTrue(
                backend.editObjectTransform(
                    localId = prim.localId,
                    position = Vec3(prim.position.x + 2f, prim.position.y, prim.position.z),
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(geoBeforeTransform, renderer.geometryDirtyCalls)
        assertEquals(transformBeforeTransform + 1, renderer.transformDirtyCalls)

        // Backend metadata-only edit triggers neither geometry nor transform dirty hooks.
        val geoBeforeRename = renderer.geometryDirtyCalls
        val transformBeforeRename = renderer.transformDirtyCalls
        composeRule.runOnUiThread {
            assertTrue(backend.renameObject(prim.localId, "Studio Box", "Renamed"))
        }
        composeRule.waitForIdle()
        assertEquals(geoBeforeRename, renderer.geometryDirtyCalls)
        assertEquals(transformBeforeRename, renderer.transformDirtyCalls)

        // Backend duplicateObject and deleteObject mark scene geometry dirty only.
        val geoBeforeDuplicate = renderer.geometryDirtyCalls
        val transformBeforeDuplicate = renderer.transformDirtyCalls
        composeRule.runOnUiThread {
            assertTrue(backend.duplicateObject(prim.localId))
        }
        composeRule.waitForIdle()
        assertEquals(geoBeforeDuplicate + 1, renderer.geometryDirtyCalls)
        assertEquals(transformBeforeDuplicate, renderer.transformDirtyCalls)

        val duplicatedId = state.primarySelectedPrim()!!.localId
        val geoBeforeDelete = renderer.geometryDirtyCalls
        val transformBeforeDelete = renderer.transformDirtyCalls
        composeRule.runOnUiThread {
            assertTrue(backend.deleteObject(duplicatedId))
        }
        composeRule.waitForIdle()
        assertEquals(geoBeforeDelete + 1, renderer.geometryDirtyCalls)
        assertEquals(transformBeforeDelete, renderer.transformDirtyCalls)
    }
}
