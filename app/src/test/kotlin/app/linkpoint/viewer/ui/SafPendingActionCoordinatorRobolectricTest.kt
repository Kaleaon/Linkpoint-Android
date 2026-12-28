package app.linkpoint.viewer.ui

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.data.ChatLogAccountScope
import app.linkpoint.viewer.data.ChatLogExportRequest
import app.linkpoint.viewer.data.SafPendingActionStore
import org.junit.After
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

@RunWith(RobolectricTestRunner::class)
class SafPendingActionCoordinatorRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    private class ControllableActivityResultRegistry : ActivityResultRegistry() {
        var lastRequestCode: Int? = null
            private set
        var lastInput: Any? = null
            private set
        var launchCount: Int = 0
            private set

        override fun <I : Any?, O : Any?> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            lastRequestCode = requestCode
            lastInput = input
            launchCount++
        }

        fun completeWith(result: Uri?) {
            val code = requireNotNull(lastRequestCode) { "No pending SAF launch to complete" }
            val _ = dispatchResult(code, result)
        }
    }

    private lateinit var appContext: Application
    private lateinit var provider: FakeSafDocumentProvider
    private lateinit var registry: ControllableActivityResultRegistry
    private lateinit var registryOwner: ActivityResultRegistryOwner

    @Before
    fun setUp() {
        SafPendingActionStore.clearActiveTokensForTest()
        val info = ProviderInfo().apply { authority = TEST_AUTHORITY }
        provider = Robolectric.buildContentProvider(FakeSafDocumentProvider::class.java)
            .create(info)
            .get()
        appContext = ApplicationProvider.getApplicationContext()
        val _ = SafPendingActionStore.stageDir(appContext.cacheDir).deleteRecursively()
        registry = ControllableActivityResultRegistry()
        registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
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
    fun stagedExportSurvivesActivityRecreationAndWritesFullPayload() {
        val backingFile = File.createTempFile("linkpoint_saf_recreate_", ".json")
        try {
            provider.openFileBehavior = { _, mode -> openBackingFileForMode(backingFile, mode) }
            val restorationTester = StateRestorationTester(composeRule)
            var currentLauncher: SafStagedExportLauncher<String>? = null
            var writtenBytes: Long? = null
            var restoredMeta: String? = null
            var failure: Throwable? = null

            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    currentLauncher = rememberSafStagedExportLauncher(
                        mimeType = "application/json",
                        encodeMetadata = { it },
                        decodeMetadata = { it },
                        onSuccess = { bytes, meta ->
                            writtenBytes = bytes
                            restoredMeta = meta
                        },
                        onFailure = { err, _ ->
                            failure = err
                        },
                    )
                }
            }

            val payload = """{"backup":true,"entries":[1,2,3,4,5]}"""
            composeRule.runOnIdle {
                requireNotNull(currentLauncher).launchText(
                    suggestedFileName = "backup.json",
                    text = payload,
                    metadata = "backup.json",
                )
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) { registry.launchCount == 1 }
            assertEquals("backup.json", registry.lastInput)

            // Simulate Activity recreation while the SAF picker is open.
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.runOnIdle {
                assertTrue(requireNotNull(currentLauncher).hasPending)
                registry.completeWith(TEST_URI)
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) { writtenBytes != null || failure != null }

            assertNull("Unexpected export failure: $failure", failure)
            assertEquals(payload.toByteArray(Charsets.UTF_8).size.toLong(), writtenBytes)
            assertEquals("backup.json", restoredMeta)
            assertEquals(payload, backingFile.readText(Charsets.UTF_8))
            assertTrue(provider.deletedUris.isEmpty())
            assertTrue(
                "Staged cache directory must be empty after write",
                SafPendingActionStore.stageDir(appContext.cacheDir).listFiles().orEmpty().isEmpty(),
            )
        } finally {
            val _ = backingFile.delete()
        }
    }

    @Test
    fun stagedExportMissingFileDeletesEmptyDocumentAndReportsFailure() {
        val restorationTester = StateRestorationTester(composeRule)
        var currentLauncher: SafStagedExportLauncher<Unit>? = null
        var failure: Throwable? = null
        var succeeded = false

        restorationTester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                currentLauncher = rememberSafStagedExportLauncher(
                    mimeType = "text/plain",
                    missingPayloadMessage = "Staged file evicted",
                    onSuccess = { _ -> succeeded = true },
                    onFailure = { err -> failure = err },
                )
            }
        }

        composeRule.runOnIdle {
            requireNotNull(currentLauncher).launchText(
                suggestedFileName = "transcript.txt",
                text = "Voice transcript",
                metadata = Unit,
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) { registry.launchCount == 1 }

        // Simulate Activity recreation + OS cache eviction of the staged file.
        restorationTester.emulateSavedInstanceStateRestore()
        val stagedFiles = SafPendingActionStore.stageDir(appContext.cacheDir).listFiles().orEmpty()
        assertEquals(1, stagedFiles.size)
        assertTrue(stagedFiles.single().delete())

        composeRule.runOnIdle {
            registry.completeWith(TEST_URI)
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) { failure != null || succeeded }

        assertFalse(succeeded)
        assertNotNull(failure)
        assertTrue(failure is FileNotFoundException)
        assertEquals("Staged file evicted", failure?.message)
        assertEquals(listOf(TEST_URI), provider.deletedUris)
    }

    @Test
    fun stagedExportCancelCleansUpStagedFileWithoutReportingError() {
        var currentLauncher: SafStagedExportLauncher<Unit>? = null
        var succeeded = false
        var failed = false

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                currentLauncher = rememberSafStagedExportLauncher(
                    mimeType = "application/octet-stream",
                    onSuccess = { _ -> succeeded = true },
                    onFailure = { _ -> failed = true },
                )
            }
        }

        composeRule.runOnIdle {
            requireNotNull(currentLauncher).launchBytes(
                suggestedFileName = "pose.anim",
                bytes = byteArrayOf(1, 2, 3, 4, 5),
                metadata = Unit,
            )
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) { registry.launchCount == 1 }
        assertEquals(1, SafPendingActionStore.stageDir(appContext.cacheDir).listFiles().orEmpty().size)

        composeRule.runOnIdle {
            registry.completeWith(null)
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            SafPendingActionStore.stageDir(appContext.cacheDir).listFiles().orEmpty().isEmpty()
        }
        composeRule.runOnIdle {
            assertFalse(succeeded)
            assertFalse(failed)
            assertFalse(requireNotNull(currentLauncher).hasPending)
        }
    }

    @Test
    fun pendingMetadataLauncherSurvivesActivityRecreation() {
        val restorationTester = StateRestorationTester(composeRule)
        var currentLauncher: SafPendingMetadataLauncher<String, ChatLogExportRequest>? = null
        var receivedUri: Uri? = null
        var receivedRequest: ChatLogExportRequest? = null

        restorationTester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                currentLauncher = rememberSafPendingMetadataLauncher(
                    contract = ActivityResultContracts.CreateDocument("text/plain"),
                    encodeMetadata = ChatLogExportRequest::encodeMetadata,
                    decodeMetadata = ChatLogExportRequest::decodeMetadata,
                ) { uri, request ->
                    receivedUri = uri
                    receivedRequest = request
                }
            }
        }

        val expected = ChatLogExportRequest(
            account = ChatLogAccountScope(
                accountKey = "agni:alice",
                legacyAccountKey = "alice",
                accountLabel = "Alice Resident",
            ),
            query = "dance",
            channelKey = "local",
            channelLabel = "Nearby Chat",
            icOnly = true,
            startTimestampMs = 1_700_000_000_000L,
        )

        composeRule.runOnIdle {
            assertTrue(requireNotNull(currentLauncher).launch("linkpoint_chat_Alice.txt", expected))
            assertTrue(requireNotNull(currentLauncher).hasPending)
        }

        restorationTester.emulateSavedInstanceStateRestore()

        composeRule.runOnIdle {
            assertTrue(requireNotNull(currentLauncher).hasPending)
            registry.completeWith(TEST_URI)
        }

        composeRule.runOnIdle {
            assertEquals(TEST_URI, receivedUri)
            assertEquals(expected, receivedRequest)
            assertFalse(requireNotNull(currentLauncher).hasPending)
        }
    }

    companion object {
        private const val TEST_AUTHORITY = "app.linkpoint.viewer.test.saf.coordinator"
        private val TEST_URI: Uri = "content://$TEST_AUTHORITY/document/recreated_export.dat".toUri()
    }
}
