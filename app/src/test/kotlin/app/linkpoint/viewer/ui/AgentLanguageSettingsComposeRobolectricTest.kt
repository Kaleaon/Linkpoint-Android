package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SettingsBackupDocument
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.TypedPrefValue
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.resetSettingsCategories
import app.linkpoint.viewer.data.restoreSettingsRollback
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import app.linkpoint.core.net.Messages as WireMessages

@RunWith(RobolectricTestRunner::class)
class AgentLanguageSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class MinimalUdpHandshakeSim(
        val agent: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555"),
    ) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 100 }

        @Volatile private var running = true

        @Volatile private var client: SocketAddress? = null
        private var seq = 0

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                client = dp.socketAddress
                val pkt = PacketCodec.decode(buf, dp.length)
                if (pkt.reliable) send(WireMessages.packetAck(listOf(pkt.sequence)))
                when (pkt.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent)
                                    .uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 30f)
                                    .vec3(1f, 0f, 0f)
                                    .u64((1000L * 256 shl 32) or (1001L * 256))
                                    .u32(0)
                                    .u16(0)
                                    .toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(UUID.randomUUID()).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun send(out: Outgoing) {
            val target = client ?: return
            val bytes = PacketCodec.encode(++seq, if (out.reliable) PacketFlags.RELIABLE else 0, out.id, out.body)
            val _ = runCatching { socket.send(DatagramPacket(bytes, bytes.size, target)) }
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(500)
        }
    }

    @Test
    fun settingsLanguagePanelShowsShareLanguageToggleAndPersistsChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setAppLanguage("ja")
        app.host.setShareLanguageWithObjects(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }

        // Scroll to and expand the Language panel.
        val headerTag = "${SETTINGS_LANGUAGE_PANEL_KEY}_header"
        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag(headerTag))
        val _ = composeRule.onNodeWithTag(headerTag)
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_prefs_section")
            .performScrollToNode(hasTestTag("settings_language_share_with_objects_toggle"))
        val _ = composeRule.onNodeWithTag("settings_language_picker_button").assertIsDisplayed()
        val toggle = composeRule.onNodeWithTag("settings_language_share_with_objects_toggle")
        val _ = toggle
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsOn()
            .performClick()
        composeRule.waitForIdle()

        assertFalse(app.host.shareLanguageWithObjects.value)
        assertFalse(Prefs(app).shareLanguageWithObjects)
        val _ = toggle.assertIsOff()

        val _ = toggle.performClick()
        composeRule.waitForIdle()

        assertTrue(app.host.shareLanguageWithObjects.value)
        assertTrue(Prefs(app).shareLanguageWithObjects)
        val _ = toggle.assertIsOn()
    }

    @Test
    fun viewerHostSyncsAgentLanguageOnCapabilitiesSettledLanguageChangeAndPrivacyToggle() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val seedUrl = "https://sim.test/seed_lang"
        val capUrl = "https://sim.test/update_agent_language"
        val recordedPayloads = CopyOnWriteArrayList<Map<String, Any?>>()
        val firstSync = CompletableDeferred<Unit>()
        val secondSync = CompletableDeferred<Unit>()
        val thirdSync = CompletableDeferred<Unit>()
        val http = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == capUrl) {
                    val parsed = Llsd.parseXml(body.toString(Charsets.UTF_8)).asLlsdMap().orEmpty()
                    recordedPayloads += parsed
                    when (recordedPayloads.size) {
                        1 -> firstSync.complete(Unit)
                        2 -> secondSync.complete(Unit)
                        3 -> thirdSync.complete(Unit)
                    }
                    return HttpResponse(200, ByteArray(0))
                }
                return when (url) {
                    seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateAgentLanguage" to capUrl)).toByteArray(),
                    )

                    else -> HttpResponse(200, ByteArray(0))
                }
            }

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val prefs = Prefs(app)
        prefs.shareLanguageWithObjects = true
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            httpOverride = http,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            networkMonitorOverride = BasicNetworkMonitor(initialOnline = true),
        )
        val sim = MinimalUdpHandshakeSim()
        try {
            // Disconnected changes must not post.
            host.setAppLanguage("ja")
            host.setShareLanguageWithObjects(true)
            assertTrue(recordedPayloads.isEmpty())

            // Connect and wait for capabilitiesSettled -> automatic initial sync.
            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 77,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = seedUrl,
                firstName = "Host",
                lastName = "Tester",
                regionX = 256000,
                regionY = 256256,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                inventorySkeleton = emptyList(),
                mfaHash = null,
                raw = emptyMap(),
            )
            host.session.connect(login, grid = Grid.AGNI)
            assertEquals(ConnectionState.CONNECTED, host.session.state.value)

            withTimeout(5_000L) { firstSync.await() }
            assertEquals("ja", recordedPayloads[0]["language"])
            assertEquals(true, recordedPayloads[0]["language_is_public"])

            // Changing app language syncs mapped two-letter code immediately.
            host.setAppLanguage("pt-BR")
            withTimeout(5_000L) { secondSync.await() }
            assertEquals("pt", recordedPayloads[1]["language"])
            assertEquals(true, recordedPayloads[1]["language_is_public"])

            // Toggling privacy flag syncs language_is_public=false immediately.
            host.setShareLanguageWithObjects(false)
            withTimeout(5_000L) { thirdSync.await() }
            assertEquals("pt", recordedPayloads[2]["language"])
            assertEquals(false, recordedPayloads[2]["language_is_public"])
        } finally {
            host.session.logout()
            sim.close()
        }
    }

    @Test
    fun connectedSettingsRestoreResetAndRollbackReloadLanguagePrivacyAndSyncSession() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val seedUrl = "https://sim.test/seed_lang_restore"
        val capUrl = "https://sim.test/update_agent_language_restore"
        val postedPayloads = Channel<Map<String, Any?>>(Channel.UNLIMITED)
        val http = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == capUrl) {
                    val parsed = Llsd.parseXml(body.toString(Charsets.UTF_8)).asLlsdMap().orEmpty()
                    postedPayloads.send(parsed)
                    return HttpResponse(200, ByteArray(0))
                }
                return when (url) {
                    seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("UpdateAgentLanguage" to capUrl)).toByteArray(),
                    )

                    else -> HttpResponse(200, ByteArray(0))
                }
            }

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val prefs = Prefs(app)
        prefs.shareLanguageWithObjects = true
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            httpOverride = http,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            networkMonitorOverride = BasicNetworkMonitor(initialOnline = true),
        )
        val sim = MinimalUdpHandshakeSim()
        try {
            host.setAppLanguage("ja")
            host.setShareLanguageWithObjects(true)

            val login = LoginResult(
                agentId = sim.agent.toString(),
                sessionId = UUID.randomUUID().toString(),
                secureSessionId = "",
                circuitCode = 78,
                simIp = "127.0.0.1",
                simPort = sim.socket.localPort,
                seedCapability = seedUrl,
                firstName = "Restore",
                lastName = "Tester",
                regionX = 256000,
                regionY = 256256,
                message = "",
                buddies = emptyList(),
                inventoryRootId = null,
                inventorySkeleton = emptyList(),
                mfaHash = null,
                raw = emptyMap(),
            )
            host.session.connect(login, grid = Grid.AGNI)
            assertEquals(ConnectionState.CONNECTED, host.session.state.value)

            val initialPayload = withTimeout(5_000L) { postedPayloads.receive() }
            assertEquals("ja", initialPayload["language"])
            assertEquals(true, initialPayload["language_is_public"])

            // Backup import changing only the privacy flag must reload state and sync session.
            val privacyOnlyBackup = SettingsBackupDocument(
                schemaVersion = 1,
                exportedAtUtc = "2026-12-24T00:00:00Z",
                appVersion = "test",
                categories = mapOf(
                    SettingsCategory.APPEARANCE_UI to mapOf(
                        Prefs.KEY_APP_LANGUAGE_TAG to TypedPrefValue.StringVal("ja"),
                        Prefs.KEY_SHARE_LANGUAGE_WITH_OBJECTS to TypedPrefValue.BooleanVal(false),
                    ),
                ),
            )
            val privacyImportResult = host.importSettingsBackup(
                document = privacyOnlyBackup,
                selectedCategories = setOf(SettingsCategory.APPEARANCE_UI),
            )
            assertTrue(SettingsCategory.APPEARANCE_UI in privacyImportResult.appliedCategories)
            assertEquals("ja", host.appLanguageTag.value)
            assertFalse(host.shareLanguageWithObjects.value)

            val privacyImportPayload = withTimeout(5_000L) { postedPayloads.receive() }
            assertEquals("ja", privacyImportPayload["language"])
            assertEquals(false, privacyImportPayload["language_is_public"])

            // Backup import changing language must also sync session with current privacy flag.
            val languageBackup = SettingsBackupDocument(
                schemaVersion = 1,
                exportedAtUtc = "2026-12-24T00:00:00Z",
                appVersion = "test",
                categories = mapOf(
                    SettingsCategory.APPEARANCE_UI to mapOf(
                        Prefs.KEY_APP_LANGUAGE_TAG to TypedPrefValue.StringVal("fr"),
                        Prefs.KEY_SHARE_LANGUAGE_WITH_OBJECTS to TypedPrefValue.BooleanVal(false),
                    ),
                ),
            )
            val languageImportResult = host.importSettingsBackup(
                document = languageBackup,
                selectedCategories = setOf(SettingsCategory.APPEARANCE_UI),
            )
            assertTrue(SettingsCategory.APPEARANCE_UI in languageImportResult.appliedCategories)
            assertEquals("fr", host.appLanguageTag.value)
            assertFalse(host.shareLanguageWithObjects.value)

            val languageImportPayload = withTimeout(5_000L) { postedPayloads.receive() }
            assertEquals("fr", languageImportPayload["language"])
            assertEquals(false, languageImportPayload["language_is_public"])

            // Scoped reset of APPEARANCE_UI restores default shareLanguageWithObjects=true and syncs.
            val rollback = host.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
            assertEquals("", host.appLanguageTag.value)
            assertTrue(host.shareLanguageWithObjects.value)

            val expectedDefaultLanguage = AppLanguages.toSecondLifeLanguageCode(
                selectedTag = "",
                systemLocale = AppLocaleController.resolveSystemLocale(app),
            )
            val resetPayload = withTimeout(5_000L) { postedPayloads.receive() }
            assertEquals(expectedDefaultLanguage, resetPayload["language"])
            assertEquals(true, resetPayload["language_is_public"])

            // Rollback restores prior language and privacy flag and syncs session.
            host.restoreSettingsRollback(rollback)
            assertEquals("fr", host.appLanguageTag.value)
            assertFalse(host.shareLanguageWithObjects.value)

            val rollbackPayload = withTimeout(5_000L) { postedPayloads.receive() }
            assertEquals("fr", rollbackPayload["language"])
            assertEquals(false, rollbackPayload["language_is_public"])
        } finally {
            host.session.logout()
            sim.close()
        }
    }

    @Test
    fun disconnectedSettingsRestoreResetAndRollbackUpdatePrivacyWithoutPosting() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordedPayloads = CopyOnWriteArrayList<Map<String, Any?>>()
        val http = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val parsed = Llsd.parseXml(body.toString(Charsets.UTF_8)).asLlsdMap().orEmpty()
                recordedPayloads += parsed
                return HttpResponse(200, ByteArray(0))
            }

            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val prefs = Prefs(app)
        prefs.shareLanguageWithObjects = true
        val host = ViewerHost(
            app = app,
            prefs = prefs,
            httpOverride = http,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            networkMonitorOverride = BasicNetworkMonitor(initialOnline = true),
        )

        host.setAppLanguage("ja")
        host.setShareLanguageWithObjects(true)
        assertTrue(host.shareLanguageWithObjects.value)
        assertTrue(recordedPayloads.isEmpty())

        val backup = SettingsBackupDocument(
            schemaVersion = 1,
            exportedAtUtc = "2026-12-24T00:00:00Z",
            appVersion = "test",
            categories = mapOf(
                SettingsCategory.APPEARANCE_UI to mapOf(
                    Prefs.KEY_APP_LANGUAGE_TAG to TypedPrefValue.StringVal("de"),
                    Prefs.KEY_SHARE_LANGUAGE_WITH_OBJECTS to TypedPrefValue.BooleanVal(false),
                ),
            ),
        )
        val importResult = host.importSettingsBackup(
            document = backup,
            selectedCategories = setOf(SettingsCategory.APPEARANCE_UI),
        )
        assertTrue(SettingsCategory.APPEARANCE_UI in importResult.appliedCategories)
        assertEquals("de", host.appLanguageTag.value)
        assertFalse(host.shareLanguageWithObjects.value)
        assertTrue(recordedPayloads.isEmpty())

        val rollback = host.resetSettingsCategories(setOf(SettingsCategory.APPEARANCE_UI))
        assertEquals("", host.appLanguageTag.value)
        assertTrue(host.shareLanguageWithObjects.value)
        assertTrue(recordedPayloads.isEmpty())

        host.restoreSettingsRollback(rollback)
        assertEquals("de", host.appLanguageTag.value)
        assertFalse(host.shareLanguageWithObjects.value)
        assertTrue(recordedPayloads.isEmpty())
    }
}
