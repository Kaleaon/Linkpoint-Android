package app.linkpoint.viewer.data

import android.content.ContextWrapper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class StreamingCacheControllerTest {

    private lateinit var tempRoot: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("linkpoint-streaming-cache-test").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempRoot.deleteRecursively()
    }

    @Test
    fun downloadsExtraBytesUsedSkipsDirectoryWalksWhenOkHttpAndCoilCachesAreActive() {
        val cacheRoot = File(tempRoot, "downloads-active").apply { mkdirs() }
        val httpDir = File(cacheRoot, "downloads_http").apply { mkdirs() }
        val coilDir = File(cacheRoot, "downloads_coil").apply { mkdirs() }
        File(httpDir, "stale-http.bin").writeBytes(ByteArray(2048) { 1 })
        File(coilDir, "stale-coil.bin").writeBytes(ByteArray(3072) { 2 })

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val walkedDirs = CopyOnWriteArrayList<String>()
            val defaultScanner = controller.directorySizeScanner
            controller.directorySizeScanner = { dir ->
                walkedDirs.add(dir.name)
                defaultScanner(dir)
            }

            // OkHttp Cache and Coil DiskCache are both active and return valid sizes without walking disk.
            repeat(4) {
                val bytes = controller.downloadsExtraBytesUsed()
                assertTrue("Reported bytes should be non-negative", bytes >= 0L)
            }
            assertTrue(
                "downloadsExtraBytesUsed() must not walk downloads_http or downloads_coil when caches are active, " +
                    "but walked: $walkedDirs",
                walkedDirs.isEmpty(),
            )

            // Disabling downloads nulls out OkHttp & Coil caches so fallback walks disk.
            controller.reconfigure(
                newRootDir = cacheRoot,
                newStreamingLimitBytes = 16L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = false,
            )
            val fallbackBytes = controller.downloadsExtraBytesUsed()
            assertTrue(fallbackBytes >= 2048L + 3072L)
            assertEquals(listOf("downloads_http", "downloads_coil"), walkedDirs)
        } finally {
            controller.release()
        }
    }

    @Test
    fun streamingBytesUsedCachesFallbackSizeWhileSimpleCacheIsNullAndInvalidatesOnReset() {
        val cacheRoot = File(tempRoot, "streaming-fallback").apply { mkdirs() }
        val streamingDir = File(cacheRoot, "streaming").apply { mkdirs() }
        File(streamingDir, "chunk1.bin").writeBytes(ByteArray(4096) { 0x11 })

        val controller = StreamingCacheController(
            context = ContextWrapper(null),
            initialRootDir = cacheRoot,
            initialStreamingLimitBytes = 16L * 1024L * 1024L,
            initialDownloadsLimitBytes = 12L * 1024L * 1024L,
            initialStreamingEnabled = true,
            initialDownloadsEnabled = true,
        )
        try {
            val walkCount = AtomicInteger(0)
            val defaultScanner = controller.directorySizeScanner
            controller.directorySizeScanner = { dir ->
                if (dir.name == "streaming") {
                    walkCount.incrementAndGet()
                }
                defaultScanner(dir)
            }

            // Repeated calls while simpleCache is null reuse the cached fallback size.
            repeat(5) {
                assertEquals(4096L, controller.streamingBytesUsed())
            }
            assertEquals("streaming directory should be walked once while cached", 1, walkCount.get())

            // Adding another file without invalidation still serves the cached fallback size.
            File(streamingDir, "chunk2.bin").writeBytes(ByteArray(2048) { 0x22 })
            assertEquals(4096L, controller.streamingBytesUsed())
            assertEquals(1, walkCount.get())

            // reconfigure() invalidates the cached fallback size so the next call rescans once.
            controller.reconfigure(
                newRootDir = cacheRoot,
                newStreamingLimitBytes = 32L * 1024L * 1024L,
                newDownloadsLimitBytes = 12L * 1024L * 1024L,
                newStreamingEnabled = true,
                newDownloadsEnabled = true,
            )
            assertEquals(6144L, controller.streamingBytesUsed())
            assertEquals(6144L, controller.streamingBytesUsed())
            assertEquals("reconfigure() should cause exactly one rescan", 2, walkCount.get())

            // clearStreamingCache() invalidates the cached fallback size and clears the directory.
            controller.clearStreamingCache()
            assertEquals(0L, controller.streamingBytesUsed())
            assertEquals(0L, controller.streamingBytesUsed())
            assertEquals("clearStreamingCache() should cause exactly one rescan", 3, walkCount.get())
        } finally {
            controller.release()
        }
    }
}
