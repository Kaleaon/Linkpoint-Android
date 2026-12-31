package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.PrefValueType
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsBackupCodec
import app.linkpoint.viewer.data.SettingsBackupParseResult
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.data.rezPlatformSizeMeters
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.viewer.host.R as ViewerHostR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class RezPlatformFeatureRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Test
    fun parseAndValidateRezplatSlashAndBareCommands() {
        assertEquals(
            SlashCommandAction.RezPlatform(widthMeters = null),
            parseViewerSlashCommand("/rezplat"),
        )
        assertEquals(
            SlashCommandAction.RezPlatform(widthMeters = 12f),
            parseViewerSlashCommand("/rezplat 12"),
        )
        assertEquals(
            SlashCommandAction.RezPlatform(widthMeters = 12f),
            parseViewerSlashCommand("rezplat 12", commandLineEnabled = true),
        )
        assertEquals(
            SlashCommandAction.RezPlatform(widthMeters = 0.01f),
            parseViewerSlashCommand("/rezplat 0.01"),
        )
        assertEquals(
            SlashCommandAction.RezPlatform(widthMeters = 64f),
            parseViewerSlashCommand("/rezplat 64"),
        )
        // Bare rezplat sends to channel 0 when commandLineEnabled = false
        val bareDisabled = parseViewerSlashCommand("rezplat 12", commandLineEnabled = false)
        assertTrue(bareDisabled is SlashCommandAction.SendChat)
        assertEquals(0, (bareDisabled as SlashCommandAction.SendChat).channel)

        // Invalid args must NOT fall back to channel 0 chat and must produce usage errors
        for (bad in listOf("/rezplat abc", "/rezplat -5", "/rezplat 0", "/rezplat 65", "rezplat abc", "rezplat -5")) {
            assertNull("Expected null for $bad", parseViewerSlashCommand(bad, commandLineEnabled = true))
            val err = validateSlashCommandError(bad, commandLineEnabled = true)
            assertNotNull("Expected usage error for $bad", err)
            assertTrue("Expected rezplat usage hint for $bad, got: $err", err!!.contains("rezplat"))
        }

        assertTrue(isViewerChatBarCommandInput("rezplat 10", commandLineEnabled = true))
        assertFalse(isViewerChatBarCommandInput("rezplat 10", commandLineEnabled = false))
    }

    @Test
    fun dispatchRezplatUsesConfiguredDefaultSizeAndHandlesRlva() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session

        // Attach a minimal connected state so dispatchChatOrSlashCommand executes
        val stateField = session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (stateField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED
        val agentField = session.javaClass.getDeclaredField("agentIdBacking").apply { isAccessible = true }
        agentField.set(session, UUID.randomUUID())
        val sessionIdField = session.javaClass.getDeclaredField("sessionIdBacking").apply { isAccessible = true }
        sessionIdField.set(session, UUID.randomUUID())
        val posField = session.javaClass.getDeclaredField("_agentPosition").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (posField.get(session) as kotlinx.coroutines.flow.MutableStateFlow<Vec3?>).value = Vec3(128f, 128f, 3000f)
        val circuitField = session.javaClass.getDeclaredField("circuit").apply { isAccessible = true }
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)

        host.setRezPlatformSizeMeters(20f)
        val result = dispatchChatOrSlashCommand(host = host, raw = "/rezplat", context = app)
        assertTrue(result is SlashCommandDispatchResult.Status)
        assertEquals(
            app.getString(UiComponentsR.string.world_chat_status_rez_platform, "20"),
            (result as SlashCommandDispatchResult.Status).message,
        )

        // RLVa @rez=n blocks platform rezzing with standard notice
        session.rlva.enabled = true
        val _ = session.rlva.processCommand(UUID.randomUUID(), "Collar", "@rez=n")
        val blocked = dispatchChatOrSlashCommand(host = host, raw = "/rezplat 10", context = app)
        assertTrue(blocked is SlashCommandDispatchResult.Error)
        assertEquals(
            app.getString(ViewerHostR.string.core_notice_rlva_rez_restricted),
            (blocked as SlashCommandDispatchResult.Error).message,
        )
        session.rlva.clearAll()
        session.rlva.enabled = false
    }

    @Test
    fun rezPlatformSizePersistsAcrossRestartsAndSettingsBackup() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val spName = "prefs_rez_platform_${System.currentTimeMillis()}"
        val prefs1 = Prefs(sp = ctx.getSharedPreferences(spName, Context.MODE_PRIVATE), defaultContext = ctx)

        assertEquals(5f, prefs1.rezPlatformSizeMeters, 0.001f)
        prefs1.rezPlatformSizeMeters = 20f
        assertEquals(20f, prefs1.rezPlatformSizeMeters, 0.001f)

        // Clamping out-of-range values
        prefs1.rezPlatformSizeMeters = 1f
        assertEquals(5f, prefs1.rezPlatformSizeMeters, 0.001f)
        prefs1.rezPlatformSizeMeters = 99f
        assertEquals(64f, prefs1.rezPlatformSizeMeters, 0.001f)
        prefs1.rezPlatformSizeMeters = 16f

        // Restart simulation
        val prefsRestarted = Prefs(
            sp = ctx.getSharedPreferences(spName, Context.MODE_PRIVATE),
            defaultContext = ctx,
        )
        assertEquals(16f, prefsRestarted.rezPlatformSizeMeters, 0.001f)

        // Registry entry
        assertEquals(SettingsCategory.CONTROLS_AUDIO, PrefsKeyRegistry.resolve(Prefs.KEY_REZ_PLATFORM_SIZE_METERS)?.category)
        assertEquals(PrefValueType.FLOAT, PrefsKeyRegistry.resolve(Prefs.KEY_REZ_PLATFORM_SIZE_METERS)?.valueType)

        // Settings backup round-trip
        val dstPrefs = Prefs(
            sp = ctx.getSharedPreferences("${spName}_dst", Context.MODE_PRIVATE),
            defaultContext = ctx,
        )
        val encoded = SettingsBackupCodec.encode(prefsRestarted.exportSettingsBackup(appVersion = "2.5.0"))
        val decoded = SettingsBackupCodec.decode(encoded) as SettingsBackupParseResult.Success
        val _ = dstPrefs.importSettingsBackup(
            document = decoded.document,
            selectedCategories = setOf(SettingsCategory.CONTROLS_AUDIO),
        )
        assertEquals(16f, dstPrefs.rezPlatformSizeMeters, 0.001f)
    }

    @Test
    fun buildStudioCreateTabShowsRezPlatformChipInLiveModeAndHidesOffline() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rezzedWidth: Float? = null
        var statusMsg: String? = null
        val delegate = LiveSessionBuildBackend(
            session = app.host.session,
            disconnectedMessage = "Disconnected",
        )
        val liveBackend = object : BuildMutationBackend by delegate {
            override fun rezPlatform(widthMeters: Float, onError: (String) -> Unit): Boolean {
                rezzedWidth = widthMeters
                return true
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = liveBackend,
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        rezPlatformSizeMeters = 15f,
                        onStatus = { msg, _ -> statusMsg = msg },
                    )
                }
            }
        }

        val chip = composeRule.onNodeWithTag("build_rez_platform")
        val _ = chip.performScrollTo()
        val _ = chip.assertIsDisplayed()
        val _ = chip.assertIsEnabled()
        val _ = chip.assertHeightIsAtLeast(48.dp)
        val _ = chip.assertTextContains("Rez Platform (15m)", substring = true)
        val _ = chip.performClick()
        composeRule.waitForIdle()

        assertEquals(15f, rezzedWidth)
        assertEquals(
            app.getString(R.string.world_build_studio_status_rezzed_platform, "15"),
            statusMsg,
        )
    }

    @Test
    fun buildStudioCreateTabDisablesRezPlatformWhenRlvaBlocksAndHidesWhenOffline() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val offlineBackend = OfflineSceneBuildBackend(
            state = OfflineBuildStudioState(scene = SceneStore()),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = offlineBackend,
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = true,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("build_rez_platform").assertDoesNotExist()
    }

    @Test
    fun buildStudioCreateTabDisablesRezPlatformChipWhenRlvaBlocksRez() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioCreateTab(
                        backend = LiveSessionBuildBackend(
                            session = app.host.session,
                            disconnectedMessage = "Disconnected",
                        ),
                        selectedObject = null,
                        isConnected = true,
                        rlvaAllowsRez = false,
                        multiSelectEnabled = false,
                        canLink = false,
                        effectiveSelectedIds = emptyList(),
                        rootLocalId = null,
                        onToggleMultiSelect = {},
                        onClearMultiSelect = {},
                        onLinkSelected = {},
                        onRequestDelete = {},
                        onStatus = { _, _ -> },
                    )
                }
            }
        }

        val _ = composeRule
            .onNodeWithTag("build_rez_platform")
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun chatSettingsSectionDisplaysDefaultPlatformSizeSliderAndRezplatSummary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setChatBarCommandLineEnabled(true)
        host.setRezPlatformSizeMeters(24f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SettingsChatCommandAndAutoReplaceSection(
                        host = host,
                        buttonShape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cmdToggle = composeRule.onNodeWithTag("settings_chat_bar_command_line_toggle")
        val _ = cmdToggle.assertIsDisplayed()
        val _ = cmdToggle.assertTextContains("rezplat", substring = true)

        val sliderRow = composeRule.onNodeWithTag("settings_chat_rez_platform_size_row")
        val _ = sliderRow.performScrollTo()
        val _ = sliderRow.assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_chat_rez_platform_size_slider").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("24 m").assertIsDisplayed()
    }
}
