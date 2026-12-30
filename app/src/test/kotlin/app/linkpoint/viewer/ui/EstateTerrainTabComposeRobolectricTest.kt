package app.linkpoint.viewer.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EstateAccessState
import app.linkpoint.core.model.EstateSettingsState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.TerrainRawXferManager
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileNotFoundException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class EstateTerrainTabComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null
    private var receiverSocket: DatagramSocket? = null

    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val otherId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val sampleTextures = listOf(
        UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111"),
        UUID.fromString("bbbbbbbb-2222-2222-2222-222222222222"),
        UUID.fromString("cccccccc-3333-3333-3333-333333333333"),
        UUID.fromString("dddddddd-4444-4444-4444-444444444444"),
    )

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        receiverSocket?.close()
        receiverSocket = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        connected: Boolean,
        isEstateManager: Boolean,
        capabilities: Map<String, String> = emptyMap(),
    ): DatagramSocket? {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(session, UUID.fromString("99999999-9999-9999-9999-999999999999"))

        val regionField = ViewerSession::class.java.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = "Aurelia Private Estate",
            access = 21,
            handle = 1L,
            waterHeight = 20f,
            terrain = TerrainInfo(
                detailTextureIds = sampleTextures,
                startHeights = floatArrayOf(10f, 12f, 14f, 16f),
                heightRanges = floatArrayOf(40f, 42f, 44f, 46f),
            ),
            simOwner = otherId,
            isEstateManager = isEstateManager,
            terrainRaiseLimit = 4f,
            terrainLowerLimit = -4f,
        )

        val accessField = ViewerSession::class.java.getDeclaredField("_estateAccess")
        accessField.isAccessible = true
        (accessField.get(session) as MutableStateFlow<EstateAccessState>).value = EstateAccessState(loaded = true)

        val settingsField = ViewerSession::class.java.getDeclaredField("_estateSettings")
        settingsField.isAccessible = true
        (settingsField.get(session) as MutableStateFlow<EstateSettingsState>).value = EstateSettingsState(loaded = true)

        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        (capsField.get(session) as MutableStateFlow<Map<String, String>>).value = capabilities

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        receiverSocket?.close()

        val sock = if (connected) {
            DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = 2_000
            }
        } else {
            null
        }
        receiverSocket = sock
        activeCircuit = if (sock != null) {
            Circuit(
                scope = testScope,
                remote = InetSocketAddress("127.0.0.1", sock.localPort),
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ).apply { start() }
        } else {
            null
        }
        circuitField.set(session, activeCircuit)
        return sock
    }

    private fun sampleParcel() = ParcelInfo(
        localId = 1,
        name = "Aurelia Plaza",
        description = "Private estate parcel",
        areaSqm = 4096,
        ownerId = otherId,
        maxPrims = 1000,
        totalPrims = 120,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = 0L,
    )

    private fun drainEstateOwnerMessages(
        sock: DatagramSocket,
        expectedCount: Int,
        predicate: (Incoming.EstateOwnerMessage) -> Boolean = { true },
    ): List<Incoming.EstateOwnerMessage> {
        val found = mutableListOf<Incoming.EstateOwnerMessage>()
        val buf = ByteArray(4096)
        val deadline = System.currentTimeMillis() + 3_000L
        while (found.size < expectedCount && System.currentTimeMillis() < deadline) {
            val pkt = DatagramPacket(buf, buf.size)
            try {
                sock.receive(pkt)
            } catch (_: Exception) {
                break
            }
            val decoded = PacketCodec.decode(buf.copyOf(pkt.length))
            if (decoded.messageId == Msg.EstateOwnerMessage) {
                val msg = Messages.parse(Msg.EstateOwnerMessage, decoded.body) as? Incoming.EstateOwnerMessage
                if (msg != null && predicate(msg)) found += msg
            }
        }
        return found
    }

    @Test
    fun terrainTabDisablesAllWriteControlsForNonManagers() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = false,
            capabilities = mapOf("ModifyRegion" to "https://cap.test/modify-region"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateToolsSection(
                        host = app.host,
                        parcel = sampleParcel(),
                        onFeedback = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("estate_admin_read_only_banner").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_admin_tab_terrain")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("estate_terrain_surfaces_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_terrain_corner_0_start").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_water_height_input").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_apply_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_bake_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_download_raw_btn").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("estate_terrain_upload_raw_btn").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun terrainTabEnablesControlsShowsPbrCapNoticeAppliesChangesAndConfirmsBake() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sock = configureSession(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            capabilities = emptyMap(),
        )!!

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateToolsSection(
                        host = app.host,
                        parcel = sampleParcel(),
                        onFeedback = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("estate_admin_tab_terrain").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Switch to PBR mode without ModifyRegion capability -> shows explanatory note and disables UV inputs
        val _ = composeRule.onNodeWithTag("estate_terrain_mode_pbr").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_terrain_pbr_unavailable_note").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("estate_terrain_uv_scale_u").performScrollTo().assertIsNotEnabled()

        // Switch back to Diffuse mode and tap Apply Terrain Changes
        val _ = composeRule.onNodeWithTag("estate_terrain_mode_diffuse").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_terrain_apply_btn")
            .performScrollTo()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val appliedMethods = setOf("texturedetail", "textureheights", "texturecommit", "setregionterrain")
        val seenApplied = mutableSetOf<String>()
        val appliedPackets = drainEstateOwnerMessages(sock, expectedCount = appliedMethods.size) { msg ->
            msg.method in appliedMethods && seenApplied.add(msg.method)
        }
        val methods = appliedPackets.map { it.method }
        assertTrue("Expected texturedetail in $methods", "texturedetail" in methods)
        assertTrue("Expected textureheights in $methods", "textureheights" in methods)
        assertTrue("Expected texturecommit in $methods", "texturecommit" in methods)
        assertTrue("Expected setregionterrain in $methods", "setregionterrain" in methods)

        // Tap Bake Terrain -> confirm dialog -> sends terrain bake
        val _ = composeRule.onNodeWithTag("estate_terrain_bake_btn")
            .performScrollTo()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("estate_terrain_bake_confirm_btn").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val bakePackets = drainEstateOwnerMessages(sock, expectedCount = 1) { it.method == "terrain" }
        assertEquals(1, bakePackets.size)
        assertEquals("terrain", bakePackets[0].method)
        assertEquals(listOf("bake"), bakePackets[0].params)
    }

    private class FakeTerrainSafProvider : ContentProvider() {
        var openFileCount: Int = 0
        var queryBehavior: (Uri) -> Cursor? = { null }
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }

        override fun onCreate(): Boolean = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            openFileCount++
            return openFileBehavior(uri, mode)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = queryBehavior(uri)

        override fun getType(uri: Uri): String? = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private fun fakeOpenDocumentRegistryOwner(uriToReturn: Uri): ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                val _ = dispatchResult(requestCode, uriToReturn)
            }
        }
    }

    @Test
    fun uploadRawRejectsOversizedReportedFileWithoutOpeningStream() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(session = app.host.session, connected = true, isEstateManager = true)
        val authority = "app.linkpoint.test.terrain.oversized.reported"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeTerrainSafProvider::class.java)
            .create(info)
            .get()
        val oversizedBytes = TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES + 1024L
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("huge.raw", oversizedBytes))
            }
        }
        val uri = "content://$authority/huge.raw".toUri()
        val statuses = mutableListOf<String>()

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeOpenDocumentRegistryOwner(uri)) {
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

        val _ = composeRule.onNodeWithTag("estate_terrain_upload_raw_btn").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) { statuses.isNotEmpty() }
        assertTrue(
            "Expected size mismatch status, got $statuses",
            statuses.last().contains(TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES.toString()),
        )
        assertEquals(0, provider.openFileCount)
    }

    @Test
    fun uploadRawRejectsOversizedUnknownSizeStreamWithoutNullQuantityCrash() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(session = app.host.session, connected = true, isEstateManager = true)
        val authority = "app.linkpoint.test.terrain.oversized.unknown"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeTerrainSafProvider::class.java)
            .create(info)
            .get()
        val backingFile = File.createTempFile("terrain_oversized_unknown_", ".raw", app.cacheDir)
        try {
            backingFile.writeBytes(ByteArray(TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES + 16_384))
            provider.queryBehavior = {
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                    addRow(arrayOf<Any?>("stream.raw", null))
                }
            }
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(backingFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val uri = "content://$authority/stream.raw".toUri()
            val statuses = mutableListOf<String>()

            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeOpenDocumentRegistryOwner(uri)) {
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

            val _ = composeRule.onNodeWithTag("estate_terrain_upload_raw_btn").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { statuses.isNotEmpty() }
            assertTrue(
                "Expected too-large status mentioning expected byte count, got $statuses",
                statuses.last().contains(TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES.toString()),
            )
            assertEquals(1, provider.openFileCount)
        } finally {
            val _ = backingFile.delete()
        }
    }

    @Test
    fun uploadRawReportsUnreadableUriViaOnStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(session = app.host.session, connected = true, isEstateManager = true)
        val authority = "app.linkpoint.test.terrain.unreadable"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeTerrainSafProvider::class.java)
            .create(info)
            .get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("offline.raw", TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES.toLong()))
            }
        }
        provider.openFileBehavior = { _, _ -> throw FileNotFoundException("offline terrain") }
        val uri = "content://$authority/offline.raw".toUri()
        val statuses = mutableListOf<String>()

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeOpenDocumentRegistryOwner(uri)) {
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

        val _ = composeRule.onNodeWithTag("estate_terrain_upload_raw_btn").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) { statuses.isNotEmpty() }
        assertTrue(
            "Expected RAW upload failure status, got $statuses",
            statuses.last().contains("RAW terrain upload failed"),
        )
    }

    @Test
    fun uploadRawOpensConfirmationDialogForValid851968ByteFile() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val _ = configureSession(session = app.host.session, connected = true, isEstateManager = true)
        val authority = "app.linkpoint.test.terrain.valid"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeTerrainSafProvider::class.java)
            .create(info)
            .get()
        val backingFile = File.createTempFile("terrain_valid_", ".raw", app.cacheDir)
        try {
            backingFile.writeBytes(ByteArray(TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES))
            provider.queryBehavior = {
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                    addRow(arrayOf<Any?>("valid.raw", TerrainRawXferManager.RAW_TERRAIN_EXPECTED_BYTES.toLong()))
                }
            }
            provider.openFileBehavior = { _, _ ->
                ParcelFileDescriptor.open(backingFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            val uri = "content://$authority/valid.raw".toUri()

            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakeOpenDocumentRegistryOwner(uri)) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            EstateTerrainTabContent(
                                host = app.host,
                                isConnected = true,
                                canEdit = true,
                                disconnectedMsg = "Disconnected",
                                onStatus = {},
                            )
                        }
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("estate_terrain_upload_raw_btn").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("estate_terrain_upload_confirm_btn").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
        } finally {
            val _ = backingFile.delete()
        }
    }
}
