package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_FOOTER_ACTION_ROW_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Behavioral Robolectric Compose UI tests for [SwissGridShell] wide rail and compact bottom bar.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwissGridShellComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun wideRailUsesModularSpacingTokensOnSpaciousViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
            ) {
                var selected by remember { mutableStateOf(NavDestination.WORLD) }
                val state = ShellChromeState(
                    title = "Test Region",
                    subtitle = "128, 128, 25",
                    balance = "L$ 0",
                    isWide = true,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { dest -> selected = dest },
                    // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                    // geometry suites exercise the full 12-destination rail, so pin it explicitly.
                    navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                )
                Box(Modifier.size(width = 840.dp, height = 1000.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_wordmark").assertIsDisplayed()

        val railBounds = composeRule.onNodeWithTag("shell_swiss_rail").getUnclippedBoundsInRoot()
        val wordmarkBounds = composeRule.onNodeWithTag("shell_swiss_wordmark").getUnclippedBoundsInRoot()
        val topPaddingDp = wordmarkBounds.top - railBounds.top
        assertEquals(
            "Spacious wide rail must apply 8.dp (railContentVerticalPadding) top padding above wordmark",
            8f,
            topPaddingDp.value,
            0.5f,
        )

        val tabBounds = NavDestination.ALL_ITEMS.map { dest ->
            composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
        }
        assertTrue(
            "Spacious rail tab height (${tabBounds.first().height}) must be >= 56.dp",
            tabBounds.first().height >= 55.dp,
        )
        for (i in 0 until tabBounds.lastIndex) {
            val gapDp = tabBounds[i + 1].top - tabBounds[i].bottom
            assertEquals(
                "Spacious wide rail gap between ${NavDestination.ALL_ITEMS[i].testTagKey} and " +
                    "${NavDestination.ALL_ITEMS[i + 1].testTagKey} must be 4.dp (railItemSpacing)",
                4f,
                gapDp.value,
                0.5f,
            )
        }
    }

    @Test
    fun wideRailDisplaysStackedWordmarkAboveTabsAndSupportsSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
            ) {
                var selected by remember { mutableStateOf(NavDestination.WORLD) }
                val state = ShellChromeState(
                    title = "Test Region",
                    subtitle = "128, 128, 25",
                    balance = "L$ 0",
                    isWide = true,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { dest ->
                        selected = dest
                        lastSelected = dest
                    },
                    // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                    // geometry suites exercise the full 12-destination rail, so pin it explicitly.
                    navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                )
                Box(Modifier.size(width = 840.dp, height = 680.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_wordmark").assertIsDisplayed()

        val railBounds = composeRule.onNodeWithTag("shell_swiss_rail").getUnclippedBoundsInRoot()
        val wordmarkBounds = composeRule.onNodeWithTag("shell_swiss_wordmark").getUnclippedBoundsInRoot()
        val topPaddingDp = wordmarkBounds.top - railBounds.top
        assertEquals(
            "Compressed 680.dp wide rail must retain 8.dp (railContentVerticalPadding) top padding above wordmark",
            8f,
            topPaddingDp.value,
            0.5f,
        )

        val firstTabTag = "nav_tab_${NavDestination.ALL_ITEMS[0].testTagKey}"
        val secondTabTag = "nav_tab_${NavDestination.ALL_ITEMS[1].testTagKey}"
        val firstTabBounds = composeRule.onNodeWithTag(firstTabTag).getUnclippedBoundsInRoot()
        val secondTabBounds = composeRule.onNodeWithTag(secondTabTag).getUnclippedBoundsInRoot()
        assertTrue(
            "Stacked LINK / POINT wordmark (${wordmarkBounds.bottom}) must appear above first rail tab (${firstTabBounds.top})",
            wordmarkBounds.bottom <= firstTabBounds.top,
        )
        assertTrue(
            "Rail tab height (${firstTabBounds.height}) must be >= 48.dp touch target floor",
            firstTabBounds.height >= 47.5.dp,
        )
        val compressedGapDp = secondTabBounds.top - firstTabBounds.bottom
        assertEquals(
            "Compressed 680.dp wide rail must compress inter-tab gap to 2.dp (SHELL_FIT_RAIL_MIN_GAP)",
            SHELL_FIT_RAIL_MIN_GAP.value,
            compressedGapDp.value,
            0.5f,
        )

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        composeRule.onNodeWithTag(chatTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        composeRule.onNodeWithTag(chatTabTag).assertIsSelected()
    }

    @Test
    fun compactBarPreservesTouchTargetsAndSelectionUnderLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("metro_magenta"),
                    layout = LayoutPacks.SWISS,
                ) {
                    var selected by remember { mutableStateOf(NavDestination.WORLD) }
                    val state = ShellChromeState(
                        title = "Test Region",
                        subtitle = "128, 128, 25",
                        balance = "L$ 0",
                        isWide = false,
                        snack = SnackbarHostState(),
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selected,
                        onSelectDestination = { dest ->
                            selected = dest
                            lastSelected = dest
                        },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("swiss"),
                    )
                    Box(Modifier.size(width = 400.dp, height = 700.dp)) {
                        SwissGridShell(state = state) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_bar").assertIsDisplayed()

        for (dest in NavDestination.COMPACT_ITEMS) {
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Compact tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp",
                bounds.width >= 47.dp,
            )
            assertTrue(
                "Compact tab ${dest.testTagKey} height (${bounds.height}) must be >= 52.dp",
                bounds.height >= 51.dp,
            )
        }

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        composeRule.onNodeWithTag(chatTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        composeRule.onNodeWithTag(chatTabTag).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun compactHeightWideLandscapeMergesHeaderAboveWordmarkAndKeepsInteractiveRailTabs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
            ) {
                var selected by remember { mutableStateOf(NavDestination.WORLD) }
                val state = ShellChromeState(
                    title = "Test Region",
                    subtitle = "128, 128, 25",
                    balance = "L$ 0",
                    isWide = true,
                    isCompactHeight = true,
                    viewportWidthDp = 800.dp,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { dest -> selected = dest },
                    // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                    // geometry suites exercise the full 12-destination rail, so pin it explicitly.
                    navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                )
                Box(Modifier.size(width = 800.dp, height = 360.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_rail").assertIsDisplayed()
        val mergedHeaderBounds = composeRule.onNodeWithTag("shell_compact_rail_header").getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail header height (${mergedHeaderBounds.height}) must be >= 48.dp",
            mergedHeaderBounds.height >= 47.5.dp,
        )

        val expectedLogoDescription = app.getString(R.string.shell_logo_content_description)
        composeRule
            .onNodeWithTag("shell_swiss_wordmark")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(expectedLogoDescription)
        composeRule
            .onNode(
                hasText("LINK") and hasAnyAncestor(hasTestTag("shell_swiss_wordmark")),
                useUnmergedTree = true,
            ).assertIsDisplayed()
        composeRule
            .onNode(
                hasText("POINT") and hasAnyAncestor(hasTestTag("shell_swiss_wordmark")),
                useUnmergedTree = true,
            ).assertIsDisplayed()

        val wordmarkBounds = composeRule.onNodeWithTag("shell_swiss_wordmark").getUnclippedBoundsInRoot()
        assertTrue(
            "Merged rail header (${mergedHeaderBounds.bottom}) must sit above stacked wordmark (${wordmarkBounds.top})",
            mergedHeaderBounds.bottom <= wordmarkBounds.top + 0.5.dp,
        )
        assertTrue(
            "Merged rail header height budget must exceed unmerged header height budget",
            resolveSwissGridBaseHeaderHeight(mergeHeaderIntoRail = true) >
                resolveSwissGridBaseHeaderHeight(mergeHeaderIntoRail = false),
        )
        assertEquals(104.dp, resolveSwissGridBaseHeaderHeight(mergeHeaderIntoRail = true))
        assertEquals(56.dp, resolveSwissGridBaseHeaderHeight(mergeHeaderIntoRail = false))

        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Merged rail tab ${dest.testTagKey} height (${tabBounds.height}) must stay >= 48.dp",
                tabBounds.height >= 47.5.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun compressedRailSeparatesUnreadBadgeFromLabelAndShowsActiveIndicator() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
            ) {
                var selected by remember { mutableStateOf(NavDestination.INVENTORY) }
                val state = ShellChromeState(
                    title = "Inventory",
                    subtitle = "128, 128, 25",
                    balance = "L$ 0",
                    isWide = true,
                    snack = SnackbarHostState(),
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.CHAT to 3),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { dest -> selected = dest },
                    // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                    // geometry suites exercise the full 12-destination rail, so pin it explicitly.
                    navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                )
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val chatBadgeNode = composeRule.onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true)
        chatBadgeNode.assertIsDisplayed()
        val chatLabelNode = composeRule.onNode(
            hasText("Chat") and hasAnyAncestor(hasTestTag("nav_tab_chat")),
            useUnmergedTree = true,
        )
        chatLabelNode.assertIsDisplayed()

        val badgeBounds = chatBadgeNode.getUnclippedBoundsInRoot()
        val labelBounds = chatLabelNode.getUnclippedBoundsInRoot()
        assertChatBadgeAboveLabel(badgeBounds, labelBounds, "Compressed rail at default font scale")

        composeRule.onNodeWithTag("nav_tab_indicator_${NavDestination.INVENTORY.testTagKey}", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_indicator_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)
            .assertDoesNotExist()

        composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_tab_indicator_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_indicator_${NavDestination.INVENTORY.testTagKey}", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun compressedRailSeparatesMultiDigitBadgeUnderLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("bauhaus"),
                    layout = LayoutPacks.SWISS,
                ) {
                    val state = ShellChromeState(
                        title = "Chat",
                        subtitle = "128, 128, 25",
                        balance = "L$ 0",
                        isWide = true,
                        snack = SnackbarHostState(),
                        host = app.host,
                        destinationBadges = mapOf(NavDestination.CHAT to 120),
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                        // geometry suites exercise the full 12-destination rail, so pin it explicitly.
                        navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("swiss"),
                    )
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        SwissGridShell(state = state) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        val chatBadgeNode = composeRule.onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true)
        chatBadgeNode.assertIsDisplayed()
        val chatLabelNode = composeRule.onNode(
            hasText("Chat") and hasAnyAncestor(hasTestTag("nav_tab_chat")),
            useUnmergedTree = true,
        )
        chatLabelNode.assertIsDisplayed()

        val badgeBounds = chatBadgeNode.getUnclippedBoundsInRoot()
        val labelBounds = chatLabelNode.getUnclippedBoundsInRoot()
        assertChatBadgeAboveLabel(badgeBounds, labelBounds, "Compressed rail 99+ at 1.5x font scale")
        composeRule.onNodeWithTag("nav_tab_indicator_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun railTabsExposeFullLabelSemanticsForAbbreviatedDestinationsAndPreserveBadgeClearanceAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var badges by mutableStateOf<Map<NavDestination, Int>>(emptyMap())

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("bauhaus"),
                    layout = LayoutPacks.SWISS,
                ) {
                    val state = ShellChromeState(
                        title = "Chat",
                        subtitle = "128, 128, 25",
                        balance = "L$ 0",
                        isWide = true,
                        snack = SnackbarHostState(),
                        host = app.host,
                        destinationBadges = badges,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
                        // geometry suites exercise the full 12-destination rail, so pin it explicitly.
                        navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("swiss"),
                    )
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        SwissGridShell(state = state) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(app.getString(R.string.tab_inventory)),
            inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val muteNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MUTE_LIST.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(app.getString(R.string.tab_mute_list)),
            muteNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val chatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        assertNull(chatNode.config.getOrNull(SemanticsProperties.ContentDescription))

        composeRule.runOnUiThread {
            badges = mapOf(
                NavDestination.CHAT to 3,
                NavDestination.INVENTORY to 2,
                NavDestination.MUTE_LIST to 1,
            )
        }
        composeRule.waitForIdle()

        val badgedInventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(app.getString(R.string.tab_inventory)),
            badgedInventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 2, 2),
            badgedInventoryNode.config.getOrNull(SemanticsProperties.StateDescription),
        )
        val badgedMuteNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MUTE_LIST.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(app.getString(R.string.tab_mute_list)),
            badgedMuteNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 1, 1),
            badgedMuteNode.config.getOrNull(SemanticsProperties.StateDescription),
        )
        val badgedChatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(app.getString(R.string.tab_chat)),
            badgedChatNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        assertNull(badgedChatNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(
            app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 3, 3),
            badgedChatNode.config.getOrNull(SemanticsProperties.StateDescription),
        )

        val singleDigitBadgeBounds = composeRule
            .onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val chatLabelBounds = composeRule
            .onNode(
                hasText("Chat") and hasAnyAncestor(hasTestTag("nav_tab_chat")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertChatBadgeAboveLabel(singleDigitBadgeBounds, chatLabelBounds, "Compressed rail single-digit at 1.5x font scale")

        composeRule.runOnUiThread {
            badges = mapOf(NavDestination.CHAT to 120)
        }
        composeRule.waitForIdle()

        val multiDigitBadgeBounds = composeRule
            .onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val updatedChatLabelBounds = composeRule
            .onNode(
                hasText("Chat") and hasAnyAncestor(hasTestTag("nav_tab_chat")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertChatBadgeAboveLabel(multiDigitBadgeBounds, updatedChatLabelBounds, "Compressed rail 99+ at 1.5x font scale")
    }

    @Test
    fun customNavLayoutProjectionControlsCompactBarItemsAndSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val customProjection = NavigationLayoutProjection(
            compactItems = listOf(
                NavDestination.WORLD,
                NavDestination.RADAR,
                NavDestination.OUTFITS,
                NavDestination.MORE,
            ),
            wideItems = listOf(
                NavDestination.WORLD,
                NavDestination.RADAR,
                NavDestination.OUTFITS,
                NavDestination.MORE,
            ),
        )
        var selected by mutableStateOf(NavDestination.OUTFITS)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("metro_magenta"),
                layout = LayoutPacks.SWISS,
            ) {
                val state = ShellChromeState(
                    title = "Test Region",
                    subtitle = "128, 128, 25",
                    balance = "L$ 0",
                    isWide = false,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { selected = it },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                    navLayout = customProjection,
                )
                Box(Modifier.size(width = 400.dp, height = 700.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.onNodeWithTag("nav_tab_${NavDestination.RADAR.testTagKey}").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_${NavDestination.OUTFITS.testTagKey}").assertIsDisplayed().assertIsSelected()
        composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").assertDoesNotExist()

        composeRule.runOnIdle { selected = NavDestination.FRIENDS }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_tab_${NavDestination.MORE.testTagKey}").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscapeHighContrastPreservesRailTabHeightBudgetAnd3dpIndicator() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
                highContrastOverride = true,
            ) {
                var selected by remember { mutableStateOf(NavDestination.WORLD) }
                val state = ShellChromeState(
                    title = "Test Region",
                    subtitle = "128, 128, 25",
                    balance = "L$ 0",
                    isWide = false,
                    isCompactHeight = true,
                    viewportWidthDp = 640.dp,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { dest ->
                        selected = dest
                        lastSelected = dest
                    },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                )
                Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_swiss_rail").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_swiss_wordmark").assertIsDisplayed()

        val indicatorBounds = composeRule
            .onNodeWithTag("nav_tab_indicator_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertEquals(
            "High Contrast Swiss rail active indicator width must remain 3.dp",
            3f,
            indicatorBounds.width.value,
            0.5f,
        )

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        val _ = composeRule.onNodeWithTag(chatTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        val _ = composeRule.onNodeWithTag(chatTabTag).assertIsSelected()
    }

    @Test
    fun compactPhoneHighContrastPreservesBottomBarTouchTargetsAndSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastSelected = NavDestination.WORLD

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
                highContrastOverride = true,
            ) {
                var selected by remember { mutableStateOf(NavDestination.WORLD) }
                val state = ShellChromeState(
                    title = "Test Region",
                    subtitle = "128, 128, 25",
                    balance = "L$ 0",
                    isWide = false,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { dest ->
                        selected = dest
                        lastSelected = dest
                    },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                )
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_swiss_bar").assertIsDisplayed()
        for (dest in NavDestination.COMPACT_ITEMS) {
            val bounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "High Contrast compact tab ${dest.testTagKey} width (${bounds.width}) must be >= 48.dp",
                bounds.width >= 47.dp,
            )
            assertTrue(
                "High Contrast compact tab ${dest.testTagKey} height (${bounds.height}) must be >= 52.dp",
                bounds.height >= 51.dp,
            )
        }

        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        val _ = composeRule.onNodeWithTag(chatTabTag).performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        val _ = composeRule.onNodeWithTag(chatTabTag).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactBarAt320dpScrollableModeShowsFullWidthIndicatorAndCollapsesHeader() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastSelected = NavDestination.MAP

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
            ) {
                var selected by remember { mutableStateOf(NavDestination.MAP) }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Ahern · 128,128",
                    balance = "L$ 0",
                    isWide = false,
                    isUltraCompactWidth = true,
                    viewportWidthDp = 320.dp,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { dest ->
                        selected = dest
                        lastSelected = dest
                    },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("swiss"),
                )
                Box(Modifier.size(width = 320.dp, height = 533.dp)) {
                    SwissGridShell(state = state) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_bar").assertIsDisplayed()

        // Ultra-compact 320dp width collapses header to single line (subtitle hidden).
        composeRule.onNodeWithText("Ahern").assertIsDisplayed()
        composeRule.onNodeWithText("Ahern · 128,128").assertDoesNotExist()

        // Short tab label ("Map") keeps >= 48.dp touch target and full-width 3.dp top indicator.
        val mapTabBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.MAP.testTagKey}").getUnclippedBoundsInRoot()
        val mapIndicatorBounds = composeRule
            .onNodeWithTag("nav_tab_indicator_${NavDestination.MAP.testTagKey}", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "320dp scrollable Map tab width (${mapTabBounds.width}) must be >= 48.dp",
            mapTabBounds.width >= 47.dp,
        )
        assertEquals(
            "320dp scrollable Map indicator width (${mapIndicatorBounds.width}) must match tab width (${mapTabBounds.width})",
            mapTabBounds.width.value,
            mapIndicatorBounds.width.value,
            1f,
        )
        assertEquals(
            "320dp scrollable Map indicator height must be 3.dp",
            3f,
            mapIndicatorBounds.height.value,
            0.5f,
        )
        composeRule.onNodeWithTag("nav_tab_indicator_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)
            .assertDoesNotExist()

        // Switching selection moves the indicator tag and preserves full indicator width on "Chat".
        val chatTabTag = "nav_tab_${NavDestination.CHAT.testTagKey}"
        composeRule.onNodeWithTag(chatTabTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, lastSelected)
        composeRule.onNodeWithTag(chatTabTag).assertIsSelected()

        val chatTabBounds = composeRule.onNodeWithTag(chatTabTag).getUnclippedBoundsInRoot()
        val chatIndicatorBounds = composeRule
            .onNodeWithTag("nav_tab_indicator_${NavDestination.CHAT.testTagKey}", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "320dp scrollable Chat tab width (${chatTabBounds.width}) must be >= 48.dp",
            chatTabBounds.width >= 47.dp,
        )
        assertEquals(
            "320dp scrollable Chat indicator width (${chatIndicatorBounds.width}) must match tab width (${chatTabBounds.width})",
            chatTabBounds.width.value,
            chatIndicatorBounds.width.value,
            1f,
        )
        composeRule.onNodeWithTag("nav_tab_indicator_${NavDestination.MAP.testTagKey}", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun compactBarAt150PercentFontScaleShowsFullWidthIndicatorAndCollapsesHeader() {
        assertScrollableCompactIndicatorAndCollapsedHeaderAtFontScale(
            fontScale = 1.5f,
            initialDestination = NavDestination.WORLD,
            nextDestination = NavDestination.CHAT,
        )
    }

    @Test
    fun compactBarAt200PercentFontScaleShowsFullWidthIndicatorAndCollapsesHeader() {
        assertScrollableCompactIndicatorAndCollapsedHeaderAtFontScale(
            fontScale = 2.0f,
            initialDestination = NavDestination.MORE,
            nextDestination = NavDestination.WORLD,
        )
    }

    private fun assertScrollableCompactIndicatorAndCollapsedHeaderAtFontScale(
        fontScale: Float,
        initialDestination: NavDestination,
        nextDestination: NavDestination,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastSelected = initialDestination

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("bauhaus"),
                    layout = LayoutPacks.SWISS,
                ) {
                    var selected by remember { mutableStateOf(initialDestination) }
                    val state = ShellChromeState(
                        title = "Settings",
                        subtitle = "Ahern · 128,128",
                        balance = "L$ 0",
                        isWide = false,
                        isUltraCompactWidth = false,
                        viewportWidthDp = 360.dp,
                        snack = SnackbarHostState(),
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selected,
                        onSelectDestination = { dest ->
                            selected = dest
                            lastSelected = dest
                        },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("swiss"),
                    )
                    Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                        SwissGridShell(state = state) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        composeRule.onNodeWithTag("shell_swiss_root").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_swiss_bar").assertIsDisplayed()

        // Font scale >= 1.5x collapses header to single line (subtitle hidden).
        composeRule.onNodeWithText("Settings").assertIsDisplayed()
        composeRule.onNodeWithText("Ahern · 128,128").assertDoesNotExist()

        val initialTabBounds = composeRule
            .onNodeWithTag("nav_tab_${initialDestination.testTagKey}")
            .getUnclippedBoundsInRoot()
        val initialIndicatorBounds = composeRule
            .onNodeWithTag("nav_tab_indicator_${initialDestination.testTagKey}", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Font scale ${fontScale}x active indicator width (${initialIndicatorBounds.width}) must be >= 48.dp",
            initialIndicatorBounds.width >= 47.dp,
        )
        assertEquals(
            "Font scale ${fontScale}x active indicator width (${initialIndicatorBounds.width}) must match tab width (${initialTabBounds.width})",
            initialTabBounds.width.value,
            initialIndicatorBounds.width.value,
            1f,
        )
        assertEquals(
            "Font scale ${fontScale}x active indicator height must be 3.dp",
            3f,
            initialIndicatorBounds.height.value,
            0.5f,
        )
        composeRule.onNodeWithTag("nav_tab_indicator_${nextDestination.testTagKey}", useUnmergedTree = true)
            .assertDoesNotExist()

        val nextTabTag = "nav_tab_${nextDestination.testTagKey}"
        composeRule.onNodeWithTag(nextTabTag).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(nextDestination, lastSelected)
        composeRule.onNodeWithTag(nextTabTag).assertIsSelected()

        val nextTabBounds = composeRule.onNodeWithTag(nextTabTag).getUnclippedBoundsInRoot()
        val nextIndicatorBounds = composeRule
            .onNodeWithTag("nav_tab_indicator_${nextDestination.testTagKey}", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Font scale ${fontScale}x newly selected indicator width (${nextIndicatorBounds.width}) must be >= 48.dp",
            nextIndicatorBounds.width >= 47.dp,
        )
        assertEquals(
            "Font scale ${fontScale}x newly selected indicator width (${nextIndicatorBounds.width}) must match tab width (${nextTabBounds.width})",
            nextTabBounds.width.value,
            nextIndicatorBounds.width.value,
            1f,
        )
        composeRule.onNodeWithTag("nav_tab_indicator_${initialDestination.testTagKey}", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    private fun assertChatBadgeAboveLabel(
        badgeBounds: DpRect,
        labelBounds: DpRect,
        context: String,
    ) {
        val iconBounds = composeRule
            .onNodeWithTag("nav_tab_icon_chat", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val tabBounds = composeRule
            .onNodeWithTag("nav_tab_chat", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        assertSwissRailBadgeGeometry(badgeBounds, iconBounds, labelBounds, tabBounds, context)
    }

    @Test
    fun swissToolPanel_alignsHeaderAndBodyStartEdgesOn16dpGrid() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = LayoutPacks.SWISS,
            ) {
                Box(Modifier.size(width = 360.dp, height = 320.dp)) {
                    ThemedToolPanel(
                        title = "Swiss Grid Viewport",
                        subtitle = "Ahern · 128, 128, 25",
                        onClose = {},
                    ) {
                        Text(
                            text = "Body copy on modular grid",
                            modifier = Modifier.testTag("swiss_panel_body_text"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithText("Swiss Grid Viewport").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("swiss_panel_body_text").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(
            "Swiss ThemedToolPanel header start (${titleBounds.left}) must align with body start (${bodyBounds.left})",
            bodyBounds.left.value,
            titleBounds.left.value,
            0.5f,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun swissBottomSheet_alignsHeaderAndBodyStartEdgesOn16dpGrid() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { !it.light },
                layout = LayoutPacks.SWISS,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Region Telemetry",
                    subtitle = "Ahern · 0.dp Flat Sheet",
                    sheetState = sheetState,
                ) {
                    Text(
                        text = "Simulator dilation: 1.00",
                        modifier = Modifier.testTag("swiss_sheet_body_text"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithText("Region Telemetry").assertIsDisplayed().getUnclippedBoundsInRoot()
        val subtitleBounds = composeRule.onNodeWithText("Ahern · 0.dp Flat Sheet").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("swiss_sheet_body_text").assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(
            "Swiss ThemedBottomSheet header subtitle start (${subtitleBounds.left}) must align with body start (${bodyBounds.left})",
            bodyBounds.left.value,
            subtitleBounds.left.value,
            0.5f,
        )
        assertEquals(
            "Swiss ThemedBottomSheet focusable header title start (${titleBounds.left}) must preserve focus-ring bleed compensation from 16.dp",
            (bodyBounds.left - AccessibleControlsDefaults.FOCUSABLE_HEADER_HORIZONTAL_PADDING).value,
            titleBounds.left.value,
            0.5f,
        )
    }

    @Test
    fun swissDialogs_alignHeaderBodyAndFooterOn16dpGridWithHairlineRuleAndTransparentFooter() {
        var renderAlertDialog by mutableStateOf(false)
        var includeButtons by mutableStateOf(true)
        var activePack by mutableStateOf(LayoutPacks.SWISS)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = activePack,
            ) {
                if (renderAlertDialog) {
                    ThemedAlertDialog(
                        onDismissRequest = {},
                        title = { Text("Parcel Permissions") },
                        text = { Text("Allow group members to rez objects.") },
                        dismissButton = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.PRIMARY,
                                modifier = Modifier.testTag("swiss_dialog_apply_btn"),
                            ) {
                                Text("Apply")
                            }
                        },
                    )
                } else {
                    ThemedDialog(
                        onDismissRequest = {},
                        title = "Parcel Permissions",
                        subtitle = "Ahern Welcome Plaza · 0.dp Flat Modal",
                        dismissButton = if (includeButtons) {
                            {
                                ThemedButton(
                                    onClick = {},
                                    variant = ThemedButtonVariant.OUTLINED,
                                ) {
                                    Text("Cancel")
                                }
                            }
                        } else {
                            null
                        },
                        confirmButton = if (includeButtons) {
                            {
                                ThemedButton(
                                    onClick = {},
                                    variant = ThemedButtonVariant.PRIMARY,
                                    modifier = Modifier.testTag("swiss_dialog_apply_btn"),
                                ) {
                                    Text("Apply")
                                }
                            }
                        } else {
                            null
                        },
                    ) {
                        Text(
                            text = "Allow group members to rez objects and run scripts on this parcel.",
                            modifier = Modifier.testTag("swiss_dialog_body_text"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Action-bearing Swiss ThemedDialog: 16.dp header/body/footer alignment, 1.dp hairline divider, transparent footer.
        val titleBounds = composeRule.onNodeWithText("Parcel Permissions").assertIsDisplayed().getUnclippedBoundsInRoot()
        val subtitleBounds = composeRule.onNodeWithText("Ahern Welcome Plaza · 0.dp Flat Modal").assertIsDisplayed().getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("swiss_dialog_body_text").assertIsDisplayed().getUnclippedBoundsInRoot()
        val applyBounds = composeRule.onNodeWithTag("swiss_dialog_apply_btn").assertIsDisplayed().getUnclippedBoundsInRoot()
        val footerRowBounds = composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(
            "Swiss ThemedDialog header subtitle start (${subtitleBounds.left}) must align with body start (${bodyBounds.left})",
            bodyBounds.left.value,
            subtitleBounds.left.value,
            0.5f,
        )
        assertEquals(
            "Swiss ThemedDialog focusable header title start (${titleBounds.left}) must preserve focus-ring bleed compensation from 16.dp",
            (bodyBounds.left - AccessibleControlsDefaults.FOCUSABLE_HEADER_HORIZONTAL_PADDING).value,
            titleBounds.left.value,
            0.5f,
        )
        assertEquals(
            "Swiss ThemedDialog footer trailing inset (${footerRowBounds.right - applyBounds.right}) must be 16.dp",
            16f,
            (footerRowBounds.right - applyBounds.right).value,
            0.5f,
        )

        val dividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Swiss ThemedDialog footer divider must have >= 1.dp thickness, got ${dividerBounds.height}",
            dividerBounds.height >= 1.dp,
        )
        composeRule.onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()

        val footerNode = composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).fetchSemanticsNode()
        val footerBackgrounds = extractSwissNodeBackgroundColors(footerNode.layoutInfo)
        assertTrue(
            "Swiss ThemedDialog footer must be flat transparent with zero surfaceDim tint, got $footerBackgrounds",
            footerBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )

        // Action-bearing Swiss ThemedAlertDialog delegates to the same hairline divider and flat transparent footer.
        renderAlertDialog = true
        composeRule.waitForIdle()
        val alertDividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Swiss ThemedAlertDialog footer divider must have >= 1.dp thickness, got ${alertDividerBounds.height}",
            alertDividerBounds.height >= 1.dp,
        )
        val alertFooterNode = composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).fetchSemanticsNode()
        val alertFooterBackgrounds = extractSwissNodeBackgroundColors(alertFooterNode.layoutInfo)
        assertTrue(
            "Swiss ThemedAlertDialog footer must be flat transparent, got $alertFooterBackgrounds",
            alertFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )

        // Buttonless Swiss ThemedDialog omits the footer divider and action row.
        renderAlertDialog = false
        includeButtons = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertDoesNotExist()

        // Art Deco (RULE_RAIL) shares CardStyle.RULE with Swiss but uses its own gilded Art Deco footer rule over a transparent footer.
        includeButtons = true
        activePack = LayoutPacks.RULE_RAIL
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_BRUTALIST_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_EDITORIAL_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_ART_DECO_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        val artDecoFooterNode = composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertIsDisplayed().fetchSemanticsNode()
        val artDecoFooterBackgrounds = extractSwissNodeBackgroundColors(artDecoFooterNode.layoutInfo)
        assertTrue(
            "Art Deco dialog footer must be transparent with zero surfaceDim tint, got $artDecoFooterBackgrounds",
            artDecoFooterBackgrounds.none { it != Color.Transparent && it.alpha > 0f },
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscapeHeaderButtonsKeepVerticalClearanceAboveBottomRule() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var highContrast by mutableStateOf(false)
        var fontScale by mutableStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("bauhaus"),
                    layout = LayoutPacks.SWISS,
                    highContrastOverride = highContrast,
                ) {
                    val state = ShellChromeState(
                        title = "Chat",
                        subtitle = "Ahern · 128,128",
                        balance = "L$ 0",
                        isWide = false,
                        isCompactHeight = true,
                        viewportWidthDp = 640.dp,
                        snack = SnackbarHostState(),
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        packGeometry = LpLayoutModel.geometryFor("swiss"),
                    )
                    Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                        SwissGridShell(state = state) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        fun assertHeaderButtonClearance(
            expectedRuleDp: Float,
            label: String,
        ) {
            composeRule.waitForIdle()
            val topBarBounds = composeRule
                .onNodeWithTag(SHELL_TOP_BAR_FRAME_TEST_TAG)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val soundButtonBounds = composeRule
                .onNodeWithTag("topbar_sound_button")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "$label: header action button height (${soundButtonBounds.height}) must stay >= 48.dp",
                soundButtonBounds.height >= 47.5.dp,
            )
            val topClearanceDp = (soundButtonBounds.top - topBarBounds.top).value
            val bottomClearanceDp = (topBarBounds.bottom - soundButtonBounds.bottom).value
            assertTrue(
                "$label: header action button must have >= 2.dp top clearance (got $topClearanceDp.dp)",
                topClearanceDp >= 1.5f,
            )
            assertTrue(
                "$label: header action button must stay clear of bottom ${expectedRuleDp}dp rule " +
                    "(expected >= ${2f + expectedRuleDp}.dp clearance to topBar bottom, got $bottomClearanceDp.dp)",
                bottomClearanceDp >= (2f + expectedRuleDp) - 0.5f,
            )
        }

        assertHeaderButtonClearance(expectedRuleDp = 1f, label = "Standard 1.0x")

        highContrast = true
        assertHeaderButtonClearance(expectedRuleDp = 2f, label = "High Contrast 1.0x")

        fontScale = 1.5f
        assertHeaderButtonClearance(expectedRuleDp = 2f, label = "High Contrast 1.5x")
    }

    @Test
    fun swissToolPanelSuppressOuterBorderAndDetailSidePaneAvoidDuplicateBorders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePack by mutableStateOf(LayoutPacks.SWISS)
        var suppressBorder by mutableStateOf(false)
        var renderSidePane by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("bauhaus"),
                layout = activePack,
            ) {
                Box(Modifier.size(width = 360.dp, height = 400.dp)) {
                    if (renderSidePane) {
                        NonWorldDetailSidePane(
                            host = app.host,
                            destination = NavDestination.CHAT,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        ThemedToolPanel(
                            title = "Thread Context",
                            subtitle = "Ahern",
                            suppressOuterBorder = suppressBorder,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Text("Context body")
                        }
                    }
                }
            }
        }

        fun collectDirectPaneSurfaceBorders(): List<ObservedBorder> {
            val paneNode = composeRule
                .onNodeWithTag("hinge_safe_tool_panel_pane", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val surfaceNode = paneNode.children.firstOrNull()
            return paneNode.observedBorders() + surfaceNode?.observedBorders().orEmpty()
        }

        composeRule.waitForIdle()
        assertTrue(
            "Default Swiss ThemedToolPanel must render its outer border",
            collectDirectPaneSurfaceBorders().isNotEmpty(),
        )

        suppressBorder = true
        composeRule.waitForIdle()
        assertTrue(
            "Swiss ThemedToolPanel with suppressOuterBorder = true must omit its outer border",
            collectDirectPaneSurfaceBorders().isEmpty(),
        )

        renderSidePane = true
        composeRule.waitForIdle()
        assertTrue(
            "Swiss NonWorldDetailSidePane must suppress its ThemedToolPanel outer border to avoid double split hairlines",
            collectDirectPaneSurfaceBorders().isEmpty(),
        )

        activePack = LayoutPacks.BRUTALIST
        composeRule.waitForIdle()
        assertTrue(
            "Non-Swiss NonWorldDetailSidePane must keep its ThemedToolPanel outer border",
            collectDirectPaneSurfaceBorders().isNotEmpty(),
        )
    }

    private fun extractSwissNodeBackgroundColors(layoutInfo: LayoutInfo): List<Color> = layoutInfo.getModifierInfo().mapNotNull { info ->
        val modifier = info.modifier
        if (modifier.javaClass.simpleName != "BackgroundElement") return@mapNotNull null
        val colorField = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .mapNotNull { cls -> runCatching { cls.getDeclaredField("color") }.getOrNull() }
            .firstOrNull()
        colorField?.let { field ->
            field.isAccessible = true
            when (val raw = field.get(modifier)) {
                is Color -> raw
                is Long -> Color(raw.toULong())
                else -> null
            }
        }
    }
}

private fun assertSwissRailBadgeGeometry(
    badge: DpRect,
    icon: DpRect,
    label: DpRect,
    tab: DpRect,
    context: String,
) {
    fun DpRect.containsBounds(child: DpRect): Boolean = child.left >= left && child.right <= right && child.top >= top && child.bottom <= bottom

    // ShellVerticalRailItemColumn offsets badged icons horizontally within their tab.
    assertTrue("$context: badge ($badge) must stay within tab ($tab)", tab.containsBounds(badge))
    assertTrue("$context: badge must share the icon row", badge.top >= icon.top && badge.bottom <= icon.bottom)
    assertTrue("$context: icon ($icon) must stay within tab ($tab)", tab.containsBounds(icon))
    assertTrue("$context: label ($label) must stay within tab ($tab)", tab.containsBounds(label))
    assertTrue("$context: icon ($icon) must sit above label ($label)", icon.bottom <= label.top)
    assertTrue("$context: badge ($badge) must not overlap label ($label)", badge.bottom <= label.top)
}
