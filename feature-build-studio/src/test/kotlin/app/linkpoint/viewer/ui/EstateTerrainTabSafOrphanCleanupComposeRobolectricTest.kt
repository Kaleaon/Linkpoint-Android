package app.linkpoint.viewer.ui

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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.BaseTestViewerHostApp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class EstateTerrainTabSafOrphanCleanupComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUpNamedResources() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                if (name.startsWith("settings_estate_admin_terrain_corner_")) {
                    android.R.string.ok
                } else {
                    0
                }
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun tearDownNamedResources() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private class FakeTerrainSafProvider : ContentProvider() {
        val deleteDocumentCalls = AtomicInteger(0)

        override fun onCreate(): Boolean = true

        override fun openFile(
            uri: Uri,
            mode: String,
        ): ParcelFileDescriptor? = null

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

        override fun getType(uri: Uri): String? = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnected(
        session: ViewerSession,
        connected: Boolean,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED
    }

    @Test
    fun downloadRawDeletesOrphanDocumentWhenDisconnected() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        setSessionConnected(app.host.session, connected = false)
        val authority = "app.linkpoint.test.terrain.download.disconnected"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeTerrainSafProvider::class.java)
            .create(info)
            .get()
        val uri = DocumentsContract.buildDocumentUri(authority, "region.raw")
        val statuses = mutableListOf<String>()

        var lastRequestCode: Int? = null
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                lastRequestCode = requestCode
            }
        }
        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry: ActivityResultRegistry = registry
        }
        val connectedState = mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        EstateTerrainTabContent(
                            host = app.host,
                            isConnected = connectedState.value,
                            canEdit = true,
                            disconnectedMsg = "Disconnected",
                            onStatus = { msg -> val _ = statuses.add(msg) },
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("estate_terrain_download_raw_btn").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) { lastRequestCode != null }

        // Disconnect while SAF picker is open, then return the created document URI.
        connectedState.value = false
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val _ = registry.dispatchResult(requireNotNull(lastRequestCode), uri)
        }

        composeRule.waitUntil(timeoutMillis = 3_000L) {
            provider.deleteDocumentCalls.get() > 0 && statuses.isNotEmpty()
        }
        assertEquals(1, provider.deleteDocumentCalls.get())
        assertEquals("Disconnected", statuses.last())
    }

    @Test
    fun downloadRawDeletesOrphanDocumentWhenTransferFails() {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        // Session has no active UDP circuit, so downloadRawTerrain returns Result.failure immediately.
        setSessionConnected(app.host.session, connected = true)
        val authority = "app.linkpoint.test.terrain.download.failed"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeTerrainSafProvider::class.java)
            .create(info)
            .get()
        val uri = DocumentsContract.buildDocumentUri(authority, "region_fail.raw")
        val statuses = mutableListOf<String>()

        val registryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    val _ = dispatchResult(requestCode, uri)
                }
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        EstateTerrainTabContent(
                            host = app.host,
                            isConnected = true,
                            canEdit = true,
                            disconnectedMsg = "Disconnected",
                            onStatus = { msg -> val _ = statuses.add(msg) },
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("estate_terrain_download_raw_btn").performScrollTo().performClick()

        composeRule.waitUntil(timeoutMillis = 3_000L) {
            provider.deleteDocumentCalls.get() > 0 && statuses.isNotEmpty()
        }
        assertEquals(1, provider.deleteDocumentCalls.get())
        assertTrue("Expected download failure status, got $statuses", statuses.last().isNotBlank())
    }
}
