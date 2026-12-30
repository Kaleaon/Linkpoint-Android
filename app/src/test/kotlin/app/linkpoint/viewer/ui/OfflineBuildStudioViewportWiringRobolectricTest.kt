package app.linkpoint.viewer.ui

import android.content.Context
import android.view.TextureView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPermissionsLogic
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
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.StudioRenderSettings
import app.linkpoint.viewer.world.VSyncMode
import app.linkpoint.viewer.world.shared.GizmoBuildTransformUpdate
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val appliedSettings = ArrayList<StudioRenderSettings>()
        val trimmedTiers = ArrayList<MemoryTrimTier>()
        val gpuCacheInvalidations = ArrayList<Triple<Boolean, Boolean, Boolean>>()
        val attachedSurfaces = ArrayList<TextureView>()
        val appliedCameras = ArrayList<BuildStudioCameraState>()
        val appliedLightingPresets = ArrayList<DressingRoomLightingPreset>()
        val configuredGizmos = ArrayList<ViewportGizmoConfig>()
        var geometryDirtyCalls: Int = 0
        var transformDirtyCalls: Int = 0
        var destroyCount: Int = 0
        var lastCallbacks: ViewportGizmoCallbacks? = null

        override fun attach(textureView: TextureView) {
            val _ = attachedSurfaces.add(textureView)
        }

        override fun setPaused(paused: Boolean) = Unit

        override fun updateSettings(settings: StudioRenderSettings) {
            val _ = appliedSettings.add(settings)
        }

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

        override fun invalidateGpuCaches(
            flushTextures: Boolean,
            flushGeometry: Boolean,
            flushMedia: Boolean,
        ) {
            val _ = gpuCacheInvalidations.add(Triple(flushTextures, flushGeometry, flushMedia))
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
        val _ = composeRule.onNodeWithTag("offline_build_outliner_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val row = composeRule.onNodeWithTag("build_linkset_outliner_row_${firstPrim.localId}")
        val _ = row.assertIsSelected()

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
        val toggleMode = composeRule.onNodeWithTag("offline_build_viewport_toggle_mode")
        val _ = toggleMode.assertIsSelected()
        val _ = toggleMode.assertTextContains("3D")
        val initial3dHeight = composeRule.onNodeWithTag("offline_build_studio_viewport").getUnclippedBoundsInRoot().height
        assertTrue(
            "Compact 3D viewport height ($initial3dHeight) must be at least 188.dp",
            initial3dHeight >= 188.dp,
        )

        composeRule.runOnUiThread {
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        }
        composeRule.waitForIdle()

        assertTrue(createdRenderers.first().destroyCount >= 1)
        val _ = composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_viewport_fallback_card").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertDoesNotExist()
        val _ = toggleMode.assertIsNotSelected()
        val _ = toggleMode.assertTextContains("2D")
        val fallbackHeight = composeRule.onNodeWithTag("offline_build_studio_viewport").getUnclippedBoundsInRoot().height
        assertTrue(
            "Compact 2D fallback viewport height ($fallbackHeight) must shrink to 96.dp..160.dp",
            fallbackHeight in 96.dp..160.dp,
        )

        // A single tap on the 2D/3D toggle must restore 3D mode immediately.
        val _ = toggleMode.performClick()
        composeRule.waitForIdle()

        assertEquals(2, createdRenderers.size)
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()
        val _ = toggleMode.assertIsSelected()
        val _ = toggleMode.assertTextContains("3D")
        val restored3dHeight = composeRule.onNodeWithTag("offline_build_studio_viewport").getUnclippedBoundsInRoot().height
        assertTrue(
            "Restored compact 3D viewport height ($restored3dHeight) must return to at least 188.dp",
            restored3dHeight >= 188.dp,
        )
    }

    @Test
    fun rendererSetupFailureSyncsDockedViewportTo2DFallbackAndRecoversOnSingleTap() {
        val state = OfflineBuildStudioState()
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()
        var factoryAttempts = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(
                    state = state,
                    host = host,
                    preFlightEvaluator = filamentSupportedPreFlight,
                    rendererFactory = { _, _ ->
                        factoryAttempts++
                        if (factoryAttempts <= 2) {
                            throw IllegalStateException("Simulated Filament init failure #$factoryAttempts")
                        }
                        RecordingBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                    },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals("Initial setup failure must not trigger a recomposition retry loop", 1, factoryAttempts)
        assertEquals(0, createdRenderers.size)
        val _ = composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_viewport_fallback_card").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertDoesNotExist()
        val toggleMode = composeRule.onNodeWithTag("offline_build_viewport_toggle_mode")
        val _ = toggleMode.assertIsNotSelected()
        val _ = toggleMode.assertTextContains("2D")
        val fallbackHeight = composeRule.onNodeWithTag("offline_build_studio_viewport").getUnclippedBoundsInRoot().height
        assertTrue(
            "Compact 2D fallback viewport height ($fallbackHeight) must shrink to 96.dp..160.dp",
            fallbackHeight in 96.dp..160.dp,
        )

        // First retry throws again: stays synced in 2D without looping.
        val _ = toggleMode.performClick()
        composeRule.waitForIdle()
        assertEquals("Repeated setup failure must not trigger a recomposition retry loop", 2, factoryAttempts)
        assertEquals(0, createdRenderers.size)
        val _ = composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
        val _ = toggleMode.assertIsNotSelected()
        val _ = toggleMode.assertTextContains("2D")

        // Second retry succeeds on a single tap and restores 3D mode and height.
        val _ = toggleMode.performClick()
        composeRule.waitForIdle()
        assertEquals(3, factoryAttempts)
        assertEquals(1, createdRenderers.size)
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()
        val _ = toggleMode.assertIsSelected()
        val _ = toggleMode.assertTextContains("3D")
        val restored3dHeight = composeRule.onNodeWithTag("offline_build_studio_viewport").getUnclippedBoundsInRoot().height
        assertTrue(
            "Restored compact 3D viewport height ($restored3dHeight) must return to at least 188.dp",
            restored3dHeight >= 188.dp,
        )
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
    fun resolveOfflineBuildStudioSplitModePrioritizesFoldablePosturesOverFlatWidth() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 290, top = 0, right = 310, bottom = 800),
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        assertEquals(SplitCockpitMode.NONE, resolveOfflineBuildStudioSplitMode(411f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.NONE, resolveOfflineBuildStudioSplitMode(599.9f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveOfflineBuildStudioSplitMode(600f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveOfflineBuildStudioSplitMode(840f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.BOOK, resolveOfflineBuildStudioSplitMode(411f, bookPosture))
        assertEquals(SplitCockpitMode.BOOK, resolveOfflineBuildStudioSplitMode(840f, bookPosture))
        assertEquals(SplitCockpitMode.TABLETOP, resolveOfflineBuildStudioSplitMode(411f, tabletopPosture))
        assertEquals(SplitCockpitMode.TABLETOP, resolveOfflineBuildStudioSplitMode(840f, tabletopPosture))
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun bookPosturePlacesViewportAndInspectorOnOppositeSidesOfHingeSpacer() {
        val state = OfflineBuildStudioState()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 768),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    OfflineBuildStudioScreen(
                        state = state,
                        host = host,
                        preFlightEvaluator = filamentSupportedPreFlight,
                        rendererFactory = { _, _ -> RecordingBuildStudioRenderer() },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()

        val viewportBounds = composeRule.onNodeWithTag("offline_build_studio_viewport").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("offline_build_inspector_pane").getUnclippedBoundsInRoot()

        assertTrue(
            "Viewport right (${viewportBounds.right}) must stay left of hinge (${hingeBounds.left})",
            viewportBounds.right <= hingeBounds.left + 1.dp,
        )
        assertTrue(
            "Inspector left (${inspectorBounds.left}) must stay right of hinge (${hingeBounds.right})",
            inspectorBounds.left >= hingeBounds.right - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun tabletopPostureUnderCompanionHubTabBarPlacesViewportAboveHingeAndInspectorBelow() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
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
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_hub_tabs").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()

        val screenBounds = composeRule.onNodeWithTag("offline_build_studio_screen").getUnclippedBoundsInRoot()
        val viewportBounds = composeRule.onNodeWithTag("offline_build_studio_viewport").getUnclippedBoundsInRoot()
        val hingeBounds = composeRule.onNodeWithTag("posture_hinge_spacer").getUnclippedBoundsInRoot()
        val inspectorBounds = composeRule.onNodeWithTag("offline_build_inspector_pane").getUnclippedBoundsInRoot()

        assertTrue(
            "Build Studio must be offset below hub tab bar (top=${screenBounds.top})",
            screenBounds.top > 0.dp,
        )
        assertEquals(
            "Hinge spacer must align to window-relative hinge top despite hub tab bar offset",
            390f,
            hingeBounds.top.value,
            2f,
        )
        assertTrue(
            "Viewport bottom (${viewportBounds.bottom}) must stay above hinge (${hingeBounds.top})",
            viewportBounds.bottom <= hingeBounds.top + 1.dp,
        )
        assertTrue(
            "Inspector top (${inspectorBounds.top}) must stay below hinge (${hingeBounds.bottom})",
            inspectorBounds.top >= hingeBounds.bottom - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun postureAndWidthTransitionsPreserveRendererInstanceInspectorScrollAndInputFocus() {
        val state = OfflineBuildStudioState()
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()
        var containerWidthDp by mutableStateOf(420.dp)
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    Box(
                        modifier = Modifier
                            .width(containerWidthDp)
                            .fillMaxHeight(),
                    ) {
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
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        val renderer = createdRenderers.first()
        assertEquals(0, renderer.destroyCount)
        val _ = composeRule.onNodeWithTag("offline_build_split_compact").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())

        // Create a prim, scroll inspector to Position X input, focus it, and type a value.
        val _ = composeRule.onNodeWithTag("offline_build_create_prim_button").performClick()
        composeRule.waitForIdle()
        val posXInput = composeRule.onNodeWithTag("build_pos_x")
        val _ = posXInput.performScrollTo()
        val _ = posXInput.performClick()
        posXInput.performTextReplacement("42.5")
        composeRule.waitForIdle()
        val _ = posXInput.assertIsFocused()
        val _ = posXInput.assertTextContains("42.5")
        val initialInspectorBounds = composeRule.onNodeWithTag("offline_build_inspector_pane").getUnclippedBoundsInRoot()
        val initialHeaderBounds = composeRule.onNodeWithTag("offline_build_prim_count").getUnclippedBoundsInRoot()
        assertTrue(
            "Inspector should be scrolled down before transitions (headerTop=${initialHeaderBounds.top}, inspectorTop=${initialInspectorBounds.top})",
            initialHeaderBounds.top < initialInspectorBounds.top,
        )

        // 1. Compact flat (<600dp) -> Wide flat (840dp)
        composeRule.runOnIdle {
            containerWidthDp = 840.dp
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertEquals(1, createdRenderers.size)
        assertEquals(0, renderer.destroyCount)
        val _ = composeRule.onNodeWithTag("build_pos_x").assertIsFocused()
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("42.5")

        // 2. Wide flat -> BOOK posture
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 768),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        assertEquals(1, createdRenderers.size)
        assertEquals(0, renderer.destroyCount)
        val _ = composeRule.onNodeWithTag("build_pos_x").assertIsFocused()
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("42.5")

        // 3. BOOK -> TABLETOP posture
        composeRule.runOnIdle {
            posture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(left = 0, top = 372, right = 840, bottom = 396),
                isSeparating = true,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        assertEquals(1, createdRenderers.size)
        assertEquals(0, renderer.destroyCount)
        val _ = composeRule.onNodeWithTag("build_pos_x").assertIsFocused()
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("42.5")

        // 4. TABLETOP -> Compact flat (<600dp)
        composeRule.runOnIdle {
            containerWidthDp = 420.dp
            posture = WindowPostureState.FLAT
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("offline_build_split_compact").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
        assertEquals(1, createdRenderers.size)
        assertEquals(0, renderer.destroyCount)
        val _ = composeRule.onNodeWithTag("build_pos_x").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_pos_x").assertIsFocused()
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("42.5")
        val restoredInspectorBounds = composeRule.onNodeWithTag("offline_build_inspector_pane").getUnclippedBoundsInRoot()
        val restoredHeaderBounds = composeRule.onNodeWithTag("offline_build_prim_count").getUnclippedBoundsInRoot()
        assertTrue(
            "Inspector scroll position must not reset to top after round-trip transitions " +
                "(headerTop=${restoredHeaderBounds.top}, inspectorTop=${restoredInspectorBounds.top})",
            restoredHeaderBounds.top < restoredInspectorBounds.top,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun postureAndWidthTransitionsPreserveTextureRepeatInputFocusAndText() {
        val state = OfflineBuildStudioState()
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()
        var containerWidthDp by mutableStateOf(420.dp)
        var posture by mutableStateOf(WindowPostureState.FLAT)

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides posture) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    Box(
                        modifier = Modifier
                            .width(containerWidthDp)
                            .fillMaxHeight(),
                    ) {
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
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        val renderer = createdRenderers.first()
        assertEquals(0, renderer.destroyCount)

        // Create a prim and switch to the Texture tab.
        val _ = composeRule.onNodeWithTag("offline_build_create_prim_button").performClick()
        composeRule.waitForIdle()
        val textureTab = composeRule.onNodeWithTag("offline_build_tab_texture")
        val _ = textureTab.performScrollTo()
        val _ = textureTab.performClick()
        composeRule.waitForIdle()

        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 408, top = 0, right = 432, bottom = 768),
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 372, right = 840, bottom = 396),
            isSeparating = true,
        )

        fun assertFieldFocusAcrossTransitions(
            focusedTag: String,
            unfocusedTag: String,
            enteredValue: String,
        ) {
            val targetField = composeRule.onNodeWithTag(focusedTag)
            val _ = targetField.performScrollTo()
            val _ = targetField.performClick()
            targetField.performTextReplacement(enteredValue)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(focusedTag).assertIsFocused()
            val _ = composeRule.onNodeWithTag(focusedTag).assertTextContains(enteredValue)
            val _ = composeRule.onNodeWithTag(unfocusedTag).assertIsNotFocused()

            // 1. Compact flat (<600dp) -> Wide flat (840dp)
            composeRule.runOnIdle {
                containerWidthDp = 840.dp
                posture = WindowPostureState.FLAT
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
            assertEquals(1, createdRenderers.size)
            assertEquals(0, renderer.destroyCount)
            val _ = composeRule.onNodeWithTag(focusedTag).assertIsFocused()
            val _ = composeRule.onNodeWithTag(focusedTag).assertTextContains(enteredValue)
            val _ = composeRule.onNodeWithTag(unfocusedTag).assertIsNotFocused()

            // 2. Wide flat -> BOOK posture
            composeRule.runOnIdle {
                posture = bookPosture
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
            assertEquals(1, createdRenderers.size)
            assertEquals(0, renderer.destroyCount)
            val _ = composeRule.onNodeWithTag(focusedTag).assertIsFocused()
            val _ = composeRule.onNodeWithTag(focusedTag).assertTextContains(enteredValue)
            val _ = composeRule.onNodeWithTag(unfocusedTag).assertIsNotFocused()

            // 3. BOOK -> TABLETOP posture (crosses AdaptiveContentActionRow compact/wide breakpoint)
            composeRule.runOnIdle {
                posture = tabletopPosture
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_build_split_expanded").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
            assertEquals(1, createdRenderers.size)
            assertEquals(0, renderer.destroyCount)
            val _ = composeRule.onNodeWithTag(focusedTag).assertIsFocused()
            val _ = composeRule.onNodeWithTag(focusedTag).assertTextContains(enteredValue)
            val _ = composeRule.onNodeWithTag(unfocusedTag).assertIsNotFocused()

            // 4. TABLETOP -> Compact flat (<600dp) (crosses back to compact layout)
            composeRule.runOnIdle {
                containerWidthDp = 420.dp
                posture = WindowPostureState.FLAT
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("offline_build_split_compact").assertIsDisplayed()
            assertTrue(composeRule.onAllNodesWithTag("posture_hinge_spacer").fetchSemanticsNodes().isEmpty())
            assertEquals(1, createdRenderers.size)
            assertEquals(0, renderer.destroyCount)
            val _ = composeRule.onNodeWithTag(focusedTag).assertIsFocused()
            val _ = composeRule.onNodeWithTag(focusedTag).assertTextContains(enteredValue)
            val _ = composeRule.onNodeWithTag(unfocusedTag).assertIsNotFocused()
        }

        // Exercise Repeat U first, then Repeat V, verifying no accidental focus transfer.
        assertFieldFocusAcrossTransitions(
            focusedTag = "build_repeat_u",
            unfocusedTag = "build_repeat_v",
            enteredValue = "2.5",
        )
        assertFieldFocusAcrossTransitions(
            focusedTag = "build_repeat_v",
            unfocusedTag = "build_repeat_u",
            enteredValue = "3.75",
        )
        val _ = composeRule.onNodeWithTag("build_repeat_u").assertTextContains("2.5")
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

    @Test
    fun togglingFilamentApiPreferenceAttachesDistinctSurfaceView() {
        val state = OfflineBuildStudioState()
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()
        val previousApi = host.filamentGraphicsApi.value
        val previousBackend = host.renderEngineBackend.value
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT
        host.filamentGraphicsApi.value = FilamentGraphicsApi.VULKAN

        val apiAwarePreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision =
            { _, backend, apiPref ->
                BuildStudioPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = if (apiPref == FilamentGraphicsApi.VULKAN) {
                        FilamentBackendApi.VULKAN
                    } else {
                        FilamentBackendApi.OPENGL_ES
                    },
                    fallbackReason = null,
                )
            }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    OfflineBuildStudioScreen(
                        state = state,
                        host = host,
                        preFlightEvaluator = apiAwarePreFlight,
                        rendererFactory = { _, _ ->
                            RecordingBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                        },
                    )
                }
            }

            composeRule.waitForIdle()
            assertEquals(1, createdRenderers.size)
            assertTrue(
                "Initial renderer must attach to a TextureView",
                createdRenderers[0].attachedSurfaces.isNotEmpty(),
            )
            val firstSurface = createdRenderers[0].attachedSurfaces.last()

            composeRule.runOnUiThread {
                host.filamentGraphicsApi.value = FilamentGraphicsApi.OPENGL_ES
            }
            composeRule.waitForIdle()

            assertEquals(2, createdRenderers.size)
            assertEquals(1, createdRenderers[0].destroyCount)
            assertTrue(
                "Recreated renderer must attach to a TextureView",
                createdRenderers[1].attachedSurfaces.isNotEmpty(),
            )
            val secondSurface = createdRenderers[1].attachedSurfaces.last()
            assertNotSame(
                "Toggling filamentApiPreference must allocate a fresh TextureView for the recreated renderer",
                firstSurface,
                secondSurface,
            )
        } finally {
            host.filamentGraphicsApi.value = previousApi
            host.renderEngineBackend.value = previousBackend
        }
    }

    @Test
    fun editLinkedMultiSelectAndLockStatusWireIntoGizmoConfigPickingAndTransformGuards() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val child = state.createPrim(position = Vec3(102f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        val root = state.createPrim(position = Vec3(100f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        val solo = state.createPrim(position = Vec3(106f, 100f, 30f), scale = Vec3(1f, 1f, 1f))
        assertTrue(backend.linkObjects(listOf(child.localId, root.localId)) {})
        state.selectPrim(root.localId)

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
        val renderer = createdRenderers.first()
        val editLinkedToggle = composeRule.onNodeWithTag("offline_build_edit_linked_toggle")
        val multiSelectToggle = composeRule.onNodeWithTag("offline_build_multi_select_toggle")
        val _ = editLinkedToggle.performScrollTo()
        val _ = editLinkedToggle.assertIsDisplayed()
        val _ = editLinkedToggle.assertHeightIsAtLeast(48.dp)
        val _ = editLinkedToggle.assertIsOff()
        val _ = multiSelectToggle.performScrollTo()
        val _ = multiSelectToggle.assertIsDisplayed()
        val _ = multiSelectToggle.assertHeightIsAtLeast(48.dp)
        val _ = multiSelectToggle.assertIsOff()

        // Default gizmo config has unlocked, non-edit-linked, non-multi-select state.
        assertFalse(renderer.configuredGizmos.last().isObjectLocked)
        assertFalse(renderer.configuredGizmos.last().buildEditLinkedMode)
        assertFalse(renderer.configuredGizmos.last().buildMultiSelectMode)

        // With Edit Linked off, tapping child in viewport promotes selection to linkset root.
        val linkedChild = state.scene.get(child.localId)!!
        renderer.nextPickHit = PickHit(
            obj = linkedChild,
            distance = 3f,
            worldPoint = Vec3(102f, 100f, 30f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = linkedChild.fullId,
        )
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(listOf(root.localId), state.selectedLocalIds)

        // Enabling Edit Linked updates gizmoConfig and allows picking the child prim directly.
        val _ = editLinkedToggle.performScrollTo()
        val _ = editLinkedToggle.performClick()
        composeRule.waitForIdle()
        val _ = editLinkedToggle.assertIsOn()
        val _ = multiSelectToggle.assertIsOff()
        assertTrue(renderer.configuredGizmos.last().buildEditLinkedMode)
        assertFalse(renderer.configuredGizmos.last().buildMultiSelectMode)

        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(listOf(child.localId), state.selectedLocalIds)

        // Enabling Multi-Select turns Edit Linked off, promotes child to root, and toggles roots on pick.
        val _ = multiSelectToggle.performScrollTo()
        val _ = multiSelectToggle.performClick()
        composeRule.waitForIdle()
        val _ = multiSelectToggle.assertIsOn()
        val _ = editLinkedToggle.assertIsOff()
        assertFalse(renderer.configuredGizmos.last().buildEditLinkedMode)
        assertTrue(renderer.configuredGizmos.last().buildMultiSelectMode)
        assertEquals(listOf(root.localId), state.selectedLocalIds)

        val liveSolo = state.scene.get(solo.localId)!!
        renderer.nextPickHit = PickHit(
            obj = liveSolo,
            distance = 3f,
            worldPoint = liveSolo.position,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = liveSolo.fullId,
        )
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(listOf(root.localId, solo.localId), state.selectedLocalIds)

        // Locking a selected prim immediately updates ViewportGizmoConfig.isObjectLocked without changing selection.
        val lockedOwnerMask = ObjectPermissionsLogic.computeLockOwnerMask(
            ownerMask = InventoryPermissions.PERM_ALL,
            baseMask = InventoryPermissions.PERM_ALL,
            locked = true,
        )
        composeRule.runOnUiThread {
            assertTrue(
                backend.setObjectPermissionMask(
                    localId = root.localId,
                    field = ObjectPermissionsLogic.FIELD_OWNER,
                    newMask = lockedOwnerMask,
                    previousMask = InventoryPermissions.PERM_ALL,
                ),
            )
        }
        composeRule.waitForIdle()
        assertTrue(
            "Locking a selected prim must immediately set ViewportGizmoConfig.isObjectLocked = true",
            renderer.configuredGizmos.last().isObjectLocked,
        )

        // Gizmo transform callback for the locked root is blocked and leaves position and undo history unchanged.
        val rootPosBefore = state.scene.get(root.localId)!!.position
        val undoIdBefore = state.nextUndoEntry!!.id
        composeRule.runOnUiThread {
            renderer.lastCallbacks!!.onBuildTransformApply(
                listOf(GizmoBuildTransformUpdate(localId = root.localId, position = Vec3(140f, 100f, 30f))),
                true,
                mapOf(root.localId to rootPosBefore),
            )
        }
        composeRule.waitForIdle()
        assertEquals(rootPosBefore, state.scene.get(root.localId)!!.position)
        assertEquals(undoIdBefore, state.nextUndoEntry!!.id)

        // Unlocking restores ViewportGizmoConfig.isObjectLocked = false on the next recomposition.
        composeRule.runOnUiThread {
            assertTrue(
                backend.setObjectPermissionMask(
                    localId = root.localId,
                    field = ObjectPermissionsLogic.FIELD_OWNER,
                    newMask = InventoryPermissions.PERM_ALL,
                    previousMask = lockedOwnerMask,
                ),
            )
        }
        composeRule.waitForIdle()
        assertFalse(
            "Unlocking the selected prim must immediately clear ViewportGizmoConfig.isObjectLocked",
            renderer.configuredGizmos.last().isObjectLocked,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun imeHeightShrinkDoesNotFlipCompactScrollAndStructuralCompactTogglePreservesRendererAndFocus() {
        val state = OfflineBuildStudioState()
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()
        var containerHeightDp by mutableStateOf(768.dp)
        var windowLayoutClass by mutableStateOf(
            WindowLayoutClass(
                widthDp = 420f,
                heightDp = 768f,
                posture = WindowPostureState.FLAT,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowPosture provides WindowPostureState.FLAT,
                LocalWindowLayoutClass provides windowLayoutClass,
            ) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    Box(
                        modifier = Modifier
                            .width(420.dp)
                            .height(containerHeightDp),
                    ) {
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
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        val renderer = createdRenderers.first()
        assertEquals(0, renderer.destroyCount)

        // Open parcel budget controls and focus the custom budget ThemedTextField (.preserveBuildStudioFocus()).
        val budgetToggle = composeRule.onNodeWithTag("offline_build_budget_toggle")
        val _ = budgetToggle.performScrollTo()
        val _ = budgetToggle.performClick()
        composeRule.waitForIdle()

        val customBudgetInput = composeRule.onNodeWithTag("offline_build_budget_custom_input")
        val _ = customBudgetInput.performScrollTo()
        val _ = customBudgetInput.performClick()
        customBudgetInput.performTextReplacement("512")
        composeRule.waitForIdle()
        val _ = customBudgetInput.assertIsFocused()
        val _ = customBudgetInput.assertTextContains("512")

        // Before IME shrink, FoldableTwoPaneScaffold is active so inspectorPane owns vertical scroll.
        assertTrue(
            "Inspector pane should own vertical scroll when structural height >= 440dp",
            hasScrollAction().matches(composeRule.onNodeWithTag("offline_build_inspector_pane").fetchSemanticsNode()),
        )

        // 1. Simulate soft keyboard opening: live container height shrinks below 440dp while structural window height stays 768dp.
        composeRule.runOnIdle {
            containerHeightDp = 320.dp
        }
        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        assertEquals(0, renderer.destroyCount)
        assertTrue(
            "IME container shrink must not flip useUnifiedCompactScroll when structural height >= 440dp",
            hasScrollAction().matches(composeRule.onNodeWithTag("offline_build_inspector_pane").fetchSemanticsNode()),
        )
        val _ = composeRule.onNodeWithTag("offline_build_budget_custom_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("offline_build_budget_custom_input").assertTextContains("512")

        // 2. Genuine structural compact-height transition (< 440dp) toggles useUnifiedCompactScroll = true.
        composeRule.runOnIdle {
            windowLayoutClass = WindowLayoutClass(
                widthDp = 420f,
                heightDp = 400f,
                posture = WindowPostureState.FLAT,
            )
        }
        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        assertEquals(0, renderer.destroyCount)
        assertFalse(
            "Inspector pane should delegate scroll to unified compact Column when structural height < 440dp",
            hasScrollAction().matches(composeRule.onNodeWithTag("offline_build_inspector_pane").fetchSemanticsNode()),
        )
        val _ = composeRule.onNodeWithTag("offline_build_budget_custom_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("offline_build_budget_custom_input").assertTextContains("512")

        // 3. Structural height expands back >= 440dp: toggles useUnifiedCompactScroll = false while preserving renderer & focus.
        composeRule.runOnIdle {
            containerHeightDp = 768.dp
            windowLayoutClass = WindowLayoutClass(
                widthDp = 420f,
                heightDp = 768f,
                posture = WindowPostureState.FLAT,
            )
        }
        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        assertEquals(0, renderer.destroyCount)
        assertTrue(
            "Inspector pane should re-own vertical scroll when structural height returns >= 440dp",
            hasScrollAction().matches(composeRule.onNodeWithTag("offline_build_inspector_pane").fetchSemanticsNode()),
        )
        val _ = composeRule.onNodeWithTag("offline_build_budget_custom_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("offline_build_budget_custom_input").assertTextContains("512")
    }

    @Test
    fun liveGizmoDragUpdatesObjectTabInPlaceWithoutRedundantViewportEffectsAndRecoversOnCancel() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim(position = Vec3(128f, 128f, 25f), scale = Vec3(0.5f, 0.5f, 0.5f))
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
        val callbacks = renderer.lastCallbacks
        assertNotNull(callbacks)

        // Open the Object tab so BuildStudioTransformFields are active and visible.
        val objectTab = composeRule.onNodeWithTag("offline_build_tab_object")
        val _ = objectTab.performScrollTo()
        val _ = objectTab.performClick()
        composeRule.waitForIdle()

        val posXNode = composeRule.onNodeWithTag("build_pos_x")
        val _ = posXNode.performScrollTo()
        val _ = posXNode.assertTextContains("128.000")

        val revisionBefore = state.revision
        val transformVersionBefore = state.sceneTransformVersion
        val configuredGizmosBefore = renderer.configuredGizmos.size
        val transformDirtyBefore = renderer.transformDirtyCalls
        val undoIdBefore = state.nextUndoEntry!!.id

        // Non-final drag updates Object tab transform fields in place without bumping revision or re-running viewport effects.
        composeRule.runOnUiThread {
            callbacks!!.onBuildTransformApply(
                listOf(
                    GizmoBuildTransformUpdate(
                        localId = prim.localId,
                        position = Vec3(132.5f, 128f, 25f),
                        scale = Vec3(1.25f, 0.5f, 0.5f),
                    ),
                ),
                false,
                mapOf(prim.localId to prim.position),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("132.500")
        val _ = composeRule.onNodeWithTag("build_size_x").assertTextContains("1.250")
        assertEquals("Non-final drag must not increment state.revision", revisionBefore, state.revision)
        assertEquals(
            "Non-final drag must not increment state.sceneTransformVersion",
            transformVersionBefore,
            state.sceneTransformVersion,
        )
        assertEquals(
            "Non-final drag must not re-run configureGizmo",
            configuredGizmosBefore,
            renderer.configuredGizmos.size,
        )
        assertEquals(
            "Non-final drag must not trigger redundant markSceneTransformsDirty LaunchedEffect",
            transformDirtyBefore,
            renderer.transformDirtyCalls,
        )
        assertEquals(undoIdBefore, state.nextUndoEntry!!.id)

        // Cancelling the gesture reverts Object tab numeric fields cleanly without bumping revision or undo history.
        composeRule.runOnUiThread {
            callbacks!!.onBuildTransformCancel()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("128.000")
        val _ = composeRule.onNodeWithTag("build_size_x").assertTextContains("0.500")
        assertEquals(revisionBefore, state.revision)
        assertEquals(transformVersionBefore, state.sceneTransformVersion)
        assertEquals(configuredGizmosBefore, renderer.configuredGizmos.size)
        assertEquals(undoIdBefore, state.nextUndoEntry!!.id)

        // Final release commits once, increments sceneTransformVersion without reconfiguring gizmo, and supports single-step undo.
        composeRule.runOnUiThread {
            callbacks!!.onBuildTransformApply(
                listOf(
                    GizmoBuildTransformUpdate(
                        localId = prim.localId,
                        position = Vec3(135.25f, 128f, 25f),
                    ),
                ),
                true,
                mapOf(prim.localId to prim.position),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("135.250")
        assertEquals(revisionBefore + 1L, state.revision)
        assertEquals(transformVersionBefore + 1, state.sceneTransformVersion)
        assertEquals(transformDirtyBefore + 1, renderer.transformDirtyCalls)
        assertEquals(
            "Final release must not re-run configureGizmo when gizmo config did not change",
            configuredGizmosBefore,
            renderer.configuredGizmos.size,
        )

        composeRule.runOnUiThread {
            val _ = state.undo()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_pos_x").assertTextContains("128.000")
    }

    @Test
    fun powerAndFramePacingSettingsPropagateLiveToBuildStudioRendererWithoutRecreation() {
        val originalBatterySaver = host.batterySaverEnabled.value
        val originalFrameRateCap = host.frameRateCap.value
        val originalVsyncMode = host.vsyncMode.value
        val state = OfflineBuildStudioState()
        val createdRenderers = ArrayList<RecordingBuildStudioRenderer>()

        try {
            host.batterySaverEnabled.value = true
            host.setFrameRateCap(FrameRateCap.FPS_45)
            host.vsyncMode.value = VSyncMode.STRICT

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
            val renderer = createdRenderers.single()
            assertEquals(
                StudioRenderSettings(
                    batterySaverEnabled = true,
                    frameRateCap = FrameRateCap.FPS_45,
                    vsyncMode = VSyncMode.STRICT,
                ),
                renderer.appliedSettings.last(),
            )

            host.batterySaverEnabled.value = false
            host.setFrameRateCap(FrameRateCap.FPS_24)
            host.vsyncMode.value = VSyncMode.LOW_LATENCY
            composeRule.waitForIdle()

            assertEquals("Settings updates must not recreate Build Studio renderer", 1, createdRenderers.size)
            assertEquals(
                StudioRenderSettings(
                    batterySaverEnabled = false,
                    frameRateCap = FrameRateCap.FPS_24,
                    vsyncMode = VSyncMode.LOW_LATENCY,
                ),
                renderer.appliedSettings.last(),
            )
        } finally {
            host.batterySaverEnabled.value = originalBatterySaver
            host.setFrameRateCap(originalFrameRateCap)
            host.vsyncMode.value = originalVsyncMode
        }
    }
}
