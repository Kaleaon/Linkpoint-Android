package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.view.SurfaceView
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.BuildStudioPreFlightDecision
import app.linkpoint.viewer.world.BuildStudioViewportRenderer
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.OfflineBuildStudioSession
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineBuildStudioViewportRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeBuildStudioRenderer : BuildStudioViewportRenderer {
        override val gizmoState: StateFlow<ProjectedGizmoState> = MutableStateFlow(ProjectedGizmoState())
        val appliedTiers = ArrayList<DeviceTier>()
        val trimmedTiers = ArrayList<MemoryTrimTier>()
        val attachedSurfaces = ArrayList<SurfaceView>()
        var destroyCount: Int = 0
            private set

        override fun attach(surfaceView: SurfaceView) {
            val _ = attachedSurfaces.add(surfaceView)
        }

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

        override fun trimMemory(tier: MemoryTrimTier) {
            val _ = trimmedTiers.add(tier)
        }

        override fun invalidateGpuCaches(
            flushTextures: Boolean,
            flushGeometry: Boolean,
            flushMedia: Boolean,
        ) = Unit

        override fun applyDeviceTier(tier: DeviceTier) {
            val _ = appliedTiers.add(tier)
        }

        override fun destroy() {
            destroyCount++
        }
    }

    @Test
    fun deviceTierChangeCallsApplyDeviceTierInPlaceWithoutEngineTeardown() {
        val session = OfflineBuildStudioSession()
        val budget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        val createdRenderers = ArrayList<FakeBuildStudioRenderer>()
        var currentTier by mutableStateOf(DeviceTier.STANDARD)

        val preFlightEvaluator: (Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision =
            { _, backend, _ ->
                BuildStudioPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    fallbackReason = null,
                )
            }
        val rendererFactory: (Context, BuildStudioPreFlightDecision) -> BuildStudioViewportRenderer = { _, _ ->
            FakeBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineBuildStudioViewport(
                    session = session,
                    deviceTier = currentTier,
                    memoryBudgetProfile = budget,
                    cameraState = BuildStudioCameraState.reset(),
                    onCameraChange = {},
                    gizmoConfig = ViewportGizmoConfig(),
                    gizmoCallbacks = ViewportGizmoCallbacks(),
                    onGizmoModeChange = {},
                    onGizmoCoordFrameToggle = {},
                    onGizmoSnapToggle = {},
                    onPickHit = {},
                    viewportContentDescription = "Build Studio 3D viewport",
                    preFlightEvaluator = preFlightEvaluator,
                    rendererFactory = rendererFactory,
                    fallbackContent = { Text("2D fallback", modifier = Modifier.testTag("fallback_marker")) },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        assertEquals(0, createdRenderers.first().destroyCount)
        assertEquals(listOf(DeviceTier.STANDARD), createdRenderers.first().appliedTiers)
        composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()

        composeRule.runOnUiThread {
            currentTier = DeviceTier.CONSTRAINED
        }
        composeRule.waitForIdle()

        assertEquals("Downgrading deviceTier must not recreate the renderer", 1, createdRenderers.size)
        assertEquals("Downgrading deviceTier must not trigger DisposableEffect teardown", 0, createdRenderers.first().destroyCount)
        assertEquals(listOf(DeviceTier.STANDARD, DeviceTier.CONSTRAINED), createdRenderers.first().appliedTiers)
        composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()
    }

    @Test
    fun hostMemoryTrimsForwardNormalTrimAndSwitchToFallbackOnAggressiveTrimWithoutClobberingPrimaryEngine() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("build_studio_trim_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)

        val primaryEngineTrims = ArrayList<MemoryTrimTier>()
        val primaryEngine = object : FakeWorldRenderEngine(RenderEngineBackend.FILAMENT) {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = primaryEngineTrims.add(tier)
            }
        }
        host.registerActiveRenderEngine(primaryEngine)

        val session = OfflineBuildStudioSession()
        val budget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        val createdRenderers = ArrayList<FakeBuildStudioRenderer>()

        val preFlightEvaluator: (Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision =
            { _, backend, _ ->
                BuildStudioPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                    fallbackReason = null,
                )
            }
        val rendererFactory: (Context, BuildStudioPreFlightDecision) -> BuildStudioViewportRenderer = { _, _ ->
            FakeBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
        }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineBuildStudioViewport(
                        session = session,
                        deviceTier = DeviceTier.STANDARD,
                        memoryBudgetProfile = budget,
                        cameraState = BuildStudioCameraState.reset(),
                        onCameraChange = {},
                        gizmoConfig = ViewportGizmoConfig(),
                        gizmoCallbacks = ViewportGizmoCallbacks(),
                        onGizmoModeChange = {},
                        onGizmoCoordFrameToggle = {},
                        onGizmoSnapToggle = {},
                        onPickHit = {},
                        viewportContentDescription = "Build Studio 3D viewport",
                        trimEventFlow = host.buildStudioTrimEvent,
                        registerAsActiveEngine = host::registerActiveRenderEngine,
                        unregisterAsActiveEngine = host::unregisterActiveRenderEngine,
                        preFlightEvaluator = preFlightEvaluator,
                        rendererFactory = rendererFactory,
                        fallbackContent = { Text("2D fallback", modifier = Modifier.testTag("fallback_marker")) },
                    )
                }
            }

            composeRule.waitForIdle()
            assertEquals(1, createdRenderers.size)
            val renderer = createdRenderers.first()
            composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()
            assertSame(
                "ViewerHost.currentActiveWorldRenderEngine must still resolve primaryEngine while Build Studio viewport is registered",
                primaryEngine,
                host.currentActiveWorldRenderEngine(),
            )

            composeRule.runOnUiThread {
                host.trimMemory(MemoryTrimTier.NORMAL)
            }
            composeRule.waitForIdle()

            assertEquals(listOf(MemoryTrimTier.NORMAL), renderer.trimmedTiers)
            assertEquals(0, renderer.destroyCount)
            assertEquals(listOf(MemoryTrimTier.NORMAL), primaryEngineTrims)
            composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()

            composeRule.runOnUiThread {
                host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            }
            composeRule.waitForIdle()

            assertTrue("Aggressive trim must destroy Build Studio renderer", renderer.destroyCount >= 1)
            assertEquals(listOf(MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE), primaryEngineTrims)
            composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
            composeRule.onNodeWithTag("fallback_marker").assertIsDisplayed()
            composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertDoesNotExist()

            // After Build Studio viewport disposes and unregisters, primaryEngine must still receive trims.
            val rendererTrimsAfterDispose = renderer.trimmedTiers.toList()
            composeRule.runOnUiThread {
                host.trimMemory(MemoryTrimTier.MODERATE)
            }
            composeRule.waitForIdle()

            assertEquals(
                listOf(MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE, MemoryTrimTier.MODERATE),
                primaryEngineTrims,
            )
            assertEquals(
                "Disposed Build Studio renderer must not receive trims after unregistration",
                rendererTrimsAfterDispose,
                renderer.trimmedTiers,
            )
            assertSame(primaryEngine, host.currentActiveWorldRenderEngine())
        } finally {
            host.unregisterActiveRenderEngine(primaryEngine)
        }
    }

    @Test
    fun backendAndApiPreferenceChangesRebuildViewportCleanly() {
        val session = OfflineBuildStudioSession()
        val budget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        val createdRenderers = ArrayList<Pair<FilamentBackendApi, FakeBuildStudioRenderer>>()
        var requestedBackend by mutableStateOf(RenderEngineBackend.FILAMENT)
        var apiPreference by mutableStateOf(FilamentGraphicsApi.VULKAN)

        val preFlightEvaluator: (Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision =
            { _, backend, apiPref ->
                val resolvedApi = if (apiPref == FilamentGraphicsApi.VULKAN) {
                    FilamentBackendApi.VULKAN
                } else {
                    FilamentBackendApi.OPENGL_ES
                }
                BuildStudioPreFlightDecision(
                    activeBackend = backend,
                    activeFilamentApi = resolvedApi,
                    fallbackReason = null,
                )
            }
        val rendererFactory: (Context, BuildStudioPreFlightDecision) -> BuildStudioViewportRenderer = { _, decision ->
            FakeBuildStudioRenderer().also { val _ = createdRenderers.add(decision.activeFilamentApi to it) }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineBuildStudioViewport(
                    session = session,
                    deviceTier = DeviceTier.STANDARD,
                    memoryBudgetProfile = budget,
                    cameraState = BuildStudioCameraState.reset(),
                    onCameraChange = {},
                    gizmoConfig = ViewportGizmoConfig(),
                    gizmoCallbacks = ViewportGizmoCallbacks(),
                    onGizmoModeChange = {},
                    onGizmoCoordFrameToggle = {},
                    onGizmoSnapToggle = {},
                    onPickHit = {},
                    viewportContentDescription = "Build Studio 3D viewport",
                    requestedBackend = requestedBackend,
                    filamentApiPreference = apiPreference,
                    preFlightEvaluator = preFlightEvaluator,
                    rendererFactory = rendererFactory,
                    fallbackContent = { Text("2D fallback", modifier = Modifier.testTag("fallback_marker")) },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        assertEquals(FilamentBackendApi.VULKAN, createdRenderers[0].first)
        assertFalse(createdRenderers[0].second.destroyCount > 0)
        assertTrue(
            "Initial Build Studio renderer must attach to a SurfaceView",
            createdRenderers[0].second.attachedSurfaces.isNotEmpty(),
        )
        val firstSurface = createdRenderers[0].second.attachedSurfaces.last()

        composeRule.runOnUiThread {
            apiPreference = FilamentGraphicsApi.OPENGL_ES
        }
        composeRule.waitForIdle()

        assertEquals(2, createdRenderers.size)
        assertEquals(1, createdRenderers[0].second.destroyCount)
        assertEquals(FilamentBackendApi.OPENGL_ES, createdRenderers[1].first)
        assertTrue(
            "Recreated Build Studio renderer must attach to a SurfaceView",
            createdRenderers[1].second.attachedSurfaces.isNotEmpty(),
        )
        val secondSurface = createdRenderers[1].second.attachedSurfaces.last()
        assertNotSame(
            "Toggling filamentApiPreference must attach recreated renderer to a distinct SurfaceView",
            firstSurface,
            secondSurface,
        )

        composeRule.runOnUiThread {
            requestedBackend = RenderEngineBackend.OPENGL_ES
        }
        composeRule.waitForIdle()

        assertEquals(1, createdRenderers[1].second.destroyCount)
        composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertDoesNotExist()
    }
}
