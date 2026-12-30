package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.CacheBucket
import app.linkpoint.core.cache.DiskByteCache
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.FakeWebViewProfileBackend
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.File
import java.lang.reflect.Proxy
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
@RunWith(RobolectricTestRunner::class)
class ViewerHostDiskBeforeRamClearRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("disk_before_ram_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { host ->
            host.webViewStorage.backend = FakeWebViewProfileBackend()
            createdHosts += host
        }
    }

    private fun registerGpuInvalidationObserver(
        host: ViewerHost,
        onInvalidate: (flushTextures: Boolean, flushGeometry: Boolean, flushMedia: Boolean) -> Unit,
    ): WorldRenderEngine {
        val engine = Proxy.newProxyInstance(
            WorldRenderEngine::class.java.classLoader,
            arrayOf(WorldRenderEngine::class.java),
        ) { _, method, args ->
            if (method.name == "invalidateGpuCaches" && args != null && args.size >= 3) {
                onInvalidate(args[0] as Boolean, args[1] as Boolean, args[2] as Boolean)
            }
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                else -> null
            }
        } as WorldRenderEngine
        host.activeRenderEngineRegistry.register(engine)
        return engine
    }

    private fun loadSampleJ2k(): ByteArray = requireNotNull(javaClass.getResourceAsStream("/mock/checker.j2k") ?: javaClass.getResourceAsStream("/j2k/rev5.j2k")) {
        "Expected test J2K resource on test classpath"
    }.use { it.readBytes() }

    private fun loadSampleOgg(): ByteArray = requireNotNull(javaClass.getResourceAsStream("/mock/tone.ogg")) {
        "Expected test OGG resource on test classpath"
    }.use { it.readBytes() }

    private fun setDeleteFileAction(cache: DiskByteCache, action: (File) -> Boolean) {
        val field = DiskByteCache::class.java.getDeclaredField("deleteFileAction")
        field.isAccessible = true
        field.set(cache, action)
    }

    private suspend fun awaitCacheOperationFinished(host: ViewerHost): CacheOperationState = withTimeout(10_000L) {
        host.cacheOperationState.first { it !is CacheOperationState.Idle && it !is CacheOperationState.Running }
    }

    @Test
    fun switchActiveGridCacheSwitchesDiskBeforeGpuAndRamInvalidationAndBlocksStaleRepopulation() = runBlocking {
        val host = createHost("grid_switch_order")
        val j2kBytes = loadSampleJ2k()
        val oggBytes = loadSampleOgg()
        val texId = UUID.randomUUID()
        val soundId = UUID.randomUUID()

        host.switchActiveGridCache(Grid.AGNI)
        assertTrue(host.caches.textures.putImmediate("tex_$texId", j2kBytes))
        assertTrue(host.caches.sounds.putImmediate("sound_$soundId", oggBytes))

        val activeGridAtGpuFlush = CopyOnWriteArrayList<String>()
        val engine = registerGpuInvalidationObserver(host) { _, _, _ ->
            val _ = activeGridAtGpuFlush.add(host.caches.activeGridKey())
        }
        try {
            val stopHammer = AtomicBoolean(false)
            Executors.newFixedThreadPool(3).asCoroutineDispatcher().use { pool ->
                val hammerJobs = List(3) {
                    launch(pool) {
                        while (!stopHammer.get()) {
                            val _ = host.textures.request(texId)
                            host.sounds.request(soundId)
                        }
                    }
                }

                host.switchActiveGridCache(Grid.OSGRID)
                stopHammer.set(true)
                hammerJobs.joinAll()
            }

            assertTrue("Expected GPU invalidation to run during grid switch", activeGridAtGpuFlush.isNotEmpty())
            assertTrue(
                "Disk grid switch must complete before GPU/RAM invalidation, observed grids=$activeGridAtGpuFlush",
                activeGridAtGpuFlush.all { it == Grid.OSGRID.key },
            )
            assertNull("Prior-grid texture must not repopulate RAM after grid switch", host.textures.peek(texId))
            assertNull("Prior-grid sound must not repopulate RAM after grid switch", host.sounds.peek(soundId))
            assertNull("Target grid disk cache must not contain prior-grid texture", host.caches.textures.get("tex_$texId"))
        } finally {
            host.activeRenderEngineRegistry.unregister(engine)
        }
    }

    @Test
    fun clearCacheBucketClearsDiskBeforeGpuAndStillClearsRamAndGpuOnDiskIoException() = runBlocking {
        val host = createHost("clear_bucket_ioe")
        val j2kBytes = loadSampleJ2k()
        val texId = UUID.randomUUID()

        host.switchActiveGridCache(Grid.AGNI)
        assertTrue(host.caches.textures.putImmediate("tex_$texId", j2kBytes))

        // Populate TextureFetcher RAM from disk.
        val ready = CompletableDeferred<Unit>()
        assertTrue(
            host.textures.observeFullAsync(
                id = texId,
                onReady = { val _ = ready.complete(Unit) },
                onFailed = { val _ = ready.completeExceptionally(it) },
            ),
        )
        withTimeout(10_000L) { ready.await() }
        assertTrue("Expected texture in RAM before bucket clear", host.textures.peek(texId) != null)

        val diskPresentAtGpuFlush = CopyOnWriteArrayList<Boolean>()
        val engine = registerGpuInvalidationObserver(host) { flushTextures, _, _ ->
            if (flushTextures) {
                val _ = diskPresentAtGpuFlush.add(host.caches.textures.get("tex_$texId") != null)
            }
        }
        try {
            // Force DiskByteCache.clear() to throw IOException on file deletion.
            setDeleteFileAction(host.caches.textures) { false }
            host.clearCacheBucket(CacheBucket.TEXTURES)
            val resultState = awaitCacheOperationFinished(host)

            assertTrue("Expected Failed state when disk deletion throws IOException, got $resultState", resultState is CacheOperationState.Failed)
            assertTrue("GPU invalidation must still run in finally when disk deletion throws", diskPresentAtGpuFlush.isNotEmpty())
            assertTrue(
                "Disk cache must be cleared before GPU invalidation runs, observed=$diskPresentAtGpuFlush",
                diskPresentAtGpuFlush.all { !it },
            )
            assertNull("Texture RAM cache must still be cleared in finally on disk IOException", host.textures.peek(texId))
            assertNull("Disk index must be cleared", host.caches.textures.get("tex_$texId"))
        } finally {
            setDeleteFileAction(host.caches.textures) { it.delete() }
            host.activeRenderEngineRegistry.unregister(engine)
        }
    }

    @Test
    fun clearAllCachesClearsDiskBeforeGpuAndStillClearsRamOnDiskIoException() = runBlocking {
        val host = createHost("clear_active_grid_ioe")
        val j2kBytes = loadSampleJ2k()
        val texId = UUID.randomUUID()

        host.switchActiveGridCache(Grid.AGNI)
        assertTrue(host.caches.textures.putImmediate("tex_$texId", j2kBytes))

        val ready = CompletableDeferred<Unit>()
        assertTrue(
            host.textures.observeFullAsync(
                id = texId,
                onReady = { val _ = ready.complete(Unit) },
                onFailed = { val _ = ready.completeExceptionally(it) },
            ),
        )
        withTimeout(10_000L) { ready.await() }
        assertTrue("Expected texture in RAM before clearAllCaches", host.textures.peek(texId) != null)

        val diskPresentAtGpuFlush = CopyOnWriteArrayList<Boolean>()
        val engine = registerGpuInvalidationObserver(host) { flushTextures, _, _ ->
            if (flushTextures) {
                val _ = diskPresentAtGpuFlush.add(host.caches.textures.get("tex_$texId") != null)
            }
        }
        try {
            setDeleteFileAction(host.caches.textures) { false }
            host.clearAllCaches()
            val resultState = awaitCacheOperationFinished(host)

            assertTrue("Expected Failed state when disk deletion throws IOException, got $resultState", resultState is CacheOperationState.Failed)
            assertTrue("GPU invalidation must still run in finally when clearAll throws", diskPresentAtGpuFlush.isNotEmpty())
            assertTrue(
                "Disk cache must be cleared before GPU invalidation runs, observed=$diskPresentAtGpuFlush",
                diskPresentAtGpuFlush.all { !it },
            )
            assertNull("Texture RAM cache must still be cleared in finally on disk IOException", host.textures.peek(texId))
        } finally {
            setDeleteFileAction(host.caches.textures) { it.delete() }
            host.activeRenderEngineRegistry.unregister(engine)
        }
    }

    @Test
    fun clearAllGridCachesClearsDiskBeforeGpuAndStillClearsRamOnDiskIoException() = runBlocking {
        val host = createHost("clear_all_grids_ioe")
        val j2kBytes = loadSampleJ2k()
        val texId = UUID.randomUUID()

        host.switchActiveGridCache(Grid.AGNI)
        assertTrue(host.caches.textures.putImmediate("tex_$texId", j2kBytes))

        val ready = CompletableDeferred<Unit>()
        assertTrue(
            host.textures.observeFullAsync(
                id = texId,
                onReady = { val _ = ready.complete(Unit) },
                onFailed = { val _ = ready.completeExceptionally(it) },
            ),
        )
        withTimeout(10_000L) { ready.await() }
        assertTrue("Expected texture in RAM before clearAllGridCaches", host.textures.peek(texId) != null)

        val diskPresentAtGpuFlush = CopyOnWriteArrayList<Boolean>()
        val engine = registerGpuInvalidationObserver(host) { flushTextures, _, _ ->
            if (flushTextures) {
                val _ = diskPresentAtGpuFlush.add(host.caches.textures.get("tex_$texId") != null)
            }
        }
        try {
            setDeleteFileAction(host.caches.textures) { false }
            host.clearAllGridCaches()
            val resultState = awaitCacheOperationFinished(host)

            assertTrue("Expected Failed state when disk deletion throws IOException, got $resultState", resultState is CacheOperationState.Failed)
            assertTrue("GPU invalidation must still run in finally when clearAllGrids throws", diskPresentAtGpuFlush.isNotEmpty())
            assertTrue(
                "Disk cache must be cleared before GPU invalidation runs, observed=$diskPresentAtGpuFlush",
                diskPresentAtGpuFlush.all { !it },
            )
            assertNull("Texture RAM cache must still be cleared in finally on disk IOException", host.textures.peek(texId))
        } finally {
            setDeleteFileAction(host.caches.textures) { it.delete() }
            host.activeRenderEngineRegistry.unregister(engine)
        }
    }
}
