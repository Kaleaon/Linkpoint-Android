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
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileNotFoundException

@RunWith(RobolectricTestRunner::class)
class SafPendingActionStoreTest {

    private class FakeSafDocumentProvider : ContentProvider() {
        val openedModes = mutableListOf<Pair<Uri, String>>()
        val deletedUris = mutableListOf<Uri>()
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }

        override fun onCreate(): Boolean = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? {
            val _ = openedModes.add(uri to mode)
            return openFileBehavior(uri, mode)
        }

        override fun call(
            method: String,
            arg: String?,
            extras: Bundle?,
        ): Bundle? {
            if (method == "android:deleteDocument") {
                @Suppress("DEPRECATION")
                val targetUri = extras?.getParcelable<Uri>("uri")
                if (targetUri != null) {
                    val _ = deletedUris.add(targetUri)
                }
                return Bundle()
            }
            return super.call(method, arg, extras)
        }

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int {
            val _ = deletedUris.add(uri)
            return 1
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

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = 0
    }

    private lateinit var appContext: Context
    private lateinit var provider: FakeSafDocumentProvider

    @Before
    fun setUp() {
        SafPendingActionStore.clearActiveTokensForTest()
        val info = ProviderInfo().apply { authority = TEST_AUTHORITY }
        provider = Robolectric.buildContentProvider(FakeSafDocumentProvider::class.java)
            .create(info)
            .get()
        appContext = ApplicationProvider.getApplicationContext<Application>()
        val _ = SafPendingActionStore.stageDir(appContext.cacheDir).deleteRecursively()
    }

    @After
    fun tearDown() {
        SafPendingActionStore.clearActiveTokensForTest()
        val _ = SafPendingActionStore.stageDir(appContext.cacheDir).deleteRecursively()
    }

    private fun openBackingFileForMode(
        file: File,
        mode: String,
    ): ParcelFileDescriptor {
        val flags = when (mode) {
            "wt" -> ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE
            "w" -> ParcelFileDescriptor.MODE_WRITE_ONLY
            "r" -> ParcelFileDescriptor.MODE_READ_ONLY
            else -> ParcelFileDescriptor.parseMode(mode)
        }
        return ParcelFileDescriptor.open(file, flags)
    }

    @Test
    fun stageTextAndWriteStagedToUriRoundTripsAndCleansUpStagedFile() {
        val backingFile = File.createTempFile("linkpoint_saf_pending_text_", ".json")
        try {
            backingFile.writeText("stale trailing data ".repeat(64), Charsets.UTF_8)
            provider.openFileBehavior = { _, mode -> openBackingFileForMode(backingFile, mode) }

            val payload = """{"version":1,"theme":"midnight"}"""
            val token = SafPendingActionStore.stageText(appContext.cacheDir, payload)
            assertTrue(SafPendingActionStore.isValidToken(token))

            val stagedFile = SafPendingActionStore.resolveStagedFile(appContext.cacheDir, token)
            assertNotNull(stagedFile)
            assertTrue(stagedFile!!.isFile)

            val result = SafPendingActionStore.writeStagedToUri(
                context = appContext,
                uri = TEST_URI,
                token = token,
            )

            assertTrue("Expected writeStagedToUri to succeed, got $result", result.isSuccess)
            assertEquals(payload.toByteArray(Charsets.UTF_8).size.toLong(), result.getOrNull())
            assertEquals(listOf(TEST_URI to "wt"), provider.openedModes)
            assertEquals(payload, backingFile.readText(Charsets.UTF_8))
            assertTrue(provider.deletedUris.isEmpty())
            assertFalse("Staged file must be deleted after write", stagedFile.exists())
            assertNull(SafPendingActionStore.resolveStagedFile(appContext.cacheDir, token))
        } finally {
            val _ = backingFile.delete()
        }
    }

    @Test
    fun stageBytesAndDiscardStagedDeletesFileImmediately() {
        val bytes = ByteArray(4096) { idx -> (idx * 31 and 0xFF).toByte() }
        val token = SafPendingActionStore.stageBytes(appContext.cacheDir, bytes)
        val stagedFile = SafPendingActionStore.resolveStagedFile(appContext.cacheDir, token)
        assertNotNull(stagedFile)
        assertArrayEquals(bytes, stagedFile!!.readBytes())

        SafPendingActionStore.discardStaged(appContext.cacheDir, token)

        assertFalse(stagedFile.exists())
        assertNull(SafPendingActionStore.resolveStagedFile(appContext.cacheDir, token))
    }

