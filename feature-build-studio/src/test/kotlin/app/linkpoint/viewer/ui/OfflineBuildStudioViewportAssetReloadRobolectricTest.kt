package app.linkpoint.viewer.ui

import android.content.Context
import android.view.TextureView
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.image.StudioLocalAssetStore
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.OfflineBuildStudioController
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.BuildStudioCameraState
import app.linkpoint.viewer.world.BuildStudioPreFlightDecision
import app.linkpoint.viewer.world.BuildStudioViewportRenderer
import app.linkpoint.viewer.world.DressingRoomLightingPreset
import app.linkpoint.viewer.world.FilamentBackendApi
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.OfflineBuildStudioSession
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.shared.ProjectedGizmoState
import app.linkpoint.viewer.world.shared.ViewportGizmoCallbacks
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class OfflineBuildStudioViewportAssetReloadRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private data class GpuFlushCall(
        val flushTextures: Boolean,
        val flushGeometry: Boolean,
        val flushMedia: Boolean,
    )

    private class RecordingBuildStudioRenderer : BuildStudioViewportRenderer {
        override val gizmoState: StateFlow<ProjectedGizmoState> = MutableStateFlow(ProjectedGizmoState())
        val gpuFlushCalls = ArrayList<GpuFlushCall>()
        var markSceneGeometryDirtyCount: Int = 0
            private set

        override fun attach(textureView: TextureView) = Unit
        override fun setPaused(paused: Boolean) = Unit
        override fun updateCamera(next: BuildStudioCameraState) = Unit
        override fun setLightingPreset(preset: DressingRoomLightingPreset) = Unit

        override fun markSceneGeometryDirty() {
            markSceneGeometryDirtyCount++
        }

        override fun markSceneTransformsDirty() = Unit
        override fun configureGizmo(config: ViewportGizmoConfig) = Unit
        override fun setGizmoCallbacks(callbacks: ViewportGizmoCallbacks?) = Unit
        override fun onGizmoGrabDown(xPx: Float, yPx: Float, toolType: Int): Boolean = false
        override fun onGizmoGrabMove(xPx: Float, yPx: Float) = Unit
        override fun onGizmoGrabUp(xPx: Float, yPx: Float) = Unit
        override fun onGizmoGrabCancel() = Unit
        override fun pickAtPixels(xPx: Float, yPx: Float): PickHit? = null
        override fun trimMemory(tier: MemoryTrimTier) = Unit

        override fun invalidateGpuCaches(
            flushTextures: Boolean,
            flushGeometry: Boolean,
            flushMedia: Boolean,
        ) {
            val _ = gpuFlushCalls.add(
                GpuFlushCall(
                    flushTextures = flushTextures,
                    flushGeometry = flushGeometry,
                    flushMedia = flushMedia,
                ),
            )
        }

        override fun applyDeviceTier(tier: DeviceTier) = Unit
        override fun destroy() = Unit
    }

    private val supportedPreFlight: (Context, RenderEngineBackend, FilamentGraphicsApi) -> BuildStudioPreFlightDecision =
        { _, backend, _ ->
            BuildStudioPreFlightDecision(
                activeBackend = backend,
                activeFilamentApi = FilamentBackendApi.OPENGL_ES,
                fallbackReason = null,
            )
        }

    private val standardBudget = MemoryBudgetProfile.forDevice(
        maxHeapBytes = 512L * 1024L * 1024L,
        totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
        isLowRamDevice = false,
        deviceTier = DeviceTier.STANDARD,
    )

    @Test
    fun projectAssetsVersionAdvanceCallsInvalidateGpuCachesOnceWithoutMarkSceneGeometryDirty() {
        val session = OfflineBuildStudioSession()
        val renderer = RecordingBuildStudioRenderer()
        var sceneGeometryVersion by mutableIntStateOf(0)
        var projectAssetsVersion by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OfflineBuildStudioViewport(
                    session = session,
                    deviceTier = DeviceTier.STANDARD,
                    memoryBudgetProfile = standardBudget,
                    cameraState = BuildStudioCameraState(),
                    onCameraChange = {},
                    gizmoConfig = ViewportGizmoConfig(),
                    gizmoCallbacks = ViewportGizmoCallbacks(),
                    onGizmoModeChange = {},
                    onGizmoCoordFrameToggle = {},
                    onGizmoSnapToggle = {},
                    onPickHit = {},
                    viewportContentDescription = "Test Viewport",
                    modifier = Modifier.width(320.dp).height(200.dp),
                    sceneGeometryVersion = sceneGeometryVersion,
                    projectAssetsVersion = projectAssetsVersion,
                    preFlightEvaluator = supportedPreFlight,
                    rendererFactory = { _, _ -> renderer },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(0, renderer.gpuFlushCalls.size)
        assertEquals(1, renderer.markSceneGeometryDirtyCount)

        // Ordinary geometry change without asset version bump marks geometry dirty without flushing GPU caches.
        composeRule.runOnUiThread {
            sceneGeometryVersion++
        }
        composeRule.waitForIdle()

        assertEquals(0, renderer.gpuFlushCalls.size)
        assertEquals(2, renderer.markSceneGeometryDirtyCount)

        // Advancing projectAssetsVersion flushes GPU texture & geometry caches without starting a stale decode batch.
        composeRule.runOnUiThread {
            sceneGeometryVersion++
            projectAssetsVersion++
        }
        composeRule.waitForIdle()

        assertEquals(
            listOf(GpuFlushCall(flushTextures = true, flushGeometry = true, flushMedia = false)),
            renderer.gpuFlushCalls,
        )
        assertEquals(2, renderer.markSceneGeometryDirtyCount)

        // Subsequent project reload bumps projectAssetsVersion again and flushes once more.
        composeRule.runOnUiThread {
            projectAssetsVersion++
        }
        composeRule.waitForIdle()

        assertEquals(
            listOf(
                GpuFlushCall(flushTextures = true, flushGeometry = true, flushMedia = false),
                GpuFlushCall(flushTextures = true, flushGeometry = true, flushMedia = false),
            ),
            renderer.gpuFlushCalls,
        )
        assertEquals(2, renderer.markSceneGeometryDirtyCount)
    }

    @Test
    fun controllerRestoreAndFallbackPfsImportTriggerGpuCacheFlushViaProjectAssetsVersion() {
        val tempDir = Files.createTempDirectory("viewport_asset_reload_ctrl").toFile()
        val assetsDir = Files.createTempDirectory("viewport_asset_reload_store").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val localAssetStore = StudioLocalAssetStore(
                projectDir = assetsDir,
                pngCodec = MinimalRgbaPngCodec,
                autoLoad = false,
            )
            val controller = OfflineBuildStudioController(
                filesDir = tempDir,
                studioLocalAssetStore = localAssetStore,
                tierDefaultsProvider = { DeviceTierDefaults.STANDARD },
                scope = scope,
                ioDispatcher = Dispatchers.Unconfined,
                mainDispatcher = Dispatchers.Unconfined,
                autosaveDebounceMs = 60_000L,
            )
            val fallbackState = OfflineBuildStudioState()
            val session = OfflineBuildStudioSession()
            val renderer = RecordingBuildStudioRenderer()
            var fallbackRetainedAssetsVersion by mutableIntStateOf(0)

            val project = PrimforgeProject(
                manifest = PfsManifest(projectId = "reload-pfs", projectName = "Reload Test Build"),
                prims = listOf(
                    LocalScenePrim(localId = 1L, name = "Box", x = 128f, y = 128f, z = 25f, sx = 1f, sy = 1f, sz = 1f),
                ),
            )
            val archiveBytes = ByteArrayOutputStream().also { PrimforgeProjectCodec.write(project, it) }.toByteArray()

            composeRule.setContent {
                val controllerRetainedAssetsVersion by controller.retainedAssetsVersion.collectAsStateWithLifecycle()
                val combinedVersion = controllerRetainedAssetsVersion + fallbackRetainedAssetsVersion
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    OfflineBuildStudioViewport(
                        session = session,
                        deviceTier = DeviceTier.STANDARD,
                        memoryBudgetProfile = standardBudget,
                        cameraState = BuildStudioCameraState(),
                        onCameraChange = {},
                        gizmoConfig = ViewportGizmoConfig(),
                        gizmoCallbacks = ViewportGizmoCallbacks(),
                        onGizmoModeChange = {},
                        onGizmoCoordFrameToggle = {},
                        onGizmoSnapToggle = {},
                        onPickHit = {},
                        viewportContentDescription = "Test Viewport",
                        modifier = Modifier.width(320.dp).height(200.dp),
                        projectAssetsVersion = combinedVersion,
                        preFlightEvaluator = supportedPreFlight,
                        rendererFactory = { _, _ -> renderer },
                    )
                }
            }
            composeRule.waitForIdle()
            assertEquals(0, renderer.gpuFlushCalls.size)

            // 1. Controller-managed project import increments retainedAssetsVersion and flushes GPU caches.
            runBlocking {
                val _ = controller.importPfs(ByteArrayInputStream(archiveBytes))
            }
            composeRule.waitForIdle()
            assertEquals(
                listOf(GpuFlushCall(flushTextures = true, flushGeometry = true, flushMedia = false)),
                renderer.gpuFlushCalls,
            )

            // 2. Fallback (controllerless) .pfs import increments fallbackRetainedAssetsVersion and flushes GPU caches.
            runBlocking {
                val _ = importExternalPfsWithoutController(
                    input = ByteArrayInputStream(archiveBytes),
                    limits = DeviceTierDefaults.STANDARD.pfsReadLimits,
                    effectiveLocalAssetStore = localAssetStore,
                    state = fallbackState,
                    onFallbackAssetsRestored = { _, _ -> fallbackRetainedAssetsVersion++ },
                    mainDispatcher = Dispatchers.Unconfined,
                )
            }
            composeRule.waitForIdle()
            assertEquals(
                listOf(
                    GpuFlushCall(flushTextures = true, flushGeometry = true, flushMedia = false),
                    GpuFlushCall(flushTextures = true, flushGeometry = true, flushMedia = false),
                ),
                renderer.gpuFlushCalls,
            )
        } finally {
            scope.cancel()
            val _ = tempDir.deleteRecursively()
            val _ = assetsDir.deleteRecursively()
        }
    }
}
