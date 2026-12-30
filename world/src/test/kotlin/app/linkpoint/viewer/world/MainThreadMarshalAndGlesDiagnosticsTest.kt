package app.linkpoint.viewer.world

import android.os.Handler
import android.os.HandlerThread
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesSceneDiagnostics
import app.linkpoint.viewer.world.shared.MainThreadMarshal
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
class MainThreadMarshalAndGlesDiagnosticsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `runOnMainThreadBounded runs inline when already on target looper thread`() {
        val thread = HandlerThread("marshal-inline-test").apply { start() }
        try {
            val handler = Handler(thread.looper)
            val callerThreadRef = AtomicReference<Thread?>()
            val executedThreadRef = AtomicReference<Thread?>()
            val done = CountDownLatch(1)

            val _ = handler.post {
                callerThreadRef.set(Thread.currentThread())
                val value = MainThreadMarshal.runOnMainThreadBounded(
                    mainHandler = handler,
                    operationName = "inline-check",
                ) {
                    executedThreadRef.set(Thread.currentThread())
                    42
                }
                assertEquals(42, value)
                done.countDown()
            }

            assertTrue("Expected inline check to finish promptly", done.await(2, TimeUnit.SECONDS))
            assertSame(thread, callerThreadRef.get())
            assertSame(thread, executedThreadRef.get())
        } finally {
            val _ = thread.quitSafely()
        }
    }

    @Test
    fun `runOnMainThreadBounded marshals background calls onto target looper thread`() {
        val targetThread = HandlerThread("marshal-target-test").apply { start() }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val handler = Handler(targetThread.looper)
            val executedOnRef = AtomicReference<Thread?>()

            val result = worker.submit(
                Callable {
                    MainThreadMarshal.runOnMainThreadBounded(
                        mainHandler = handler,
                        operationName = "off-thread-check",
                    ) {
                        executedOnRef.set(Thread.currentThread())
                        "captured-on-target"
                    }
                },
            ).get(2, TimeUnit.SECONDS)

            assertEquals("captured-on-target", result)
            assertSame(targetThread, executedOnRef.get())
        } finally {
            worker.shutdownNow()
            val _ = targetThread.quitSafely()
        }
    }

    @Test
    fun `runOnMainThreadBounded propagates exceptions from target thread`() {
        val targetThread = HandlerThread("marshal-error-test").apply { start() }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val handler = Handler(targetThread.looper)
            val future = worker.submit(
                Callable {
                    MainThreadMarshal.runOnMainThreadBounded(
                        mainHandler = handler,
                        operationName = "error-check",
                    ) {
                        throw IllegalArgumentException("simulated-diagnostics-error")
                    }
                },
            )
            try {
                val _ = future.get(2, TimeUnit.SECONDS)
                fail("Expected IllegalArgumentException to propagate")
            } catch (e: java.util.concurrent.ExecutionException) {
                assertTrue(e.cause is IllegalArgumentException)
                assertEquals("simulated-diagnostics-error", e.cause?.message)
            }
        } finally {
            worker.shutdownNow()
            val _ = targetThread.quitSafely()
        }
    }

    @Test
    fun `runOnLooperBounded throws IllegalStateException when looper rejects post`() {
        try {
            MainThreadMarshal.runOnLooperBounded(
                isOnTargetThread = { false },
                postToTarget = { false },
                operationName = "unavailable-looper",
                timeoutMs = 100L,
            ) {
                "unreachable"
            }
            fail("Expected IllegalStateException when looper is unavailable")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("unavailable"))
        }
    }

    @Test
    fun `runOnLooperBounded times out cleanly and cancels stale runnable when main thread is blocked`() {
        val capturedRunnable = AtomicReference<Runnable?>()
        val ranBlock = AtomicBoolean(false)

        try {
            MainThreadMarshal.runOnLooperBounded(
                isOnTargetThread = { false },
                postToTarget = { runnable ->
                    capturedRunnable.set(runnable)
                    true
                },
                operationName = "blocked-main-thread",
                timeoutMs = 50L,
            ) {
                ranBlock.set(true)
                "late"
            }
            fail("Expected TimeoutException when main looper does not drain in time")
        } catch (e: TimeoutException) {
            assertTrue(e.message.orEmpty().contains("blocked-main-thread"))
        }

        // Draining the posted runnable after timeout must skip the cancelled diagnostics work.
        capturedRunnable.get()?.run()
        assertFalse("Cancelled diagnostics runnable must not execute after timeout", ranBlock.get())
    }

    @Test
    fun `concurrent background readers and main-thread map mutations never race`() {
        val targetThread = HandlerThread("marshal-concurrency-test").apply { start() }
        val workers = Executors.newFixedThreadPool(4)
        try {
            val handler = Handler(targetThread.looper)
            // Plain unsynchronized HashMap mirroring WorldRenderer.drawn and texture caches.
            val unsynchronizedDrawn = HashMap<Long, Int>()
            val stopMutating = AtomicBoolean(false)
            val mutations = AtomicInteger(0)

            val mutator = object : Runnable {
                override fun run() {
                    if (stopMutating.get()) return
                    val step = mutations.incrementAndGet()
                    for (i in 0L until 32L) {
                        unsynchronizedDrawn[i] = step
                    }
                    if (step % 2 == 0) {
                        val _ = unsynchronizedDrawn.remove(0L)
                        unsynchronizedDrawn[100L + (step % 16)] = step
                    }
                    val _ = handler.post(this)
                }
            }
            val _ = handler.post(mutator)

            val futures = (0 until 4).map {
                workers.submit(
                    Callable {
                        repeat(40) {
                            val sum = MainThreadMarshal.runOnMainThreadBounded(
                                mainHandler = handler,
                                operationName = "concurrent-capture",
                                timeoutMs = 2_000L,
                            ) {
                                assertSame(targetThread, Thread.currentThread())
                                var acc = 0L
                                for ((k, v) in unsynchronizedDrawn.entries) {
                                    acc += k + v
                                }
                                acc
                            }
                            assertTrue(sum >= 0L)
                        }
                    },
                )
            }
            for (f in futures) {
                f.get(10, TimeUnit.SECONDS)
            }
            stopMutating.set(true)
            assertTrue("Expected target thread to mutate map concurrently", mutations.get() > 0)
        } finally {
            workers.shutdownNow()
            val _ = targetThread.quitSafely()
        }
    }

    @Test
    fun `GlesSceneDiagnostics captureSnapshot succeeds when textures is null without allocating GlesTextureCache`() {
        val stubHttp = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(501, ByteArray(0))

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(501, ByteArray(0))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp, scope)
            val textureFetcher = TextureFetcher(stubHttp, scope, { null })
            val meshes = MeshFetcher(stubHttp, scope, { null })
            val sculpts = SculptFetcher(stubHttp, scope, { null })
            val avatarTracker = SharedAvatarPoseCoordinator()

            val snapshot = GlesSceneDiagnostics.captureSnapshot(
                session = session,
                drawn = emptyMap(),
                avatarTracker = avatarTracker,
                pose = CameraPose(
                    eye = Vec3(128f, 128f, 25f),
                    center = Vec3(128f, 132f, 25f),
                ),
                cameraModeLabel = "Third-Person",
                fov = 60f,
                drawDist = 128f,
                filter = RenderDebugFilter(),
                culler = null,
                selfLocalId = null,
                lodFactor = 1f,
                textures = null,
                textureFetcher = textureFetcher,
                waterHiddenLocalIds = emptySet(),
                meshes = meshes,
                sculpts = sculpts,
                particlesCount = 0,
                lightsCount = 0,
                skyEnabled = true,
                cloudsActive = false,
                starsActive = false,
                terrainActive = false,
                waterActive = true,
                materialStatuses = emptyList(),
                includeMeshIntegrityCheck = false,
                includeAllRegionObjects = false,
            )

            assertNotNull(snapshot)
            assertEquals(0L, snapshot.gpuTextureEvictions)
            assertEquals(0L, snapshot.gpuTextureEvictedBytes)
            assertEquals(0, snapshot.drawnCount)
            assertEquals("Third-Person", snapshot.cameraMode)
        } finally {
            scope.cancel()
        }
    }
}
