package app.linkpoint.viewer.data

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class SafPendingActionStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeSafDocumentsProvider : ContentProvider() {
        val openedModes = mutableListOf<Pair<Uri, String>>()
        val deleteDocumentCalls = AtomicInteger(0)
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }

        override fun onCreate(): Boolean = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            openedModes.add(uri to mode)
            return openFileBehavior(uri, mode)
        }

        override fun call(
            method: String,
            arg: String?,
            extras: Bundle?,
        ): Bundle? {
            if (method == "android:deleteDocument") {
                val _ = deleteDocumentCalls.incrementAndGet()
                return Bundle()
            }
            return super.call(method, arg, extras)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = null

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private lateinit var context: Context
    private lateinit var provider: FakeSafDocumentsProvider

    @Before
    fun setUp() {
        SafPendingActionStore.resetForTesting()
        val info = ProviderInfo().apply { authority = TEST_AUTHORITY }
        provider = Robolectric.buildContentProvider(FakeSafDocumentsProvider::class.java)
            .create(info)
            .get()
        context = ApplicationProvider.getApplicationContext<Application>()
        val _ = SafPendingActionStore.stageDir(context.cacheDir).deleteRecursively()
    }

    @After
    fun tearDown() {
        SafPendingActionStore.resetForTesting()
        val _ = SafPendingActionStore.stageDir(context.cacheDir).deleteRecursively()
    }

    @Test
    fun stageTextAndBytesRoundTripAndRejectPathTraversalTokens() {
        val textToken = SafPendingActionStore.stageText(context.cacheDir, """{"hello":"world"}""")
        assertTrue(SafPendingActionStore.isValidToken(textToken))
        val textFile = SafPendingActionStore.resolveStagedFile(context.cacheDir, textToken)
        assertNotNull(textFile)
        assertEquals("""{"hello":"world"}""", requireNotNull(textFile).readText(Charsets.UTF_8))

        val payload = byteArrayOf(0x01, 0x02, 0x7F, -128, 0x42)
        val binToken = SafPendingActionStore.stageBytes(context.cacheDir, payload)
        val binFile = SafPendingActionStore.resolveStagedFile(context.cacheDir, binToken)
        assertNotNull(binFile)
        assertArrayEquals(payload, requireNotNull(binFile).readBytes())

        assertFalse(SafPendingActionStore.isValidToken("../escape"))
        assertFalse(SafPendingActionStore.isValidToken("saf/sub"))
        assertFalse(SafPendingActionStore.isValidToken(""))
        assertNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, "../escape"))
        assertNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, null))
    }

    @Test
    fun writeStagedPayloadToUriWritesFullPayloadInWtModeAndDeletesStagedFile() {
        val backingFile = File.createTempFile("linkpoint_saf_staged_write_", ".bin")
        try {
            backingFile.writeBytes(ByteArray(512) { 0x55 })
            provider.openFileBehavior = { _, mode ->
                val flags = if (mode == "wt") {
                    ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE
                } else {
                    ParcelFileDescriptor.parseMode(mode)
                }
                ParcelFileDescriptor.open(backingFile, flags)
            }

            val expected = "Linkpoint settings backup payload\nline2".toByteArray(Charsets.UTF_8)
            val token = SafPendingActionStore.stageBytes(context.cacheDir, expected)
            val stagedFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, token))
            assertTrue(stagedFile.isFile)

            val result = SafPendingActionStore.writeStagedPayloadToUri(
                context = context,
                uri = TEST_DOCUMENT_URI,
                token = token,
            )

            assertTrue("Expected write to succeed, got $result", result.isSuccess)
            assertEquals(expected.size.toLong(), result.getOrThrow())
            assertEquals(listOf(TEST_DOCUMENT_URI to SafDocumentWriter.WRITE_TRUNCATE_MODE), provider.openedModes)
            assertArrayEquals(expected, backingFile.readBytes())
            assertFalse("Staged file must be deleted after write", stagedFile.exists())
            assertEquals(0, provider.deleteDocumentCalls.get())
        } finally {
            val _ = backingFile.delete()
        }
    }

    @Test
    fun writeStagedPayloadToUriDeletesOrphanDocumentWhenStagedFileIsMissing() {
        val token = SafPendingActionStore.stageText(context.cacheDir, "evicted payload")
        val stagedFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, token))
        assertTrue(stagedFile.delete())

        val result = SafPendingActionStore.writeStagedPayloadToUri(
            context = context,
            uri = TEST_DOCUMENT_URI,
            token = token,
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is FileNotFoundException)
        assertEquals(
            "Expected DocumentsContract.deleteDocument to remove empty SAF document",
            1,
            provider.deleteDocumentCalls.get(),
        )
    }

    @Test
    fun cleanupStaleFilesSweepsExpiredFilesWhileProtectingActiveTokensAndFreshFiles() {
        val nowMs = 1_000_000_000L
        val activeToken = SafPendingActionStore.stageText(context.cacheDir, "active")
        val activeFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, activeToken))
        assertTrue(activeFile.setLastModified(nowMs - SafPendingActionStore.DEFAULT_TTL_MS - 60_000L))

        val expiredToken = SafPendingActionStore.stageText(context.cacheDir, "expired")
        SafPendingActionStore.unregisterActiveToken(expiredToken)
        val expiredFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, expiredToken))
        assertTrue(expiredFile.setLastModified(nowMs - SafPendingActionStore.DEFAULT_TTL_MS - 60_000L))

        val freshToken = SafPendingActionStore.stageText(context.cacheDir, "fresh")
        SafPendingActionStore.unregisterActiveToken(freshToken)
        val freshFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, freshToken))
        assertTrue(freshFile.setLastModified(nowMs - 10_000L))

        val deleted = SafPendingActionStore.cleanupStaleFiles(
            cacheDir = context.cacheDir,
            maxAgeMs = SafPendingActionStore.DEFAULT_TTL_MS,
            nowMs = nowMs,
        )

        assertEquals(1, deleted)
        assertTrue("Active registered token must survive TTL sweep", activeFile.exists())
        assertFalse("Expired unregistered file must be swept", expiredFile.exists())
        assertTrue("Fresh file within TTL must survive sweep", freshFile.exists())

        assertTrue(SafPendingActionStore.discardStagedFile(context.cacheDir, activeToken))
        assertFalse(activeFile.exists())
    }

    @Test
    fun chatLogExportRequestMetadataRoundTripsAndRejectsMalformedInput() {
        val original = ChatLogExportRequest(
            account = ChatLogAccountScope(
                accountKey = "agni:alice.resident",
                legacyAccountKey = "alice.resident",
                accountLabel = "Alice Resident",
            ),
            query = "hello \"world\"",
            channelKey = "local",
            channelLabel = "Local Chat",
            icOnly = true,
            startTimestampMs = 1_700_000_000_000L,
            endTimestampMs = 1_700_003_600_000L,
        )

        val encoded = original.encodeMetadata()
        val decoded = ChatLogExportRequest.decodeMetadata(encoded)
        assertEquals(original, decoded)
        assertNull(ChatLogExportRequest.decodeMetadata(null))
        assertNull(ChatLogExportRequest.decodeMetadata(""))
        assertNull(ChatLogExportRequest.decodeMetadata("{invalid-json"))
    }

    @Test
    fun stageBytesEnforcesCapByEvictingOldestInactiveFilesWhilePreservingActiveTokens() {
        SafPendingActionStore.updateMaxTotalBytes(256L)

        val activeToken = SafPendingActionStore.stageBytes(context.cacheDir, ByteArray(100) { 1 })
        val activeFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, activeToken))
        assertTrue(activeFile.setLastModified(1_000L))

        val oldestInactiveToken = SafPendingActionStore.stageBytes(context.cacheDir, ByteArray(100) { 2 })
        SafPendingActionStore.unregisterActiveToken(oldestInactiveToken)
        val oldestInactiveFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, oldestInactiveToken))
        assertTrue(oldestInactiveFile.setLastModified(2_000L))

        // Writing a third 100-byte payload pushes total to 300 > 256; oldest inactive must be evicted while active survives.
        val newestToken = SafPendingActionStore.stageBytes(context.cacheDir, ByteArray(100) { 3 })
        val newestFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, newestToken))

        assertTrue("Active token must survive cap eviction", activeFile.exists())
        assertFalse("Oldest inactive file must be evicted when cap is exceeded", oldestInactiveFile.exists())
        assertTrue("Newly staged file must survive cap eviction", newestFile.exists())
        assertEquals(200L, SafPendingActionStore.stagedBytesUsed(context.cacheDir))
    }

    @Test
    fun updateMaxTotalBytesAndReclaimStaleBytesPreserveActiveTokens() {
        val activeToken = SafPendingActionStore.stageBytes(context.cacheDir, ByteArray(128) { 1 })
        val activeFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, activeToken))
        assertTrue(activeFile.setLastModified(1_000L))

        val inactiveOld = SafPendingActionStore.stageBytes(context.cacheDir, ByteArray(128) { 2 })
        SafPendingActionStore.unregisterActiveToken(inactiveOld)
        val inactiveOldFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, inactiveOld))
        assertTrue(inactiveOldFile.setLastModified(2_000L))

        val inactiveNew = SafPendingActionStore.stageBytes(context.cacheDir, ByteArray(128) { 3 })
        SafPendingActionStore.unregisterActiveToken(inactiveNew)
        val inactiveNewFile = requireNotNull(SafPendingActionStore.resolveStagedFile(context.cacheDir, inactiveNew))
        assertTrue(inactiveNewFile.setLastModified(3_000L))

        assertEquals(384L, SafPendingActionStore.stagedBytesUsed(context.cacheDir))

        // Lowering cap with cacheDir immediately evicts oldest inactive file.
        SafPendingActionStore.updateMaxTotalBytes(maxTotalBytes = 256L, cacheDir = context.cacheDir)
        assertEquals(256L, SafPendingActionStore.maxTotalBytes)
        assertTrue(activeFile.exists())
        assertFalse(inactiveOldFile.exists())
        assertTrue(inactiveNewFile.exists())
        assertEquals(256L, SafPendingActionStore.stagedBytesUsed(context.cacheDir))

        // Reclaiming more than remaining inactive bytes only deletes inactiveNew and preserves activeFile.
        val purge = SafPendingActionStore.reclaimStaleBytes(context.cacheDir, bytesToFree = 1024L)
        assertEquals(1, purge.filesRemoved)
        assertEquals(128L, purge.bytesFreed)
        assertTrue(activeFile.exists())
        assertFalse(inactiveNewFile.exists())
        assertEquals(128L, SafPendingActionStore.stagedBytesUsed(context.cacheDir))
    }

    companion object {
        private const val TEST_AUTHORITY: String = "app.linkpoint.test.saf.pending"
        private val TEST_DOCUMENT_URI: Uri = DocumentsContract.buildDocumentUri(
            TEST_AUTHORITY,
            "doc-42",
        ) ?: "content://$TEST_AUTHORITY/document/doc-42".toUri()
    }
}
