package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.LocaleList
import android.speech.SpeechRecognizer
import android.view.View
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.CommandPaletteCategory
import app.linkpoint.core.mcp.CommandPaletteRegistry
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DesktopDropdownMenuItemRow
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.voice.ChatVoiceDictationController
import app.linkpoint.viewer.voice.SpeechRecognitionCallback
import app.linkpoint.viewer.voice.SpeechRecognizerClient
import app.linkpoint.viewer.voice.VoiceMicCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Behavioral Robolectric Compose UI tests for [CommandPaletteSheetContent] and the `Ctrl+K`
 * desktop shortcut registration.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CommandPaletteComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
                    onStartRoutine = { QuickRoutineStartResult.Started },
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
                    onStartRoutine = { QuickRoutineStartResult.Started },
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
        policy.triggerKillSwitch(app.linkpoint.core.mcp.McpKillSwitchSource.USER) {}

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
                    onStartRoutine = { QuickRoutineStartResult.Started },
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
                        onStartRoutine = { QuickRoutineStartResult.Started },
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

    private fun hasLiveRegion(mode: LiveRegionMode): SemanticsMatcher = SemanticsMatcher.expectValue(
        SemanticsProperties.LiveRegion,
        mode,
    )

    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(
        SemanticsProperties.Role,
        role,
    )

    private fun collectClickableDescendants(node: SemanticsNode): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()
        for (child in node.children) {
            if (SemanticsActions.OnClick in child.config) {
                result += child
            }
            result += collectClickableDescendants(child)
        }
        return result
    }

    @Test
    fun searchAndSlotInputsExposePersistentLabelsAndMinimumTouchHeights() {
        val policy = McpPolicyController()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = false,
                    pendingApprovals = emptyList(),
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        val searchInput = composeRule.onNodeWithTag("command_palette_search_input")
        searchInput.assertHeightIsAtLeast(48.dp)
        searchInput.assertContentDescriptionContains("Search tools, routines, or speak", substring = true)

        // ContentDescription must persist after text input replaces the visual placeholder
        searchInput.performTextInput("teleport to slurl")
        composeRule.waitForIdle()
        searchInput.assertContentDescriptionContains("Search tools, routines, or speak", substring = true)

        val slotInput = composeRule.onNodeWithTag("command_palette_slot_input_tool:teleport_to_slurl_destination")
        slotInput.assertIsDisplayed()
        slotInput.assertHeightIsAtLeast(48.dp)
        slotInput.assertContentDescriptionEquals("Destination")

        slotInput.performTextInput("Ahern")
        composeRule.waitForIdle()
        slotInput.assertContentDescriptionEquals("Destination")
    }

    @Test
    fun choiceSlotChipsExposeSelectableGroupAndSlotPrefixedLabelsOnUnselectedChips() {
        val policy = McpPolicyController()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = false,
                    pendingApprovals = emptyList(),
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather rain")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("command_palette_slot_group_tool:set_weather_preset")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_light_rain")
            .assert(hasRole(Role.RadioButton))
            .assertIsSelected()
            .assertContentDescriptionEquals("Preset: Rain")
            .assertHeightIsAtLeast(48.dp)

        // Unselected CHOICE chips must still include slot context in ContentDescription
        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_misty_fog")
            .assert(hasRole(Role.RadioButton))
            .assertIsNotSelected()
            .assertContentDescriptionEquals("Preset: Fog")
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun routineAndActionRowsExposeSingleFocusStopWithoutNestedClickables() {
        val policy = McpPolicyController()
        var startedRoutineId: String? = null

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = false,
                    pendingApprovals = emptyList(),
                    recentIds = listOf("tool:set_weather", "tool:rez_prim"),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                    onStartRoutine = {
                        startedRoutineId = it.id
                        QuickRoutineStartResult.Started
                    },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        val routineRow = composeRule.onNodeWithTag("command_palette_row_routine:photo_studio")
        routineRow
            .assertIsDisplayed()
            .assert(hasRole(Role.Button))
            .assertHasClickAction()
            .assertContentDescriptionEquals("Run Photo Studio")

        val routineUnmerged = composeRule
            .onNodeWithTag("command_palette_row_routine:photo_studio", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertTrue(
            "CommandRoutineRow must not nest clickable child nodes",
            collectClickableDescendants(routineUnmerged).isEmpty(),
        )

        routineRow.performClick()
        assertEquals("photo_studio", startedRoutineId)

        val weatherActionRow = composeRule.onNodeWithTag("command_palette_row_tool:set_weather")
        weatherActionRow
            .assertIsDisplayed()
            .assert(hasRole(Role.Button))
            .assertHasClickAction()

        val weatherUnmerged = composeRule
            .onNodeWithTag("command_palette_row_tool:set_weather", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertTrue(
            "CommandActionRow must not nest clickable chevron or child nodes",
            collectClickableDescendants(weatherUnmerged).isEmpty(),
        )

        // Guarded OFF action row preserves disabled state and GuardBadge text
        val rezRow = composeRule.onNodeWithTag("command_palette_row_tool:rez_prim")
        rezRow
            .assertIsDisplayed()
            .assert(hasRole(Role.Button))
            .assertIsNotEnabled()
            .assertTextContains("Off", substring = true)
    }

    @Test
    fun killSwitchFeedbackAndApprovalBannersUseDedicatedAssertiveAndPoliteLiveRegions() {
        val policy = McpPolicyController()
        var nextResult by mutableStateOf(McpExecutionResult(text = "Teleport failed: parcel full", isError = true))
        var killSwitch by mutableStateOf(true)
        var pendingApprovals by mutableStateOf(
            listOf(
                McpPendingApproval(
                    id = "req-1",
                    clientName = CommandPaletteRegistry.CLIENT_NAME,
                    toolName = "rez_prim",
                    toolTitle = "Rez Prim",
                    category = McpToolCategory.WORLD_BUILD,
                    argumentsSummary = "shape=box",
                    createdAtMs = 1_000L,
                    expiresAtMs = 61_000L,
                    canApproveForSession = false,
                ),
            ),
        )

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = killSwitch,
                    pendingApprovals = pendingApprovals,
                    recentIds = emptyList(),
                    canUndo = true,
                    dictationController = null,
                    onExecuteTool = { _, _ -> nextResult },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> pendingApprovals = emptyList() },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        // Kill Switch banner must be assertive
        composeRule.onNodeWithTag("command_palette_kill_switch_banner")
            .assertIsDisplayed()
            .assert(hasLiveRegion(LiveRegionMode.Assertive))

        // Approval card must place assertive live region on a dedicated node, not the outer container
        composeRule.onNodeWithTag("command_palette_approval_prompt")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        composeRule.onNodeWithTag("command_palette_approval_live_alert")
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
            .assertContentDescriptionContains("Rez Basic Prim", substring = true)
        composeRule.onNodeWithTag("command_palette_approval_deny")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("command_palette_approval_approve")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)

        // Dismiss approval & re-arm kill switch to exercise feedback live region transitions
        composeRule.runOnIdle {
            killSwitch = false
            pendingApprovals = emptyList()
        }
        composeRule.waitForIdle()

        // Error feedback -> Assertive live region on dedicated node, outer container unmasked
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather rain")
        composeRule.onNodeWithTag("command_palette_run_tool:set_weather").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onNodeWithTag("command_palette_feedback_banner").fetchSemanticsNode().id != -1
        }
        composeRule.onNodeWithTag("command_palette_feedback_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
        composeRule.onNodeWithTag("command_palette_feedback_live_region")
            .assert(hasLiveRegion(LiveRegionMode.Assertive))
            .assertContentDescriptionEquals("Teleport failed: parcel full")

        // Transition from error to success -> Polite live region + accessible Undo button
        composeRule.runOnIdle {
            nextResult = McpExecutionResult(text = "Applied light rain preset", isError = false)
        }
        composeRule.onNodeWithTag("command_palette_run_tool:set_weather").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("command_palette_feedback_live_region")
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertContentDescriptionEquals("Applied light rain preset")

        // Clicking Undo updates live region to polite undo confirmation
        composeRule.onNodeWithTag("command_palette_undo_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("command_palette_feedback_live_region")
            .assert(hasLiveRegion(LiveRegionMode.Polite))
            .assertContentDescriptionEquals("Restored previous environment and settings.")
    }

    @Test
    fun commandPaletteReflowsWithoutClippingAt200PercentFontScaleAnd320DpWidth() {
        val policy = McpPolicyController()
        val longRoutine = QuickRoutine(
            id = "long_accessibility_routine",
            name = "Golden Hour Studio Portrait Photography Setup",
            summary = "Configures warm directional sunset lighting, depth of field, and calm ambient audio",
            icon = QuickRoutineIcon.PHOTO_CAMERA,
            steps = emptyList(),
            isBuiltIn = false,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val perms by policy.permissions.collectAsStateWithLifecycle()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                Box(modifier = Modifier.width(320.dp)) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        CommandPaletteSheetContent(
                            routines = listOf(longRoutine) + BuiltInRoutines.ALL,
                            toolPermissions = perms,
                            killSwitchEngaged = false,
                            pendingApprovals = emptyList(),
                            recentIds = emptyList(),
                            canUndo = true,
                            dictationController = null,
                            onExecuteTool = { _, _ ->
                                McpExecutionResult(
                                    text = "Updated region weather preset and synchronized lighting across the scene",
                                    isError = false,
                                )
                            },
                            onStartRoutine = { QuickRoutineStartResult.Started },
                            onDispatchShortcut = {},
                            onRecordRecent = {},
                            onResolveApproval = { _, _ -> },
                            onUndo = {},
                            onDismissSheet = {},
                        )
                    }
                }
            }
        }

        // Long routine row wraps cleanly within 320.dp at 200% font scale
        val routineBounds = composeRule
            .onNodeWithTag("command_palette_row_routine:long_accessibility_routine")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Routine row width ${routineBounds.width} must stay within 320.dp viewport",
            routineBounds.width <= 320.dp,
        )

        // BestMatchCard with CHOICE slots and IntrinsicSize.Min renders without crash or overflow
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather rain")
        composeRule.waitForIdle()
        val bestMatchBounds = composeRule
            .onNodeWithTag("command_palette_best_match")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "BestMatchCard width ${bestMatchBounds.width} must stay within 320.dp viewport",
            bestMatchBounds.width <= 320.dp,
        )

        // Trigger long feedback message and verify banner stays within 320.dp
        composeRule.onNodeWithTag("command_palette_run_tool:set_weather").performScrollTo().performClick()
        composeRule.waitForIdle()
        val feedbackBounds = composeRule
            .onNodeWithTag("command_palette_feedback_banner")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Feedback banner width ${feedbackBounds.width} must stay within 320.dp viewport",
            feedbackBounds.width <= 320.dp,
        )

        // BestMatchCard with TEXT slot also renders cleanly at 200% font scale and 320.dp width
        val searchInput = composeRule.onNodeWithTag("command_palette_search_input")
        searchInput.performTextClearance()
        searchInput.performTextInput("teleport to slurl")
        composeRule.waitForIdle()
        val textSlotBounds = composeRule
            .onNodeWithTag("command_palette_slot_input_tool:teleport_to_slurl_destination")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Text slot input right ${textSlotBounds.right} must stay within 320.dp viewport",
            textSlotBounds.right <= 320.dp,
        )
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
                        onStartRoutine = { QuickRoutineStartResult.Started },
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

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun hardwareEnterAndNumPadEnterSubmitSearchAndSlotInputs() {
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
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { id, choice -> val _ = policy.resolveApproval(id, choice) },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        val searchInput = composeRule.onNodeWithTag("command_palette_search_input")
            .assertHeightIsAtLeast(48.dp)
        searchInput.performTextInput("set weather rain")
        composeRule.waitForIdle()

        searchInput.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitUntil(timeoutMillis = 5_000) { bridge.calls.size == 1 }
        assertEquals("set_weather", bridge.calls[0].first)

        searchInput.performKeyInput { pressKey(Key.NumPadEnter) }
        composeRule.waitUntil(timeoutMillis = 5_000) { bridge.calls.size == 2 }
        assertEquals("set_weather", bridge.calls[1].first)

        composeRule.onNodeWithTag("command_palette_clear_button").performClick()
        composeRule.waitForIdle()
        searchInput.performTextInput("search scene objects")
        composeRule.waitForIdle()

        val slotInput = composeRule.onNodeWithTag("command_palette_slot_input_tool:search_scene_objects_query")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        slotInput.performTextClearance()
        slotInput.performTextInput("chair")
        composeRule.waitForIdle()

        slotInput.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitUntil(timeoutMillis = 5_000) { bridge.calls.size == 3 }
        assertEquals("search_scene_objects", bridge.calls[2].first)
        assertEquals("chair", bridge.calls[2].second["query"]?.jsonPrimitive?.content)

        slotInput.performKeyInput { pressKey(Key.NumPadEnter) }
        composeRule.waitUntil(timeoutMillis = 5_000) { bridge.calls.size == 4 }
        assertEquals("search_scene_objects", bridge.calls[3].first)
        assertEquals("chair", bridge.calls[3].second["query"]?.jsonPrimitive?.content)
    }

    @Test
    fun commandPaletteSearchAndSlotInputsPassLayoutInvariantsWithZeroOverlapOrTouchTargetViolations() {
        val bridge = RecordingBridge()

        composeRule.setContent {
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
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Empty search input renders placeholder via decorationBox without sibling overlap or <48dp touch target.
        val _ = composeRule.onNodeWithTag("command_palette_search_input")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val initialViolations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "command_palette_search",
            surfaceDisplayName = "CommandPaletteSheet search",
            configName = "command_palette_search",
            viewportWidthDp = 412f,
            viewportHeightDp = 915f,
        )
        val searchViolations = initialViolations.filter { v ->
            v.rule == LayoutInvariantRule.SIBLING_OVERLAP ||
                (v.rule == LayoutInvariantRule.MIN_TOUCH_TARGET && v.nodeDescriptor.contains("command_palette_search_input"))
        }
        assertTrue(
            "Expected zero sibling overlap or search input touch-target violations, got:\n" +
                searchViolations.joinToString("\n") { it.detail },
            searchViolations.isEmpty(),
        )

        // 2. Filter to a command with a TEXT slot input (teleport_to_slurl -> destination) and verify slot input invariants.
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("teleport to slurl")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_slot_input_tool:teleport_to_slurl_destination")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val slotViolations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "command_palette_slot",
            surfaceDisplayName = "CommandPaletteSheet slot",
            configName = "command_palette_slot",
            viewportWidthDp = 412f,
            viewportHeightDp = 915f,
        ).filter { v ->
            v.rule == LayoutInvariantRule.SIBLING_OVERLAP ||
                (v.rule == LayoutInvariantRule.MIN_TOUCH_TARGET && v.nodeDescriptor.contains("command_palette_slot_input_"))
        }
        assertTrue(
            "Expected zero sibling overlap or slot input touch-target violations, got:\n" +
                slotViolations.joinToString("\n") { it.detail },
            slotViolations.isEmpty(),
        )
    }

    @Test
    fun categoryTabsAreGroupedInsideSelectableGroupWithTabSemantics() {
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
                    onExecuteTool = { toolName, args -> bridge.executeTool(toolName, args) },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }
        composeRule.waitForIdle()

        val hasSelectableGroupAncestor: (SemanticsNode) -> Boolean = { node ->
            var current = node.parent
            var found = false
            while (current != null) {
                if (SemanticsProperties.SelectableGroup in current.config) {
                    found = true
                    break
                }
                current = current.parent
            }
            found
        }

        for (category in CommandPaletteCategory.entries) {
            val tag = "command_palette_category_${category.name.lowercase()}"
            val node = composeRule.onNodeWithTag(tag)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .fetchSemanticsNode()
            assertTrue(
                "Category tab $tag must expose Selected semantics",
                SemanticsProperties.Selected in node.config,
            )
            assertTrue(
                "Category tab $tag must be nested inside a selectableGroup()",
                hasSelectableGroupAncestor(node),
            )
        }

        val _ = composeRule.onNodeWithTag("command_palette_category_all").assertIsSelected()
        val _ = composeRule.onNodeWithTag("command_palette_category_navigation").assertIsNotSelected().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_category_navigation").assertIsSelected()
        val _ = composeRule.onNodeWithTag("command_palette_category_all").assertIsNotSelected()
    }

    @Test
    fun rejectedRoutineStartShowsErrorWithoutUndoOrRecentHistory() {
        val policy = McpPolicyController()
        val recordedRecents = mutableListOf<String>()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = false,
                    pendingApprovals = emptyList(),
                    recentIds = emptyList(),
                    canUndo = true,
                    dictationController = null,
                    onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                    onStartRoutine = {
                        QuickRoutineStartResult.AlreadyRunning(
                            activeRoutineId = BuiltInRoutines.PHOTO_STUDIO.id,
                            activeRoutineName = BuiltInRoutines.PHOTO_STUDIO.name,
                        )
                    },
                    onDispatchShortcut = {},
                    onRecordRecent = { recordedRecents += it },
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("command_palette_row_routine:photo_studio")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Blocked routine must not be recorded in recent history", recordedRecents.isEmpty())
        val _ = composeRule.onNodeWithTag("command_palette_feedback_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Photo Studio is already running", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Started routine", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("command_palette_undo_button").assertDoesNotExist()
    }

    @Test
    fun activeRoutineStatusDisplaysBannerAndDisablesConflictingRoutineActions() {
        val policy = McpPolicyController()
        var startAttempts = 0

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = false,
                    pendingApprovals = emptyList(),
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    quickRoutineStatus = QuickRoutineStatus.Running(
                        routineId = BuiltInRoutines.PHOTO_STUDIO.id,
                        routineName = BuiltInRoutines.PHOTO_STUDIO.name,
                        stepIndex = 2,
                        totalSteps = 4,
                        stepLabel = "Portrait Look",
                        stepToolName = "set_cinematic_look",
                    ),
                    onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                    onStartRoutine = {
                        startAttempts++
                        QuickRoutineStartResult.Started
                    },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("command_palette_active_routine_banner")
            .assertIsDisplayed()
            .assertContentDescriptionContains("Photo Studio", substring = true)
        val _ = composeRule.onNodeWithTag("command_palette_row_routine:photo_studio")
            .assertIsDisplayed()
            .assertIsNotEnabled()

        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("privacy shield")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_run_routine:privacy_shield")
            .assertIsDisplayed()
            .assertIsNotEnabled()
        assertEquals(0, startAttempts)
    }

    @Test
    fun concurrentMcpToolTapInRecentOrMoreActionsIsBlockedWhileToolIsExecuting() {
        val policy = McpPolicyController()
        val gate = CompletableDeferred<McpExecutionResult>()
        val invocations = mutableListOf<String>()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = false,
                    pendingApprovals = emptyList(),
                    recentIds = listOf("tool:get_avatar_status", "tool:get_camera_and_weather"),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { toolName, _ ->
                        invocations += toolName
                        gate.await()
                    },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        val firstRow = composeRule.onNodeWithTag("command_palette_row_tool:get_avatar_status")
        val secondRow = composeRule.onNodeWithTag("command_palette_row_tool:get_camera_and_weather")
        val _ = firstRow.assertIsDisplayed().assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) { invocations.size == 1 }
        val _ = firstRow.assertIsNotEnabled()
        val _ = secondRow.assertIsNotEnabled()
        assertEquals(listOf("get_avatar_status"), invocations)

        val _ = gate.complete(McpExecutionResult(text = "Status OK"))
        composeRule.waitForIdle()
        val _ = firstRow.assertIsEnabled()
        val _ = secondRow.assertIsEnabled()
        assertEquals(listOf("get_avatar_status"), invocations)
    }

    @Test
    fun mcpToolExceptionAndCancellationResetExecutingStateAndReenableControls() {
        val policy = McpPolicyController()
        var attempt = 0

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = false,
                    pendingApprovals = emptyList(),
                    recentIds = emptyList(),
                    canUndo = true,
                    dictationController = null,
                    onExecuteTool = { _, _ ->
                        attempt++
                        when (attempt) {
                            1 -> throw IllegalStateException("bridge offline")
                            2 -> throw CancellationException("cancelled during run")
                            else -> McpExecutionResult(text = "Weather updated")
                        }
                    },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather")
        composeRule.waitForIdle()

        val runBtn = composeRule.onNodeWithTag("command_palette_run_tool:set_weather")
        val _ = runBtn.assertIsEnabled().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { attempt == 1 }
        // Feedback is published from the execution coroutine after the attempt
        // counter increments; wait for the banner to actually be displayed.
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("command_palette_feedback_banner").assertIsDisplayed()
            }.isSuccess
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("command_palette_feedback_banner").assertIsDisplayed()
        // Tool exceptions are mapped through toUserFacingError, which never
        // leaks raw exception text: the banner shows the localized
        // "Failed to run <tool>." message instead of "bridge offline".
        val _ = composeRule.onNodeWithText("Failed to run", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("bridge offline", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("command_palette_undo_button").assertDoesNotExist()
        val _ = runBtn.assertIsEnabled()

        // Second attempt throws CancellationException: executing state must still clear so Run re-enables.
        val _ = runBtn.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { attempt == 2 }
        composeRule.waitForIdle()
        val _ = runBtn.assertIsEnabled()

        // Third attempt succeeds, confirming controls are fully usable after both exception and cancellation.
        val _ = runBtn.performClick()
        composeRule.waitUntil(timeoutMillis = 5_000) { attempt == 3 }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_feedback_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Weather updated", substring = true).assertIsDisplayed()
        val _ = runBtn.assertIsEnabled()
    }

    @Test
    fun migratedCommandPaletteControlsDispatchExpectedAudioCuesAndKeepVoiceStartSilent() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val recognizer = FakeSpeechRecognizerClient()
        val mic = FakeVoiceMicCoordinator(sessionActive = false, muted = false)
        val dictation = ChatVoiceDictationController(
            clientFactory = { recognizer },
            voiceMicCoordinator = mic,
        )
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    CommandPaletteSheetContent(
                        routines = BuiltInRoutines.ALL,
                        toolPermissions = perms,
                        killSwitchEngaged = killed,
                        pendingApprovals = pending,
                        recentIds = listOf("tool:set_weather"),
                        canUndo = false,
                        dictationController = dictation,
                        speechRecognitionAvailable = true,
                        onExecuteTool = { toolName, args -> bridge.executeTool(toolName, args) },
                        onStartRoutine = { QuickRoutineStartResult.Started },
                        onDispatchShortcut = {},
                        onRecordRecent = {},
                        onResolveApproval = { _, _ -> },
                        onUndo = {},
                        onDismissSheet = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // 1. Category tabs: re-tapping selected tab stays silent; switching tab emits SELECTION_TICK.
        val _ = composeRule.onNodeWithTag("command_palette_category_all").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Re-tapping already selected category tab must stay silent",
            emptyList<UiInteractionSound>(),
            capturedSounds,
        )

        val _ = composeRule.onNodeWithTag("command_palette_category_navigation").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Switching category tab must emit SELECTION_TICK",
            listOf(UiInteractionSound.SELECTION_TICK),
            capturedSounds,
        )
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("command_palette_category_all").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()

        // 2. Routine row and action row emit BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("command_palette_row_routine:photo_studio").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "CommandRoutineRow tap must emit BUTTON_TAP",
            listOf(UiInteractionSound.BUTTON_TAP),
            capturedSounds,
        )
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("command_palette_row_tool:set_weather").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "CommandActionRow tap must emit BUTTON_TAP",
            listOf(UiInteractionSound.BUTTON_TAP),
            capturedSounds,
        )
        capturedSounds.clear()

        // 3. Slot radio chips emit SELECTION_TICK on change and stay silent on re-tap.
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather rain")
        composeRule.waitForIdle()
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_misty_fog").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Selecting an unselected slot chip must emit SELECTION_TICK",
            listOf(UiInteractionSound.SELECTION_TICK),
            capturedSounds,
        )
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_misty_fog").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Re-tapping an already selected slot chip must stay silent",
            emptyList<UiInteractionSound>(),
            capturedSounds,
        )

        // 4. Clear button emits BUTTON_TAP.
        val _ = composeRule.onNodeWithTag("command_palette_clear_button").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Clear button tap must emit BUTTON_TAP",
            listOf(UiInteractionSound.BUTTON_TAP),
            capturedSounds,
        )
        capturedSounds.clear()

        // 5. Voice button: silent when starting capture, TOGGLE_OFF when stopping capture.
        val _ = composeRule.onNodeWithTag("command_palette_voice_button").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected voice capture to start", recognizer.listening)
        assertEquals(
            "Starting voice capture must stay silent",
            emptyList<UiInteractionSound>(),
            capturedSounds,
        )

        val _ = composeRule.onNodeWithTag("command_palette_voice_button").performClick()
        composeRule.waitForIdle()
        assertFalse("Expected voice capture to stop", recognizer.listening)
        assertEquals(
            "Stopping voice capture must emit TOGGLE_OFF",
            listOf(UiInteractionSound.TOGGLE_OFF),
            capturedSounds,
        )
    }

    @Test
    fun swissGridCategoryRowRendersHairlineTabsInsideSelectableGroup() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
            ) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = killed,
                    pendingApprovals = pending,
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { toolName, args -> bridge.executeTool(toolName, args) },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }
        composeRule.waitForIdle()

        val allTab = composeRule.onNodeWithTag("command_palette_category_all")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .fetchSemanticsNode()
        var parent = allTab.parent
        var hasSelectableGroup = false
        while (parent != null) {
            if (SemanticsProperties.SelectableGroup in parent.config) {
                hasSelectableGroup = true
                break
            }
            parent = parent.parent
        }
        assertTrue("Swiss Grid category tabs must be nested inside a selectableGroup()", hasSelectableGroup)

        val _ = composeRule.onNodeWithTag("command_palette_category_navigation")
            .assertIsDisplayed()
            .assertIsNotSelected()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_category_navigation").assertIsSelected()
        val _ = composeRule.onNodeWithTag("command_palette_category_all").assertIsNotSelected()
    }

    @Test
    fun swissGridChoiceSlotRendersSegmentedTextRadioTabsAndSwitchesSelection() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.ALL.first { it.light },
                layout = LayoutPacks.SWISS,
            ) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = false,
                    pendingApprovals = emptyList(),
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { toolName, args -> bridge.executeTool(toolName, args) },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather rain")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("command_palette_slot_group_tool:set_weather_preset")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))

        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_light_rain")
            .assertIsDisplayed()
            .assert(hasRole(Role.RadioButton))
            .assertIsSelected()
            .assertContentDescriptionEquals("Preset: Rain")
            .assertHeightIsAtLeast(48.dp)

        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_misty_fog")
            .assertIsDisplayed()
            .assert(hasRole(Role.RadioButton))
            .assertIsNotSelected()
            .assertContentDescriptionEquals("Preset: Fog")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_misty_fog")
            .assertIsSelected()
        composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_light_rain")
            .assertIsNotSelected()
    }

    @Test
    fun clearVoiceSlotAndDisabledActionRowExposeInteractiveAndDisabledStates() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val capturedSounds = mutableListOf<UiInteractionSound>()
        val recognizer = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(
            clientFactory = { recognizer },
            voiceMicCoordinator = FakeVoiceMicCoordinator(sessionActive = false),
        )

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalUiAudioFeedback provides { sound -> capturedSounds += sound }) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CommandPaletteSheetContent(
                        routines = BuiltInRoutines.ALL,
                        toolPermissions = perms,
                        killSwitchEngaged = killed,
                        pendingApprovals = pending,
                        recentIds = emptyList(),
                        canUndo = false,
                        dictationController = controller,
                        onExecuteTool = { toolName, args -> bridge.executeTool(toolName, args) },
                        onStartRoutine = { QuickRoutineStartResult.Started },
                        onDispatchShortcut = {},
                        onRecordRecent = {},
                        onResolveApproval = { _, _ -> },
                        onUndo = {},
                        onDismissSheet = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Search for set_weather -> slot chips & clear button are enabled and emit audio via themedAudio*.
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather rain")
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("command_palette_slot_tool:set_weather_preset_misty_fog")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("command_palette_clear_button")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // Default rez_prim permission is OFF -> top match shows Off badge and run button is disabled.
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("rez prim")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("command_palette_badge_off_tool:rez_prim").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("command_palette_run_tool:rez_prim").assertIsNotEnabled()
    }

    @Test
    fun voiceListeningPulseUsesStaticScaleFallbackWhenDecorativeMotionDisallowed() {
        val policy = McpPolicyController()
        val bridge = RecordingBridge()
        val recognizer = FakeSpeechRecognizerClient()
        val controller = ChatVoiceDictationController(
            clientFactory = { recognizer },
            voiceMicCoordinator = FakeVoiceMicCoordinator(sessionActive = false),
        )
        var capturedView: View? = null
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            capturedView = LocalView.current
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    CommandPaletteSheetContent(
                        routines = BuiltInRoutines.ALL,
                        toolPermissions = perms,
                        killSwitchEngaged = killed,
                        pendingApprovals = pending,
                        recentIds = emptyList(),
                        canUndo = false,
                        dictationController = controller,
                        onExecuteTool = { toolName, args -> bridge.executeTool(toolName, args) },
                        onStartRoutine = { QuickRoutineStartResult.Started },
                        onDispatchShortcut = {},
                        onRecordRecent = {},
                        onResolveApproval = { _, _ -> },
                        onUndo = {},
                        onDismissSheet = {},
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        val _ = composeRule.onNodeWithTag("command_palette_voice_button").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        assertTrue("Expected voice capture to start", recognizer.listening)

        val rootView = requireNotNull(capturedView)
        val initialBitmap = renderNodeBitmap(rootView, "command_palette_voice_button")
        try {
            // Advance halfway through the 1200ms micPulse period; static 1f fallback must not shift pixels.
            composeRule.mainClock.advanceTimeBy(600L)
            composeRule.mainClock.advanceTimeByFrame()
            val laterBitmap = renderNodeBitmap(rootView, "command_palette_voice_button")
            try {
                assertTrue(
                    "CommandPaletteSearchBar micPulse must stay static when LocalDecorativeMotionAllowed is false",
                    initialBitmap.sameAs(laterBitmap),
                )
            } finally {
                laterBitmap.recycle()
            }
        } finally {
            initialBitmap.recycle()
        }
    }

    private fun renderNodeBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    @Test
    fun sectionHeadingsRenderTerminalChromeWithUppercaseHeadingAndDecorativePrompt() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val policy = McpPolicyController()
        val bridge = RecordingBridge()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = killed,
                    pendingApprovals = pending,
                    recentIds = listOf("tool:set_weather"),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { toolName, args -> bridge.executeTool(toolName, args) },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }
        composeRule.waitForIdle()

        fun assertTerminalSectionHeading(expectedUpper: String) {
            val _ = composeRule.onNodeWithTag("command_palette_results_list")
                .performScrollToNode(hasText(expectedUpper))
            composeRule.waitForIdle()

            val mergedNode = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and hasText(expectedUpper),
            ).fetchSemanticsNode()
            val spokenTexts = mergedNode.config.getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }
            assertEquals(listOf(expectedUpper), spokenTexts)
            assertFalse(
                "Decorative Terminal prompt must not leak into TalkBack text for '$expectedUpper'",
                spokenTexts.any { it.contains(">") },
            )

            val layouts = mutableListOf<TextLayoutResult>()
            val layoutAction = mergedNode.config[SemanticsActions.GetTextLayoutResult].action
            assertTrue("Expected GetTextLayoutResult on '$expectedUpper'", layoutAction?.invoke(layouts) == true)
            assertTrue("Expected TextLayoutResult on '$expectedUpper'", layouts.isNotEmpty())
            assertEquals(
                "Terminal heading '$expectedUpper' must apply 1.2.sp letter spacing",
                LayoutPacks.TERMINAL.headerLetterSpacing.sp,
                layouts.first().layoutInput.style.letterSpacing,
            )

            val unmergedHeading = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasAnyDescendant(hasText(expectedUpper)),
                useUnmergedTree = true,
            ).fetchSemanticsNode()
            val titleChild = unmergedHeading.children.firstOrNull { child ->
                child.config.getOrNull(SemanticsProperties.Text)?.any { it.text == expectedUpper } == true
            }
            val promptChild = unmergedHeading.children.firstOrNull { child ->
                child.config.getOrNull(SemanticsProperties.Text) == null &&
                    child.boundsInRoot.width > 0f &&
                    child.boundsInRoot.height > 0f
            }
            assertNotNull("Expected title text child inside ThemedSectionTitle for '$expectedUpper'", titleChild)
            assertNotNull("Expected decorative '>' prompt child inside ThemedSectionTitle for '$expectedUpper'", promptChild)
            assertTrue(
                "Expected decorative '>' prompt to render before title text for '$expectedUpper'",
                promptChild!!.boundsInRoot.right <= titleChild!!.boundsInRoot.left + 1f,
            )
        }

        // Empty query renders Recent, Quick Routines, and More Actions headings.
        for (resId in listOf(
            R.string.world_command_palette_section_recent,
            R.string.world_command_palette_section_quick_routines,
            R.string.world_command_palette_section_more_actions,
        )) {
            assertTerminalSectionHeading(app.getString(resId).uppercase(Locale.getDefault()))
        }

        // Typing a query renders the Best Match heading.
        composeRule.onNodeWithTag("command_palette_search_input").performTextInput("set weather")
        composeRule.waitForIdle()
        assertTerminalSectionHeading(
            app.getString(R.string.world_command_palette_section_best_match).uppercase(Locale.getDefault()),
        )
    }
}