    @Test
    fun writeStagedToUriDeletesEmptyDocumentWhenStagedFileWasEvicted() {
        val token = SafPendingActionStore.stageText(appContext.cacheDir, "evicted payload")
        val stagedFile = requireNotNull(SafPendingActionStore.resolveStagedFile(appContext.cacheDir, token))
        assertTrue(stagedFile.delete())

        val result = SafPendingActionStore.writeStagedToUri(
            context = appContext,
            uri = TEST_URI,
            token = token,
            missingPayloadMessage = "Missing staged export",
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is FileNotFoundException)
        assertEquals("Missing staged export", result.exceptionOrNull()?.message)
        assertEquals(listOf(TEST_URI), provider.deletedUris)
        assertTrue(provider.openedModes.isEmpty())
    }

    @Test
    fun writeStagedToUriDeletesEmptyDocumentWhenTokenIsNull() {
        val result = SafPendingActionStore.writeStagedToUri(
            context = appContext,
            uri = TEST_URI,
            token = null,
            missingPayloadMessage = "Token lost",
        )

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is FileNotFoundException)
        assertEquals(listOf(TEST_URI), provider.deletedUris)
    }

    @Test
    fun sweepExpiredDeletesOldUnprotectedFilesButProtectsActiveTokens() {
        val nowMs = 1_700_000_000_000L
        val ttlMs = 60_000L

        val activeToken = SafPendingActionStore.stageText(appContext.cacheDir, "active payload")
        val expiredToken = SafPendingActionStore.stageText(appContext.cacheDir, "expired payload")
        val freshToken = SafPendingActionStore.stageText(appContext.cacheDir, "fresh payload")

        val activeFile = requireNotNull(SafPendingActionStore.resolveStagedFile(appContext.cacheDir, activeToken))
        val expiredFile = requireNotNull(SafPendingActionStore.resolveStagedFile(appContext.cacheDir, expiredToken))
        val freshFile = requireNotNull(SafPendingActionStore.resolveStagedFile(appContext.cacheDir, freshToken))

        // Unregister expired & fresh tokens (simulating orphaned files from a prior process)
        SafPendingActionStore.unregisterActiveToken(expiredToken)
        SafPendingActionStore.unregisterActiveToken(freshToken)

        assertTrue(activeFile.setLastModified(nowMs - ttlMs - 10_000L))
        assertTrue(expiredFile.setLastModified(nowMs - ttlMs - 10_000L))
        assertTrue(freshFile.setLastModified(nowMs - 5_000L))

        val deletedCount = SafPendingActionStore.sweepExpired(
            cacheDir = appContext.cacheDir,
            nowMs = nowMs,
            maxAgeMs = ttlMs,
        )

        assertEquals(1, deletedCount)
        assertTrue("Active registered token must survive sweep", activeFile.exists())
        assertFalse("Expired unprotected file must be swept", expiredFile.exists())
        assertTrue("Fresh unprotected file within TTL must survive sweep", freshFile.exists())
    }

    @Test
    fun invalidAndTraversalTokensAreRejected() {
        assertFalse(SafPendingActionStore.isValidToken(null))
        assertFalse(SafPendingActionStore.isValidToken(""))
        assertFalse(SafPendingActionStore.isValidToken("../escape"))
        assertFalse(SafPendingActionStore.isValidToken("a/b"))
        assertFalse(SafPendingActionStore.isValidToken("token.bin"))
        assertNull(SafPendingActionStore.resolveStagedFile(appContext.cacheDir, "../escape"))
    }

    @Test
    fun chatLogExportRequestMetadataRoundTripsLosslessly() {
        val original = ChatLogExportRequest(
            account = ChatLogAccountScope(
                accountKey = "agni:user-123",
                legacyAccountKey = "user-123",
                accountLabel = "Alice \"Resident\" / Test",
            ),
            query = "hello \"world\"\nline2",
            channelKey = "im:group-42",
            channelLabel = "Builders Group",
            icOnly = true,
            startTimestampMs = 1_700_000_000_000L,
            endTimestampMs = 1_700_003_600_000L,
        )

        val encoded = ChatLogExportRequest.encodeMetadata(original)
        val decoded = ChatLogExportRequest.decodeMetadata(encoded)
        assertEquals(original, decoded)

        val nullBounds = original.copy(startTimestampMs = null, endTimestampMs = null, icOnly = false)
        assertEquals(nullBounds, ChatLogExportRequest.decodeMetadata(ChatLogExportRequest.encodeMetadata(nullBounds)))
        assertNull(ChatLogExportRequest.decodeMetadata("not-valid-json"))
    }

    companion object {
        private const val TEST_AUTHORITY = "app.linkpoint.viewer.test.saf.pending"
        private val TEST_URI: Uri = "content://$TEST_AUTHORITY/document/pending_export.bin".toUri()
    }
}
