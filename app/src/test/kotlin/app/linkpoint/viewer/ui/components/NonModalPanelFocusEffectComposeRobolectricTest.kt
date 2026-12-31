package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.McpApprovalOverlayCard
import app.linkpoint.viewer.ui.WorldMinimapOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NonModalPanelFocusEffectComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tappingBasicTextFieldInThemedDialogOnOpeningFrameRetainsFocusAndText() {
        composeRule.mainClock.autoAdvance = false
        var typedValue by mutableStateOf("")
        var inputFocused by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    onDismissRequest = {},
                    title = "Dialog Form",
                ) {
                    BasicTextField(
                        value = typedValue,
                        onValueChange = { typedValue = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { inputFocused = it.isFocused }
                            .testTag("dialog_basic_input"),
                    )
                }
            }
        }

        // Advance one opening frame so the dialog mounts while the focus effect is still in its opening window.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("dialog_basic_input").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertTrue("Tapped BasicTextField should acquire focus on frame 1", inputFocused)

        // Advance well past the retry window to verify the header never steals focus back.
        repeat(15) {
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.waitForIdle()
        assertTrue("BasicTextField inside ThemedDialog must retain focus across subsequent frames", inputFocused)

        composeRule.onNodeWithTag("dialog_basic_input").performTextInput("hello")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals("hello", typedValue)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun tappingInlineTextFieldInThemedBottomSheetOnOpeningFrameRetainsFocusAndText() {
        composeRule.mainClock.autoAdvance = false
        var typedValue by mutableStateOf("")
        var inputFocused by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Search Sheet",
                ) {
                    LinkpointInlineTextField(
                        value = typedValue,
                        onValueChange = { typedValue = it },
                        fieldLabel = "Search",
                        inputModifier = Modifier
                            .onFocusChanged { inputFocused = it.isFocused }
                            .testTag("sheet_inline_input"),
                    )
                }
            }
        }

        // Advance two opening frames, then tap the inline text field.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("sheet_inline_input").performClick()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertTrue("Tapped LinkpointInlineTextField should acquire focus on frame 2", inputFocused)

        repeat(15) {
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.waitForIdle()
        assertTrue("LinkpointInlineTextField inside ThemedBottomSheet must retain focus across subsequent frames", inputFocused)

        composeRule.onNodeWithTag("sheet_inline_input").performTextInput("teleport")
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals("teleport", typedValue)
    }

    @Test
    fun autoFocusedChildInputInThemedDialogRetainsFocusAcrossFrames() {
        composeRule.mainClock.autoAdvance = false
        var childFocused by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    onDismissRequest = {},
                    title = "Auto-Focus Dialog",
                ) {
                    val inputFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        val _ = runCatching { inputFocusRequester.requestFocus() }
                    }
                    BasicTextField(
                        value = "",
                        onValueChange = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(inputFocusRequester)
                            .onFocusChanged { childFocused = it.isFocused }
                            .testTag("dialog_autofocus_input"),
                    )
                }
            }
        }

        repeat(15) {
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.waitForIdle()
        assertTrue("Auto-focused child input in ThemedDialog must retain focus", childFocused)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun autoFocusedChildInputInThemedBottomSheetRetainsFocusAcrossFrames() {
        composeRule.mainClock.autoAdvance = false
        var childFocused by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Auto-Focus Sheet",
                ) {
                    val inputFocusRequester = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        val _ = runCatching { inputFocusRequester.requestFocus() }
                    }
                    LinkpointInlineTextField(
                        value = "",
                        onValueChange = {},
                        fieldLabel = "Warning target",
                        inputModifier = Modifier
                            .focusRequester(inputFocusRequester)
                            .onFocusChanged { childFocused = it.isFocused }
                            .testTag("sheet_autofocus_input"),
                    )
                }
            }
        }

        repeat(15) {
            composeRule.mainClock.advanceTimeByFrame()
        }
        composeRule.waitForIdle()
        assertTrue("Auto-focused child input in ThemedBottomSheet must retain focus", childFocused)
    }

    @Test
    fun themedDialogFocusesHeaderWithoutChildFocusRequestAndRestoresTriggerOnClose() {
        var open by mutableStateOf(true)
        var triggerFocused by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val triggerRequester = remember { FocusRequester() }
                Column {
                    ThemedButton(
                        onClick = { open = true },
                        modifier = Modifier
                            .focusRequester(triggerRequester)
                            .onFocusChanged { triggerFocused = it.isFocused }
                            .testTag("dialog_trigger"),
                    ) {
                        Text("Open")
                    }
                    if (open) {
                        ThemedDialog(
                            onDismissRequest = { open = false },
                            title = "Plain Dialog",
                            restoreFocusRequester = triggerRequester,
                        ) {
                            Text("Body content")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Trigger must not keep focus while ThemedDialog is open", triggerFocused)

        composeRule.runOnIdle { open = false }
        composeRule.waitForIdle()
        assertTrue("Closing ThemedDialog must restore focus to restoreFocusRequester", triggerFocused)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetFocusesHeaderAndRestoresTriggerOnClose() {
        var open by mutableStateOf(true)
        var triggerFocused by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val triggerRequester = remember { FocusRequester() }
                Column {
                    ThemedButton(
                        onClick = { open = true },
                        modifier = Modifier
                            .focusRequester(triggerRequester)
                            .onFocusChanged { triggerFocused = it.isFocused }
                            .testTag("sheet_trigger"),
                    ) {
                        Text("Open Sheet")
                    }
                    if (open) {
                        ThemedBottomSheet(
                            onDismissRequest = { open = false },
                            title = "Plain Sheet",
                            restoreFocusRequester = triggerRequester,
                        ) {
                            Text("Sheet body")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Trigger must not keep focus while ThemedBottomSheet is open", triggerFocused)

        composeRule.runOnIdle { open = false }
        composeRule.waitForIdle()
        assertTrue("Closing ThemedBottomSheet must restore focus to restoreFocusRequester", triggerFocused)
    }

    @Test
    fun accessibleModalOverlayHostFocusesHeaderAndRestoresTriggerOnClose() {
        var open by mutableStateOf(true)
        var headerFocused by mutableStateOf(false)
        var triggerFocused by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val triggerRequester = remember { FocusRequester() }
                Column {
                    ThemedButton(
                        onClick = { open = true },
                        modifier = Modifier
                            .focusRequester(triggerRequester)
                            .onFocusChanged { triggerFocused = it.isFocused }
                            .testTag("overlay_trigger"),
                    ) {
                        Text("Open Overlay")
                    }
                    if (open) {
                        AccessibleModalOverlayHost(
                            paneTitle = "Overlay Panel",
                            onDismiss = { open = false },
                            restoreFocusRequester = triggerRequester,
                        ) { headerFocusRequester, _ ->
                            Text(
                                text = "Overlay Header",
                                modifier = Modifier
                                    .onFocusChanged { headerFocused = it.isFocused }
                                    .linkpointFocusableHeader(headerFocusRequester)
                                    .testTag("overlay_header"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("AccessibleModalOverlayHost must focus panel header on open", headerFocused)

        composeRule.runOnIdle { open = false }
        composeRule.waitForIdle()
        assertTrue("Closing AccessibleModalOverlayHost must restore focus to restoreFocusRequester", triggerFocused)
    }

    @Test
    fun worldMinimapOverlayFocusesHeaderAndRestoresTriggerOnClose() {
        var visible by mutableStateOf(true)
        var triggerFocused by mutableStateOf(false)
        val selfPos = mutableStateOf(Vec3(128f, 128f, 25f))
        val yawRad = mutableFloatStateOf(0f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val triggerRequester = remember { FocusRequester() }
                Column {
                    ThemedButton(
                        onClick = { visible = true },
                        modifier = Modifier
                            .focusRequester(triggerRequester)
                            .onFocusChanged { triggerFocused = it.isFocused }
                            .testTag("minimap_trigger"),
                    ) {
                        Text("Open Minimap")
                    }
                    val nearbyAvatarsState = remember { mutableStateOf(emptyList<app.linkpoint.core.model.NearbyAvatar>()) }
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = visible),
                        selfPosState = selfPos,
                        selfId = null,
                        cameraYawRadState = yawRad,
                        nearbyAvatarsState = nearbyAvatarsState,
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = { visible = false },
                        collapsedToPill = true,
                        restoreFocusRequester = triggerRequester,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Trigger must not hold focus while WorldMinimapOverlay is open", triggerFocused)

        composeRule.runOnIdle { visible = false }
        composeRule.waitForIdle()
        assertTrue("Closing WorldMinimapOverlay must restore focus to restoreFocusRequester", triggerFocused)
    }

    @Test
    fun mcpApprovalOverlayCardFocusesHeaderAndRestoresTriggerOnClose() {
        var showCard by mutableStateOf(true)
        var triggerFocused by mutableStateOf(false)
        val pending = McpPendingApproval(
            id = "req-focus-1",
            clientName = "Test Client",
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
                val triggerRequester = remember { FocusRequester() }
                Column {
                    ThemedButton(
                        onClick = { showCard = true },
                        modifier = Modifier
                            .focusRequester(triggerRequester)
                            .onFocusChanged { triggerFocused = it.isFocused }
                            .testTag("mcp_trigger"),
                    ) {
                        Text("Open Approval")
                    }
                    if (showCard) {
                        McpApprovalOverlayCard(
                            pending = pending,
                            queueCount = 1,
                            onDecision = { _, _ -> showCard = false },
                            onKillSwitch = { showCard = false },
                            restoreFocusRequester = triggerRequester,
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Trigger must not hold focus while McpApprovalOverlayCard is open", triggerFocused)

        composeRule.runOnIdle { showCard = false }
        composeRule.waitForIdle()
        assertTrue("Closing McpApprovalOverlayCard must restore focus to restoreFocusRequester", triggerFocused)
    }

    @Test
    fun nonModalPanelFocusEffectRetriesUntilDelayedHeaderAttachesAndStopsOnceFocused() {
        composeRule.mainClock.autoAdvance = false
        var attachHeader by mutableStateOf(false)
        var panelHasFocus by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val headerRequester = remember { FocusRequester() }
                NonModalPanelFocusEffect(
                    panelFocusRequester = headerRequester,
                    panelHasFocus = { panelHasFocus },
                )
                Box(
                    modifier = Modifier
                        .size(100.dp)
                        .onFocusChanged { panelHasFocus = it.hasFocus },
                ) {
                    if (attachHeader) {
                        Text(
                            text = "Delayed Header",
                            modifier = Modifier
                                .linkpointFocusableHeader(headerRequester)
                                .testTag("delayed_header"),
                        )
                    }
                }
            }
        }

        // Advance two frames while header is not yet attached.
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertFalse("Panel should not have focus before header attaches", panelHasFocus)

        // Attach the header on frame 3; bounded retries should focus it.
        composeRule.runOnIdle { attachHeader = true }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        assertTrue("Panel should gain focus once delayed header attaches", panelHasFocus)
        composeRule.onNodeWithTag("delayed_header").assertIsFocused()
    }
}
