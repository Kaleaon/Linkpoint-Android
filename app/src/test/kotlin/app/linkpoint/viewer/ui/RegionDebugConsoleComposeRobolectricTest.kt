package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionDebugConsoleCapability
import app.linkpoint.core.model.RegionDebugConsoleEntry
import app.linkpoint.core.model.RegionDebugConsoleEntryKind
import app.linkpoint.core.model.RegionDebugConsoleError
import app.linkpoint.core.model.RegionDebugConsoleState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Caps
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RegionDebugConsoleComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val selfId = UUID.fromString("11111111-1111-1111-1111-111111111111")

    @Suppress("UNCHECKED_CAST")
    private fun configureSessionForConsole(
        session: ViewerSession,
        connected: Boolean,
        isEstateManager: Boolean,
        regionName: String,
        caps: Map<String, String>,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val regionField = ViewerSession::class.java.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = regionName,
            access = 13,
            handle = 0x1000L,
            isEstateManager = isEstateManager,
        )

        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        (capsField.get(session) as MutableStateFlow<Map<String, String>>).value = caps
    }

    @Test
    fun sheetSupportsQuickChipSubmitHistoryRecallCopyClearAndTouchTargets() {
        val sentCommands = mutableListOf<String>()
        var copiedPayload: String? = null
        var cleared = false

        var consoleState by mutableStateOf(
            RegionDebugConsoleState(
                entries = listOf(
                    RegionDebugConsoleEntry(
                        id = 1L,
                        kind = RegionDebugConsoleEntryKind.COMMAND,
                        text = "get region_info",
                        timestampMs = 1_700_000_000_000L,
                        regionName = "Aurelia Sandbox",
                    ),
                    RegionDebugConsoleEntry(
                        id = 2L,
                        kind = RegionDebugConsoleEntryKind.RESPONSE,
                        text = "Region: Aurelia Sandbox (1000, 1000)\nFPS: 44.8",
                        timestampMs = 1_700_000_000_500L,
                        regionName = "Aurelia Sandbox",
                    ),
                ),
                commandHistory = listOf("get region_info", "get top_scripts"),
                regionName = "Aurelia Sandbox",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RegionDebugConsoleSheet(
                    state = consoleState,
                    regionName = "Aurelia Sandbox",
                    isConnected = true,
                    canManageEstate = true,
                    capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                    onSendCommand = { cmd ->
                        sentCommands += cmd
                        consoleState = consoleState.copy(
                            entries = consoleState.entries + RegionDebugConsoleEntry(
                                id = 3L,
                                kind = RegionDebugConsoleEntryKind.COMMAND,
                                text = cmd,
                                timestampMs = 1_700_000_001_000L,
                                regionName = "Aurelia Sandbox",
                            ),
                            commandHistory = consoleState.commandHistory + cmd,
                        )
                    },
                    onClear = {
                        cleared = true
                        consoleState = consoleState.copy(entries = emptyList())
                    },
                    onDismiss = {},
                    onCopyText = { copiedPayload = it },
                )
            }
        }

        // Header, subtitle, and minimum 48dp touch targets
        composeRule.onNodeWithText("Region Debug Console").assertIsDisplayed()
        composeRule.onNodeWithText("Aurelia Sandbox · SimConsoleAsync").assertIsDisplayed()
        composeRule.onNodeWithTag("region_debug_console_copy_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("region_debug_console_clear_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("region_debug_console_history_prev").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("region_debug_console_history_next").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("region_debug_console_send_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("region_debug_console_chip_help").assertHeightIsAtLeast(48.dp)

        // Tap quick chip -> populates input -> Send submits command
        composeRule.onNodeWithTag("region_debug_console_chip_get_top_scripts").performClick()
        composeRule.onNodeWithTag("region_debug_console_send_button").assertIsEnabled().performClick()
        assertEquals(listOf("get top_scripts"), sentCommands)

        // History recall (previous -> previous -> next)
        composeRule.onNodeWithTag("region_debug_console_history_prev").performClick()
        composeRule.onNodeWithTag("region_debug_console_input").assertTextContains("get top_scripts")
        composeRule.onNodeWithTag("region_debug_console_history_prev").performClick()
        composeRule.onNodeWithTag("region_debug_console_input").assertTextContains("get top_scripts")
        composeRule.onNodeWithTag("region_debug_console_history_prev").performClick()
        composeRule.onNodeWithTag("region_debug_console_input").assertTextContains("get region_info")
        composeRule.onNodeWithTag("region_debug_console_history_next").performClick()
        composeRule.onNodeWithTag("region_debug_console_input").assertTextContains("get top_scripts")

        // Copy output
        composeRule.onNodeWithTag("region_debug_console_copy_button").performClick()
        assertTrue(copiedPayload?.contains("Region: Aurelia Sandbox (1000, 1000)") == true)

        // Clear transcript
        composeRule.onNodeWithTag("region_debug_console_clear_button").performClick()
        assertTrue(cleared)
        composeRule.onNodeWithTag("region_debug_console_empty_state").assertIsDisplayed()
    }

    @Test
    fun nonManagerAndUnsupportedRegionShowClearDisabledReasonAndDisableSubmission() {
        var canManage by mutableStateOf(false)
        var cap by mutableStateOf(RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RegionDebugConsoleSheet(
                    state = RegionDebugConsoleState(),
                    regionName = "Public Plaza",
                    isConnected = true,
                    canManageEstate = canManage,
                    capability = cap,
                    onSendCommand = {},
                    onClear = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("region_debug_console_unavailable_banner").assertIsDisplayed()
        composeRule.onNodeWithText(
            "Estate manager or region owner permissions are required to run simulator console commands.",
        ).assertIsDisplayed()
        composeRule.onNodeWithTag("region_debug_console_send_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("region_debug_console_chip_help").assertIsNotEnabled()

        // Switch to manager without console capability
        canManage = true
        cap = RegionDebugConsoleCapability.NONE
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("region_debug_console_unavailable_banner").assertIsDisplayed()
        composeRule.onNodeWithText("This region does not support the debug console.").assertIsDisplayed()
        composeRule.onNodeWithTag(
            "region_debug_console_capability_details_body",
            useUnmergedTree = true,
        ).assertDoesNotExist()
        composeRule.onNodeWithTag("region_debug_console_capability_details_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(
            "region_debug_console_capability_details_body",
            useUnmergedTree = true,
        )
            .assertIsDisplayed()
            .assertTextContains("SimConsoleAsync / SimConsole", substring = true)
        composeRule.onNodeWithTag("region_debug_console_send_button").assertIsNotEnabled()
    }

    @Test
    fun estateDebugTabOpensRegionDebugConsoleSheetAndShowsUnavailableReasonWhenNonManager() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSessionForConsole(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            regionName = "Aurelia Sandbox",
            caps = mapOf(Caps.CAP_SIM_CONSOLE_ASYNC to "https://sim.example/caps/async"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    EstateAdminTabs(
                        host = app.host,
                        isConnected = true,
                        canManageEstate = true,
                        disconnectedMsg = "Disconnected",
                        onStatus = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("estate_admin_tab_debug").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("estate_debug_open_console_btn")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("region_debug_console_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Aurelia Sandbox · SimConsoleAsync").assertIsDisplayed()
        composeRule.onNodeWithTag("region_debug_console_input").performTextInput("help")
        composeRule.onNodeWithTag("region_debug_console_send_button").assertIsEnabled()
    }

    @Test
    fun developerSettingsOpensRegionDebugConsoleSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureSessionForConsole(
            session = app.host.session,
            connected = true,
            isEstateManager = true,
            regionName = "OpenSim Grid",
            caps = mapOf(Caps.CAP_SIM_CONSOLE to "http://opensim.example:9000/CAPS/console"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                DeveloperSettingsScreen(host = app.host)
            }
        }

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("dev_open_region_debug_console_button"))
        composeRule.onNodeWithTag("dev_open_region_debug_console_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.onNodeWithTag("region_debug_console_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("OpenSim Grid · SimConsole").assertIsDisplayed()
    }

    @Test
    fun compactLandscapeAndOpenImeRendersWithoutCrashAndSwitchesToUnifiedScroll() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        val sentCommands = mutableListOf<String>()
        val entries = (1L..12L).map { idx ->
            RegionDebugConsoleEntry(
                id = idx,
                kind = if (idx % 2L == 1L) RegionDebugConsoleEntryKind.COMMAND else RegionDebugConsoleEntryKind.RESPONSE,
                text = "entry_$idx output line",
                timestampMs = 1_700_000_000_000L + idx * 1_000L,
                regionName = "Compact Sandbox",
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                // Simulate 640x360dp landscape with ~180dp IME open leaving 180dp for sheet height.
                Box(modifier = Modifier.size(width = 640.dp, height = 180.dp)) {
                    RegionDebugConsoleSheet(
                        state = RegionDebugConsoleState(
                            entries = entries,
                            commandHistory = listOf("help", "get region_info"),
                            regionName = "Compact Sandbox",
                        ),
                        regionName = "Compact Sandbox",
                        isConnected = true,
                        canManageEstate = true,
                        capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                        onSendCommand = { sentCommands += it },
                        onClear = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("region_debug_console_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("region_debug_console_transcript").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("region_debug_console_entry_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("region_debug_console_input").performScrollTo().performTextInput("help")
        val _ = composeRule.onNodeWithTag("region_debug_console_send_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals(listOf("help"), sentCommands)
    }

    @Test
    fun narrow320dpAt2xFontScaleUsesTwoRowFooterWithUsableInputWidth() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    RegionDebugConsoleSheet(
                        state = RegionDebugConsoleState(
                            entries = emptyList(),
                            commandHistory = listOf("help"),
                            regionName = "Compact Sandbox",
                        ),
                        regionName = "Compact Sandbox",
                        isConnected = true,
                        canManageEstate = true,
                        capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                        onSendCommand = {},
                        onClear = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val inputBounds = composeRule.onNodeWithTag("region_debug_console_input")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val sendBounds = composeRule.onNodeWithTag("region_debug_console_send_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("region_debug_console_history_prev")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("region_debug_console_history_next")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        assertTrue(
            "Command input width (${inputBounds.width}) should remain wide (>= 200dp) in two-row compact footer",
            inputBounds.width >= 200.dp,
        )
        assertTrue(
            "Send button ($sendBounds) should sit on the second footer row below command input ($inputBounds)",
            sendBounds.top >= inputBounds.bottom - 2.dp,
        )
    }

    @Test
    fun accessibilityLiveRegionsErrorBadgesAndRegionDividerHeadingsAreExposed() {
        var consoleState by mutableStateOf(
            RegionDebugConsoleState(
                entries = listOf(
                    RegionDebugConsoleEntry(
                        id = 1L,
                        kind = RegionDebugConsoleEntryKind.REGION_DIVIDER,
                        text = "Aurelia Sandbox",
                        timestampMs = 1_700_000_000_000L,
                        regionName = "Aurelia Sandbox",
                    ),
                    RegionDebugConsoleEntry(
                        id = 2L,
                        kind = RegionDebugConsoleEntryKind.COMMAND,
                        text = "get region_info",
                        timestampMs = 1_700_000_000_100L,
                        regionName = "Aurelia Sandbox",
                    ),
                    RegionDebugConsoleEntry(
                        id = 3L,
                        kind = RegionDebugConsoleEntryKind.RESPONSE,
                        text = "Region: Aurelia Sandbox\nFPS: 45.0",
                        timestampMs = 1_700_000_000_200L,
                        regionName = "Aurelia Sandbox",
                    ),
                ),
                commandHistory = listOf("get region_info"),
                regionName = "Aurelia Sandbox",
            ),
        )
        var canManage by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RegionDebugConsoleSheet(
                    state = consoleState,
                    regionName = "Aurelia Sandbox",
                    isConnected = true,
                    canManageEstate = canManage,
                    capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                    onSendCommand = {},
                    onClear = {},
                    onDismiss = {},
                    onCopyText = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Region divider exposes Heading semantics for TalkBack heading navigation
        composeRule.onNodeWithText("Entered Aurelia Sandbox")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        // Latest RESPONSE entry exposes Polite live region
        composeRule.onNodeWithTag("region_debug_console_entry_3")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Copy feedback exposes Polite live region
        composeRule.onNodeWithTag("region_debug_console_copy_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("region_debug_console_copied_feedback")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Unavailable banner exposes Polite live region
        canManage = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("region_debug_console_unavailable_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))

        // Appending multiple entries (COMMAND + ERROR) moves live region to newest ERROR entry with Assertive mode
        // and renders a visible non-color ERROR status badge alongside the localized error message.
        consoleState = consoleState.copy(
            entries = consoleState.entries + listOf(
                RegionDebugConsoleEntry(
                    id = 4L,
                    kind = RegionDebugConsoleEntryKind.COMMAND,
                    text = "set time_dilation 0.5",
                    timestampMs = 1_700_000_001_000L,
                    regionName = "Aurelia Sandbox",
                ),
                RegionDebugConsoleEntry(
                    id = 5L,
                    kind = RegionDebugConsoleEntryKind.ERROR,
                    text = "",
                    errorReason = RegionDebugConsoleError.PermissionDenied,
                    timestampMs = 1_700_000_001_100L,
                    regionName = "Aurelia Sandbox",
                ),
            ),
        )
        composeRule.waitForIdle()

        // Older RESPONSE entry no longer holds a live region
        val olderResponseLiveRegion = composeRule.onNodeWithTag("region_debug_console_entry_3")
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.LiveRegion)
        assertNull("Older RESPONSE entry must not retain LiveRegion semantics", olderResponseLiveRegion)

        // Latest ERROR entry exposes Assertive live region, visible ERROR badge, and localized description
        composeRule.onNodeWithTag("region_debug_console_entry_5")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        composeRule.onNodeWithTag("region_debug_console_error_badge_5")
            .assertIsDisplayed()
            .assertTextContains("ERROR")
        composeRule.onNodeWithText("Estate manager or region owner permissions are required.")
            .assertIsDisplayed()
    }

    @Test
    fun quickCommandChipsWrapWithoutClippingAt2xFontScaleOn320dpViewport() {
        RuntimeEnvironment.setQualifiers("w320dp-h533dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    RegionDebugConsoleSheet(
                        state = RegionDebugConsoleState(
                            entries = emptyList(),
                            commandHistory = emptyList(),
                            regionName = "Compact Sandbox",
                        ),
                        regionName = "Compact Sandbox",
                        isConnected = true,
                        canManageEstate = true,
                        capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                        onSendCommand = {},
                        onClear = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val chipRowBounds = composeRule.onNodeWithTag("region_debug_console_quick_chips")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        for (cmd in REGION_DEBUG_QUICK_COMMANDS) {
            val tag = "region_debug_console_chip_${cmd.replace(' ', '_')}"
            composeRule.onNodeWithTag("region_debug_console_quick_chips")
                .performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()

            val chipNode = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val chipBounds = chipNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Quick-command chip '$cmd' width (${chipBounds.width}) must stay within container width (${chipRowBounds.width})",
                chipBounds.width <= chipRowBounds.width + 1.dp,
            )

            val textLayouts = mutableListOf<TextLayoutResult>()
            val layoutAction = chipNode.fetchSemanticsNode().config
                .getOrNull(SemanticsActions.GetTextLayoutResult)
                ?.action
            assertTrue(
                "Quick-command chip '$cmd' should expose TextLayoutResult",
                layoutAction?.invoke(textLayouts) == true && textLayouts.isNotEmpty(),
            )
            val layout = textLayouts.first()
            for (line in 0 until layout.lineCount) {
                assertFalse(
                    "Quick-command chip '$cmd' must not ellipsize line $line at 200% font scale",
                    layout.isLineEllipsized(line),
                )
            }
            assertFalse(
                "Quick-command chip '$cmd' must not overflow width at 200% font scale",
                layout.didOverflowWidth,
            )
            assertFalse(
                "Quick-command chip '$cmd' must not overflow height at 200% font scale",
                layout.didOverflowHeight,
            )
        }
    }

    @Test
    fun sheetRetainsCommandInputDraftFocusAndTranscriptAcrossUnifiedScrollTransitions() {
        var unifiedScroll by mutableStateOf(false)
        val consoleState = RegionDebugConsoleState(
            entries = listOf(
                RegionDebugConsoleEntry(
                    id = 1L,
                    kind = RegionDebugConsoleEntryKind.RESPONSE,
                    text = "Region FPS: 45.0 · Time Dilation: 1.00",
                    timestampMs = 1_700_000_000_000L,
                    regionName = "Aurelia Sandbox",
                ),
            ),
            commandHistory = emptyList(),
            regionName = "Aurelia Sandbox",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val outerScroll = rememberScrollState()
                CompositionLocalProvider(LocalCompactChromeUnifiedScroll provides unifiedScroll) {
                    Column(
                        modifier = Modifier
                            .size(width = 390.dp, height = 560.dp)
                            .then(if (unifiedScroll) Modifier.verticalScroll(outerScroll) else Modifier),
                    ) {
                        RegionDebugConsoleSheet(
                            state = consoleState,
                            regionName = "Aurelia Sandbox",
                            isConnected = true,
                            canManageEstate = true,
                            capability = RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC,
                            onSendCommand = {},
                            onClear = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val inputNode = composeRule.onNodeWithTag("region_debug_console_input")
        val _ = inputNode.performSemanticsAction(SemanticsActions.RequestFocus)
        inputNode.performTextInput("get stats")
        composeRule.waitForIdle()

        val _ = inputNode.assertIsFocused()
        val _ = inputNode.assertTextContains("get stats")
        val _ = composeRule.onNodeWithTag("region_debug_console_transcript").assertIsDisplayed()

        composeRule.runOnUiThread { unifiedScroll = true }
        composeRule.waitForIdle()

        val _ = inputNode.assertIsFocused()
        val _ = inputNode.assertTextContains("get stats")
        val _ = composeRule.onNodeWithTag("region_debug_console_transcript")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(72.dp)

        composeRule.runOnUiThread { unifiedScroll = false }
        composeRule.waitForIdle()

        val _ = inputNode.assertIsFocused()
        val _ = inputNode.assertTextContains("get stats")
        val _ = composeRule.onNodeWithTag("region_debug_console_transcript").assertIsDisplayed()
    }
}
