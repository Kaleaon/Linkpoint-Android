package app.linkpoint.core.cache

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class DiskByteCacheRemoveTest {

    @Test
    fun removeWhereDeletesMatchingFilesAndUpdatesBytesUsed() {
        val dir = File(System.getProperty("java.io.tmpdir"), "disk-cache-remove-where-${UUID.randomUUID()}")
        try {
            val cache = DiskByteCache(dir, initialMaxBytes = 1024L * 1024L)
            val keyA = "tex_${UUID.randomUUID()}"
            val keyB = "tex_${UUID.randomUUID()}"
            val payloadA = ByteArray(128) { 1 }
            val payloadB = ByteArray(256) { 2 }

            cache.put(keyA, payloadA)
            cache.put(keyB, payloadB)
            assertEquals(384L, cache.bytesUsed())
            assertEquals(2, cache.entryCount())

            val hashedA = DiskByteCache.hashedFileName(keyA)
            val purged = cache.removeWhere { it == hashedA }

            assertEquals(1, purged.filesRemoved)
            assertEquals(128L, purged.bytesFreed)
            assertEquals(256L, cache.bytesUsed())
            assertEquals(1, cache.entryCount())
            assertFalse(cache.contains(keyA))
            assertNull(cache.get(keyA))
            assertTrue(cache.contains(keyB))
            assertEquals(256, cache.get(keyB)?.size)
            assertFalse(File(dir, hashedA).exists())
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun removeKeysRemovesOnlyTargetKeysAndHandlesUnindexedCache() {
        val dir = File(System.getProperty("java.io.tmpdir"), "disk-cache-remove-keys-${UUID.randomUUID()}")
        try {
            val writer = DiskByteCache(dir, initialMaxBytes = 1024L * 1024L)
            val key1 = "tex_${UUID.randomUUID()}"
            val key2 = "tex_${UUID.randomUUID()}"
            val key3 = "tex_${UUID.randomUUID()}"
            writer.put(key1, ByteArray(100) { 3 })
            writer.put(key2, ByteArray(200) { 4 })
            writer.put(key3, ByteArray(300) { 5 })

            // Re-open lazily (unindexed) to verify targeted key removal works before ensureIndexed().
            val lazyCache = DiskByteCache(dir, initialMaxBytes = 1024L * 1024L, eagerScan = false)
            assertFalse(lazyCache.isIndexed())

            val removedPending = ArrayList<String>()
            lazyCache.pendingRemover = { key, _ -> removedPending.add(key) }

            val result = lazyCache.removeKeys(listOf(key1, key2, "nonexistent_key"))
            assertEquals(2, result.filesRemoved)
            assertEquals(300L, result.bytesFreed)
            assertEquals(listOf(key1, key2, "nonexistent_key"), removedPending)
            assertFalse(lazyCache.contains(key1))
            assertFalse(lazyCache.contains(key2))
            assertTrue(lazyCache.contains(key3))
            assertEquals(300, lazyCache.get(key3)?.size)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }

    @Test
    fun removeAndRemoveKeysRejectStaleDirGenerationAfterSwitchDirectory() {
        val dirA = File(System.getProperty("java.io.tmpdir"), "disk-cache-gen-a-${UUID.randomUUID()}")
        val dirB = File(System.getProperty("java.io.tmpdir"), "disk-cache-gen-b-${UUID.randomUUID()}")
        try {
            val cache = DiskByteCache(dirA, initialMaxBytes = 1024L * 1024L)
            val sharedKey = "tex_${UUID.randomUUID()}"
            val payloadA = ByteArray(128) { 0x1A }
            val payloadB = ByteArray(256) { 0x2B }

            val genA = cache.dirGeneration()
            cache.put(sharedKey, payloadA)

            cache.switchDirectory(dirB, clearPreviousDir = false)
            val genB = cache.dirGeneration()
            assertTrue("switchDirectory must increment dirGeneration", genB != genA)
            cache.put(sharedKey, payloadB)

            val removedPending = ArrayList<Pair<String, Long?>>()
            cache.pendingRemover = { key, expectedGen ->
                val _ = removedPending.add(key to expectedGen)
            }

            // Stale remove and removeKeys from genA must be rejected without touching genB files or pendingRemover.
            assertFalse(cache.remove(sharedKey, expectedDirGeneration = genA))
            val staleResult = cache.removeKeys(listOf(sharedKey), expectedDirGeneration = genA)
            assertEquals(0, staleResult.filesRemoved)
            assertEquals(0L, staleResult.bytesFreed)
            assertTrue("Stale removeKeys must not invoke pendingRemover", removedPending.isEmpty())
            assertTrue(cache.contains(sharedKey))
            assertEquals(256, cache.get(sharedKey)?.size)
            assertEquals(1, cache.entryCount())

            // Matching generation removes the entry and notifies pendingRemover with genB.
            val currentResult = cache.removeKeys(listOf(sharedKey), expectedDirGeneration = genB)
            assertEquals(1, currentResult.filesRemoved)
            assertEquals(256L, currentResult.bytesFreed)
            assertEquals(listOf(sharedKey to genB), removedPending)
            assertFalse(cache.contains(sharedKey))
            assertNull(cache.get(sharedKey))
            assertEquals(0, cache.entryCount())
        } finally {
            val _ = dirA.deleteRecursively()
            val _ = dirB.deleteRecursively()
        }
    }

    @Test
    fun removeKeysRejectsStaleDirGenerationOnUnindexedCache() {
        val dir = File(System.getProperty("java.io.tmpdir"), "disk-cache-unindexed-gen-${UUID.randomUUID()}")
        try {
            val writer = DiskByteCache(dir, initialMaxBytes = 1024L * 1024L)
            val key = "tex_${UUID.randomUUID()}"
            writer.put(key, ByteArray(192) { 0x3C })

            val lazyCache = DiskByteCache(dir, initialMaxBytes = 1024L * 1024L, eagerScan = false)
            assertFalse(lazyCache.isIndexed())
            val staleGen = lazyCache.dirGeneration() - 1L
            val removedPending = ArrayList<String>()
            lazyCache.pendingRemover = { k, _ ->
                val _ = removedPending.add(k)
            }

            val staleResult = lazyCache.removeKeys(listOf(key), expectedDirGeneration = staleGen)
            assertEquals(0, staleResult.filesRemoved)
            assertEquals(0L, staleResult.bytesFreed)
            assertTrue(removedPending.isEmpty())
            assertTrue(lazyCache.contains(key))
            assertEquals(192, lazyCache.get(key)?.size)
        } finally {
            val _ = dir.deleteRecursively()
        }
    }
}
