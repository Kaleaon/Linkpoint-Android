package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.McpApprovalOverlayCard
import app.linkpoint.viewer.ui.WorldMinimapOverlay
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose regression tests for [NonModalPanelFocusEffect] and all five
 * host containers ([ThemedDialog], [ThemedBottomSheet], [AccessibleModalOverlayHost],
 * [WorldMinimapOverlay], and [McpApprovalOverlayCard]).
 */
@RunWith(RobolectricTestRunner::class)
class NonModalPanelFocusEffectComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tappingBasicTextFieldInThemedDialogOnOpeningFrameRetainsFocusAndInput() {
        var typedText by mutableStateOf("")
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Quick Note",
                    onDismissRequest = {},
                    playTransitionSound = false,
                ) {
                    BasicTextField(
                        value = typedText,
                        onValueChange = { typedText = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("dialog_text_field"),
                    )
                }
            }
        }

        // Advance one frame so the dialog mounts, then tap the text field during the opening window.
        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("dialog_text_field").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("dialog_text_field").assertIsFocused()

        // Advance well past the opening retry window; the header must not steal focus back.
        repeat(15) {
            composeRule.mainClock.advanceTimeByFrame()
        }
        val _ = composeRule.onNodeWithTag("dialog_text_field").assertIsFocused()
        val _ = composeRule.onNodeWithTag("dialog_text_field").performTextInput("hello world")
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals("hello world", typedText)
        val _ = composeRule.onNodeWithTag("dialog_text_field").assertIsFocused()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun tappingInlineTextFieldInThemedBottomSheetOnOpeningFrameRetainsFocusAndInput() {
        var query by mutableStateOf("")
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    title = "Command Palette",
                    onDismissRequest = {},
                    playTransitionSound = false,
                ) {
                    LinkpointInlineTextField(
                        value = query,
                        onValueChange = { query = it },
                        fieldLabel = "Search commands",
                        inputModifier = Modifier.testTag("sheet_inline_input"),
                    )
                }
            }
        }

        // Advance two frames so the sheet mounts, then tap the inline text field during the opening window.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("sheet_inline_input").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        val _ = composeRule.onNodeWithTag("sheet_inline_input").assertIsFocused()

        repeat(15) {
            composeRule.mainClock.advanceTimeByFrame()
        }
        val _ = composeRule.onNodeWithTag("sheet_inline_input").assertIsFocused()
        val _ = composeRule.onNodeWithTag("sheet_inline_input").performTextInput("teleport")
        composeRule.mainClock.advanceTimeByFrame()

        assertEquals("teleport", query)
        val _ = composeRule.onNodeWithTag("sheet_inline_input").assertIsFocused()
    }

    @Test
    fun childAutoFocusedInputInThemedDialogKeepsFocusAcrossOpeningFrames() {
        var value by mutableStateOf("")
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Auto-Focus Form",
                    onDismissRequest = {},
                    playTransitionSound = false,
                ) {
                    val childFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        val _ = runCatching { childFocusRequester.requestFocus() }
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = { value = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(childFocusRequester)
                            .testTag("auto_focused_dialog_input"),
                    )
                }
            }
        }

        repeat(15) {
            composeRule.mainClock.advanceTimeByFrame()
        }
        val _ = composeRule.onNodeWithTag("auto_focused_dialog_input").assertIsFocused()
        val _ = composeRule.onNodeWithText("Auto-Focus Form").assertIsNotFocused()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun childAutoFocusedInputInThemedBottomSheetKeepsFocusAcrossOpeningFrames() {
        var value by mutableStateOf("")
        composeRule.mainClock.autoAdvance = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    title = "Pairing Warning",
                    onDismissRequest = {},
                    playTransitionSound = false,
                ) {
                    val childFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        val _ = runCatching { childFocusRequester.requestFocus() }
                    }
                    LinkpointInlineTextField(
                        value = value,
                        onValueChange = { value = it },
                        fieldLabel = "Pairing code",
                        inputModifier = Modifier
                            .focusRequester(childFocusRequester)
                            .testTag("auto_focused_sheet_input"),
                    )
                }
            }
        }

        repeat(15) {
            composeRule.mainClock.advanceTimeByFrame()
        }
        val _ = composeRule.onNodeWithTag("auto_focused_sheet_input").assertIsFocused()
        val _ = composeRule.onNodeWithText("Pairing Warning").assertIsNotFocused()
    }

    @Test
    fun themedDialogFocusesHeaderAndRestoresFocusOnDispose() {
        var showDialog by mutableStateOf(true)
        val triggerFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedButton(
                    onClick = { showDialog = true },
                    modifier = Modifier
                        .focusRequester(triggerFocusRequester)
                        .testTag("dialog_restore_trigger"),
                ) {
                    Text("Open Dialog")
                }
                if (showDialog) {
                    ThemedDialog(
                        title = "Dialog Header Focus",
                        onDismissRequest = { showDialog = false },
                        restoreFocusRequester = triggerFocusRequester,
                        playTransitionSound = false,
                    ) {
                        Text("Dialog body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Dialog Header Focus").assertIsFocused()

        composeRule.runOnUiThread { showDialog = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("dialog_restore_trigger").assertIsFocused()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetFocusesHeaderAndRestoresFocusOnDispose() {
        var showSheet by mutableStateOf(true)
        val triggerFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedButton(
                    onClick = { showSheet = true },
                    modifier = Modifier
                        .focusRequester(triggerFocusRequester)
                        .testTag("sheet_restore_trigger"),
                ) {
                    Text("Open Sheet")
                }
                if (showSheet) {
                    ThemedBottomSheet(
                        title = "Sheet Header Focus",
                        onDismissRequest = { showSheet = false },
                        restoreFocusRequester = triggerFocusRequester,
                        playTransitionSound = false,
                    ) {
                        Text("Sheet body")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Sheet Header Focus").assertIsFocused()

        composeRule.runOnUiThread { showSheet = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sheet_restore_trigger").assertIsFocused()
    }

    @Test
    fun accessibleModalOverlayHostFocusesHeaderAndRestoresFocusOnDispose() {
        var showOverlay by mutableStateOf(true)
        val triggerFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedButton(
                    onClick = { showOverlay = true },
                    modifier = Modifier
                        .focusRequester(triggerFocusRequester)
                        .testTag("overlay_trigger"),
                ) {
                    Text("Open Overlay")
                }
                if (showOverlay) {
                    AccessibleModalOverlayHost(
                        paneTitle = "Overlay Panel",
                        onDismiss = { showOverlay = false },
                        restoreFocusRequester = triggerFocusRequester,
                        playTransitionSound = false,
                    ) { headerFocusRequester, _ ->
                        Column {
                            Text(
                                text = "Overlay Heading",
                                modifier = Modifier
                                    .linkpointFocusableHeader(headerFocusRequester)
                                    .testTag("overlay_heading"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("overlay_heading").assertIsFocused()

        composeRule.runOnUiThread { showOverlay = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("overlay_trigger").assertIsFocused()
    }

    @Test
    fun worldMinimapOverlayFocusesHeaderAndRestoresFocusOnDispose() {
        var showMinimap by mutableStateOf(true)
        val triggerFocusRequester = FocusRequester()
        val selfPos = mutableStateOf(Vec3(128f, 128f, 25f))
        val cameraYaw = mutableStateOf(0f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    ThemedButton(
                        onClick = { showMinimap = true },
                        modifier = Modifier
                            .focusRequester(triggerFocusRequester)
                            .testTag("minimap_trigger"),
                    ) {
                        Text("Toggle Minimap")
                    }
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = showMinimap),
                        selfPosState = selfPos,
                        selfId = null,
                        cameraYawRadState = cameraYaw,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = { showMinimap = false },
                        collapsedToPill = true,
                        restoreFocusRequester = triggerFocusRequester,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("128, 128, 25", substring = true).assertIsFocused()

        composeRule.runOnUiThread { showMinimap = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("minimap_trigger").assertIsFocused()
    }

    @Test
    fun mcpApprovalOverlayCardFocusesHeaderAndRestoresFocusOnDispose() {
        var showCard by mutableStateOf(true)
        val triggerFocusRequester = FocusRequester()
        val pending = McpPendingApproval(
            id = "req-focus-1",
            clientName = "Test Agent",
            toolName = "send_local_chat",
            toolTitle = "Send Local Chat",
            category = McpToolCategory.SOCIAL,
            argumentsSummary = """{"message":"hi"}""",
            createdAtMs = System.currentTimeMillis(),
            expiresAtMs = System.currentTimeMillis() + 60_000L,
            canApproveForSession = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    ThemedButton(
                        onClick = { showCard = true },
                        modifier = Modifier
                            .focusRequester(triggerFocusRequester)
                            .testTag("mcp_trigger"),
                    ) {
                        Text("Trigger")
                    }
                    if (showCard) {
                        McpApprovalOverlayCard(
                            pending = pending,
                            queueCount = 1,
                            onDecision = { _, _ -> showCard = false },
                            onKillSwitch = { showCard = false },
                            restoreFocusRequester = triggerFocusRequester,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Agent Action Request", ignoreCase = true).assertIsFocused()

        composeRule.runOnUiThread { showCard = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mcp_trigger").assertIsFocused()
    }
}
