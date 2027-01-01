package app.linkpoint.viewer.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.viewer.data.SafPendingActionStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
class SafPendingActionCoordinatorComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeSafProvider : ContentProvider() {
        val deleteDocumentCalls = AtomicInteger(0)
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }

        override fun onCreate(): Boolean = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? = openFileBehavior(uri, mode)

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

    private class ControlledActivityResultRegistry : ActivityResultRegistry() {
        var throwActivityNotFound: Boolean = false
        var lastRequestCode: Int? = null
        var lastInput: Any? = null

        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            if (throwActivityNotFound) {
                throw ActivityNotFoundException("No document picker installed")
            }
            lastRequestCode = requestCode
            lastInput = input
        }

        fun deliverResult(uri: Uri?) {
            val code = requireNotNull(lastRequestCode) { "Launcher was never launched" }
            val _ = dispatchResult(code, uri)
        }
    }

    private lateinit var appContext: Application
    private lateinit var provider: FakeSafProvider
    private lateinit var registry: ControlledActivityResultRegistry
    private lateinit var registryOwner: ActivityResultRegistryOwner

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        val _ = SafPendingActionStore.stageDir(appContext.cacheDir).deleteRecursively()
        val info = ProviderInfo().apply { authority = TEST_AUTHORITY }
        provider = Robolectric.buildContentProvider(FakeSafProvider::class.java)
            .create(info)
            .get()
        registry = ControlledActivityResultRegistry()
        registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry
                get() = registry
        }
    }

    @After
    fun tearDown() {
        val _ = SafPendingActionStore.stageDir(appContext.cacheDir).deleteRecursively()
    }

    @Test
    fun createDocumentStagedTextSurvivesStateRestorationAndWritesFullPayload() {
        val backingFile = File.createTempFile("linkpoint_saf_coord_text_", ".json")
        try {
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(
                    backingFile,
                    ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE,
                )
            }

            val restorationTester = StateRestorationTester(composeRule)
            var currentLauncher: SafPendingCreateDocumentLauncher? = null
            var callbackUri: Uri? = null
            var callbackToken: String? = null
            var callbackMetadata: String? = null

            restorationTester.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    currentLauncher = rememberSafPendingCreateDocumentLauncher(
                        mimeType = "application/json",
                    ) { uri, token, metadata ->
                        callbackUri = uri
                        callbackToken = token
                        callbackMetadata = metadata
                    }
                }
            }

            val payload = """{"theme":"midnight","version":1}"""
            composeRule.runOnIdle {
                requireNotNull(currentLauncher).launchWithStagedText(
                    suggestedFileName = "midnight.json",
                    content = payload,
                    metadata = "midnight.json",
                )
            }
            composeRule.waitUntil(timeoutMillis = 5_000L) { registry.lastRequestCode != null }

            // Simulate Activity recreation while the SAF picker is open.
            restorationTester.emulateSavedInstanceStateRestore()
            composeRule.waitForIdle()

            // Deliver picker result to the recreated composable.
            composeRule.runOnIdle {
                registry.deliverResult(TEST_DOCUMENT_URI)
            }
            composeRule.waitForIdle()

            assertEquals(TEST_DOCUMENT_URI, callbackUri)
            assertNotNull(callbackToken)
            assertEquals("midnight.json", callbackMetadata)

            val writeResult = runBlocking {
                withContext(liveIoTestDispatcher()) {
                    SafPendingActionStore.writeStagedPayloadToUri(
                        context = appContext,
                        uri = requireNotNull(callbackUri),
                        token = callbackToken,
                    )
                }
            }
            assertTrue("Expected staged write to succeed, got $writeResult", writeResult.isSuccess)
            assertEquals(payload, backingFile.readText(Charsets.UTF_8))
            assertTrue(
                "Staged directory should be empty after write",
                SafPendingActionStore.stageDir(appContext.cacheDir).listFiles().orEmpty().isEmpty(),
            )
        } finally {
            val _ = backingFile.delete()
        }
    }

    @Test
    fun createDocumentStagedBytesMissingAfterCacheEvictionDeletesOrphanDocument() {
        val restorationTester = StateRestorationTester(composeRule)
        var currentLauncher: SafPendingCreateDocumentLauncher? = null
        var callbackUri: Uri? = null
        var callbackToken: String? = null

        restorationTester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                currentLauncher = rememberSafPendingCreateDocumentLauncher(
                    mimeType = "model/gltf-binary",
                ) { uri, token, _ ->
                    callbackUri = uri
                    callbackToken = token
                }
            }
        }

        val glbBytes = byteArrayOf(0x67, 0x6C, 0x54, 0x46, 0x02, 0x00, 0x00, 0x00)
        composeRule.runOnIdle {
            requireNotNull(currentLauncher).launchWithStagedBytes(
                suggestedFileName = "mesh.glb",
                bytes = glbBytes,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) { registry.lastRequestCode != null }

        // Simulate Activity recreation AND OS cache eviction before picker returns.
        restorationTester.emulateSavedInstanceStateRestore()
        val _ = SafPendingActionStore.stageDir(appContext.cacheDir).deleteRecursively()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            registry.deliverResult(TEST_DOCUMENT_URI)
        }
        composeRule.waitForIdle()

        val writeResult = runBlocking {
            withContext(liveIoTestDispatcher()) {
                SafPendingActionStore.writeStagedPayloadToUri(
                    context = appContext,
                    uri = requireNotNull(callbackUri),
                    token = callbackToken,
                )
            }
        }
        assertTrue(writeResult.isFailure)
        assertTrue(writeResult.exceptionOrNull() is FileNotFoundException)
        assertEquals(1, provider.deleteDocumentCalls.get())
    }

    @Test
    fun createDocumentCancellationCleansUpStagedFileWithoutInvokingCallback() {
        val restorationTester = StateRestorationTester(composeRule)
        var currentLauncher: SafPendingCreateDocumentLauncher? = null
        var callbackInvoked = false

        restorationTester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                currentLauncher = rememberSafPendingCreateDocumentLauncher(
                    mimeType = "text/plain",
                ) { _, _, _ ->
                    callbackInvoked = true
                }
            }
        }

        composeRule.runOnIdle {
            requireNotNull(currentLauncher).launchWithStagedText(
                suggestedFileName = "transcript.txt",
                content = "Alice: Hello!",
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) { registry.lastRequestCode != null }
        assertEquals(1, SafPendingActionStore.stageDir(appContext.cacheDir).listFiles().orEmpty().size)

        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.runOnIdle {
            registry.deliverResult(null)
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            SafPendingActionStore.stageDir(appContext.cacheDir).listFiles().orEmpty().isEmpty()
        }
        assertFalse(callbackInvoked)
    }

    @Test
    fun createDocumentLaunchFailureCleansUpStagedFileAndReportsUnavailable() {
        registry.throwActivityNotFound = true
        var currentLauncher: SafPendingCreateDocumentLauncher? = null
        var unavailableCalled = false

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                currentLauncher = rememberSafPendingCreateDocumentLauncher(
                    mimeType = "text/plain",
                ) { _, _, _ -> }
            }
        }

        composeRule.runOnIdle {
            requireNotNull(currentLauncher).launchWithStagedText(
                suggestedFileName = "transcript.txt",
                content = "Alice: Hello!",
                onUnavailable = { unavailableCalled = true },
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) { unavailableCalled }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            SafPendingActionStore.stageDir(appContext.cacheDir).listFiles().orEmpty().isEmpty()
        }
        assertFalse(requireNotNull(currentLauncher).hasPending)
    }

    @Test
    fun openDocumentTargetPersistsAcrossStateRestoration() {
        val restorationTester = StateRestorationTester(composeRule)
        var currentLauncher: SafPendingOpenDocumentLauncher? = null
        var pickedUri: Uri? = null
        var pickedTarget: String? = null

        restorationTester.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                currentLauncher = rememberSafPendingOpenDocumentLauncher { uri, target ->
                    pickedUri = uri
                    pickedTarget = target
                }
            }
        }

        composeRule.runOnIdle {
            val launched = requireNotNull(currentLauncher).launch(
                mimeTypes = arrayOf("*/*"),
                target = "LOD:HIGH",
            )
            assertTrue(launched)
        }
        assertArrayEquals(arrayOf("*/*"), registry.lastInput as Array<*>)

        // Simulate Activity recreation while OpenDocument picker is open.
        restorationTester.emulateSavedInstanceStateRestore()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            registry.deliverResult(TEST_DOCUMENT_URI)
        }
        composeRule.waitForIdle()

        assertEquals(TEST_DOCUMENT_URI, pickedUri)
        assertEquals("LOD:HIGH", pickedTarget)

        // Second cancellation clears target cleanly.
        composeRule.runOnIdle {
            val launched = requireNotNull(currentLauncher).launch(
                mimeTypes = arrayOf("*/*"),
                target = "PHYSICS",
            )
            assertTrue(launched)
            registry.deliverResult(null)
        }
        composeRule.waitForIdle()
        assertNull(pickedUri)
        assertEquals("PHYSICS", pickedTarget)
    }

    companion object {
        private const val TEST_AUTHORITY: String = "app.linkpoint.test.saf.coordinator"
        private val TEST_DOCUMENT_URI: Uri = DocumentsContract.buildDocumentUri(
            TEST_AUTHORITY,
            "doc-99",
        ) ?: "content://$TEST_AUTHORITY/document/doc-99".toUri()
    }
}
