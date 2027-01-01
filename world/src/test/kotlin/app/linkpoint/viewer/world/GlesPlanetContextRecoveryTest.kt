package app.linkpoint.viewer.world

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.worlds.LocalWorldSession
import app.linkpoint.core.worlds.MoveInput
import app.linkpoint.core.worlds.PlanetMesh
import app.linkpoint.core.worlds.PlanetParams
import app.linkpoint.core.worlds.Vec3d
import app.linkpoint.core.worlds.WorldSession
import app.linkpoint.viewer.world.gles.GlesEglStatus
import app.linkpoint.viewer.world.gles.GlesPlanetContext
import app.linkpoint.viewer.world.gles.GlesPlanetGlOps
import app.linkpoint.viewer.world.gles.GlesPlanetMeshBuffers
import app.linkpoint.viewer.world.gles.GlesPlanetRenderer
import app.linkpoint.viewer.world.gles.GlesPresentationPacingPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowDisplayManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral Robolectric unit tests verifying [GlesPlanetRenderer] EGL_CONTEXT_LOST recovery,
 * surface re-attachment, offscreen fallback initialization, mesh retention across context loss,
 * and teardown cleanup.
 */
@RunWith(RobolectricTestRunner::class)
class GlesPlanetContextRecoveryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeGlesPlanetContext : GlesPlanetContext {
        override var isInitialized: Boolean = false
        override var hasWindowSurface: Boolean = false
        override var supportsPresentationTime: Boolean = false
        override var lastError: String? = null

        var nextAttachStatus: GlesEglStatus = GlesEglStatus.OK
        var attachWindowSuccess: Boolean = true
        var initializeSuccess: Boolean = true
        var nextMakeCurrentStatus: GlesEglStatus = GlesEglStatus.OK
        var nextSwapStatus: GlesEglStatus = GlesEglStatus.OK

        var initializeCalls: Int = 0
        var attachStatusCalls: Int = 0
        var attachWindowCalls: Int = 0
        var detachCalls: Int = 0
        var makeCurrentStatusCalls: Int = 0
        var swapStatusCalls: Int = 0
        var destroyCalls: Int = 0
        var lastAttachedSurface: Surface? = null
        var isWindowSurfaceCurrent: Boolean = false
        var rejectedSwapIntervalCalls: Int = 0
        val appliedSwapIntervals: MutableList<Int> = mutableListOf()
        val recordedPresentationTimestamps: MutableList<Long?> = mutableListOf()
        val eglEvents: MutableList<String> = mutableListOf()
        val recordedAllowEs2WindowMsaa: MutableList<Boolean> = mutableListOf()

        override fun initialize(allowEs2WindowMsaa: Boolean): Boolean {
            initializeCalls++
            recordedAllowEs2WindowMsaa.add(allowEs2WindowMsaa)
            isWindowSurfaceCurrent = false
            if (initializeSuccess) {
                isInitialized = true
                return true
            }
            lastError = "init failed"
            return false
        }

        override fun attachWindowSurfaceStatus(
            surface: Surface,
            allowEs2WindowMsaa: Boolean,
        ): GlesEglStatus {
            attachStatusCalls++
            recordedAllowEs2WindowMsaa.add(allowEs2WindowMsaa)
            val status = nextAttachStatus
            nextAttachStatus = GlesEglStatus.OK
            if (status == GlesEglStatus.OK) {
                isInitialized = true
                hasWindowSurface = true
                isWindowSurfaceCurrent = true
                lastAttachedSurface = surface
            } else {
                isWindowSurfaceCurrent = false
                lastError = "attach status $status"
            }
            return status
        }

        override fun attachWindowSurface(
            surface: Surface,
            allowEs2WindowMsaa: Boolean,
        ): Boolean {
            attachWindowCalls++
            recordedAllowEs2WindowMsaa.add(allowEs2WindowMsaa)
            if (attachWindowSuccess) {
                isInitialized = true
                hasWindowSurface = true
                isWindowSurfaceCurrent = true
                lastAttachedSurface = surface
                return true
            }
            isWindowSurfaceCurrent = false
            lastError = "attach failed"
            return false
        }

        override fun detachWindowSurface() {
            detachCalls++
            hasWindowSurface = false
            isWindowSurfaceCurrent = false
        }

        override fun makeCurrentWindowStatus(): GlesEglStatus {
            makeCurrentStatusCalls++
            val status = nextMakeCurrentStatus
            nextMakeCurrentStatus = GlesEglStatus.OK
            isWindowSurfaceCurrent = status == GlesEglStatus.OK
            eglEvents += "makeCurrentWindow:$status"
            if (status != GlesEglStatus.OK) {
                lastError = "makeCurrent $status"
            }
            return status
        }

        override fun makeCurrentWindow(): Boolean = makeCurrentWindowStatus() == GlesEglStatus.OK

        override fun makeCurrentOffscreenStatus(): GlesEglStatus {
            isWindowSurfaceCurrent = false
            eglEvents += "makeCurrentOffscreen"
            return if (isInitialized) GlesEglStatus.OK else GlesEglStatus.NOT_READY
        }

        override fun makeCurrentOffscreen(): Boolean {
            isWindowSurfaceCurrent = false
            eglEvents += "makeCurrentOffscreen"
            return isInitialized
        }

        override fun setSwapInterval(interval: Int): Boolean {
            val clamped = interval.coerceAtLeast(1)
            if (!isInitialized || !hasWindowSurface || !isWindowSurfaceCurrent) {
                rejectedSwapIntervalCalls++
                eglEvents += "setSwapIntervalRejected:$clamped"
                return false
            }
            appliedSwapIntervals += clamped
            eglEvents += "setSwapInterval:$clamped"
            return true
        }

        override fun swapBuffersStatus(presentationTimeNanos: Long?): GlesEglStatus {
            swapStatusCalls++
            recordedPresentationTimestamps += presentationTimeNanos
            val status = nextSwapStatus
            nextSwapStatus = GlesEglStatus.OK
            eglEvents += "swapBuffers:$status"
            if (status != GlesEglStatus.OK) {
                lastError = "swap $status"
            }
            return status
        }

