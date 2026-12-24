package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.os.LocaleList
import android.speech.SpeechRecognizer
import androidx.activity.ComponentDialog
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.CommandPaletteRegistry
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DesktopDropdownMenuItemRow
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.SpeechRecognitionCallback
import app.linkpoint.viewer.voice.SpeechRecognizerClient
import app.linkpoint.viewer.voice.VoiceMicCoordinator
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog
import java.util.Locale

/**
 * Behavioral Robolectric Compose UI tests for [CommandPaletteSheetContent] and the `Ctrl+K`
 * desktop shortcut registration.
 */
@RunWith(RobolectricTestRunner::class)
class CommandPaletteComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeSpeechRecognizerClient : SpeechRecognizerClient {
        var activeCallback: SpeechRecognitionCallback? = null
        var listening: Boolean = false
        var cancelCount: Int = 0

        override fun setCallback(callback: SpeechRecognitionCallback?) {
            this.activeCallback = callback
        }

        override fun startListening(languageTag: String?) {
            listening = true
            activeCallback?.onReadyForSpeech()
        }

        override fun stopListening() {
            listening = false
        }

        override fun cancel() {
            listening = false
            cancelCount++
        }

        override fun destroy() {
            listening = false
            activeCallback = null
        }
    }

    private class FakeVoiceMicCoordinator(
        var sessionActive: Boolean = true,
        var muted: Boolean = false,
    ) : VoiceMicCoordinator {
        val muteHistory = mutableListOf<Boolean>()

        override fun isVoiceSessionActive(): Boolean = sessionActive

        override fun isVoiceMicLive(): Boolean = sessionActive && !muted

        override fun setVoiceMicMuted(muted: Boolean) {
            this.muted = muted
            muteHistory += muted
        }
    }

    private class RecordingBridge : McpSessionBridge {
        val calls = mutableListOf<Pair<String, JsonObject>>()

        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult {
            calls += toolName to arguments
            return McpExecutionResult(text = "Executed $toolName")
        }

        override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "Resource $uri")

        override fun onKillSwitchTriggered() = Unit
    }

    @Test
    fun ctrlKResolvesToOpenCommandPaletteAction() {
        val action = resolveDesktopShortcutAction(
            key = Key.K,
            type = KeyEventType.KeyDown,
            isCtrlPressed = true,
            isShiftPressed = false,
            isAltPressed = false,
            textInputFocused = false,
            hasOpenModal = false,
        )
        assertEquals(DesktopMenuAction.OpenCommandPalette, action)
    }

    @Test
    fun searchMatchesSetWeatherWithInlineSlotChipsAndExecutesWithAuditLog() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        var recordedRecent: String? = null

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = killed,
                    pendingApprovals = pending,
                    recentIds = emptyList(),
                    canUndo = true,
                    dictationController = null,
                    onExecuteTool = { toolName, args ->
                        policy.authorizeAndExecuteTool(
                            clientName = CommandPaletteRegistry.CLIENT_NAME,
                            toolName = toolName,
                            arguments = args,
                            bridge = bridge,
                            userInitiated = true,
                        )
                    },
                    onStartRoutine = {},
                    onDispatchShortcut = {},
                    onRecordRecent = { recordedRecent = it },
                    onResolveApproval = { id, choice -> val _ = policy.resolveApproval(id, choice) },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather rain")
        composeRule.onNodeWithTag("command_palette_best_match").assertIsDisplayed()
        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_light_rain").assertIsDisplayed()
        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_misty_fog").performClick()

        val runBtn = composeRule.onNodeWithTag("command_palette_run_tool:set_weather")
        runBtn.assertHeightIsAtLeast(48.dp)
        runBtn.assertIsEnabled()
        runBtn.performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { bridge.calls.isNotEmpty() }
        assertEquals("set_weather", bridge.calls.single().first)
        assertEquals("misty_fog", bridge.calls.single().second["preset"]?.jsonPrimitive?.content)
        assertEquals("tool:set_weather", recordedRecent)

        val auditEntry = policy.auditLog.value.firstOrNull { it.action == "set_weather" }
        assertEquals(CommandPaletteRegistry.CLIENT_NAME, auditEntry?.clientName)
        assertEquals(McpAuditDecision.APPROVED_ONCE, auditEntry?.decision)
        composeRule.onNodeWithTag("command_palette_feedback_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("command_palette_undo_button").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun worldBuildToolEnforcesConfirmationFloorAndOffToolShowsDisabledBadge() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = killed,
                    pendingApprovals = pending,
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { toolName, args ->
                        policy.authorizeAndExecuteTool(
                            clientName = CommandPaletteRegistry.CLIENT_NAME,
                            toolName = toolName,
                            arguments = args,
                            bridge = bridge,
                            userInitiated = true,
                        )
                    },
                    onStartRoutine = {},
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { id, choice -> val _ = policy.resolveApproval(id, choice) },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        // Default rez_prim permission is OFF -> shows Off badge and disables Run button
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("rez prim")
        composeRule.onNodeWithTag("command_palette_badge_off_tool:rez_prim").assertIsDisplayed()
        composeRule.onNodeWithTag("command_palette_run_tool:rez_prim").assertIsNotEnabled()

        // Enable rez_prim to ASK -> shows Confirm lock badge and presents McpPolicyController approval prompt
        policy.setPermission("rez_prim", McpToolPermission.ASK)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("command_palette_badge_confirm_tool:rez_prim").assertIsDisplayed()
        composeRule.onNodeWithTag("command_palette_run_tool:rez_prim").assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { policy.pendingApprovals.value.isNotEmpty() }
        composeRule.onNodeWithTag("command_palette_approval_prompt").assertIsDisplayed()
        assertTrue("rez_prim must NOT execute before approval", bridge.calls.isEmpty())

        // Approve once -> executes rez_prim
        composeRule.onNodeWithTag("command_palette_approval_approve")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { bridge.calls.isNotEmpty() }
        assertEquals("rez_prim", bridge.calls.single().first)
    }

    @Test
    fun emergencyKillSwitchDisablesRunButtonsAndShowsBanner() {
        val policy = McpPolicyController()
        policy.triggerKillSwitch("Test") {}

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = killed,
                    pendingApprovals = pending,
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { _, _ -> McpExecutionResult(text = "should not run", isError = true) },
                    onStartRoutine = {},
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        composeRule.onNodeWithTag("command_palette_kill_switch_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather rain")
        composeRule.onNodeWithTag("command_palette_run_tool:set_weather").assertIsNotEnabled()
    }

    @Test
    fun voiceDictationStreamsIntoSearchMutesAndRestoresSpatialVoiceWithoutSendingChat() {
        val speechClient = FakeSpeechRecognizerClient()
        val voiceMic = FakeVoiceMicCoordinator(sessionActive = true, muted = false)
        val controller = ChatVoiceDictationController(
            clientFactory = { speechClient },
            voiceMicCoordinator = voiceMic,
        )
        var showSheet by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    CommandPaletteSheetContent(
                        routines = BuiltInRoutines.ALL,
                        toolPermissions = emptyMap(),
                        killSwitchEngaged = false,
                        pendingApprovals = emptyList(),
                        recentIds = emptyList(),
                        canUndo = false,
                        dictationController = controller,
                        speechRecognitionAvailable = true,
                        onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                        onStartRoutine = {},
                        onDispatchShortcut = {},
                        onRecordRecent = {},
                        onResolveApproval = { _, _ -> },
                        onUndo = {},
                        onDismissSheet = { showSheet = false },
                    )
                }
            }
        }

        val voiceBtn = composeRule.onNodeWithTag("command_palette_voice_button")
        voiceBtn.assertHeightIsAtLeast(48.dp)
        voiceBtn.performClick()

        composeRule.waitForIdle()
        assertTrue("Active spatial voice must be muted while dictating", voiceMic.muted)

        // Stream live partial transcript -> updates search query & Best Match
        composeRule.runOnIdle {
            speechClient.activeCallback?.onPartialResults("photo studio")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("command_palette_search_input").assertTextContains("photo studio")
        composeRule.onNodeWithText("Photo Studio").assertIsDisplayed()

        // Final result -> restores spatial voice mic
        composeRule.runOnIdle {
            speechClient.activeCallback?.onResults("photo studio")
        }
        composeRule.waitForIdle()
        assertFalse("Spatial voice must be restored after dictation completes", voiceMic.muted)

        // Start listening again and trigger error -> restores spatial voice mic
        voiceBtn.performClick()
        composeRule.waitForIdle()
        assertTrue(voiceMic.muted)
        composeRule.runOnIdle {
            speechClient.activeCallback?.onError(SpeechRecognizer.ERROR_NO_MATCH)
        }
        composeRule.waitForIdle()
        assertFalse("Spatial voice must be restored after dictation error", voiceMic.muted)

        // Start listening again and close sheet -> cancels & restores spatial voice mic
        voiceBtn.performClick()
        composeRule.waitForIdle()
        assertTrue(voiceMic.muted)
        composeRule.runOnIdle { showSheet = false }
        composeRule.waitForIdle()
        assertFalse("Spatial voice must be restored when sheet closes", voiceMic.muted)
    }

    @Test
    fun hostedWorldCommandPaletteSheetEmitsSingleDrawerOpenAndCloseCues() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var activeTool by mutableStateOf(ActiveWorldTool.NONE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    val performUiAudio = rememberUiAudioPerformer()
                    var prevActiveTool by remember { mutableStateOf(ActiveWorldTool.NONE) }
                    LaunchedEffect(activeTool) {
                        if (activeTool != prevActiveTool) {
                            if (activeTool != ActiveWorldTool.NONE) {
                                performUiAudio(UiInteractionSound.DRAWER_OPEN)
                            } else if (prevActiveTool != ActiveWorldTool.NONE) {
                                performUiAudio(UiInteractionSound.DRAWER_CLOSE)
                            }
                        }
                        prevActiveTool = activeTool
                    }
                    if (activeTool == ActiveWorldTool.COMMAND_PALETTE) {
                        WorldCommandPaletteSheet(
                            host = app.host,
                            playTransitionSound = false,
                            onDismiss = { activeTool = ActiveWorldTool.NONE },
                            onDispatchShortcutAction = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)

        composeRule.runOnIdle { activeTool = ActiveWorldTool.COMMAND_PALETTE }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("command_palette_sheet").assertIsDisplayed()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), capturedSounds)

        composeRule.runOnUiThread {
            val dialog = requireNotNull(ShadowDialog.getLatestDialog()) { "Expected active Command Palette dialog" }
            (dialog as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, activeTool)
        assertEquals(
            listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE),
            capturedSounds,
        )
    }

    @Test
    fun standaloneWorldCommandPaletteSheetDefaultsToPlayingTransitionSound() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var showSheet by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    if (showSheet) {
                        WorldCommandPaletteSheet(
                            host = app.host,
                            onDismiss = { showSheet = false },
                            onDispatchShortcutAction = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)

        composeRule.runOnIdle { showSheet = true }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("command_palette_sheet").assertIsDisplayed()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), capturedSounds)

        composeRule.runOnUiThread {
            val dialog = requireNotNull(ShadowDialog.getLatestDialog()) { "Expected active Command Palette dialog" }
            (dialog as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertFalse(showSheet)
        assertEquals(
            listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE),
            capturedSounds,
        )
    }

    @Test
    fun desktopMenuItemForOpenCommandPaletteSuppressesButtonTapAudio() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var clicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    val focusRequester = remember { FocusRequester() }
                    DesktopDropdownMenuItemRow(
                        id = "command_palette",
                        label = "Command Palette",
                        shortcutLabel = "Ctrl+K",
                        checked = null,
                        isActive = false,
                        enabled = true,
                        minHeight = 32.dp,
                        focusRequester = focusRequester,
                        onFocused = {},
                        onClick = { clicked = true },
                        sound = resolveDesktopDropdownItemSound(DesktopMenuAction.OpenCommandPalette),
                        modifier = Modifier.testTag("test_desktop_menu_open_command_palette"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("test_desktop_menu_open_command_palette").performClick()
        composeRule.waitForIdle()
        assertTrue(clicked)
        assertTrue(
            "OpenCommandPalette desktop menu item must suppress BUTTON_TAP audio",
            capturedSounds.isEmpty(),
        )
    }

    @Test
    fun localizedPaletteRendersTranslatedTitlesSlotsAndRefreshesOnRuntimeLocaleSwitch() {
        val bridge = RecordingBridge()
        var activeLanguageTag by mutableStateOf("es")

        composeRule.setContent {
            val baseContext = LocalContext.current
            val baseConfig = LocalConfiguration.current
            val locale = remember(activeLanguageTag) { Locale.forLanguageTag(activeLanguageTag) }
            val localizedConfig = remember(baseConfig, locale) {
                Configuration(baseConfig).apply {
                    setLocales(LocaleList(locale))
                }
            }
            val localizedContext = remember(baseContext, localizedConfig) {
                baseContext.createConfigurationContext(localizedConfig)
            }
            CompositionLocalProvider(
                LocalConfiguration provides localizedConfig,
                LocalContext provides localizedContext,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CommandPaletteSheetContent(
                        routines = BuiltInRoutines.ALL,
                        toolPermissions = emptyMap(),
                        killSwitchEngaged = false,
                        pendingApprovals = emptyList(),
                        recentIds = emptyList(),
                        canUndo = false,
                        dictationController = null,
                        onExecuteTool = { toolName, args -> bridge.executeTool(toolName, args) },
                        onStartRoutine = {},
                        onDispatchShortcut = {},
                        onRecordRecent = {},
                        onResolveApproval = { _, _ -> },
                        onUndo = {},
                        onDismissSheet = {},
                    )
                }
            }
        }

        // Spanish search matches localized weather title and extracts canonical preset=light_rain
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("clima lluvia")
        composeRule.onNodeWithText("Configurar clima dinámico").assertIsDisplayed()
        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_light_rain")
            .assertTextContains("Lluvia", substring = true)
            .assertIsDisplayed()

        // Switch runtime locale to French -> catalog refreshes without recreating the sheet
        composeRule.runOnIdle { activeLanguageTag = "fr" }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("command_palette_clear_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("meteo pluie")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Définir la météo dynamique").assertIsDisplayed()
        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_light_rain")
            .assertTextContains("Pluie", substring = true)
            .assertIsDisplayed()

        // Execute localized French match -> emits canonical English tool name & wire preset value
        composeRule.onNodeWithTag("command_palette_run_tool:set_weather").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { bridge.calls.isNotEmpty() }
        assertEquals("set_weather", bridge.calls.single().first)
        assertEquals("light_rain", bridge.calls.single().second["preset"]?.jsonPrimitive?.content)
    }
}
