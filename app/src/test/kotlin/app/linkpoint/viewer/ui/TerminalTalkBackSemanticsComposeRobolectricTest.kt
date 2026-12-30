package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AudioMuteHudChip
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.PanelChromeHeader
import app.linkpoint.viewer.ui.components.PanelSubtitlePlacement
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedTerminalBanner
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveThemedChipDisplayLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests verifying that Terminal decorative ASCII chrome
 * (`[ ... ]`, `> `, `::`) stays visually intact while exposing clean TalkBack semantics.
 */
@RunWith(RobolectricTestRunner::class)
class TerminalTalkBackSemanticsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val darkPalette by lazy { Palettes.ALL.first { !it.light } }

    @Test
    fun terminalWireframeShellHeaderExposesCleanContentDescriptionAndHeading() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    val state = ShellChromeState(
                        title = "Local Chat",
                        subtitle = "Ahern",
                        balance = "L$ 1,250",
                        isWide = false,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor(LayoutPacks.TERMINAL.key),
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = state,
                    ) {
                        Text("TERMINAL_BODY")
                    }
                }
            }
        }

        val headerNode = composeRule.onNodeWithText("[ LOCAL CHAT ]")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(headerNode.config.getOrNull(SemanticsProperties.Heading))
        assertEquals(
            listOf("Local Chat"),
            headerNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun panelChromeHeaderOverridesBracketedTitleAndPromptSubtitles() {
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                Column {
                    ThemedToolPanel(
                        title = "Inventory",
                        subtitle = "3 items",
                    ) {
                        Text("PANEL_BODY")
                    }
                    val belowStyle = panelChromeStyle(
                        pack = LocalLinkpointLayout.current,
                        accentColor = MaterialTheme.colorScheme.primary,
                        colorScheme = MaterialTheme.colorScheme,
                        typography = MaterialTheme.typography,
                    ).copy(
                        subtitlePlacement = PanelSubtitlePlacement.BELOW_HEADER,
                    )
                    PanelChromeHeader(
                        title = "Search",
                        subtitle = "12 matches",
                        style = belowStyle,
                        accentColor = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        val titleNode = composeRule.onNodeWithText("[ INVENTORY ]")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("Inventory"),
            titleNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val inlineSubtitleNode = composeRule.onNodeWithText("> 3 items")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("3 items"),
            inlineSubtitleNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val belowSubtitleNode = composeRule.onNodeWithText("> 12 matches")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("12 matches"),
            belowSubtitleNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun activeTerminalHudChipOverridesPromptPrefixAndPreservesExplicitContentDescription() {
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                Row {
                    ThemedHudChip(
                        label = "Local",
                        selected = true,
                        onClick = {},
                        modifier = Modifier.testTag("terminal_active_chip"),
                    )
                    ThemedHudChip(
                        label = "Chat",
                        selected = true,
                        role = Role.Tab,
                        onClick = {},
                        modifier = Modifier.testTag("terminal_active_tab_chip"),
                    )
                    AudioMuteHudChip(
                        muted = true,
                        onToggle = {},
                        modifier = Modifier.testTag("terminal_audio_mute_chip"),
                    )
                }
            }
        }

        val activeChipNode = composeRule.onNodeWithTag("terminal_active_chip")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("Local"),
            activeChipNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val _ = composeRule.onNodeWithText("> LOCAL").assertIsDisplayed()

        val activeTabChipNode = composeRule.onNodeWithTag("terminal_active_tab_chip")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("Chat"),
            activeTabChipNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val _ = composeRule.onNodeWithText("> CHAT").assertIsDisplayed()

        val audioMuteNode = composeRule.onNodeWithTag("terminal_audio_mute_chip")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val muteDescriptions = audioMuteNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        assertTrue(
            "AudioMuteHudChip should preserve its explicit contentDescription instead of raw label: $muteDescriptions",
            muteDescriptions.any { it.contains("audio", ignoreCase = true) },
        )
        assertTrue(
            "AudioMuteHudChip contentDescription should not contain '> ': $muteDescriptions",
            muteDescriptions.none { it.contains("> ") },
        )
    }

    @Test
    fun terminalPresetGroupHeaderStripHidesDecorativeColonsFromSemantics() {
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                PresetGroupHeaderStrip(
                    family = PaletteFamily.TERMINAL_NEON,
                    count = 4,
                    modifier = Modifier.testTag("terminal_preset_group_header"),
                )
            }
        }

        val headerNode = composeRule.onNodeWithTag("terminal_preset_group_header")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(headerNode.config.getOrNull(SemanticsProperties.Heading))
        assertTrue(
            "Merged semantics text should not include '::'",
            composeRule.onAllNodesWithText("::", substring = true, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        assertTrue(
            "Unmerged semantics tree should not expose '::'",
            composeRule.onAllNodesWithText("::", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    fun appearancePickerLivePreviewTitleOverridesBracketsInSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.TERMINAL.key)
        app.host.setPalette("ink")
        app.host.resetCustomTheme()

        composeRule.setContent {
            val paletteKey by app.host.palette.collectAsStateWithLifecycle()
            val layoutKey by app.host.layout.collectAsStateWithLifecycle()
            val customTheme by app.host.customTheme.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(layoutKey),
                customTheme = customTheme,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()

        val previewTitleNode = composeRule.onNodeWithTag("appearance_live_preview_title")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val _ = composeRule.onNodeWithText("[ TERMINAL · INK TERMINAL ]").assertExists()
        assertEquals(
            listOf("Terminal · Ink Terminal"),
            previewTitleNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun terminalFloaterWindowTitleOverridesPromptPrefixAndPreservesHeading() {
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Local Chat",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("FLOATER_BODY")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithText("> LOCAL CHAT").assertIsDisplayed()
        val titleNode = composeRule.onNodeWithTag("floater_title_chat")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(titleNode.config.getOrNull(SemanticsProperties.Heading))
        assertEquals(
            listOf("LOCAL CHAT"),
            titleNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun terminalWideRailHeaderStripsDecorativeSlashesInSemantics() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDecorativeMotionAllowed provides false,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                    val state = ShellChromeState(
                        title = "Local Chat",
                        subtitle = "Ahern",
                        balance = "L$ 1,250",
                        isWide = true,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor(LayoutPacks.TERMINAL.key),
                    )
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_TERMINAL,
                        state = state,
                    ) {
                        Text("TERMINAL_WIDE_BODY")
                    }
                }
            }
        }

        val railHeaderNode = composeRule.onNodeWithText("// NAV")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("NAV"),
            railHeaderNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun moreSubscreenInlineHeaderOverridesBracketedTitleAndPreservesHeading() {
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                MoreSubscreenInlineHeader(
                    title = "Inventory",
                    onBack = {},
                )
            }
        }

        val _ = composeRule.onNodeWithText("[ INVENTORY ]").assertIsDisplayed()
        val titleNode = composeRule.onNodeWithTag("more_subscreen_title")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(titleNode.config.getOrNull(SemanticsProperties.Heading))
        assertEquals(
            listOf("Inventory"),
            titleNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun themedTerminalBannerHidesDecorativePromptFromSemantics() {
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                ThemedTerminalBanner(
                    label = "// SYSTEM ONLINE",
                    modifier = Modifier.testTag("terminal_banner"),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("terminal_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("SYSTEM ONLINE").assertIsDisplayed()
        assertTrue(
            "Merged semantics tree should not expose decorative '>' prompt",
            composeRule.onAllNodesWithText(">", substring = true, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        assertTrue(
            "Unmerged semantics tree should not expose decorative '>' prompt",
            composeRule.onAllNodesWithText(">", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    fun activeTerminalThemedChipExposesCleanLabelAndPreservesCallerOverrides() {
        var resolvedVisualLabel = ""
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette, layout = LayoutPacks.TERMINAL) {
                resolvedVisualLabel = resolveThemedChipDisplayLabel(
                    label = "Label",
                    isActive = true,
                    look = LocalLinkpointLook.current,
                    pack = LocalLinkpointLayout.current,
                )
                Column {
                    ThemedChip(
                        label = "Label",
                        selected = true,
                        onClick = {},
                        modifier = Modifier.testTag("terminal_string_chip_active"),
                    )
                    ThemedChip(
                        label = "Label",
                        selected = true,
                        contentDescription = "Custom description",
                        onClick = {},
                        modifier = Modifier.testTag("terminal_string_chip_custom_cd"),
                    )
                    ThemedChip(
                        label = "Label",
                        selected = true,
                        accessibilityLabel = "Custom accessibility label",
                        onClick = {},
                        modifier = Modifier.testTag("terminal_string_chip_custom_a11y"),
                    )
                    ThemedChip(
                        label = "Inactive",
                        selected = false,
                        onClick = {},
                        modifier = Modifier.testTag("terminal_string_chip_inactive"),
                    )
                    ThemedChip(
                        label = "",
                        selected = true,
                        onClick = {},
                        modifier = Modifier.testTag("terminal_string_chip_blank"),
                    )
                }
            }
        }

        assertEquals("> LABEL", resolvedVisualLabel)

        val activeNode = composeRule.onNodeWithTag("terminal_string_chip_active")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("Label"),
            activeNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertNull(activeNode.config.getOrNull(SemanticsProperties.Text))

        val customCdNode = composeRule.onNodeWithTag("terminal_string_chip_custom_cd")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("Custom description"),
            customCdNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertNull(customCdNode.config.getOrNull(SemanticsProperties.Text))

        val customA11yNode = composeRule.onNodeWithTag("terminal_string_chip_custom_a11y")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals(
            listOf("Custom accessibility label"),
            customA11yNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertNull(customA11yNode.config.getOrNull(SemanticsProperties.Text))

        val inactiveNode = composeRule.onNodeWithTag("terminal_string_chip_inactive")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNull(inactiveNode.config.getOrNull(SemanticsProperties.ContentDescription))
        val _ = composeRule.onNodeWithText("INACTIVE").assertIsDisplayed()

        val blankNode = composeRule.onNodeWithTag("terminal_string_chip_blank")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNull(blankNode.config.getOrNull(SemanticsProperties.ContentDescription))

        assertTrue(
            "Merged semantics tree should not expose decorative '> ' prefix on active Terminal chips",
            composeRule.onAllNodesWithText("> ", substring = true, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        assertTrue(
            "Unmerged semantics tree should not expose decorative '> ' prefix on active Terminal chips",
            composeRule.onAllNodesWithText("> ", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }
}
