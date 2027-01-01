package app.linkpoint.viewer.world

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FilamentLightSpec
import app.linkpoint.core.scene.LightSyncGate
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.NearbyLightFader
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.gles.GlesSkipFrameStatsTracker
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.updateSceneAndCamera
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.NeighborTrimCooldown
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.ThrottledPssSampler
import app.linkpoint.viewer.world.shared.WindowFrameMetricsBridge
import com.google.android.filament.Renderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import sun.misc.Unsafe

@RunWith(RobolectricTestRunner::class)
class RegionChangeTelemetryResetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun ensureEglNoSurface() {
        if (EGL14.EGL_NO_DISPLAY == null) {
            val ctor = EGLDisplay::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                isAccessible = true
            }
            EGL14.EGL_NO_DISPLAY = ctor.newInstance(0L)
        }
        if (EGL14.EGL_NO_CONTEXT == null) {
            val ctor = EGLContext::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                isAccessible = true
            }
            EGL14.EGL_NO_CONTEXT = ctor.newInstance(0L)
        }
        if (EGL14.EGL_NO_SURFACE == null) {
            val ctor = EGLSurface::class.java.getDeclaredConstructor(Long::class.javaPrimitiveType).apply {
                isAccessible = true
            }
            EGL14.EGL_NO_SURFACE = ctor.newInstance(0L)
        }
    }

    private fun createGlesRenderer(
        scope: CoroutineScope,
        sharedPool: SharedRenderResourcePool,
    ): Pair<ViewerSession, GlesWorldRenderer> {
        ensureEglNoSurface()
        val session = ViewerSession(stubHttp, scope)
        val meshes = MeshFetcher(stubHttp, scope, { null })
        val textureFetcher = TextureFetcher(stubHttp, scope, { null })
        val sculpts = SculptFetcher(stubHttp, scope, { null })
        val materialFetcher = MaterialFetcher(stubHttp, scope, { null })
        val budgetProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            isLowRamDevice = false,
        )
        val renderer = GlesWorldRenderer(
            context = ApplicationProvider.getApplicationContext(),
            session = session,
            meshes = meshes,
            textureFetcher = textureFetcher,
            sculpts = sculpts,
            materialFetcher = materialFetcher,
            sharedPool = sharedPool,
            memoryBudgetProfile = budgetProfile,
            deviceTier = DeviceTier.STANDARD,
        )
        return session to renderer
    }

    @Suppress("UNCHECKED_CAST")
    private fun setRegion(session: ViewerSession, region: RegionInfo?) {
        val field = ViewerSession::class.java.getDeclaredField("_region")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<RegionInfo?>).value = region
    }

    private fun allocateUnsafe(clazz: Class<*>): Any {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null) as Unsafe
        return unsafe.allocateInstance(clazz)
    }

    private fun setField(target: Any, name: String, value: Any?) {
        var current: Class<*>? = target.javaClass
        while (current != null) {
            try {
                val field = current.getDeclaredField(name)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        throw NoSuchFieldException("$name not found on ${target.javaClass.name}")
    }

    @Test
    fun filamentSkipFrameStatsTrackerResetClearsAllCounters() {
        val tracker = FilamentSkipFrameStatsTracker()
        tracker.record(Renderer.SkipFrameHint.IDLE)
        tracker.record(Renderer.SkipFrameHint.SPURIOUS)
        tracker.record(Renderer.SkipFrameHint.DISPLAY_STUFFED)
        tracker.record(Renderer.SkipFrameHint.RECLAIM_MEMORY)
        assertEquals(4L, tracker.totalCount)

        tracker.reset()
        assertEquals(0L, tracker.idleCount)
        assertEquals(0L, tracker.spuriousCount)
        assertEquals(0L, tracker.displayStuffedCount)
        assertEquals(0L, tracker.reclaimMemoryCount)
        assertEquals(0L, tracker.totalCount)
    }

    @Test
    fun glesSkipFrameStatsTrackerResetClearsAllCounters() {
        val tracker = GlesSkipFrameStatsTracker()
        tracker.recordIdle()
        tracker.recordSpurious()
        tracker.recordDisplayStuffed()
        tracker.recordReclaimMemory()
        assertEquals(4L, tracker.totalCount)

        tracker.reset()
        assertEquals(0L, tracker.idleCount)
        assertEquals(0L, tracker.spuriousCount)
        assertEquals(0L, tracker.displayStuffedCount)
        assertEquals(0L, tracker.reclaimMemoryCount)
        assertEquals(0L, tracker.totalCount)
    }

    @Test
    fun glesUpdateSceneAndCameraResetsFrameAndSkipTelemetryOnRegionChangeOnly() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val (session, renderer) = createGlesRenderer(scope, sharedPool)
        try {
            renderer.viewportWidth = 1280
            renderer.viewportHeight = 720
            renderer.aspect = 1280f / 720f

            renderer.frameTelemetry.recordSkippedFrame(
                targetFrameIntervalNanos = 16_666_667L,
                workNanos = 5_000_000L,
            )
            renderer.skipFrameStats.recordIdle()
            renderer.skipFrameStats.recordSpurious()
            renderer.skipFrameStats.recordDisplayStuffed()
            renderer.skipFrameStats.recordReclaimMemory()

            // First login transition (0L -> 1001L) must preserve startup frame and skip telemetry.
            setRegion(session, RegionInfo(name = "RegionA", access = 21, handle = 1001L))
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 1_000_000L)
            assertEquals(1, renderer.frameTelemetry.snapshot().sampleCount)
            assertEquals(4L, renderer.skipFrameStats.totalCount)

            // Subsequent frame in the same region preserves telemetry.
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 2_000_000L)
            assertEquals(1, renderer.frameTelemetry.snapshot().sampleCount)
            assertEquals(4L, renderer.skipFrameStats.totalCount)

            // Region change (1001L -> 2002L) resets frame pacing window and skip-frame counters.
            setRegion(session, RegionInfo(name = "RegionB", access = 21, handle = 2002L))
            renderer.updateSceneAndCamera(dt = 0.016f, nowNanos = 3_000_000L)
            assertEquals(0, renderer.frameTelemetry.snapshot().sampleCount)
            assertEquals(0L, renderer.skipFrameStats.totalCount)
            assertEquals(0L, renderer.skipFrameStats.idleCount)
            assertEquals(0L, renderer.skipFrameStats.spuriousCount)
            assertEquals(0L, renderer.skipFrameStats.displayStuffedCount)
            assertEquals(0L, renderer.skipFrameStats.reclaimMemoryCount)
        } finally {
            renderer.stop()
            scope.cancel()
        }
    }

    @Test
    fun glesStartResetsFrameAndSkipTelemetry() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sharedPool = SharedRenderResourcePool()
        val (_, renderer) = createGlesRenderer(scope, sharedPool)
        try {
            renderer.frameTelemetry.recordSkippedFrame(
                targetFrameIntervalNanos = 16_666_667L,
                workNanos = 4_000_000L,
            )
            renderer.skipFrameStats.recordIdle()
            renderer.skipFrameStats.recordDisplayStuffed()
            assertEquals(1, renderer.frameTelemetry.snapshot().sampleCount)
            assertEquals(2L, renderer.skipFrameStats.totalCount)

            renderer.start()
            assertEquals(0, renderer.frameTelemetry.snapshot().sampleCount)
            assertEquals(0L, renderer.skipFrameStats.totalCount)
        } finally {
            renderer.stop()
            scope.cancel()
        }
    }

    @Test
    fun filamentRegionChangeHandlerResetsFrameAndSkipTelemetryOnlyAfterInitialRegion() {
        val renderer = allocateUnsafe(WorldRenderer::class.java) as WorldRenderer
        val terrain = allocateUnsafe(TerrainRenderer::class.java) as TerrainRenderer
        val frameTelemetry = FramePacingTelemetry(windowSize = 16)
        val skipFrameStats = FilamentSkipFrameStatsTracker()

        setField(terrain, "secondaryTrimCooldown", TerrainSecondaryTrimCooldown())
        setField(renderer, "terrain", terrain)
        setField(renderer, "neighborTrimCooldown", NeighborTrimCooldown())
        setField(renderer, "lightFader", NearbyLightFader())
        setField(renderer, "lightSyncGate", LightSyncGate())
        setField(renderer, "lightSpecsScratch", ArrayList<FilamentLightSpec>())
        setField(renderer, "appliedLightVisibility", HashMap<Long, Float>())
        setField(renderer, "avatarRevealCoordinator", SharedAvatarRevealCoordinator())
        setField(renderer, "frameTelemetry", frameTelemetry)
        setField(renderer, "skipFrameStats", skipFrameStats)
        setField(renderer, "lastLightRegionHandle", 0L)
        setField(renderer, "forceSync", false)

        val diagnosticsDelegate = WorldRendererDiagnosticsDelegate(renderer)
        var destroyedEntities = 0
        var evictedCaches = 0

        frameTelemetry.recordSkippedFrame(targetFrameIntervalNanos = 16_666_667L, workNanos = 4_000_000L)
        skipFrameStats.record(Renderer.SkipFrameHint.IDLE)
        skipFrameStats.record(Renderer.SkipFrameHint.DISPLAY_STUFFED)

        // Initial login (lastLightRegionHandle == 0L) must not drop startup telemetry.
        assertTrue(
            diagnosticsDelegate.onRegionChangedBeforeSync(
                regionHandle = 1001L,
                destroyPriorRegionEntities = { destroyedEntities++ },
                evictInactiveCaches = { evictedCaches++ },
            ),
        )
        assertEquals(1001L, renderer.lastLightRegionHandle)
        assertEquals(1, frameTelemetry.snapshot().sampleCount)
        assertEquals(2L, skipFrameStats.totalCount)
        assertEquals(0, destroyedEntities)
        assertEquals(0, evictedCaches)
        assertFalse(renderer.forceSync)

        // Same region frame must preserve telemetry.
        assertFalse(
            diagnosticsDelegate.onRegionChangedBeforeSync(
                regionHandle = 1001L,
                destroyPriorRegionEntities = { destroyedEntities++ },
                evictInactiveCaches = { evictedCaches++ },
            ),
        )
        assertEquals(1, frameTelemetry.snapshot().sampleCount)
        assertEquals(2L, skipFrameStats.totalCount)
        assertEquals(0, destroyedEntities)
        assertEquals(0, evictedCaches)
        assertFalse(renderer.forceSync)

        // Region transition (1001L -> 2002L) resets frame pacing window and skip-frame counters.
        assertTrue(
            diagnosticsDelegate.onRegionChangedBeforeSync(
                regionHandle = 2002L,
                destroyPriorRegionEntities = { destroyedEntities++ },
                evictInactiveCaches = { evictedCaches++ },
            ),
        )
        assertEquals(2002L, renderer.lastLightRegionHandle)
        assertEquals(0, frameTelemetry.snapshot().sampleCount)
        assertEquals(0L, skipFrameStats.totalCount)
        assertEquals(1, destroyedEntities)
        assertEquals(1, evictedCaches)
        assertTrue(renderer.forceSync)
    }

    @Test
    fun filamentFrameLoopDelegateStartResetsFrameAndSkipTelemetry() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val renderer = allocateUnsafe(WorldRenderer::class.java) as WorldRenderer
        val frameTelemetry = FramePacingTelemetry(windowSize = 16)
        val skipFrameStats = FilamentSkipFrameStatsTracker()

        setField(renderer, "started", false)
        setField(renderer, "framePacing", SharedFramePacingCoordinator())
        setField(renderer, "externalDisplayMirrorPacer", ExternalDisplayMirrorPacer())
        setField(renderer, "frameTelemetry", frameTelemetry)
        setField(renderer, "skipFrameStats", skipFrameStats)
        setField(renderer, "vsyncDirty", false)
        setField(renderer, "displayPowerMonitor", DevicePowerDisplayMonitor(context))
        setField(renderer, "frameMetricsBridge", WindowFrameMetricsBridge(frameTelemetry) { 60f })
        setField(renderer, "pssSampler", ThrottledPssSampler(frameTelemetry))
        setField(renderer, "attachedSurface", null)

        frameTelemetry.recordSkippedFrame(targetFrameIntervalNanos = 16_666_667L, workNanos = 3_000_000L)
        skipFrameStats.record(Renderer.SkipFrameHint.SPURIOUS)
        skipFrameStats.record(Renderer.SkipFrameHint.RECLAIM_MEMORY)
        assertEquals(1, frameTelemetry.snapshot().sampleCount)
        assertEquals(2L, skipFrameStats.totalCount)

        val delegate = WorldRendererFrameLoopDelegate(renderer)
        delegate.start()
        assertEquals(0, frameTelemetry.snapshot().sampleCount)
        assertEquals(0L, skipFrameStats.totalCount)
        assertTrue(renderer.started)
        assertTrue(renderer.vsyncDirty)
    }
}