        override fun destroy() {
            destroyCalls++
            isInitialized = false
            hasWindowSurface = false
            isWindowSurfaceCurrent = false
            lastAttachedSurface = null
        }
    }

    private class RecordingGlOps : GlesPlanetGlOps {
        private var nextProgramId = 1
        private var nextBufferId = 10

        var compileCalls: Int = 0
        val uploadedIndexCounts: MutableList<Int> = mutableListOf()
        val deletedBuffers: MutableList<GlesPlanetMeshBuffers> = mutableListOf()
        val deletedPrograms: MutableList<Int> = mutableListOf()

        override fun compileProgram(vsSrc: String, fsSrc: String): Int {
            compileCalls++
            return nextProgramId++
        }

        override fun uploadMesh(
            positions: FloatArray,
            normals: FloatArray,
            indices: IntArray,
        ): GlesPlanetMeshBuffers {
            uploadedIndexCounts += indices.size
            val vbo = nextBufferId++
            val ibo = nextBufferId++
            return GlesPlanetMeshBuffers(vboId = vbo, iboId = ibo, indexCount = indices.size)
        }

        override fun deleteMeshBuffers(buffers: GlesPlanetMeshBuffers) {
            deletedBuffers += buffers
        }

        override fun deleteProgram(program: Int) {
            deletedPrograms += program
        }
    }

    private class FakeSurfaceHolder(private val surf: Surface) : SurfaceHolder {
        var addCallbackCalls: Int = 0
        var removeCallbackCalls: Int = 0
        val fixedSizeCalls: MutableList<Pair<Int, Int>> = mutableListOf()
        var setSizeFromLayoutCalls: Int = 0

        override fun addCallback(callback: SurfaceHolder.Callback) {
            addCallbackCalls++
        }

        override fun removeCallback(callback: SurfaceHolder.Callback) {
            removeCallbackCalls++
        }

        override fun isCreating(): Boolean = false

        @Deprecated("Deprecated in SurfaceHolder")
        override fun setType(type: Int) = Unit

        override fun setFixedSize(width: Int, height: Int) {
            fixedSizeCalls += width to height
        }

        override fun setSizeFromLayout() {
            setSizeFromLayoutCalls++
        }

        override fun setFormat(format: Int) = Unit

        override fun setKeepScreenOn(screenOn: Boolean) = Unit

        override fun lockCanvas(): Canvas? = null

        override fun lockCanvas(dirty: Rect?): Canvas? = null

        override fun unlockCanvasAndPost(canvas: Canvas?) = Unit

        override fun getSurfaceFrame(): Rect = Rect(0, 0, 100, 100)

        override fun getSurface(): Surface = surf
    }

    private class FakeSurfaceView(
        context: Context,
        private val fakeHolder: FakeSurfaceHolder,
        var fakeDisplay: Display?,
    ) : SurfaceView(context) {
        override fun getHolder(): SurfaceHolder = fakeHolder

        override fun getDisplay(): Display? = fakeDisplay
    }

    private fun addSecondaryDisplay(refreshRateHz: Float): Display {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val displayManager = context.getSystemService(DisplayManager::class.java)
        val displayId = ShadowDisplayManager.addDisplay("w1920dp-h1080dp")
        val display = checkNotNull(displayManager.getDisplay(displayId)) {
            "Expected secondary display $displayId"
        }
        Shadows.shadowOf(display).setRefreshRate(refreshRateHz)
        return display
    }

    private fun attachAndCreateSurface(
        renderer: GlesPlanetRenderer,
        holder: FakeSurfaceHolder,
        display: Display? = null,
    ) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        renderer.attachSurface(FakeSurfaceView(context, holder, fakeDisplay = display))
        renderer.surfaceCreated(holder)
    }

    private fun createMeshes(): GeneratedPlanetMeshes {
        val terrain = PlanetMesh(
            positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = FloatArray(6),
            indices = intArrayOf(0, 1, 2, 2, 1, 0),
            vertexCount = 3,
        )
        val sea = PlanetMesh(
            positions = floatArrayOf(0f, 0f, 0f, 2f, 0f, 0f, 0f, 2f, 0f),
            normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
            uvs = FloatArray(6),
            indices = intArrayOf(0, 1, 2),
            vertexCount = 3,
        )
        return GeneratedPlanetMeshes(terrain = terrain, sea = sea)
    }

    private fun createRenderer(
        glContext: FakeGlesPlanetContext,
        glOps: GlesPlanetGlOps,
        settings: PlanetRenderSettings = PlanetRenderSettings.DEFAULT,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        performanceHintController: RenderPerformanceHintController? = null,
        autoLoadMeshes: Boolean = false,
        session: WorldSession = LocalWorldSession(PlanetParams(seed = 42L), "Tester"),
        meshComputeDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        meshUploadDispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
    ): GlesPlanetRenderer {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        return GlesPlanetRenderer(
            context = context,
            session = session,
            settings = settings,
            deviceTier = deviceTier,
            input = { MoveInput.NONE },
            glContext = glContext,
            glOps = glOps,
            autoLoadMeshes = autoLoadMeshes,
            performanceHintController = performanceHintController ?: RenderPerformanceHintController.create(context),
            meshComputeDispatcher = meshComputeDispatcher,
            meshUploadDispatcher = meshUploadDispatcher,
        )
    }

    private fun createValidSurface(): Pair<SurfaceTexture, Surface> {
        val texture = SurfaceTexture(0)
        return texture to Surface(texture)
    }

    @Test
    fun `surfaceCreated recovers from CONTEXT_LOST destroys old context reattaches and reuploads retained meshes`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val meshes = createMeshes()

        try {
            renderer.onMeshesLoaded(meshes)
            glContext.nextAttachStatus = GlesEglStatus.CONTEXT_LOST

            attachAndCreateSurface(renderer, holder)

            assertEquals("glContext.destroy() called once during recovery", 1, glContext.destroyCalls)
            assertEquals("glContext.attachWindowSurface() called with recovery surface", 1, glContext.attachWindowCalls)
            assertSame(surface, glContext.lastAttachedSurface)
            assertTrue("hasWindowSurface restored after recovery", glContext.hasWindowSurface)
            assertEquals("shader compiled on recovered context", 1, glOps.compileCalls)
            assertEquals(
                "avatar (24), terrain (6), and sea (3) uploaded after recovery",
                listOf(24, 6, 3),
                glOps.uploadedIndexCounts,
            )
            assertTrue("no glDeleteBuffers issued during context-loss recovery", glOps.deletedBuffers.isEmpty())
            assertTrue("no glDeleteProgram issued during context-loss recovery", glOps.deletedPrograms.isEmpty())
            assertSame("retainedMeshes kept after upload", meshes, renderer.retainedMeshes)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `doFrame recovers from CONTEXT_LOST on makeCurrentWindowStatus and swapBuffersStatus while retaining meshes`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val meshes = createMeshes()

        try {
            attachAndCreateSurface(renderer, holder)
            renderer.onMeshesLoaded(meshes)
            assertEquals(1, glOps.compileCalls)
            assertEquals(listOf(24, 6, 3), glOps.uploadedIndexCounts)

            // 1. CONTEXT_LOST on makeCurrentWindowStatus() in doFrame().
            glContext.nextMakeCurrentStatus = GlesEglStatus.CONTEXT_LOST
            renderer.doFrame(100_000_000L)

            assertEquals(1, glContext.destroyCalls)
            assertEquals(1, glContext.attachWindowCalls)
            assertEquals(2, glOps.compileCalls)
            assertEquals(listOf(24, 6, 3, 24, 6, 3), glOps.uploadedIndexCounts)
            assertTrue("no glDeleteBuffers on context loss", glOps.deletedBuffers.isEmpty())
            assertTrue("no glDeleteProgram on context loss", glOps.deletedPrograms.isEmpty())
            assertTrue("vsyncDirty flagged after recovery", renderer.vsyncDirty)

            // 2. CONTEXT_LOST on swapBuffersStatus() in doFrame().
            glContext.nextSwapStatus = GlesEglStatus.CONTEXT_LOST
            renderer.doFrame(200_000_000L)

            assertEquals(2, glContext.destroyCalls)
            assertEquals(2, glContext.attachWindowCalls)
            assertEquals(3, glOps.compileCalls)
            assertEquals(listOf(24, 6, 3, 24, 6, 3, 24, 6, 3), glOps.uploadedIndexCounts)
            assertTrue("no glDeleteBuffers on swap context loss", glOps.deletedBuffers.isEmpty())
            assertTrue("no glDeleteProgram on swap context loss", glOps.deletedPrograms.isEmpty())
            assertSame(meshes, renderer.retainedMeshes)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `onMeshesLoaded recovers from CONTEXT_LOST and uploads newly arrived meshes`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val meshes = createMeshes()

        try {
            attachAndCreateSurface(renderer, holder)
            assertEquals(listOf(24), glOps.uploadedIndexCounts)

            glContext.nextMakeCurrentStatus = GlesEglStatus.CONTEXT_LOST
            renderer.onMeshesLoaded(meshes)

            assertEquals(1, glContext.destroyCalls)
            assertEquals(1, glContext.attachWindowCalls)
            assertEquals(2, glOps.compileCalls)
            assertEquals(listOf(24, 24, 6, 3), glOps.uploadedIndexCounts)
            assertTrue("no glDelete* called on lost context", glOps.deletedBuffers.isEmpty())
            assertSame(meshes, renderer.retainedMeshes)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `context loss before mesh load finishes rebuilds context and avatar then uploads meshes when ready`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val meshes = createMeshes()

        try {
            attachAndCreateSurface(renderer, holder)
            assertNull(renderer.retainedMeshes)

            glContext.nextMakeCurrentStatus = GlesEglStatus.CONTEXT_LOST
            renderer.doFrame(100_000_000L)

            assertEquals(1, glContext.destroyCalls)
            assertEquals(2, glOps.compileCalls)
            assertEquals("only avatar uploaded before planet meshes arrive", listOf(24, 24), glOps.uploadedIndexCounts)

            renderer.onMeshesLoaded(meshes)
            assertEquals(listOf(24, 24, 6, 3), glOps.uploadedIndexCounts)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `handleContextLost initializes offscreen context when no valid surface exists`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            surface.release()
            assertFalse(surface.isValid)

            renderer.handleContextLost()

            assertEquals(1, glContext.destroyCalls)
            assertEquals("attachWindowSurface skipped when surface invalid", 0, glContext.attachWindowCalls)
            assertEquals("offscreen initialize() called for background recovery", 1, glContext.initializeCalls)
            assertTrue("offscreen context ready for next surfaceCreated()", glContext.isInitialized)
            assertFalse("no window surface attached while invalid", glContext.hasWindowSurface)
        } finally {
            renderer.destroy()
            tex.release()
        }
    }

    @Test
    fun `surfaceCreated skips posting frame callback when recovery attach fails`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            glContext.nextAttachStatus = GlesEglStatus.CONTEXT_LOST
            glContext.attachWindowSuccess = false

            attachAndCreateSurface(renderer, holder)

            assertEquals(1, glContext.destroyCalls)
            assertEquals(1, glContext.attachWindowCalls)
            assertFalse(glContext.hasWindowSurface)
            assertEquals("shader not compiled when attach fails", 0, glOps.compileCalls)

            // Subsequent doFrame skips drawing safely while hasWindowSurface is false.
            renderer.doFrame(100_000_000L)
            assertEquals(0, glContext.makeCurrentStatusCalls)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `resetGlHandles retains meshes and destroy clears retainedMeshes and deletes live GL resources`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val meshes = createMeshes()

        try {
            attachAndCreateSurface(renderer, holder)
            renderer.onMeshesLoaded(meshes)

            // resetGlHandles() must preserve retainedMeshes so recovery can re-upload them.
            renderer.resetGlHandles()
            assertSame(meshes, renderer.retainedMeshes)
            assertTrue(glOps.deletedBuffers.isEmpty())

            // Next doFrame re-uploads program, avatar, terrain, and sea from retainedMeshes.
            renderer.doFrame(100_000_000L)
            assertNotNull(renderer.retainedMeshes)
            assertEquals(2, glOps.compileCalls)
            assertEquals(listOf(24, 6, 3, 24, 6, 3), glOps.uploadedIndexCounts)

            // destroy() clears retainedMeshes and frees live GL buffers, program, and EGL context.
            renderer.destroy()
            assertNull("destroy() clears retainedMeshes for GC", renderer.retainedMeshes)
            assertEquals("terrain, sea, and avatar buffers deleted on destroy()", 3, glOps.deletedBuffers.size)
            assertEquals("program deleted on destroy()", 1, glOps.deletedPrograms.size)
            assertEquals("glContext.destroy() called on destroy()", 1, glContext.destroyCalls)
        } finally {
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `attachSurface tracks secondary display detaches prior surface and propagates display on surfaceCreated and surfaceChanged`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex1, surface1) = createValidSurface()
        val (tex2, surface2) = createValidSurface()
        val holder1 = FakeSurfaceHolder(surface1)
        val holder2 = FakeSurfaceHolder(surface2)
        val secondaryDisplay120 = addSecondaryDisplay(120f)
        val secondaryDisplay90 = addSecondaryDisplay(90f)
        val surfaceView1 = FakeSurfaceView(context, holder1, fakeDisplay = null)
        val surfaceView2 = FakeSurfaceView(context, holder2, fakeDisplay = secondaryDisplay120)

        try {
            // 1. Initial attach before window attachment (sv.display == null) safely keeps default display.
            renderer.attachSurface(surfaceView1)
            assertEquals(1, holder1.addCallbackCalls)
            assertEquals(1, holder1.removeCallbackCalls)
            assertEquals(60f, renderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)
            assertTrue(renderer.vsyncDirty)

            // 2. Display becomes available before surfaceCreated; surfaceCreated forwards attachedSurface.display.
            surfaceView1.fakeDisplay = secondaryDisplay120
            renderer.surfaceCreated(holder1)
            assertEquals(120f, renderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)

            // 3. Re-attaching a new SurfaceView detaches the previous surface holder callback and window surface.
            renderer.attachSurface(surfaceView2)
            assertEquals(2, holder1.removeCallbackCalls)
            assertEquals(1, holder2.addCallbackCalls)
            assertEquals(1, holder2.removeCallbackCalls)
            assertFalse("replacement attach detaches prior EGL window surface", glContext.hasWindowSurface)
            assertEquals(120f, renderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)

            // 4. surfaceChanged picks up a display change on the hosted SurfaceView.
            surfaceView2.fakeDisplay = secondaryDisplay90
            renderer.surfaceChanged(holder2, 0, 1920, 1080)
            assertEquals(90f, renderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)
            assertFalse("syncVSyncAndDisplayInfo clears vsyncDirty", renderer.vsyncDirty)
        } finally {
            renderer.destroy()
            surface1.release()
            tex1.release()
            surface2.release()
            tex2.release()
        }
    }

    @Test
    fun `surfaceCreated CONTEXT_LOST branch propagates attachedSurface display and direct surfaceCreated falls back to default display`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val secondaryDisplay120 = addSecondaryDisplay(120f)
        val surfaceView = FakeSurfaceView(context, holder, fakeDisplay = null)

        try {
            renderer.attachSurface(surfaceView)
            surfaceView.fakeDisplay = secondaryDisplay120
            glContext.nextAttachStatus = GlesEglStatus.CONTEXT_LOST

            renderer.surfaceCreated(holder)

            assertEquals(120f, renderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }

        // Attached surface with null display falls back cleanly to Display.DEFAULT_DISPLAY,
        // while direct surfaceCreated without attachSurface is rejected by SurfaceCallbackPolicy.
        val fallbackRenderer = createRenderer(FakeGlesPlanetContext(), RecordingGlOps())
        val (fallbackTex, fallbackSurface) = createValidSurface()
        val fallbackHolder = FakeSurfaceHolder(fallbackSurface)
        try {
            attachAndCreateSurface(fallbackRenderer, fallbackHolder, display = null)
            assertEquals(60f, fallbackRenderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)
        } finally {
            fallbackRenderer.destroy()
            fallbackSurface.release()
            fallbackTex.release()
        }
    }

    @Test
    fun `updateDisplay handles null safely and ignores calls after destroy`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val secondaryDisplay120 = addSecondaryDisplay(120f)
        val secondaryDisplay90 = addSecondaryDisplay(90f)
        val surfaceView = FakeSurfaceView(context, holder, fakeDisplay = null)

        try {
            renderer.attachSurface(surfaceView)
            renderer.surfaceCreated(holder)
            assertFalse("vsyncDirty cleared by surfaceCreated sync", renderer.vsyncDirty)

            // Null display is a safe no-op and does not dirty vsync.
            renderer.updateDisplay(null)
            assertEquals(60f, renderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)
            assertFalse(renderer.vsyncDirty)

            // Non-null display updates telemetry and marks vsyncDirty.
            renderer.updateDisplay(secondaryDisplay120)
            assertEquals(120f, renderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)
            assertTrue(renderer.vsyncDirty)

            // destroy() detaches callback and guards subsequent attachSurface / updateDisplay calls.
            renderer.destroy()
            assertTrue(holder.removeCallbackCalls >= 1)
            val addCallsBefore = holder.addCallbackCalls

            renderer.attachSurface(surfaceView)
            assertEquals(addCallsBefore, holder.addCallbackCalls)

            renderer.updateDisplay(secondaryDisplay90)
            assertEquals(120f, renderer.displayPowerMonitor.telemetry.value.refreshRateHz, 0.01f)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `doFrame schedules monotonic presentation timestamps for 30 FPS and 24 FPS caps and bypasses uncapped`() {
        val glContext = FakeGlesPlanetContext().apply { supportsPresentationTime = true }
        val glOps = RecordingGlOps()
        val renderer = createRenderer(
            glContext = glContext,
            glOps = glOps,
            settings = PlanetRenderSettings(frameRateCap = FrameRateCap.FPS_30),
        )
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            assertEquals("Swap interval stays 1 when presentation time is supported", listOf(1), glContext.appliedSwapIntervals)

            val period30 = GlesPresentationPacingPolicy.targetFramePeriodNanos(30f)
            renderer.doFrame(1_000_000_000L)
            renderer.doFrame(1_033_333_333L)
            renderer.doFrame(1_066_666_666L)

            assertEquals(3, glContext.recordedPresentationTimestamps.size)
            val ts0 = glContext.recordedPresentationTimestamps[0]!!
            val ts1 = glContext.recordedPresentationTimestamps[1]!!
            val ts2 = glContext.recordedPresentationTimestamps[2]!!
            assertEquals(period30, ts1 - ts0)
            assertEquals(period30, ts2 - ts1)

            // Switching to 24 FPS resets anchor and paces at 41.67 ms intervals.
            renderer.updateSettings(PlanetRenderSettings(frameRateCap = FrameRateCap.FPS_24))
            val period24 = GlesPresentationPacingPolicy.targetFramePeriodNanos(24f)
            renderer.doFrame(2_000_000_000L)
            renderer.doFrame(2_050_000_000L)
            val ts24a = glContext.recordedPresentationTimestamps[3]!!
            val ts24b = glContext.recordedPresentationTimestamps[4]!!
            assertEquals(period24, ts24b - ts24a)

            // Context loss resets the pacing anchor so the next frame re-anchors cleanly.
            renderer.handleContextLost(surface)
            renderer.doFrame(3_000_000_000L)
            val tsAfterRecovery = glContext.recordedPresentationTimestamps[5]!!
            assertTrue("Recovered frame should re-anchor near 3_000_000_000L", tsAfterRecovery >= 3_000_000_000L)

            // Uncapped native refresh rate bypasses presentation timestamp injection (passes null).
            renderer.updateSettings(PlanetRenderSettings(frameRateCap = FrameRateCap.AUTO, vsyncMode = VSyncMode.LOW_LATENCY))
            renderer.doFrame(3_050_000_000L)
            assertNull("Uncapped LOW_LATENCY must pass null presentation timestamp", glContext.recordedPresentationTimestamps.last())
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `falls back to dynamic setSwapInterval when EGL_ANDROID_presentation_time is absent`() {
        val glContext = FakeGlesPlanetContext().apply { supportsPresentationTime = false }
        val glOps = RecordingGlOps()
        val renderer = createRenderer(
            glContext = glContext,
            glOps = glOps,
            settings = PlanetRenderSettings(frameRateCap = FrameRateCap.FPS_30),
        )
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            assertEquals(
                "30 FPS on 60 Hz must forward swap interval 2 when presentation time is unsupported",
                2,
                glContext.appliedSwapIntervals.last(),
            )

            renderer.doFrame(1_000_000_000L)
            assertNull(
                "No presentation timestamp should be passed when extension is unsupported",
                glContext.recordedPresentationTimestamps.single(),
            )

            // Switching to uncapped restores swap interval 1.
            renderer.updateSettings(PlanetRenderSettings(frameRateCap = FrameRateCap.AUTO, vsyncMode = VSyncMode.LOW_LATENCY))
            renderer.doFrame(1_050_000_000L)
            assertEquals(1, glContext.appliedSwapIntervals.last())
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `GlesPlanetRenderer updates ADPF target FPS and power efficiency, reports frame durations, and closes session on destroy`() {
        val updatedTargets = mutableListOf<Long>()
        val preferPowerCalls = mutableListOf<Boolean>()
        val reportedWorkDurations = mutableListOf<Triple<Long, Long, Long>>()
        var closeCount = 0
        val fakeSession = object : PerformanceHintSessionAdapter {
            override fun reportActualWorkDuration(actualDurationNanos: Long) = Unit

            override fun reportActualWorkDuration(
                totalDurationNanos: Long,
                cpuDurationNanos: Long,
                gpuDurationNanos: Long,
                workPeriodStartTimestampNanos: Long,
            ) {
                reportedWorkDurations += Triple(totalDurationNanos, cpuDurationNanos, gpuDurationNanos)
            }

            override fun updateTargetWorkDuration(targetDurationNanos: Long) {
                updatedTargets += targetDurationNanos
            }

            override fun setPreferPowerEfficiency(enabled: Boolean) {
                preferPowerCalls += enabled
            }

            override fun close() {
                closeCount++
            }
        }
        val adpfController = RenderPerformanceHintController(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            sessionFactory = { _, _ -> fakeSession },
            tidProvider = { 7001 },
        )
        val glContext = FakeGlesPlanetContext().apply { supportsPresentationTime = true }
        val glOps = RecordingGlOps()
        val renderer = createRenderer(
            glContext = glContext,
            glOps = glOps,
            settings = PlanetRenderSettings(frameRateCap = FrameRateCap.AUTO),
            performanceHintController = adpfController,
        )
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            assertTrue("ADPF session should be active after surfaceCreated", adpfController.isActive)
            assertTrue("Initial normal mode should not enable preferPowerEfficiency", preferPowerCalls.isEmpty())

            // Rendering a frame reports structured CPU + GPU duration to ADPF.
            renderer.doFrame(1_000_000_000L)
            assertEquals(1, reportedWorkDurations.size)
            val (totalNs, cpuNs, gpuNs) = reportedWorkDurations.single()
            assertTrue("Reported total duration must be positive", totalNs > 0L)
            assertTrue("Reported CPU duration must be non-negative", cpuNs >= 0L)
            assertTrue("Reported GPU duration must be non-negative", gpuNs >= 0L)

            // Entering Battery Saver updates target FPS to 30 and enables preferPowerEfficiency.
            renderer.updateSettings(PlanetRenderSettings(batterySaverEnabled = true))
            renderer.doFrame(1_050_000_000L)
            assertEquals(listOf(true), preferPowerCalls)
            assertTrue(
                "Battery Saver should update ADPF target work duration to 30 FPS",
                updatedTargets.contains(RenderPerformanceHintController.targetWorkDurationNanosForFps(30f)),
            )

            // Leaving Battery Saver resets preferPowerEfficiency to false.
            renderer.updateSettings(PlanetRenderSettings(batterySaverEnabled = false))
            renderer.doFrame(1_100_000_000L)
            assertEquals(listOf(true, false), preferPowerCalls)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
        assertFalse("ADPF session must be closed after destroy()", adpfController.isActive)
        assertEquals(1, closeCount)
    }

    @Test
    fun `doFrame recovers from SURFACE_ERROR on makeCurrentWindowStatus and swapBuffersStatus without destroying GL resources`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val meshes = createMeshes()

        try {
            attachAndCreateSurface(renderer, holder)
            renderer.onMeshesLoaded(meshes)
            assertEquals(1, glContext.attachStatusCalls)
            assertEquals(0, glContext.detachCalls)
            assertEquals(1, glOps.compileCalls)
            assertEquals(listOf(24, 6, 3), glOps.uploadedIndexCounts)
            assertFalse("vsyncDirty cleared by surfaceCreated sync", renderer.vsyncDirty)

            // 1. SURFACE_ERROR on makeCurrentWindowStatus() in doFrame().
            glContext.nextMakeCurrentStatus = GlesEglStatus.SURFACE_ERROR
            renderer.doFrame(100_000_000L)

            assertEquals("broken surface detached on makeCurrent SURFACE_ERROR", 1, glContext.detachCalls)
            assertEquals("valid surface re-attached on makeCurrent SURFACE_ERROR", 2, glContext.attachStatusCalls)
            assertEquals("EGL context must not be destroyed on SURFACE_ERROR", 0, glContext.destroyCalls)
            assertEquals("shader program preserved across SURFACE_ERROR recovery", 1, glOps.compileCalls)
            assertEquals("meshes preserved without re-upload", listOf(24, 6, 3), glOps.uploadedIndexCounts)
            assertTrue("no glDeleteBuffers on SURFACE_ERROR", glOps.deletedBuffers.isEmpty())
            assertTrue("no glDeleteProgram on SURFACE_ERROR", glOps.deletedPrograms.isEmpty())
            assertTrue("window surface restored after recovery", glContext.hasWindowSurface)
            assertSame(surface, glContext.lastAttachedSurface)
            assertTrue("vsyncDirty flagged after surface recovery", renderer.vsyncDirty)
            assertTrue("surfaceScaleDirty flagged after surface recovery", renderer.surfaceScaleDirty)

            // Next frame renders normally without recreating resources.
            renderer.doFrame(200_000_000L)
            assertEquals(1, glContext.swapStatusCalls)
            assertFalse("vsyncDirty cleared on subsequent healthy frame", renderer.vsyncDirty)

            // 2. SURFACE_ERROR on swapBuffersStatus() in doFrame().
            glContext.nextSwapStatus = GlesEglStatus.SURFACE_ERROR
            renderer.doFrame(300_000_000L)

            assertEquals("broken surface detached on swap SURFACE_ERROR", 2, glContext.detachCalls)
            assertEquals("valid surface re-attached on swap SURFACE_ERROR", 3, glContext.attachStatusCalls)
            assertEquals("EGL context must not be destroyed on swap SURFACE_ERROR", 0, glContext.destroyCalls)
            assertEquals("shader program preserved across swap SURFACE_ERROR recovery", 1, glOps.compileCalls)
            assertTrue("window surface restored after swap recovery", glContext.hasWindowSurface)
            assertTrue("vsyncDirty flagged after swap surface recovery", renderer.vsyncDirty)
            assertTrue("surfaceScaleDirty flagged after swap surface recovery", renderer.surfaceScaleDirty)

            // Subsequent frame swaps cleanly again.
            renderer.doFrame(400_000_000L)
            assertEquals(3, glContext.swapStatusCalls)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `doFrame SURFACE_ERROR escalates to handleContextLost when reattach returns CONTEXT_LOST`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val meshes = createMeshes()

        try {
            attachAndCreateSurface(renderer, holder)
            renderer.onMeshesLoaded(meshes)
            assertEquals(1, glOps.compileCalls)

            glContext.nextMakeCurrentStatus = GlesEglStatus.SURFACE_ERROR
            glContext.nextAttachStatus = GlesEglStatus.CONTEXT_LOST
            renderer.doFrame(100_000_000L)

            assertEquals("window surface detached before re-attach attempt", 1, glContext.detachCalls)
            assertEquals("re-attach attempted once via attachWindowSurfaceStatus", 2, glContext.attachStatusCalls)
            assertEquals("CONTEXT_LOST on re-attach escalates to glContext.destroy()", 1, glContext.destroyCalls)
            assertEquals("handleContextLost re-attaches window surface", 1, glContext.attachWindowCalls)
            assertTrue("window surface restored by context-loss recovery", glContext.hasWindowSurface)
            assertEquals("shader recompiled on recreated context", 2, glOps.compileCalls)
            assertEquals(
                "retained meshes re-uploaded after escalation",
                listOf(24, 6, 3, 24, 6, 3),
                glOps.uploadedIndexCounts,
            )
            assertTrue("no glDeleteBuffers issued during context-loss escalation", glOps.deletedBuffers.isEmpty())
            assertTrue("no glDeleteProgram issued during context-loss escalation", glOps.deletedPrograms.isEmpty())
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `doFrame SURFACE_ERROR stays cleanly detached when surface is invalid or immediate reattach fails`() {
        // Case 1: Released (invalid) surface stays detached without attempting re-attach or spinning.
        val invalidCtx = FakeGlesPlanetContext()
        val invalidOps = RecordingGlOps()
        val invalidRenderer = createRenderer(invalidCtx, invalidOps)
        val (tex1, surface1) = createValidSurface()
        val holder1 = FakeSurfaceHolder(surface1)

        try {
            attachAndCreateSurface(invalidRenderer, holder1)
            surface1.release()
            assertFalse(surface1.isValid)

            invalidCtx.nextMakeCurrentStatus = GlesEglStatus.SURFACE_ERROR
            invalidRenderer.doFrame(100_000_000L)

            assertEquals("broken surface detached", 1, invalidCtx.detachCalls)
            assertEquals("no re-attach attempted for invalid surface", 1, invalidCtx.attachStatusCalls)
            assertEquals("GL context preserved on pbuffer", 0, invalidCtx.destroyCalls)
            assertFalse("window surface remains detached", invalidCtx.hasWindowSurface)

            val makeCurrentBefore = invalidCtx.makeCurrentStatusCalls
            invalidRenderer.doFrame(200_000_000L)
            assertEquals(
                "subsequent doFrame must skip cleanly while detached",
                makeCurrentBefore,
                invalidCtx.makeCurrentStatusCalls,
            )
        } finally {
            invalidRenderer.destroy()
            tex1.release()
        }

        // Case 2: Valid surface whose immediate re-attach fails stays detached to prevent tight retry loops.
        val failingCtx = FakeGlesPlanetContext()
        val failingOps = RecordingGlOps()
        val failingRenderer = createRenderer(failingCtx, failingOps)
        val (tex2, surface2) = createValidSurface()
        val holder2 = FakeSurfaceHolder(surface2)

        try {
            attachAndCreateSurface(failingRenderer, holder2)
            failingCtx.nextSwapStatus = GlesEglStatus.SURFACE_ERROR
            failingCtx.nextAttachStatus = GlesEglStatus.SURFACE_ERROR
            failingRenderer.doFrame(100_000_000L)

            assertEquals("broken surface detached", 1, failingCtx.detachCalls)
            assertEquals("single immediate re-attach attempted", 2, failingCtx.attachStatusCalls)
            assertEquals("GL context preserved on pbuffer", 0, failingCtx.destroyCalls)
            assertFalse("window surface stays detached after failed immediate re-attach", failingCtx.hasWindowSurface)

            val makeCurrentBefore = failingCtx.makeCurrentStatusCalls
            val attachBefore = failingCtx.attachStatusCalls
            failingRenderer.doFrame(200_000_000L)
            assertEquals("no tight retry loop on subsequent frame", makeCurrentBefore, failingCtx.makeCurrentStatusCalls)
            assertEquals("no repeated attach attempts until SurfaceHolder callback", attachBefore, failingCtx.attachStatusCalls)
        } finally {
            failingRenderer.destroy()
            surface2.release()
            tex2.release()
        }
    }

    @Test
    fun `handleSurfaceError is a no-op after destroy`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            renderer.destroy()
            val detachBefore = glContext.detachCalls
            val attachBefore = glContext.attachStatusCalls

            renderer.handleSurfaceError(surface)

            assertEquals("destroyed renderer must not detach surface", detachBefore, glContext.detachCalls)
            assertEquals("destroyed renderer must not re-attach surface", attachBefore, glContext.attachStatusCalls)
        } finally {
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `attachSurface replacement detaches prior EGL window surface and ignores stale holder callbacks`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex1, surface1) = createValidSurface()
        val (tex2, surface2) = createValidSurface()
        val holder1 = FakeSurfaceHolder(surface1)
        val holder2 = FakeSurfaceHolder(surface2)
        val surfaceView1 = FakeSurfaceView(context, holder1, fakeDisplay = null)
        val surfaceView2 = FakeSurfaceView(context, holder2, fakeDisplay = null)

        try {
            renderer.attachSurface(surfaceView1)
            renderer.surfaceCreated(holder1)
            assertTrue(glContext.hasWindowSurface)
            assertSame(surface1, glContext.lastAttachedSurface)

            // Re-attaching the same SurfaceView deduplicates callbacks without detaching EGL surface.
            val detachBeforeSameAttach = glContext.detachCalls
            renderer.attachSurface(surfaceView1)
            assertEquals(detachBeforeSameAttach, glContext.detachCalls)
            assertTrue(glContext.hasWindowSurface)

            // Replacing SurfaceView immediately detaches the prior window surface even before surfaceCreated(holder2).
            renderer.attachSurface(surfaceView2)
            assertEquals(detachBeforeSameAttach + 1, glContext.detachCalls)
            assertFalse(glContext.hasWindowSurface)

            // New holder attaches its window surface.
            renderer.surfaceCreated(holder2)
            assertTrue(glContext.hasWindowSurface)
            assertSame(surface2, glContext.lastAttachedSurface)

            // Stale surfaceCreated, surfaceChanged, and surfaceDestroyed from holder1 must be ignored.
            val attachCallsBeforeStale = glContext.attachStatusCalls
            val makeCurrentCallsBeforeStale = glContext.makeCurrentStatusCalls
            val detachCallsBeforeStale = glContext.detachCalls
            renderer.surfaceCreated(holder1)
            renderer.surfaceChanged(holder1, 0, 640, 480)
            renderer.surfaceDestroyed(holder1)
            assertEquals(attachCallsBeforeStale, glContext.attachStatusCalls)
            assertEquals(makeCurrentCallsBeforeStale, glContext.makeCurrentStatusCalls)
            assertEquals(detachCallsBeforeStale, glContext.detachCalls)
            assertTrue(glContext.hasWindowSurface)
            assertSame(surface2, glContext.lastAttachedSurface)

            // After destroy(), callbacks for the active holder2 are also ignored.
            renderer.destroy()
            val detachAfterDestroy = glContext.detachCalls
            renderer.surfaceCreated(holder2)
            renderer.surfaceChanged(holder2, 0, 800, 600)
            renderer.surfaceDestroyed(holder2)
            assertEquals(detachAfterDestroy, glContext.detachCalls)
        } finally {
            renderer.destroy()
            surface1.release()
            tex1.release()
            surface2.release()
            tex2.release()
        }
    }

    @Test
    fun `invalid replacement drains aggressive trim queued while previous EGL surface was running`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex1, surface1) = createValidSurface()
        val (tex2, surface2) = createValidSurface()
        val holder1 = FakeSurfaceHolder(surface1)
        val holder2 = FakeSurfaceHolder(surface2)

        try {
            attachAndCreateSurface(renderer, holder1)
            renderer.onMeshesLoaded(createMeshes())
            assertEquals(listOf(24, 6, 3), glOps.uploadedIndexCounts)
            renderer.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertTrue(glOps.deletedBuffers.isEmpty())

            surface2.release()
            assertFalse(surface2.isValid)
            renderer.attachSurface(FakeSurfaceView(context, holder2, fakeDisplay = null))
            assertFalse(glContext.hasWindowSurface)
            // No replacement surfaceCreated and stale destruction must be ignored.
            renderer.surfaceDestroyed(holder1)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            // Aggressive trim deletes the recreatable avatar buffers (24 indices).
            assertEquals(listOf(24), glOps.deletedBuffers.map { it.indexCount })
            assertFalse(glContext.hasWindowSurface)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, glOps.deletedBuffers.size)
        } finally {
            renderer.destroy()
            surface1.release()
            surface2.release()
            tex1.release()
            tex2.release()
        }
    }

    @Test
    fun `doFrame binds window surface before setSwapInterval after offscreen bind and preserves ADPF accounting`() {
        val reportedWorkDurations = mutableListOf<Triple<Long, Long, Long>>()
        val fakeSession = object : PerformanceHintSessionAdapter {
            override fun reportActualWorkDuration(actualDurationNanos: Long) = Unit

            override fun reportActualWorkDuration(
                totalDurationNanos: Long,
                cpuDurationNanos: Long,
                gpuDurationNanos: Long,
                workPeriodStartTimestampNanos: Long,
            ) {
                reportedWorkDurations += Triple(totalDurationNanos, cpuDurationNanos, gpuDurationNanos)
            }

            override fun updateTargetWorkDuration(targetDurationNanos: Long) = Unit

            override fun setPreferPowerEfficiency(enabled: Boolean) = Unit

            override fun close() = Unit
        }
        val adpfController = RenderPerformanceHintController(
            sdkInt = Build.VERSION_CODES.VANILLA_ICE_CREAM,
            sessionFactory = { _, _ -> fakeSession },
            tidProvider = { 7002 },
        )
        val glContext = FakeGlesPlanetContext().apply { supportsPresentationTime = false }
        val glOps = RecordingGlOps()
        val renderer = createRenderer(
            glContext = glContext,
            glOps = glOps,
            settings = PlanetRenderSettings(frameRateCap = FrameRateCap.AUTO),
            performanceHintController = adpfController,
        )
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            assertEquals(listOf(1), glContext.appliedSwapIntervals)
            assertEquals(0, glContext.rejectedSwapIntervalCalls)

            // Simulate an offscreen pbuffer bind (e.g. stopped memory trim) while windowSurface stays attached.
            assertEquals(GlesEglStatus.OK, glContext.makeCurrentOffscreenStatus())
            assertFalse(glContext.isWindowSurfaceCurrent)

            // Switch to 30 FPS (swap interval 2 on 60 Hz) while pbuffer is bound.
            renderer.updateSettings(PlanetRenderSettings(frameRateCap = FrameRateCap.FPS_30))
            glContext.eglEvents.clear()

            // If makeCurrentWindowStatus fails with NOT_READY, setSwapInterval must be skipped and retried later.
            glContext.nextMakeCurrentStatus = GlesEglStatus.NOT_READY
            renderer.doFrame(1_000_000_000L)
            assertEquals(0, glContext.rejectedSwapIntervalCalls)
            assertEquals(listOf("makeCurrentWindow:NOT_READY"), glContext.eglEvents)
            assertEquals(listOf(1), glContext.appliedSwapIntervals)

            // Next frame binds windowSurface first, then applies swap interval 2 before swapping.
            glContext.eglEvents.clear()
            renderer.doFrame(1_050_000_000L)
            assertEquals(0, glContext.rejectedSwapIntervalCalls)
            assertEquals(
                listOf("makeCurrentWindow:OK", "setSwapInterval:2", "swapBuffers:OK"),
                glContext.eglEvents,
            )
            assertEquals(listOf(1, 2), glContext.appliedSwapIntervals)
            assertEquals(1, reportedWorkDurations.size)
            assertEquals(
                "ADPF must exclude swap wait from GPU duration when appliedSwapInterval == 2",
                0L,
                reportedWorkDurations.single().third,
            )

            // Returning to uncapped after another offscreen bind also binds windowSurface before restoring interval 1.
            assertEquals(GlesEglStatus.OK, glContext.makeCurrentOffscreenStatus())
            renderer.updateSettings(PlanetRenderSettings(frameRateCap = FrameRateCap.AUTO, vsyncMode = VSyncMode.LOW_LATENCY))
            glContext.eglEvents.clear()
            renderer.doFrame(1_100_000_000L)
            assertEquals(0, glContext.rejectedSwapIntervalCalls)
            assertEquals(
                listOf("makeCurrentWindow:OK", "setSwapInterval:1", "swapBuffers:OK"),
                glContext.eglEvents,
            )
            assertEquals(listOf(1, 2, 1), glContext.appliedSwapIntervals)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `delayed scaled buffer echoes across Battery Saver and PiP transitions do not overwrite native size`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val surfaceView = FakeSurfaceView(context, holder, fakeDisplay = null).apply {
            layout(0, 0, 1080, 2400)
        }

        try {
            renderer.attachSurface(surfaceView)
            renderer.surfaceCreated(holder)
            renderer.surfaceChanged(holder, 0, 1080, 2400)
            assertTrue(holder.fixedSizeCalls.isEmpty())
            assertEquals(0, holder.setSizeFromLayoutCalls)

            // 1. Enable Battery Saver (0.72x -> 778x1728).
            renderer.updateSettings(PlanetRenderSettings(batterySaverEnabled = true))
            renderer.doFrame(1_000_000_000L)
            assertEquals(listOf(778 to 1728), holder.fixedSizeCalls)

            // 2. Enter PiP before the 0.72x surfaceChanged echo arrives (0.65x -> 702x1560).
            renderer.updatePictureInPictureMode(true)
            assertEquals(listOf(778 to 1728, 702 to 1560), holder.fixedSizeCalls)

            // 3. Delayed 0.72x buffer echo arrives while PiP is active; layout size (1080x2400)
            // must preserve native dimensions instead of compounding 0.65x on top of 778x1728.
            renderer.surfaceChanged(holder, 0, 778, 1728)
            assertEquals(listOf(778 to 1728, 702 to 1560), holder.fixedSizeCalls)

            // 4. Exit Battery Saver and PiP to restore native size, then receive a delayed 0.65x echo.
            renderer.updateSettings(PlanetRenderSettings(batterySaverEnabled = false))
            renderer.updatePictureInPictureMode(false)
            assertEquals(1, holder.setSizeFromLayoutCalls)
            renderer.surfaceChanged(holder, 0, 702, 1560)
            assertEquals(listOf(778 to 1728, 702 to 1560), holder.fixedSizeCalls)

            // 5. Re-enabling Battery Saver must still scale from 1080x2400, not the delayed 702x1560 echo.
            renderer.updateSettings(PlanetRenderSettings(batterySaverEnabled = true))
            renderer.doFrame(2_000_000_000L)
            assertEquals(listOf(778 to 1728, 702 to 1560, 778 to 1728), holder.fixedSizeCalls)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `layout resize while fixed-size scaling is active updates native dimensions on scale transition`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val surfaceView = FakeSurfaceView(context, holder, fakeDisplay = null).apply {
            layout(0, 0, 1080, 2400)
        }

        try {
            renderer.attachSurface(surfaceView)
            renderer.surfaceCreated(holder)
            renderer.surfaceChanged(holder, 0, 1080, 2400)

            // Enter Battery Saver (0.72x of 1080x2400 -> 778x1728).
            renderer.updateSettings(PlanetRenderSettings(batterySaverEnabled = true))
            renderer.doFrame(1_000_000_000L)
            assertEquals(listOf(778 to 1728), holder.fixedSizeCalls)

            // Simulate orientation/layout resize without a surfaceChanged callback (fixed-size buffer).
            surfaceView.layout(0, 0, 2400, 1080)

            // Entering PiP must sync the new layout dimensions (0.65x of 2400x1080 -> 1560x702).
            renderer.updatePictureInPictureMode(true)
            assertEquals(listOf(778 to 1728, 1560 to 702), holder.fixedSizeCalls)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `unmeasured zero-size SurfaceView falls back to buffer dimensions without clobbering native size`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val surfaceView = FakeSurfaceView(context, holder, fakeDisplay = null)
        assertEquals(0, surfaceView.width)
        assertEquals(0, surfaceView.height)

        try {
            renderer.attachSurface(surfaceView)
            renderer.surfaceCreated(holder)
            renderer.surfaceChanged(holder, 0, 1080, 2400)
            assertTrue(holder.fixedSizeCalls.isEmpty())

            // Battery Saver scales from the buffer-dimension fallback (778x1728) despite 0x0 view size.
            renderer.updateSettings(PlanetRenderSettings(batterySaverEnabled = true))
            renderer.doFrame(1_000_000_000L)
            assertEquals(listOf(778 to 1728), holder.fixedSizeCalls)

            // Exiting Battery Saver restores native layout size cleanly.
            renderer.updateSettings(PlanetRenderSettings(batterySaverEnabled = false))
            renderer.doFrame(2_000_000_000L)
            assertEquals(1, holder.setSizeFromLayoutCalls)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `planet renderer tracks draw calls and triangles per frame and resets on context loss`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)
        val surfaceView = FakeSurfaceView(context, holder, fakeDisplay = null).apply {
            layout(0, 0, 1080, 2400)
        }

        try {
            renderer.onMeshesLoaded(createMeshes())
            renderer.attachSurface(surfaceView)
            renderer.surfaceCreated(holder)
            renderer.surfaceChanged(holder, 0, 1080, 2400)

            assertEquals(0, renderer.frameCounters.drawCalls)
            assertEquals(0, renderer.frameCounters.triangleCount)

            renderer.doFrame(1_000_000_000L)
            val expectedTriangles = glOps.uploadedIndexCounts.sumOf { it / 3 }
            assertEquals(3, renderer.frameCounters.drawCalls)
            assertEquals(11, expectedTriangles)
            assertEquals(expectedTriangles, renderer.frameCounters.triangleCount)

            // Subsequent frame resets counters instead of accumulating across frames.
            renderer.doFrame(2_000_000_000L)
            assertEquals(3, renderer.frameCounters.drawCalls)
            assertEquals(expectedTriangles, renderer.frameCounters.triangleCount)

            // Context loss resets GL handles and frameCounters cleanly.
            renderer.handleContextLost()
            assertEquals(0, renderer.frameCounters.drawCalls)
            assertEquals(0, renderer.frameCounters.triangleCount)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    private fun expectedIndexCount(resolution: Int): Int = 12 * resolution * resolution * 3

    private fun expectedVertexCount(resolution: Int): Int = 6 * (resolution + 1) * (resolution + 1)

    @Test
    fun `runtime tier downgrade to CONSTRAINED reloads planet meshes to 24x16 and replaces GL buffers`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(
            glContext = glContext,
            glOps = glOps,
            settings = PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH),
            deviceTier = DeviceTier.STANDARD,
            autoLoadMeshes = true,
        )
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            assertEquals(PlanetMeshResolution(48, 32), renderer.requestedMeshResolution)
            attachAndCreateSurface(renderer, holder)
            assertEquals(
                listOf(24, expectedIndexCount(48), expectedIndexCount(32)),
                glOps.uploadedIndexCounts,
            )
            assertTrue(glOps.deletedBuffers.isEmpty())

            // Async GPU reclassification downgrades to CONSTRAINED; next frame drains tier and reloads 24/16 meshes.
            renderer.applyDeviceTier(DeviceTier.CONSTRAINED)
            renderer.doFrame(100_000_000L)

            assertEquals(PlanetMeshResolution(24, 16), renderer.requestedMeshResolution)
            val meshes = checkNotNull(renderer.retainedMeshes)
            assertEquals(expectedVertexCount(24), meshes.terrain.vertexCount)
            assertEquals(expectedVertexCount(16), meshes.sea.vertexCount)
            assertEquals(
                listOf(expectedIndexCount(48), expectedIndexCount(32)),
                glOps.deletedBuffers.map { it.indexCount },
            )
            assertEquals(
                listOf(
                    24,
                    expectedIndexCount(48),
                    expectedIndexCount(32),
                    expectedIndexCount(24),
                    expectedIndexCount(16),
                ),
                glOps.uploadedIndexCounts,
            )
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `battery saver toggle and graphics preset changes reload planet meshes at runtime`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(
            glContext = glContext,
            glOps = glOps,
            settings = PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH),
            deviceTier = DeviceTier.STANDARD,
            autoLoadMeshes = true,
        )
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            assertEquals(PlanetMeshResolution(48, 32), renderer.requestedMeshResolution)

            // Enabling Battery Saver downgrades meshes to 24/16 immediately.
            renderer.updateSettings(PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH, batterySaverEnabled = true))
            assertEquals(PlanetMeshResolution(24, 16), renderer.requestedMeshResolution)
            assertEquals(expectedVertexCount(24), renderer.retainedMeshes?.terrain?.vertexCount)
            assertEquals(expectedVertexCount(16), renderer.retainedMeshes?.sea?.vertexCount)

            // Disabling Battery Saver on LOW_MID preset reloads to 36/24.
            renderer.updateSettings(PlanetRenderSettings.fromPreset(GraphicsPreset.LOW_MID, batterySaverEnabled = false))
            assertEquals(PlanetMeshResolution(36, 24), renderer.requestedMeshResolution)
            assertEquals(expectedVertexCount(36), renderer.retainedMeshes?.terrain?.vertexCount)
            assertEquals(expectedVertexCount(24), renderer.retainedMeshes?.sea?.vertexCount)

            // Switching to LOW preset reloads to 24/16.
            renderer.updateSettings(PlanetRenderSettings.fromPreset(GraphicsPreset.LOW))
            assertEquals(PlanetMeshResolution(24, 16), renderer.requestedMeshResolution)
            assertEquals(expectedVertexCount(24), renderer.retainedMeshes?.terrain?.vertexCount)
            assertEquals(expectedVertexCount(16), renderer.retainedMeshes?.sea?.vertexCount)

            // Switching back to HIGH restores 48/32.
            renderer.updateSettings(PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH))
            assertEquals(PlanetMeshResolution(48, 32), renderer.requestedMeshResolution)
            assertEquals(expectedVertexCount(48), renderer.retainedMeshes?.terrain?.vertexCount)
            assertEquals(expectedVertexCount(32), renderer.retainedMeshes?.sea?.vertexCount)
            assertEquals(
                listOf(
                    expectedIndexCount(48),
                    expectedIndexCount(32),
                    expectedIndexCount(24),
                    expectedIndexCount(16),
                    expectedIndexCount(36),
                    expectedIndexCount(24),
                    expectedIndexCount(24),
                    expectedIndexCount(16),
                ),
                glOps.deletedBuffers.map { it.indexCount },
            )
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `stale in-flight mesh reload is discarded when superseded by a newer resolution`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val baseSession = LocalWorldSession(PlanetParams(seed = 42L), "Tester")
        val firstReloadStarted = CountDownLatch(1)
        val releaseFirstReload = CountDownLatch(1)
        val latestReloadUploaded = CountDownLatch(1)
        val blockNextLoad = AtomicInteger(0)

        val instrumentedSession = object : WorldSession by baseSession {
            override fun heightAt(direction: Vec3d): Double {
                if (blockNextLoad.compareAndSet(1, 0)) {
                    firstReloadStarted.countDown()
                    val _ = releaseFirstReload.await(5, TimeUnit.SECONDS)
                }
                return baseSession.heightAt(direction)
            }
        }

        val computeExecutor = Executors.newFixedThreadPool(2) { r -> Thread(r, "gles-mesh-reload-test") }
        val computeDispatcher = computeExecutor.asCoroutineDispatcher()
        val uploadExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, "gles-mesh-upload-test") }
        val uploadDispatcher = uploadExecutor.asCoroutineDispatcher()

        val initialUploaded = CountDownLatch(1)
        val trackingGlOps = object : GlesPlanetGlOps by glOps {
            override fun uploadMesh(
                positions: FloatArray,
                normals: FloatArray,
                indices: IntArray,
            ): GlesPlanetMeshBuffers {
                val res = glOps.uploadMesh(positions, normals, indices)
                if (indices.size == expectedIndexCount(32)) {
                    initialUploaded.countDown()
                } else if (indices.size == expectedIndexCount(16)) {
                    latestReloadUploaded.countDown()
                }
                return res
            }
        }

        val renderer = createRenderer(
            glContext = glContext,
            glOps = trackingGlOps,
            settings = PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH),
            deviceTier = DeviceTier.STANDARD,
            autoLoadMeshes = true,
            session = instrumentedSession,
            meshComputeDispatcher = computeDispatcher,
            meshUploadDispatcher = uploadDispatcher,
        )
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            assertTrue("initial 48/32 meshes uploaded", initialUploaded.await(5, TimeUnit.SECONDS))

            // Start a LOW_MID (36/24) reload that blocks in heightAt, then supersede with LOW (24/16).
            blockNextLoad.set(1)
            renderer.updateSettings(PlanetRenderSettings.fromPreset(GraphicsPreset.LOW_MID))
            assertTrue("first reload entered heightAt", firstReloadStarted.await(5, TimeUnit.SECONDS))

            renderer.updateSettings(PlanetRenderSettings.fromPreset(GraphicsPreset.LOW))
            assertTrue("superseding 24/16 reload uploaded", latestReloadUploaded.await(5, TimeUnit.SECONDS))

            // Unblock the stale 36/24 load and wait for upload thread to drain.
            releaseFirstReload.countDown()
            val drained = CountDownLatch(1)
            uploadExecutor.execute { drained.countDown() }
            assertTrue(drained.await(5, TimeUnit.SECONDS))

            assertEquals(PlanetMeshResolution(24, 16), renderer.requestedMeshResolution)
            assertEquals(expectedVertexCount(24), renderer.retainedMeshes?.terrain?.vertexCount)
            assertEquals(expectedVertexCount(16), renderer.retainedMeshes?.sea?.vertexCount)
            assertFalse(
                "stale 36/24 mesh must never be uploaded",
                glOps.uploadedIndexCounts.contains(expectedIndexCount(36)),
            )
        } finally {
            releaseFirstReload.countDown()
            renderer.destroy()
            computeDispatcher.close()
            uploadDispatcher.close()
            computeExecutor.shutdownNow()
            uploadExecutor.shutdownNow()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `mesh reload while detached or NOT_READY marks dirty and re-uploads on next surfaceCreated or doFrame`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(
            glContext = glContext,
            glOps = glOps,
            settings = PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH),
            deviceTier = DeviceTier.STANDARD,
            autoLoadMeshes = true,
        )
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            assertEquals(
                listOf(24, expectedIndexCount(48), expectedIndexCount(32)),
                glOps.uploadedIndexCounts,
            )

            // 1. Detach window surface; reload completes while detached (meshesUploadDirty = true).
            renderer.surfaceDestroyed(holder)
            renderer.updateSettings(PlanetRenderSettings.fromPreset(GraphicsPreset.LOW))
            assertEquals(expectedVertexCount(24), renderer.retainedMeshes?.terrain?.vertexCount)
            assertEquals(
                "no GL upload while detached",
                listOf(24, expectedIndexCount(48), expectedIndexCount(32)),
                glOps.uploadedIndexCounts,
            )
            assertTrue("old buffers retained until surface re-attaches", glOps.deletedBuffers.isEmpty())

            // Re-attaching surface uploads the dirty 24/16 meshes and deletes old 48/32 buffers.
            renderer.surfaceCreated(holder)
            assertEquals(
                listOf(expectedIndexCount(48), expectedIndexCount(32)),
                glOps.deletedBuffers.map { it.indexCount },
            )
            assertEquals(
                listOf(
                    24,
                    expectedIndexCount(48),
                    expectedIndexCount(32),
                    expectedIndexCount(24),
                    expectedIndexCount(16),
                ),
                glOps.uploadedIndexCounts,
            )

            // Subsequent frame does not re-upload cleanly uploaded meshes.
            renderer.doFrame(100_000_000L)
            assertEquals(5, glOps.uploadedIndexCounts.size)

            // 2. Reload completes while makeCurrentWindowStatus() returns NOT_READY; next doFrame re-uploads.
            glContext.nextMakeCurrentStatus = GlesEglStatus.NOT_READY
            renderer.updateSettings(PlanetRenderSettings.fromPreset(GraphicsPreset.HIGH))
            assertEquals(expectedVertexCount(48), renderer.retainedMeshes?.terrain?.vertexCount)
            assertEquals("upload deferred on NOT_READY", 5, glOps.uploadedIndexCounts.size)

            renderer.doFrame(200_000_000L)
            assertEquals(
                listOf(
                    expectedIndexCount(48),
                    expectedIndexCount(32),
                    expectedIndexCount(24),
                    expectedIndexCount(16),
                ),
                glOps.deletedBuffers.map { it.indexCount },
            )
            assertEquals(
                listOf(
                    24,
                    expectedIndexCount(48),
                    expectedIndexCount(32),
                    expectedIndexCount(24),
                    expectedIndexCount(16),
                    expectedIndexCount(48),
                    expectedIndexCount(32),
                ),
                glOps.uploadedIndexCounts,
            )
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }

    @Test
    fun `GlesPlanetRenderer always requests single-sample ES 2_0 configs across attach and recovery paths`() {
        val glContext = FakeGlesPlanetContext()
        val glOps = RecordingGlOps()
        val renderer = createRenderer(glContext, glOps)
        val (tex, surface) = createValidSurface()
        val holder = FakeSurfaceHolder(surface)

        try {
            attachAndCreateSurface(renderer, holder)
            renderer.handleSurfaceError(surface)
            renderer.handleContextLost(surface)
            renderer.surfaceDestroyed(holder)
            renderer.handleContextLost(null)

            assertEquals(2, glContext.attachStatusCalls)
            assertEquals(1, glContext.attachWindowCalls)
            assertEquals(1, glContext.initializeCalls)
            assertEquals(listOf(false, false, false, false), glContext.recordedAllowEs2WindowMsaa)
        } finally {
            renderer.destroy()
            surface.release()
            tex.release()
        }
    }
}
