package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.view.TextureView
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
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
import app.linkpoint.viewer.world.RenderMemoryTrimmable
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeBuildStudioRenderer : BuildStudioViewportRenderer {
        override val gizmoState: StateFlow<ProjectedGizmoState> = MutableStateFlow(ProjectedGizmoState())
        val appliedTiers = ArrayList<DeviceTier>()
        val trimmedTiers = ArrayList<MemoryTrimTier>()
        val attachedSurfaces = ArrayList<TextureView>()
        var destroyCount: Int = 0
            private set

        override fun attach(textureView: TextureView) {
            val _ = attachedSurfaces.add(textureView)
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
            "Initial Build Studio renderer must attach to a TextureView",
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
            "Recreated Build Studio renderer must attach to a TextureView",
            createdRenderers[1].second.attachedSurfaces.isNotEmpty(),
        )
        val secondSurface = createdRenderers[1].second.attachedSurfaces.last()
        assertNotSame(
            "Toggling filamentApiPreference must attach recreated renderer to a distinct TextureView",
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

    @Test
    fun buildStudioViewportDispatchesNormalPreLaunchTrimBeforeEngineConstructionOnStandardProfile() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("build_studio_pre_trim_standard_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)

        val events = ArrayList<String>()
        val parkedRenderer = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = events.add("host_trim:$tier")
            }
        }
        host.registerActiveRenderEngine(parkedRenderer)
        events.clear()

        val session = OfflineBuildStudioSession()
        val standardProfile = MemoryBudgetProfile.forDevice(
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

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineBuildStudioViewport(
                        session = session,
                        deviceTier = DeviceTier.STANDARD,
                        memoryBudgetProfile = standardProfile,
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
                        prepareHostEnginesForLaunch = { tier, profile ->
                            val _ = host.prepareForOverlayRenderEngine(deviceTier = tier, profile = profile)
                        },
                        preFlightEvaluator = preFlightEvaluator,
                        rendererFactory = { _, _ ->
                            val _ = events.add("build_studio_engine_construct")
                            FakeBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                        },
                        fallbackContent = { Text("2D fallback", modifier = Modifier.testTag("fallback_marker")) },
                    )
                }
            }

            composeRule.waitForIdle()
            val constructIndex = events.indexOf("build_studio_engine_construct")
            assertTrue("Build Studio renderer factory must run: $events", constructIndex > 0)
            val preConstructEvents = events.subList(0, constructIndex)
            assertTrue(
                "Parked host renderer must receive NORMAL pre-launch trim before Build Studio construction: $events",
                preConstructEvents.contains("host_trim:${MemoryTrimTier.NORMAL}"),
            )
            val renderer = createdRenderers.single()
            assertTrue(
                "Newly constructed Build Studio renderer must not be trimmed during launch",
                renderer.trimmedTiers.isEmpty(),
            )
            assertEquals(0, renderer.destroyCount)
        } finally {
            host.unregisterActiveRenderEngine(parkedRenderer)
        }
    }

    @Test
    fun buildStudioViewportDispatchesAggressivePreLaunchTrimBeforeEngineConstructionOnConstrainedProfile() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("build_studio_pre_trim_constrained_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.CONSTRAINED)
        val host = ViewerHost(app, prefs)

        val events = ArrayList<String>()
        val parkedRenderer = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = events.add("host_trim:$tier")
            }
        }
        host.registerActiveRenderEngine(parkedRenderer)
        events.clear()

        val session = OfflineBuildStudioSession()
        val constrainedProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 256L * 1024L * 1024L,
            totalDeviceRamBytes = 3L * 1024L * 1024L * 1024L,
            isLowRamDevice = true,
            deviceTier = DeviceTier.CONSTRAINED,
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

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineBuildStudioViewport(
                        session = session,
                        deviceTier = DeviceTier.CONSTRAINED,
                        memoryBudgetProfile = constrainedProfile,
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
                        prepareHostEnginesForLaunch = { tier, profile ->
                            val _ = host.prepareForOverlayRenderEngine(deviceTier = tier, profile = profile)
                        },
                        preFlightEvaluator = preFlightEvaluator,
                        rendererFactory = { _, _ ->
                            val _ = events.add("build_studio_engine_construct")
                            FakeBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                        },
                        fallbackContent = { Text("2D fallback", modifier = Modifier.testTag("fallback_marker")) },
                    )
                }
            }

            composeRule.waitForIdle()
            val constructIndex = events.indexOf("build_studio_engine_construct")
            assertTrue("Build Studio renderer factory must run: $events", constructIndex > 0)
            val preConstructEvents = events.subList(0, constructIndex)
            assertTrue(
                "Constrained profile must dispatch AGGRESSIVE pre-launch trim before Build Studio construction: $events",
                preConstructEvents.contains("host_trim:${MemoryTrimTier.AGGRESSIVE}"),
            )
            assertTrue(
                "Newly constructed Build Studio renderer must not be trimmed during constrained launch",
                createdRenderers.single().trimmedTiers.isEmpty(),
            )
        } finally {
            host.unregisterActiveRenderEngine(parkedRenderer)
        }
    }

    @Test
    fun buildStudioViewportSkipsPreLaunchTrimWhenFallbackForcedOrFilamentUnsupported() {
        val session = OfflineBuildStudioSession()
        val standardProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        var prepareCalls = 0
        var factoryCalls = 0
        var forceFallback by mutableStateOf(true)
        var requestedBackend by mutableStateOf(RenderEngineBackend.FILAMENT)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineBuildStudioViewport(
                    session = session,
                    deviceTier = DeviceTier.STANDARD,
                    memoryBudgetProfile = standardProfile,
                    cameraState = BuildStudioCameraState.reset(),
                    onCameraChange = {},
                    gizmoConfig = ViewportGizmoConfig(),
                    gizmoCallbacks = ViewportGizmoCallbacks(),
                    onGizmoModeChange = {},
                    onGizmoCoordFrameToggle = {},
                    onGizmoSnapToggle = {},
                    onPickHit = {},
                    viewportContentDescription = "Build Studio 3D viewport",
                    forceFallback = forceFallback,
                    requestedBackend = requestedBackend,
                    prepareHostEnginesForLaunch = { _, _ -> prepareCalls++ },
                    preFlightEvaluator = { _, backend, _ ->
                        BuildStudioPreFlightDecision(
                            activeBackend = backend,
                            activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                            fallbackReason = null,
                        )
                    },
                    rendererFactory = { _, _ ->
                        factoryCalls++
                        FakeBuildStudioRenderer()
                    },
                    fallbackContent = { Text("2D fallback", modifier = Modifier.testTag("fallback_marker")) },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals("Pre-launch trim must be skipped when forceFallback is true", 0, prepareCalls)
        assertEquals("Renderer factory must be skipped when forceFallback is true", 0, factoryCalls)

        composeRule.runOnUiThread {
            forceFallback = false
            requestedBackend = RenderEngineBackend.OPENGL_ES
        }
        composeRule.waitForIdle()

        assertEquals("Pre-launch trim must be skipped when Filament is unsupported", 0, prepareCalls)
        assertEquals("Renderer factory must be skipped when Filament is unsupported", 0, factoryCalls)
    }

    @Test
    fun offlineBuildStudioScreenWiresPrepareHostEnginesForLaunchToViewerHost() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("build_studio_screen_pre_trim_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults = DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs)
        host.renderEngineBackend.value = RenderEngineBackend.FILAMENT

        val events = ArrayList<String>()
        val parkedRenderer = object : RenderMemoryTrimmable {
            override fun trimMemory(tier: MemoryTrimTier) {
                val _ = events.add("host_trim:$tier")
            }
        }
        val createdRenderers = ArrayList<FakeBuildStudioRenderer>()
        host.registerActiveRenderEngine(parkedRenderer)
        events.clear()
        val state = OfflineBuildStudioState()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineBuildStudioScreen(
                        state = state,
                        host = host,
                        preFlightEvaluator = { _, backend, _ ->
                            BuildStudioPreFlightDecision(
                                activeBackend = backend,
                                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                                fallbackReason = null,
                            )
                        },
                        rendererFactory = { _, _ ->
                            val _ = events.add("screen_build_studio_engine_construct")
                            FakeBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                        },
                    )
                }
            }

            composeRule.waitForIdle()
            val constructIndex = events.indexOf("screen_build_studio_engine_construct")
            assertTrue("OfflineBuildStudioScreen renderer factory must run: $events", constructIndex > 0)
            val preConstructEvents = events.subList(0, constructIndex)
            assertTrue(
                "OfflineBuildStudioScreen must wire host.prepareForOverlayRenderEngine before viewport renderer construction: $events",
                preConstructEvents.contains("host_trim:${MemoryTrimTier.NORMAL}"),
            )
            assertTrue(
                "Newly constructed Build Studio renderer must not be trimmed during screen launch",
                createdRenderers.single().trimmedTiers.isEmpty(),
            )
        } finally {
            host.unregisterActiveRenderEngine(parkedRenderer)
        }
    }

    @Test
    fun onFallbackActivatedFiresOnAggressiveTrimAndNotNormalTrim() {
        val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent(sequence = 0L, tier = MemoryTrimTier.NORMAL))
        val session = OfflineBuildStudioSession()
        val budget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        val createdRenderers = ArrayList<FakeBuildStudioRenderer>()
        var fallbackActivations = 0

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
                    onFallbackActivated = { fallbackActivations++ },
                    trimEventFlow = trimFlow,
                    preFlightEvaluator = { _, backend, _ ->
                        BuildStudioPreFlightDecision(
                            activeBackend = backend,
                            activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                            fallbackReason = null,
                        )
                    },
                    rendererFactory = { _, _ ->
                        FakeBuildStudioRenderer().also { val _ = createdRenderers.add(it) }
                    },
                    fallbackContent = { Text("2D fallback", modifier = Modifier.testTag("fallback_marker")) },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(1, createdRenderers.size)
        assertEquals(0, fallbackActivations)
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()

        composeRule.runOnUiThread {
            trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.NORMAL)
        }
        composeRule.waitForIdle()
        assertEquals("Normal trim must not activate 2D fallback", 0, fallbackActivations)
        assertEquals(listOf(MemoryTrimTier.NORMAL), createdRenderers.first().trimmedTiers)
        val _ = composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertIsDisplayed()

        composeRule.runOnUiThread {
            trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 2L, tier = MemoryTrimTier.AGGRESSIVE)
        }
        composeRule.waitForIdle()
        assertEquals("Aggressive trim must invoke onFallbackActivated", 1, fallbackActivations)
        assertTrue(createdRenderers.first().destroyCount >= 1)
        val _ = composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("fallback_marker").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertDoesNotExist()
    }

    @Test
    fun onFallbackActivatedFiresOnRendererCreationException() {
        val session = OfflineBuildStudioSession()
        val budget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        var fallbackActivations = 0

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
                    onFallbackActivated = { fallbackActivations++ },
                    preFlightEvaluator = { _, backend, _ ->
                        BuildStudioPreFlightDecision(
                            activeBackend = backend,
                            activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                            fallbackReason = null,
                        )
                    },
                    rendererFactory = { _, _ ->
                        throw IllegalStateException("Simulated renderer creation failure")
                    },
                    fallbackContent = { Text("2D fallback", modifier = Modifier.testTag("fallback_marker")) },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals("Renderer creation exception must invoke onFallbackActivated once", 1, fallbackActivations)
        val _ = composeRule.onNodeWithTag("offline_build_studio_fallback").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("fallback_marker").assertIsDisplayed()
        composeRule.onNodeWithTag("offline_build_studio_3d_surface").assertDoesNotExist()
    }

    @Test
    fun focusableZoomButtonsUpdateCameraWithinCompactViewportBounds() {
        val session = OfflineBuildStudioSession()
        val budget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        )
        var camera by mutableStateOf(BuildStudioCameraState.reset())
        val initialDistance = camera.distanceMeters

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineBuildStudioViewport(
                    session = session,
                    deviceTier = DeviceTier.STANDARD,
                    memoryBudgetProfile = budget,
                    cameraState = camera,
                    onCameraChange = { camera = it },
                    gizmoConfig = ViewportGizmoConfig(),
                    gizmoCallbacks = ViewportGizmoCallbacks(),
                    onGizmoModeChange = {},
                    onGizmoCoordFrameToggle = {},
                    onGizmoSnapToggle = {},
                    onPickHit = {},
                    viewportContentDescription = "Build Studio 3D viewport",
                    modifier = Modifier.size(width = 320.dp, height = 180.dp),
                    preFlightEvaluator = { _, backend, _ ->
                        BuildStudioPreFlightDecision(
                            activeBackend = backend,
                            activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                            fallbackReason = null,
                        )
                    },
                    rendererFactory = { _, _ -> FakeBuildStudioRenderer() },
                    fallbackContent = { Text("2D fallback") },
                )
            }
        }

        composeRule.waitForIdle()
        val viewportBounds = composeRule.onNodeWithTag("offline_build_studio_viewport").getUnclippedBoundsInRoot()
        val zoomInNode = composeRule.onNodeWithTag("offline_build_studio_zoom_in")
        val zoomOutNode = composeRule.onNodeWithTag("offline_build_studio_zoom_out")

        val _ = zoomInNode
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Zoom in camera")
        val _ = zoomOutNode
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertContentDescriptionEquals("Zoom out camera")

        val zoomInBounds = zoomInNode.getUnclippedBoundsInRoot()
        val zoomOutBounds = zoomOutNode.getUnclippedBoundsInRoot()
        assertTrue("Zoom in button must stay within viewport left bound", zoomInBounds.left >= viewportBounds.left)
        assertTrue("Zoom out button must stay within viewport right bound", zoomOutBounds.right <= viewportBounds.right)
        assertTrue("Zoom controls must stay within viewport bottom bound", zoomOutBounds.bottom <= viewportBounds.bottom)
        assertTrue("Zoom controls must stay within viewport top bound", zoomInBounds.top >= viewportBounds.top)
        assertTrue(
            "Zoom in button must be focusable/clickable",
            hasClickAction().matches(zoomInNode.fetchSemanticsNode()),
        )
        assertTrue(
            "Zoom out button must be focusable/clickable",
            hasClickAction().matches(zoomOutNode.fetchSemanticsNode()),
        )

        val _ = zoomInNode.performClick()
        composeRule.waitForIdle()
        val afterZoomIn = camera.distanceMeters
        assertTrue(
            "Zoom in button must move camera closer (initial=$initialDistance, after=$afterZoomIn)",
            afterZoomIn < initialDistance,
        )

        val _ = zoomOutNode.performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Zoom out button must move camera farther (afterZoomIn=$afterZoomIn, afterZoomOut=${camera.distanceMeters})",
            camera.distanceMeters > afterZoomIn,
        )
    }
}
