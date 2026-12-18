package app.linkpoint.viewer.data

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
@OptIn(UnstableApi::class)
class StreamingCacheSqliteCleanupRobolectricTest {

    private lateinit var tempRoot: File
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempRoot = Files.createTempDirectory("linkpoint-simplecache-sqlite-robo").toFile()
    }

    @After
    fun tearDown() {
        val _ = tempRoot.deleteRecursively()
    }

    @Test
    fun clearStreamingCacheDropsSqliteTablesDeletesFilesAndAllowsReopen() {
        val cacheRoot = File(tempRoot, "active-clear").apply { val _ = mkdirs() }
        val streamingDir = File(cacheRoot, "streaming")
        val payload1 = ByteArray(8192) { index -> (index and 0xFF).toByte() }
        val payload2 = ByteArray(6144) { index -> ((index * 7) and 0xFF).toByte() }

        val server = startLoopbackServer(
            mapOf(
                "/clip1.mp3" to payload1,
                "/clip2.mp3" to payload2,
            ),
        )
        val controller = newController(cacheRoot)
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val read1 = fetchThroughStreamingCache(controller, "$baseUrl/clip1.mp3")
            assertArrayEquals(payload1, read1)

            val uidBeforeClear = findCacheUid(streamingDir)
            assertNotNull("Expected SimpleCache .uid file after caching payload", uidBeforeClear)
            assertTrue("Expected .exo cache files before clear", hasExoFiles(streamingDir))
            assertTrue("Expected non-zero streamingBytesUsed before clear", controller.streamingBytesUsed() >= payload1.size.toLong())

            val tablesBeforeClear = queryExoPlayerCacheTables(context)
            assertTrue(
                "Expected ExoPlayerCacheIndex$uidBeforeClear table before clear, found=$tablesBeforeClear",
                tablesBeforeClear.contains("ExoPlayerCacheIndex$uidBeforeClear"),
            )
            assertTrue(
                "Expected ExoPlayerCacheFileMetadata$uidBeforeClear table before clear, found=$tablesBeforeClear",
                tablesBeforeClear.contains("ExoPlayerCacheFileMetadata$uidBeforeClear"),
            )

            controller.clearStreamingCache()

            val tablesAfterClear = queryExoPlayerCacheTables(context)
            assertFalse(
                "Expected ExoPlayerCacheIndex$uidBeforeClear table to be dropped after clear, found=$tablesAfterClear",
                tablesAfterClear.contains("ExoPlayerCacheIndex$uidBeforeClear"),
            )
            assertFalse(
                "Expected ExoPlayerCacheFileMetadata$uidBeforeClear table to be dropped after clear, found=$tablesAfterClear",
                tablesAfterClear.contains("ExoPlayerCacheFileMetadata$uidBeforeClear"),
            )
            assertFalse("Expected .uid files deleted after clear", hasUidFiles(streamingDir))
            assertFalse("Expected .exo files deleted after clear", hasExoFiles(streamingDir))
            assertEquals(0L, controller.streamingBytesUsed())

            // Reopen a fresh SimpleCache through buildMediaDataSourceFactory and write new data.
            val read2 = fetchThroughStreamingCache(controller, "$baseUrl/clip2.mp3")
            assertArrayEquals(payload2, read2)

            val uidAfterReopen = findCacheUid(streamingDir)
            assertNotNull("Expected fresh SimpleCache .uid file after reopen", uidAfterReopen)
            assertTrue("Expected .exo files after reopen", hasExoFiles(streamingDir))
            assertTrue("Expected non-zero streamingBytesUsed after reopen", controller.streamingBytesUsed() >= payload2.size.toLong())

            val tablesAfterReopen = queryExoPlayerCacheTables(context)
            assertTrue(
                "Expected fresh ExoPlayerCacheIndex$uidAfterReopen table after reopen, found=$tablesAfterReopen",
                tablesAfterReopen.contains("ExoPlayerCacheIndex$uidAfterReopen"),
            )
            assertTrue(
                "Expected fresh ExoPlayerCacheFileMetadata$uidAfterReopen table after reopen, found=$tablesAfterReopen",
                tablesAfterReopen.contains("ExoPlayerCacheFileMetadata$uidAfterReopen"),
            )
        } finally {
            controller.release()
            server.stop(0)
        }
    }

    @Test
    fun deleteStreamingDirectoryOnInactiveGridDropsOnlyInactiveSqliteTables() {
        val gridARoot = File(tempRoot, "grid-a").apply { val _ = mkdirs() }
        val gridBRoot = File(tempRoot, "grid-b").apply { val _ = mkdirs() }
        val gridAStreamingDir = File(gridARoot, "streaming")
        val gridBStreamingDir = File(gridBRoot, "streaming")
        val payloadA = ByteArray(8192) { 0x2A }
        val payloadB = ByteArray(10240) { 0x5B }

        val server = startLoopbackServer(
            mapOf(
                "/grid-a.mp3" to payloadA,
                "/grid-b.mp3" to payloadB,
            ),
        )
        val controller = newController(gridARoot)
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            assertArrayEquals(payloadA, fetchThroughStreamingCache(controller, "$baseUrl/grid-a.mp3"))

            val uidA = findCacheUid(gridAStreamingDir)
            assertNotNull("Expected grid A .uid file", uidA)
            assertTrue("Expected grid A .exo files", hasExoFiles(gridAStreamingDir))

            // Switch active root to grid B and populate grid B's SimpleCache.
            controller.reconfigure(
                newRootDir = gridBRoot,
                newStreamingLimitBytes = STREAMING_LIMIT_BYTES,
                newDownloadsLimitBytes = DOWNLOADS_LIMIT_BYTES,
                newStreamingEnabled = true,
                newDownloadsEnabled = false,
            )
            assertArrayEquals(payloadB, fetchThroughStreamingCache(controller, "$baseUrl/grid-b.mp3"))

            val uidB = findCacheUid(gridBStreamingDir)
            assertNotNull("Expected grid B .uid file", uidB)
            assertTrue("Expected grid B .exo files", hasExoFiles(gridBStreamingDir))

            val tablesBeforeDelete = queryExoPlayerCacheTables(context)
            assertTrue(tablesBeforeDelete.contains("ExoPlayerCacheIndex$uidA"))
            assertTrue(tablesBeforeDelete.contains("ExoPlayerCacheFileMetadata$uidA"))
            assertTrue(tablesBeforeDelete.contains("ExoPlayerCacheIndex$uidB"))
            assertTrue(tablesBeforeDelete.contains("ExoPlayerCacheFileMetadata$uidB"))

            // Delete inactive grid A's streaming directory.
            controller.deleteStreamingDirectory(gridAStreamingDir)

            val tablesAfterDelete = queryExoPlayerCacheTables(context)
            assertFalse(
                "Inactive grid A index table must be dropped, found=$tablesAfterDelete",
                tablesAfterDelete.contains("ExoPlayerCacheIndex$uidA"),
            )
            assertFalse(
                "Inactive grid A file metadata table must be dropped, found=$tablesAfterDelete",
                tablesAfterDelete.contains("ExoPlayerCacheFileMetadata$uidA"),
            )
            assertTrue(
                "Active grid B index table must be preserved, found=$tablesAfterDelete",
                tablesAfterDelete.contains("ExoPlayerCacheIndex$uidB"),
            )
            assertTrue(
                "Active grid B file metadata table must be preserved, found=$tablesAfterDelete",
                tablesAfterDelete.contains("ExoPlayerCacheFileMetadata$uidB"),
            )
            assertFalse("Inactive grid A .uid files must be deleted", hasUidFiles(gridAStreamingDir))
            assertFalse("Inactive grid A .exo files must be deleted", hasExoFiles(gridAStreamingDir))
            assertTrue("Active grid B .uid file must remain", hasUidFiles(gridBStreamingDir))
            assertTrue("Active grid B .exo files must remain", hasExoFiles(gridBStreamingDir))
            assertTrue(
                "Active grid B streamingBytesUsed must remain intact",
                controller.streamingBytesUsed() >= payloadB.size.toLong(),
            )
        } finally {
            controller.release()
            server.stop(0)
        }
    }

    @Test
    fun deleteStreamingDirectoryOnActiveDirectoryReleasesDropsSqliteTablesAndAllowsReopen() {
        val cacheRoot = File(tempRoot, "active-delete").apply { val _ = mkdirs() }
        val streamingDir = File(cacheRoot, "streaming")
        val payload1 = ByteArray(8192) { 0x19 }
        val payload2 = ByteArray(4096) { 0x64 }

        val server = startLoopbackServer(
            mapOf(
                "/active1.mp3" to payload1,
                "/active2.mp3" to payload2,
            ),
        )
        val controller = newController(cacheRoot)
        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            assertArrayEquals(payload1, fetchThroughStreamingCache(controller, "$baseUrl/active1.mp3"))

            val uidBeforeDelete = findCacheUid(streamingDir)
            assertNotNull("Expected .uid file before active delete", uidBeforeDelete)
            assertTrue("Expected .exo files before active delete", hasExoFiles(streamingDir))

            val tablesBeforeDelete = queryExoPlayerCacheTables(context)
            assertTrue(tablesBeforeDelete.contains("ExoPlayerCacheIndex$uidBeforeDelete"))
            assertTrue(tablesBeforeDelete.contains("ExoPlayerCacheFileMetadata$uidBeforeDelete"))

            // Deleting the active streaming directory releases the open SimpleCache first.
            controller.deleteStreamingDirectory(streamingDir)

            val tablesAfterDelete = queryExoPlayerCacheTables(context)
            assertFalse(
                "Active cache index table must be dropped, found=$tablesAfterDelete",
                tablesAfterDelete.contains("ExoPlayerCacheIndex$uidBeforeDelete"),
            )
            assertFalse(
                "Active cache file metadata table must be dropped, found=$tablesAfterDelete",
                tablesAfterDelete.contains("ExoPlayerCacheFileMetadata$uidBeforeDelete"),
            )
            assertFalse("Active .uid files must be deleted", hasUidFiles(streamingDir))
            assertFalse("Active .exo files must be deleted", hasExoFiles(streamingDir))
            assertEquals(0L, controller.streamingBytesUsed())

            // Reopening after active directory deletion must succeed cleanly.
            assertArrayEquals(payload2, fetchThroughStreamingCache(controller, "$baseUrl/active2.mp3"))
            val uidAfterReopen = findCacheUid(streamingDir)
            assertNotNull("Expected fresh .uid file after reopen", uidAfterReopen)
            val tablesAfterReopen = queryExoPlayerCacheTables(context)
            assertTrue(tablesAfterReopen.contains("ExoPlayerCacheIndex$uidAfterReopen"))
            assertTrue(tablesAfterReopen.contains("ExoPlayerCacheFileMetadata$uidAfterReopen"))
        } finally {
            controller.release()
            server.stop(0)
        }
    }

    @Test
    fun deleteStreamingDirectoryOnNonExistentOrEmptyDirectorySucceedsWithoutThrowing() {
        val cacheRoot = File(tempRoot, "edge-cases").apply { val _ = mkdirs() }
        val nonExistentDir = File(tempRoot, "does-not-exist/streaming")
        val emptyDir = File(tempRoot, "already-empty/streaming").apply { val _ = mkdirs() }
        val controller = newController(cacheRoot)
        try {
            controller.deleteStreamingDirectory(nonExistentDir)
            controller.deleteStreamingDirectory(emptyDir)
            assertFalse(nonExistentDir.exists())
            assertTrue(
                "Expected emptyDir to be removed or remain empty after deleteStreamingDirectory",
                !emptyDir.exists() || (emptyDir.listFiles()?.isEmpty() == true),
            )
        } finally {
            controller.release()
        }
    }

    @Test
    fun simpleCacheDeleteFailureLogsWarningAndFallsBackToFileDeletion() {
        val cacheRoot = File(tempRoot, "delete-failure-log").apply { val _ = mkdirs() }
        val activeStreamingDir = File(cacheRoot, "streaming").apply { val _ = mkdirs() }
        val activeFile = File(activeStreamingDir, "active.exo").apply { writeBytes(ByteArray(128) { 0x11 }) }
        val inactiveStreamingDir = File(tempRoot, "inactive-failure-log/streaming").apply { val _ = mkdirs() }
        val inactiveFile = File(inactiveStreamingDir, "inactive.exo").apply { writeBytes(ByteArray(128) { 0x22 }) }

        val controller = newController(cacheRoot)
        try {
            controller.simpleCacheDeleteAction = { dir ->
                throw IllegalStateException("Simulated SQLite lock failure for ${dir.name}")
            }

            ShadowLog.clear()
            controller.clearStreamingCache()
            assertFalse("Fallback must still delete active file", activeFile.exists())
            val clearWarnings = ShadowLog.getLogsForTag("StreamingCacheCtrl")
                .filter { it.type == Log.WARN && it.msg.contains("SimpleCache.delete failed") }
            assertEquals("Expected one Log.w for clearStreamingCache failure", 1, clearWarnings.size)

            ShadowLog.clear()
            controller.deleteStreamingDirectory(inactiveStreamingDir)
            assertFalse("Fallback must still delete inactive file", inactiveFile.exists())
            val deleteWarnings = ShadowLog.getLogsForTag("StreamingCacheCtrl")
                .filter { it.type == Log.WARN && it.msg.contains("SimpleCache.delete failed") }
            assertEquals("Expected one Log.w for deleteStreamingDirectory failure", 1, deleteWarnings.size)
        } finally {
            controller.release()
        }
    }

    private fun newController(rootDir: File): StreamingCacheController = StreamingCacheController(
        context = context,
        initialRootDir = rootDir,
        initialStreamingLimitBytes = STREAMING_LIMIT_BYTES,
        initialDownloadsLimitBytes = DOWNLOADS_LIMIT_BYTES,
        initialStreamingEnabled = true,
        initialDownloadsEnabled = false,
    )

    private fun startLoopbackServer(routes: Map<String, ByteArray>): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        routes.forEach { (path, payload) ->
            server.createContext(path) { exchange ->
                exchange.responseHeaders.add("Content-Type", "audio/mpeg")
                exchange.sendResponseHeaders(200, payload.size.toLong())
                exchange.responseBody.use { body ->
                    body.write(payload)
                }
            }
        }
        server.start()
        return server
    }

    private fun fetchThroughStreamingCache(controller: StreamingCacheController, url: String): ByteArray {
        val factory = controller.buildMediaDataSourceFactory("LinkpointTest/1.0") as CacheDataSource.Factory
        // Swap only the upstream DataSource.Factory so loopback 127.0.0.1 requests bypass
        // ParcelMediaHttpGuard's public-only SSRF check while keeping the real SimpleCache and
        // PressureGatedDataSink wired by buildMediaDataSourceFactory.
        val _ = factory.setUpstreamDataSourceFactory(OkHttpDataSource.Factory(OkHttpClient()))
        val dataSource = factory.createDataSource()
        val output = ByteArrayOutputStream()
        try {
            val _ = dataSource.open(DataSpec(Uri.parse(url)))
            val buffer = ByteArray(2048)
            while (true) {
                val read = dataSource.read(buffer, 0, buffer.size)
                if (read == C.RESULT_END_OF_INPUT) break
                if (read > 0) {
                    output.write(buffer, 0, read)
                }
            }
        } finally {
            dataSource.close()
        }
        return output.toByteArray()
    }

    private fun queryExoPlayerCacheTables(appContext: Context): Set<String> {
        val dbProvider = StandaloneDatabaseProvider(appContext.applicationContext)
        try {
            val db = dbProvider.readableDatabase
            val tables = LinkedHashSet<String>()
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type = 'table' " +
                    "AND (name LIKE 'ExoPlayerCacheIndex%' OR name LIKE 'ExoPlayerCacheFileMetadata%')",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val _ = tables.add(cursor.getString(0))
                }
            }
            return tables
        } finally {
            dbProvider.close()
        }
    }

    private fun findCacheUid(streamingDir: File): String? = streamingDir.listFiles()
        ?.firstOrNull { it.isFile && it.name.endsWith(".uid") }
        ?.name
        ?.removeSuffix(".uid")

    private fun hasUidFiles(dir: File): Boolean = dir.exists() && dir.walkTopDown().any {
        it.isFile && it.name.endsWith(".uid")
    }

    private fun hasExoFiles(dir: File): Boolean = dir.exists() && dir.walkTopDown().any {
        it.isFile && it.name.endsWith(".exo")
    }

    companion object {
        private const val STREAMING_LIMIT_BYTES = 16L * 1024L * 1024L
        private const val DOWNLOADS_LIMIT_BYTES = 12L * 1024L * 1024L
    }
}
