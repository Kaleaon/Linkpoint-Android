package app.linkpoint.viewer.ui

import android.Manifest
import android.app.Application
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputInterceptor
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.liveIoTestDispatcher
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireWriter
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.SpeechRecognitionCallback
import app.linkpoint.viewer.voice.SpeechRecognizerClient
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.Closeable
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LslScriptEditorComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureWorldToolsR.string.world_lsl_script_editor_load_error_fallback
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun sampleInventoryScript(): InventoryItem = InventoryItem(
        id = UUID.fromString("11111111-2222-4333-8444-555555555555"),
        parentId = UUID.fromString("00000000-0000-4000-8000-000000000001"),
        name = "Test Script",
        assetType = 10,
        invType = 10,
        description = "",
        assetId = null,
    )

    @Test
    fun findReplaceAndGoToLineToolbarCyclesMatchesReplacesAndMarksDirty() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = { dismissed = true },
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Search toolbar starts collapsed
        val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").assertIsDisplayed()
        composeRule.onNodeWithTag("lsl_search_toolbar").assertDoesNotExist()

        // Open collapsible Find/Replace toolbar
        val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_search_toolbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_match_counter").assertTextEquals("0 / 0")

        // Type query matching "llSay" or "l" (DEFAULT_LSL_SOURCE has "state_entry", "Hello", "llSay", "LSL")
        val findInput = composeRule.onNodeWithTag("lsl_find_input")
        findInput.performTextInput("l")
        composeRule.waitForIdle()

        val nextBtn = composeRule.onNodeWithTag("lsl_find_next_button")
        val prevBtn = composeRule.onNodeWithTag("lsl_find_prev_button")
        val _ = nextBtn.assertIsEnabled()
        val _ = prevBtn.assertIsEnabled()

        // Cycle forward and backward
        val _ = nextBtn.performClick()
        composeRule.waitForIdle()
        val _ = prevBtn.performClick()
        composeRule.waitForIdle()

        // Expand Replace row and run Replace All
        val _ = composeRule.onNodeWithTag("lsl_replace_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_replace_row").assertIsDisplayed()

        // Replace "Hello" with "Greetings"
        composeRule.onNodeWithTag("lsl_find_input").performClick()
        // Replace all "l" with "L" and verify source updates and unsaved indicator appears
        composeRule.onNodeWithTag("lsl_replace_input").performTextInput("L")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_replace_all_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()

        // Go-to-Line accepts a line number and executes without crashing
        composeRule.onNodeWithTag("lsl_goto_line_input").performTextInput("4")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_goto_line_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_goto_line_button").performClick()
        composeRule.waitForIdle()

        // Attempting to close while dirty triggers ConfirmDestructiveDialog instead of dismissing
        val _ = composeRule.onNodeWithTag("lsl_close_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_discard_confirm").assertIsDisplayed()
        assert(!dismissed)
    }

    @Test
    fun readOnlyModeKeepsFindAndGoToLineWhileHidingReplaceControls() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val script = sampleInventoryScript()

        // Verify source input and read-only badge are rendered cleanly when readOnly = true
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = script,
                    onDismiss = {},
                    readOnly = true,
                    isNewScript = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_read_only_badge").assertIsDisplayed()
        // Replace controls must never appear in read-only mode
        composeRule.onNodeWithTag("lsl_replace_toggle_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_replace_row").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_replace_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_replace_all_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_symbol_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_undo_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_redo_button").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_snippet_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("lsl_source_label").assertTextContains("LSL", substring = true)
    }

    @Test
    fun targetSelectorSymbolBarSnippetsAndUndoRedoOperateInEditor() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Default target is LSL Mono; SLua is disabled when region does not advertise SLuaEnabled
        val _ = composeRule.onNodeWithTag("lsl_source_label").assertTextContains("LSL · Mono")
        val _ = composeRule.onNodeWithTag("lsl_target_selector").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_target_slua").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lsl_target_slua_unavailable", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_target_lsl2").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_source_label").assertTextContains("LSL · LSL2")

        // Undo and Redo start disabled on unmodified template
        val _ = composeRule.onNodeWithTag("lsl_undo_button").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").assertIsNotEnabled()

        // Tapping symbol accessory bar key inserts text and enables Undo
        val _ = composeRule.onNodeWithTag("lsl_symbol_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_symbol_key_{").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_undo_button").assertIsEnabled()

        // Indent and outdent controls execute cleanly
        val _ = composeRule.onNodeWithTag("lsl_indent_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_outdent_button").performClick()
        composeRule.waitForIdle()

        // Opening snippet picker and inserting a snippet updates the script
        val _ = composeRule.onNodeWithTag("lsl_snippet_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_snippet_lsl_say").performClick()
        composeRule.waitForIdle()

        // Undo steps back and enables Redo; Redo restores the edit
        val _ = composeRule.onNodeWithTag("lsl_undo_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_redo_button").assertIsNotEnabled()
    }

    private class MinimalConnectedSim : Closeable {
        val agentId: UUID = UUID.randomUUID()
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 50 }

        @Volatile
        private var running = true

        @Volatile
        private var client: SocketAddress? = null
        private var seq = 0

        private val thread = Thread {
            val buf = ByteArray(2048)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                client = dp.socketAddress
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter().uuid(agentId).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 30f).vec3(1f, 0f, 0f)
                                    .u64((1000L * 256L shl 32) or (1001L * 256L)).u32(0).u16(0).toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                        send(
                            Outgoing(
                                Msg.RegionHandshake,
                                WireWriter().u32(0).u8(13).str1("EditorSim").uuid(UUID.randomUUID())
                                    .bool(false).f32(20f).f32(1f).uuid(UUID.randomUUID())
                                    .also { w ->
                                        repeat(4) { w.uuid(UUID(0, 0)) }
                                        repeat(4) { w.uuid(UUID(9, it.toLong())) }
                                        repeat(4) { w.f32(10f + it) }
                                        repeat(4) { w.f32(40f) }
                                    }.toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agentId).uuid(UUID.randomUUID()).u8(0).toByteArray(),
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

        @Synchronized
        fun send(out: Outgoing, zero: Boolean = false) {
            val dest = client ?: return
            val flags = if (out.reliable) PacketFlags.RELIABLE else 0
            val s = ++seq
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, out.id, out.body)
            } else {
                PacketCodec.encode(s, flags, out.id, out.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, dest))
        }

        override fun close() {
            running = false
            socket.close()
            thread.join(1000)
        }
    }

    private fun loginResult(sim: MinimalConnectedSim) = LoginResult(
        agentId = sim.agentId.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 88,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Script",
        lastName = "Editor",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun readOnlyTaskScriptDisablesRunningAndResetControlsByDefaultEvenWhenConnected() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = ViewerHost(app = app, initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val objId = UUID.randomUUID()
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "ThirdPartyScript",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )

        MinimalConnectedSim().use { sim ->
            runBlocking(liveIoTestDispatcher()) {
                host.session.connect(loginResult(sim))
            }
            try {
                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LslScriptEditorDialog(
                            host = host,
                            objectId = objId,
                            scriptItem = scriptItem,
                            onDismiss = {},
                            canModify = false,
                        )
                    }
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("lsl_read_only_badge").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("lsl_running_toggle").assertIsNotEnabled()
                val _ = composeRule.onNodeWithTag("lsl_reset_button").assertIsNotEnabled()
            } finally {
                runBlocking(liveIoTestDispatcher()) {
                    host.session.logout()
                }
            }
        }
    }

    @Test
    fun ownedModifiablePrimNoModifyScriptKeepsEditorReadOnlyWhileEnablingExecutionControls() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = ViewerHost(app = app, initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        val objId = UUID.randomUUID()
        val scriptItem = TaskInventoryItem(
            itemId = UUID.randomUUID(),
            parentId = objId,
            assetId = UUID.randomUUID(),
            name = "CommercialScript",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_COPY,
        )

        MinimalConnectedSim().use { sim ->
            runBlocking(liveIoTestDispatcher()) {
                host.session.connect(loginResult(sim))
            }
            try {
                composeRule.setContent {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        LslScriptEditorDialog(
                            host = host,
                            objectId = objId,
                            scriptItem = scriptItem,
                            onDismiss = {},
                            canModify = false,
                            canControlScript = true,
                        )
                    }
                }
                composeRule.waitForIdle()

                val _ = composeRule.onNodeWithTag("lsl_read_only_badge").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("lsl_running_toggle").assertIsEnabled()
                val _ = composeRule.onNodeWithTag("lsl_reset_button").assertIsEnabled()
            } finally {
                runBlocking(liveIoTestDispatcher()) {
                    host.session.logout()
                }
            }
        }
    }

    @Test
    fun adaptiveFindAndReplaceBreakpointThresholdsMatchExpectedBounds() {
        assertTrue(shouldStackLslFindRow(innerWidth = 479.dp, fontScale = 1.0f))
        assertFalse(shouldStackLslFindRow(innerWidth = 480.dp, fontScale = 1.0f))
        assertFalse(shouldStackLslFindRow(innerWidth = 640.dp, fontScale = 1.15f))
        assertTrue(shouldStackLslFindRow(innerWidth = 640.dp, fontScale = 1.16f))

        assertTrue(shouldStackLslReplaceRow(innerWidth = 399.dp, fontScale = 1.0f))
        assertFalse(shouldStackLslReplaceRow(innerWidth = 400.dp, fontScale = 1.0f))
        assertFalse(shouldStackLslReplaceRow(innerWidth = 640.dp, fontScale = 1.15f))
        assertTrue(shouldStackLslReplaceRow(innerWidth = 640.dp, fontScale = 1.16f))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compact360dpPhoneStacksFindToolbarAtFullWidthAcrossAllDensityPacks() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val packsByDensity = listOf(
            DensityProfile.COMPACT,
            DensityProfile.STANDARD,
            DensityProfile.COMFORTABLE,
        ).map { profile ->
            profile to LayoutPacks.ALL.first { it.densityProfile == profile }
        }
        var activeLayout by mutableStateOf(packsByDensity.first().second)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").performClick()
        composeRule.waitForIdle()

        for ((profile, pack) in packsByDensity) {
            activeLayout = pack
            composeRule.waitForIdle()

            val toolbar = composeRule.onNodeWithTag("lsl_search_toolbar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val findInput = composeRule.onNodeWithTag("lsl_find_input").assertIsDisplayed().getUnclippedBoundsInRoot()
            val matchCase = composeRule.onNodeWithTag("lsl_match_case_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
            val matchCounter = composeRule.onNodeWithTag("lsl_match_counter").assertIsDisplayed().getUnclippedBoundsInRoot()
            val prevBtn = composeRule.onNodeWithTag("lsl_find_prev_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            val nextBtn = composeRule.onNodeWithTag("lsl_find_next_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            val replaceToggle = composeRule.onNodeWithTag("lsl_replace_toggle_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            val closeBtn = composeRule.onNodeWithTag("lsl_search_close_button").assertIsDisplayed().getUnclippedBoundsInRoot()

            assertTrue(
                "$profile: lsl_find_input width (${findInput.width}) must be at least 200.dp",
                findInput.width >= 200.dp,
            )
            assertTrue(
                "$profile: lsl_find_input width (${findInput.width}) should span full toolbar inner width (${toolbar.width})",
                findInput.width >= toolbar.width - 1.dp,
            )

            val actionControls = listOf(
                "lsl_match_case_toggle" to matchCase,
                "lsl_match_counter" to matchCounter,
                "lsl_find_prev_button" to prevBtn,
                "lsl_find_next_button" to nextBtn,
                "lsl_replace_toggle_button" to replaceToggle,
                "lsl_search_close_button" to closeBtn,
            )
            for ((tag, bounds) in actionControls) {
                assertTrue(
                    "$profile: $tag (${bounds.top}) must sit below lsl_find_input (${findInput.bottom})",
                    bounds.top >= findInput.bottom - 1.dp,
                )
                assertTrue(
                    "$profile: $tag left (${bounds.left}) must stay inside toolbar (${toolbar.left})",
                    bounds.left >= toolbar.left - 0.5.dp,
                )
                assertTrue(
                    "$profile: $tag right (${bounds.right}) must stay inside toolbar (${toolbar.right})",
                    bounds.right <= toolbar.right + 0.5.dp,
                )
                assertTrue(
                    "$profile: $tag bottom (${bounds.bottom}) must stay inside toolbar (${toolbar.bottom})",
                    bounds.bottom <= toolbar.bottom + 0.5.dp,
                )
            }

            val interactiveControls = listOf(
                "lsl_match_case_toggle" to matchCase,
                "lsl_find_prev_button" to prevBtn,
                "lsl_find_next_button" to nextBtn,
                "lsl_replace_toggle_button" to replaceToggle,
                "lsl_search_close_button" to closeBtn,
            )
            for ((tag, bounds) in interactiveControls) {
                assertTrue(
                    "$profile: $tag height (${bounds.height}) must be at least 48.dp",
                    bounds.height >= 48.dp,
                )
            }
            for ((tag, bounds) in listOf(
                "lsl_find_prev_button" to prevBtn,
                "lsl_find_next_button" to nextBtn,
                "lsl_replace_toggle_button" to replaceToggle,
                "lsl_search_close_button" to closeBtn,
            )) {
                assertTrue(
                    "$profile: $tag width (${bounds.width}) must be at least 48.dp",
                    bounds.width >= 48.dp,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compact360dpPhoneAt13xFontScaleStacksReplaceRowWithFullWidthInputAnd48dpButtons() {
        RuntimeEnvironment.setFontScale(1.3f)
        try {
            val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    LslScriptEditorDialog(
                        host = app.host,
                        inventoryItem = sampleInventoryScript(),
                        onDismiss = {},
                        readOnly = false,
                        isNewScript = true,
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lsl_replace_toggle_button").performClick()
            composeRule.waitForIdle()

            val toolbar = composeRule.onNodeWithTag("lsl_search_toolbar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val replaceRow = composeRule.onNodeWithTag("lsl_replace_row").assertIsDisplayed().getUnclippedBoundsInRoot()
            val replaceInput = composeRule.onNodeWithTag("lsl_replace_input").assertIsDisplayed().getUnclippedBoundsInRoot()
            val replaceBtn = composeRule.onNodeWithTag("lsl_replace_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            val replaceAllBtn = composeRule.onNodeWithTag("lsl_replace_all_button").assertIsDisplayed().getUnclippedBoundsInRoot()
            val closeBtn = composeRule.onNodeWithTag("lsl_search_close_button").assertIsDisplayed().getUnclippedBoundsInRoot()

            assertTrue(
                "lsl_replace_input width (${replaceInput.width}) must be at least 200.dp at 1.3x font scale",
                replaceInput.width >= 200.dp,
            )
            assertTrue(
                "lsl_replace_input width (${replaceInput.width}) should span full toolbar inner width (${toolbar.width})",
                replaceInput.width >= toolbar.width - 1.dp,
            )
            assertTrue(
                "lsl_search_close_button right (${closeBtn.right}) must stay inside toolbar (${toolbar.right})",
                closeBtn.right <= toolbar.right + 0.5.dp && closeBtn.height >= 48.dp,
            )

            for ((tag, bounds) in listOf(
                "lsl_replace_button" to replaceBtn,
                "lsl_replace_all_button" to replaceAllBtn,
            )) {
                assertTrue(
                    "$tag top (${bounds.top}) must sit below lsl_replace_input (${replaceInput.bottom})",
                    bounds.top >= replaceInput.bottom - 1.dp,
                )
                assertTrue(
                    "$tag left (${bounds.left}) must stay inside toolbar (${toolbar.left})",
                    bounds.left >= toolbar.left - 0.5.dp,
                )
                assertTrue(
                    "$tag right (${bounds.right}) must stay inside toolbar (${toolbar.right})",
                    bounds.right <= toolbar.right + 0.5.dp,
                )
                assertTrue(
                    "$tag bottom (${bounds.bottom}) must stay inside replace row (${replaceRow.bottom}) and toolbar (${toolbar.bottom})",
                    bounds.bottom <= replaceRow.bottom + 0.5.dp && bounds.bottom <= toolbar.bottom + 0.5.dp,
                )
                assertTrue(
                    "$tag height (${bounds.height}) must be at least 48.dp",
                    bounds.height >= 48.dp,
                )
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun wide720dpViewportAtStandardFontScaleKeepsSingleRowFindAndReplaceLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_replace_toggle_button").performClick()
        composeRule.waitForIdle()

        val toolbar = composeRule.onNodeWithTag("lsl_search_toolbar").assertIsDisplayed().getUnclippedBoundsInRoot()
        val findInput = composeRule.onNodeWithTag("lsl_find_input").assertIsDisplayed().getUnclippedBoundsInRoot()
        val matchCase = composeRule.onNodeWithTag("lsl_match_case_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
        val closeBtn = composeRule.onNodeWithTag("lsl_search_close_button").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue(
            "Find row should stay single-row on 720dp: lsl_find_input (${findInput.top}..${findInput.bottom}) and lsl_search_close_button (${closeBtn.top}..${closeBtn.bottom}) must overlap vertically",
            findInput.top < closeBtn.bottom && closeBtn.top < findInput.bottom,
        )
        assertTrue(
            "lsl_find_input right (${findInput.right}) should sit to the left of lsl_match_case_toggle (${matchCase.left})",
            findInput.right <= matchCase.left + 1.dp,
        )
        assertTrue(
            "lsl_search_close_button right (${closeBtn.right}) must stay inside toolbar (${toolbar.right})",
            closeBtn.right <= toolbar.right + 0.5.dp,
        )

        val replaceInput = composeRule.onNodeWithTag("lsl_replace_input").assertIsDisplayed().getUnclippedBoundsInRoot()
        val replaceBtn = composeRule.onNodeWithTag("lsl_replace_button").assertIsDisplayed().getUnclippedBoundsInRoot()
        val replaceAllBtn = composeRule.onNodeWithTag("lsl_replace_all_button").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue(
            "Replace row should stay single-row on 720dp: lsl_replace_input (${replaceInput.top}..${replaceInput.bottom}) and lsl_replace_button (${replaceBtn.top}..${replaceBtn.bottom}) must overlap vertically",
            replaceInput.top < replaceBtn.bottom && replaceBtn.top < replaceInput.bottom,
        )
        assertTrue(
            "Replace row should stay single-row on 720dp: lsl_replace_input (${replaceInput.top}..${replaceInput.bottom}) and lsl_replace_all_button (${replaceAllBtn.top}..${replaceAllBtn.bottom}) must overlap vertically",
            replaceInput.top < replaceAllBtn.bottom && replaceAllBtn.top < replaceInput.bottom,
        )
        assertTrue(
            "lsl_replace_input right (${replaceInput.right}) should sit left of lsl_replace_button (${replaceBtn.left})",
            replaceInput.right <= replaceBtn.left + 1.dp,
        )
        assertTrue(
            "lsl_replace_button right (${replaceBtn.right}) should sit left of lsl_replace_all_button (${replaceAllBtn.left})",
            replaceBtn.right <= replaceAllBtn.left + 1.dp,
        )
        assertTrue(
            "lsl_replace_all_button right (${replaceAllBtn.right}) must stay inside toolbar (${toolbar.right})",
            replaceAllBtn.right <= toolbar.right + 0.5.dp,
        )
    }

    @Test
    fun tablet840dpViewportUsesCreativeStudioBoundsAndSideBySideDiagnosticsPane() {
        RuntimeEnvironment.setQualifiers("w840dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val script = sampleInventoryScript()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = script,
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule
            .onNodeWithTag("adaptive_trailing_side_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected CREATIVE_STUDIO sheet width (${sheetBounds.width}) to stay within 840.dp on 840.dp tablet",
            sheetBounds.width >= 600.dp && sheetBounds.width <= 840.dp + 1.dp,
        )
        assertTrue(
            "Expected CREATIVE_STUDIO sheet height (${sheetBounds.height}) to stay within 900.dp viewport",
            sheetBounds.height > 0.dp && sheetBounds.height <= 900.dp + 1.dp,
        )

        val sourceBounds = composeRule.onNodeWithTag("lsl_source_input").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bannerBounds = composeRule.onNodeWithTag("lsl_status_banner").assertIsDisplayed().getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("lsl_status_idle_state").assertIsDisplayed()

        assertTrue(
            "Expected lsl_status_banner (${bannerBounds.left}) to render to the right of lsl_source_input (${sourceBounds.right})",
            bannerBounds.left >= sourceBounds.right - 1.dp,
        )
        assertTrue(
            "Expected lsl_source_input (${sourceBounds.top}..${sourceBounds.bottom}) and lsl_status_banner (${bannerBounds.top}..${bannerBounds.bottom}) to overlap vertically",
            sourceBounds.top < bannerBounds.bottom && bannerBounds.top < sourceBounds.bottom,
        )

        // Introducing a syntax error populates local lint diagnostics directly in the side pane
        val _ = composeRule.onNodeWithTag("lsl_symbol_key_{").performClick()
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.waitUntil(timeoutMillis = 3_000) {
            composeRule.onAllNodesWithTag("lsl_local_lint_row_0").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("lsl_local_lint_row_0").assertIsDisplayed()
    }

    @Test
    fun phone390dpViewportStacksStatusBannerBelowSourceEditor() {
        RuntimeEnvironment.setQualifiers("w390dp-h844dp-port")
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = {},
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        // Single-column phone layout collapses status banner when idle
        composeRule.onNodeWithTag("lsl_status_banner").assertDoesNotExist()

        // Introduce a syntax error, wait for debounced offline linter, and expand the local lint banner
        val _ = composeRule.onNodeWithTag("lsl_symbol_key_{").performClick()
        composeRule.mainClock.advanceTimeBy(350L)
        composeRule.waitUntil(timeoutMillis = 3_000) {
            runCatching {
                val _ = composeRule.onNodeWithTag("lsl_lint_badge").assertTextContains("1 issue", substring = true)
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("lsl_lint_badge").performClick()
        composeRule.waitForIdle()

        val sourceBounds = composeRule.onNodeWithTag("lsl_source_input").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bannerBounds = composeRule.onNodeWithTag("lsl_status_banner").assertIsDisplayed().getUnclippedBoundsInRoot()

        assertTrue(
            "Expected lsl_status_banner top (${bannerBounds.top}) to sit below lsl_source_input bottom (${sourceBounds.bottom}) on 390.dp phone",
            bannerBounds.top >= sourceBounds.bottom - 1.dp,
        )
    }

    @Test
    fun readOnlySourceInputSkipsWorldFocusLeaseAndReleasesWhenToggledToReadOnly() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        var readOnly by mutableStateOf(false)
        var showEditor by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldInputController provides app.host.worldInput) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showEditor) {
                        LslScriptEditorDialog(
                            host = app.host,
                            inventoryItem = sampleInventoryScript(),
                            onDismiss = {},
                            readOnly = readOnly,
                            isNewScript = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        try {
            // Switch to read-only once starter source has loaded.
            readOnly = true
            composeRule.waitForIdle()

            val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
            val _ = sourceInput.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = sourceInput.assertIsFocused()
            assertFalse(
                "Read-only script editor must not acquire world text input focus",
                app.host.worldInput.textInputFocused,
            )

            // Switching to editable and re-focusing acquires the world text input focus lease.
            readOnly = false
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lsl_find_input").performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = sourceInput.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = sourceInput.assertIsFocused()
            assertTrue(
                "Editable script editor must acquire world text input focus when focused",
                app.host.worldInput.textInputFocused,
            )

            // Switching back to readOnly at runtime while focused releases the world focus lease.
            readOnly = true
            composeRule.waitForIdle()
            assertFalse(
                "Switching script editor to read-only must release world text input focus",
                app.host.worldInput.textInputFocused,
            )
        } finally {
            showEditor = false
            composeRule.waitForIdle()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun sourceAndReplaceInputsDisableAutocorrectAndReplaceImeSubmitsOnlyWithMatches() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        var lastEditorInfo: EditorInfo? = null
        val interceptor = PlatformTextInputInterceptor { request, nextHandler ->
            val captured = EditorInfo()
            val _ = request.createInputConnection(captured)
            lastEditorInfo = captured
            nextHandler.startInputMethod(request)
        }

        composeRule.setContent {
            InterceptPlatformTextInput(interceptor = interceptor) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LslScriptEditorDialog(
                        host = app.host,
                        inventoryItem = sampleInventoryScript(),
                        onDismiss = {},
                        readOnly = false,
                        isNewScript = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        val _ = sourceInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()

        val sourceEditorInfo = lastEditorInfo
        assertNotNull("Expected EditorInfo for lsl_source_input", sourceEditorInfo)
        val sourceInputType = sourceEditorInfo!!.inputType
        assertEquals(
            "lsl_source_input must disable autocorrect",
            0,
            sourceInputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT,
        )
        val capMask = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or
            InputType.TYPE_TEXT_FLAG_CAP_WORDS or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        assertEquals(
            "lsl_source_input must disable auto-capitalization",
            0,
            sourceInputType and capMask,
        )

        // Open Find & Replace toolbar and inspect Replace field IME configuration.
        val _ = composeRule.onNodeWithTag("lsl_search_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_replace_toggle_button").performClick()
        composeRule.waitForIdle()

        val findInput = composeRule.onNodeWithTag("lsl_find_input")
        val replaceInput = composeRule.onNodeWithTag("lsl_replace_input")
        val _ = replaceInput.assert(SemanticsMatcher.expectValue(SemanticsProperties.ImeAction, ImeAction.Done))

        lastEditorInfo = null
        val _ = replaceInput.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val replaceEditorInfo = lastEditorInfo
        assertNotNull("Expected EditorInfo for lsl_replace_input", replaceEditorInfo)
        assertEquals(
            "lsl_replace_input must disable autocorrect",
            0,
            replaceEditorInfo!!.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT,
        )
        assertEquals(
            "lsl_replace_input must expose IME_ACTION_DONE",
            EditorInfo.IME_ACTION_DONE,
            replaceEditorInfo.imeOptions and EditorInfo.IME_MASK_ACTION,
        )

        // When there are no matches, Replace IME Done must be a no-op.
        findInput.performTextInput("NO_SUCH_IDENTIFIER")
        replaceInput.performTextInput("Replaced")
        composeRule.waitForIdle()
        replaceInput.performImeAction()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lsl_unsaved_indicator").assertDoesNotExist()
        val _ = sourceInput.assertTextContains("Hello, Avatar!", substring = true)

        // When matches exist, Replace IME Done replaces the current match and marks dirty.
        findInput.performTextReplacement("Hello")
        composeRule.waitForIdle()
        replaceInput.performImeAction()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()
        val _ = sourceInput.assertTextContains("Replaced, Avatar!", substring = true)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun ctrlFOpensSearchAndEscapeClosesOnlySearchReturningFocusInCleanEditor() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = { dismissed = true },
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        val _ = sourceInput.requestFocus()
        composeRule.waitForIdle()
        val _ = sourceInput.assertIsFocused()

        // Ctrl+F opens the search toolbar and focuses the find input.
        val _ = sourceInput.performKeyPress(
            ComposeKeyEvent(
                AndroidKeyEvent(
                    0L,
                    0L,
                    AndroidKeyEvent.ACTION_DOWN,
                    AndroidKeyEvent.KEYCODE_F,
                    0,
                    AndroidKeyEvent.META_CTRL_ON,
                ),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_search_toolbar").assertIsDisplayed()
        val findInput = composeRule.onNodeWithTag("lsl_find_input")
        val _ = findInput.assertIsFocused()

        // Populate search query and expand replace row.
        findInput.performTextInput("llSay")
        val _ = composeRule.onNodeWithTag("lsl_replace_toggle_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_replace_row").assertIsDisplayed()

        // Escape closes only search without dismissing the editor, and returns focus to the editor.
        val _ = findInput.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse("Escape while search is open must not dismiss the editor", dismissed)
        composeRule.onNodeWithTag("lsl_search_toolbar").assertDoesNotExist()
        val _ = sourceInput.assertIsFocused()

        // Re-opening search with Ctrl+F shows clean reset state (empty query, collapsed replace row).
        val _ = sourceInput.performKeyPress(
            ComposeKeyEvent(
                AndroidKeyEvent(
                    0L,
                    0L,
                    AndroidKeyEvent.ACTION_DOWN,
                    AndroidKeyEvent.KEYCODE_F,
                    0,
                    AndroidKeyEvent.META_CTRL_ON,
                ),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_search_toolbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_find_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("lsl_match_counter").assertTextEquals("0 / 0")
        composeRule.onNodeWithTag("lsl_replace_row").assertDoesNotExist()

        // Close search with Escape, then a second Escape dismisses the clean editor.
        val _ = composeRule.onNodeWithTag("lsl_find_input").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse(dismissed)
        val _ = sourceInput.assertIsFocused()

        val _ = sourceInput.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertTrue("Second Escape with search closed must dismiss the clean editor", dismissed)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun escapeClosesSearchWithoutPromptingDiscardOnDirtyEditorThenSecondEscapePromptsDiscard() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    inventoryItem = sampleInventoryScript(),
                    onDismiss = { dismissed = true },
                    readOnly = false,
                    isNewScript = true,
                )
            }
        }
        composeRule.waitForIdle()

        val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
        sourceInput.performTextInput("// edit\n")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_unsaved_indicator").assertIsDisplayed()

        // Open search via Ctrl+F.
        val _ = sourceInput.performKeyPress(
            ComposeKeyEvent(
                AndroidKeyEvent(
                    0L,
                    0L,
                    AndroidKeyEvent.ACTION_DOWN,
                    AndroidKeyEvent.KEYCODE_F,
                    0,
                    AndroidKeyEvent.META_CTRL_ON,
                ),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_search_toolbar").assertIsDisplayed()

        // First Escape closes only search (no discard prompt, no dismissal) and returns focus to editor.
        val _ = composeRule.onNodeWithTag("lsl_find_input").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse(dismissed)
        composeRule.onNodeWithTag("lsl_search_toolbar").assertDoesNotExist()
        composeRule.onNodeWithTag("lsl_discard_confirm").assertDoesNotExist()
        val _ = sourceInput.assertIsFocused()

        // Second Escape while dirty triggers the discard confirmation dialog.
        val _ = sourceInput.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertFalse(dismissed)
        val _ = composeRule.onNodeWithTag("lsl_discard_confirm").assertIsDisplayed()
    }

    @Test
    fun ctrlFIsNoOpInRestrictedTaskReadOnlyMode() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val restrictedTaskScript = TaskInventoryItem(
            itemId = UUID.fromString("22222222-3333-4444-8555-666666666666"),
            parentId = UUID.fromString("00000000-0000-4000-8000-000000000002"),
            assetId = UUID.fromString("44444444-5555-4666-8777-888888888888"),
            name = "Locked Script",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = 0,
            flags = 0,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LslScriptEditorDialog(
                    host = app.host,
                    objectId = UUID.fromString("33333333-4444-4555-8666-777777777777"),
                    scriptItem = restrictedTaskScript,
                    onDismiss = {},
                    canModify = false,
                    canControlScript = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lsl_read_only_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_close_button").requestFocus()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lsl_close_button").performKeyPress(
            ComposeKeyEvent(
                AndroidKeyEvent(
                    0L,
                    0L,
                    AndroidKeyEvent.ACTION_DOWN,
                    AndroidKeyEvent.KEYCODE_F,
                    0,
                    AndroidKeyEvent.META_CTRL_ON,
                ),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lsl_search_toolbar").assertDoesNotExist()
    }

    @Test
    fun rlvaEditBlockedTaskScriptRendersReadOnlyBlocksEditsAndFileImportAndClosesWithoutDiscardPrompt() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val objId = UUID.fromString("55555555-6666-4777-8888-999999999991")
        val collarId = UUID.fromString("55555555-6666-4777-8888-999999999999")
        val scriptItem = TaskInventoryItem(
            itemId = UUID.fromString("55555555-6666-4777-8888-999999999992"),
            parentId = objId,
            assetId = null,
            name = "ModifiableTaskScript",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MODIFY,
        )
        var dismissed = false

        host.setRlvaEnabled(true)
        host.session.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(collarId, "Collar", "@edit=n")
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LslScriptEditorDialog(
                        host = host,
                        objectId = objId,
                        scriptItem = scriptItem,
                        onDismiss = { dismissed = true },
                        canModify = true,
                        isNewScript = true,
                    )
                }
            }
            composeRule.waitForIdle()

            // Modifiable task script under @edit=n still loads source for read-only viewing
            // instead of entering TASK_RESTRICTED_READ_ONLY.
            composeRule.onNodeWithTag("lsl_read_only_state").assertDoesNotExist()
            val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
            val _ = sourceInput.assertIsDisplayed()
            val _ = sourceInput.assertTextContains("Hello, Avatar!", substring = true)

            // Read-only badge is shown; editing, VM selector, and Save & Compile controls are hidden.
            val _ = composeRule.onNodeWithTag("lsl_read_only_badge").assertIsDisplayed()
            composeRule.onNodeWithTag("lsl_target_selector").assertDoesNotExist()
            composeRule.onNodeWithTag("lsl_save_compile_button").assertDoesNotExist()
            composeRule.onNodeWithTag("lsl_symbol_bar").assertDoesNotExist()
            composeRule.onNodeWithTag("lsl_undo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("lsl_redo_button").assertDoesNotExist()
            composeRule.onNodeWithTag("lsl_snippet_button").assertDoesNotExist()
            composeRule.onNodeWithTag("lsl_replace_toggle_button").assertDoesNotExist()

            // File import is disabled under @edit=n.
            val _ = composeRule.onNodeWithTag("lsl_file_menu_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("lsl_file_load_item").assertIsDisplayed().assertIsNotEnabled()

            // Text edits on the source field are blocked and never mark the buffer dirty.
            val _ = runCatching { sourceInput.performTextInput("// blocked\n") }
            composeRule.waitForIdle()
            val _ = sourceInput.assertTextContains("Hello, Avatar!", substring = true)
            composeRule.onNodeWithTag("lsl_unsaved_indicator").assertDoesNotExist()

            // Closing dismisses immediately without showing the discard confirmation dialog.
            val _ = composeRule.onNodeWithTag("lsl_close_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("lsl_discard_confirm").assertDoesNotExist()
            assertTrue("Expected editor under RLVa @edit=n to dismiss without discard prompt", dismissed)
        } finally {
            host.session.rlva.clearAll()
            host.setRlvaEnabled(false)
            host.session.setRlvaEnabled(false)
        }
    }

    @Test
    fun rlvaEditBlockedWhileOpenCancelsActiveDictationRevertsPreviewAndLocksEditor() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val objId = UUID.fromString("66666666-7777-4888-8999-aaaaaaaaaaa1")
        val collarId = UUID.fromString("66666666-7777-4888-8999-aaaaaaaaaaa9")
        val scriptItem = TaskInventoryItem(
            itemId = UUID.fromString("66666666-7777-4888-8999-aaaaaaaaaaa2"),
            parentId = objId,
            assetId = null,
            name = "LiveRlvaLockScript",
            description = "",
            assetType = 10,
            invType = 10,
            ownerMask = ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_MODIFY,
        )
        var activeCallback: SpeechRecognitionCallback? = null
        var cancelCount = 0
        val fakeClient = object : SpeechRecognizerClient {
            override fun setCallback(callback: SpeechRecognitionCallback?) {
                activeCallback = callback
            }

            override fun startListening(languageTag: String?) {
                activeCallback?.onReadyForSpeech()
            }

            override fun stopListening() = Unit

            override fun cancel() {
                cancelCount++
            }

            override fun destroy() = Unit
        }
        val controller = ChatVoiceDictationController(clientFactory = { fakeClient })
        val hooks = ComposerDictationTestHooks(
            isAvailable = true,
            controllerFactory = { controller },
        )
        var dismissed = false

        host.session.rlva.clearAll()
        host.setRlvaEnabled(false)
        host.session.setRlvaEnabled(false)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalComposerDictationTestHooks provides hooks) {
                        LslScriptEditorDialog(
                            host = host,
                            objectId = objId,
                            scriptItem = scriptItem,
                            onDismiss = { dismissed = true },
                            canModify = true,
                            isNewScript = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Start dictation and stream a partial preview while editable.
            val _ = composeRule.onNodeWithTag("lsl_dictate_button").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                activeCallback?.onPartialResults("dictated preview")
            }
            composeRule.waitForIdle()
            val sourceInput = composeRule.onNodeWithTag("lsl_source_input")
            val _ = sourceInput.assertTextContains("dictated preview", substring = true)

            // Activate RLVa @edit=n while the dialog and dictation session are active.
            host.setRlvaEnabled(true)
            host.session.setRlvaEnabled(true)
            val _ = host.session.rlva.processCommand(collarId, "Collar", "@edit=n")
            composeRule.waitForIdle()

            assertTrue("Expected active dictation to be cancelled when @edit=n activates", cancelCount > 0)
            composeRule.onNodeWithTag("lsl_dictate_button").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("lsl_read_only_badge").assertIsDisplayed()
            composeRule.onNodeWithTag("lsl_target_selector").assertDoesNotExist()
            composeRule.onNodeWithTag("lsl_unsaved_indicator").assertDoesNotExist()
            val _ = sourceInput.assertTextContains("Hello, Avatar!", substring = true)
            assertTrue(
                "Expected uncommitted dictation preview to be reverted when @edit=n activates",
                runCatching { sourceInput.assertTextContains("dictated preview", substring = true) }.isFailure,
            )

            // Closing dismisses cleanly without a discard prompt.
            val _ = composeRule.onNodeWithTag("lsl_close_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("lsl_discard_confirm").assertDoesNotExist()
            assertTrue("Expected editor to dismiss without discard prompt after @edit=n lock", dismissed)
        } finally {
            host.session.rlva.clearAll()
            host.setRlvaEnabled(false)
            host.session.setRlvaEnabled(false)
        }
    }
}
