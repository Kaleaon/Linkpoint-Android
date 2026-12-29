package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.test.performClick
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose UI tests for [SwissGridShell] wide rail and compact bottom bar.
 */
@RunWith(RobolectricTestRunner::class)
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
            listOf(
                app.getString(R.string.tab_inventory),
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 2, 2),
            ),
            badgedInventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val badgedMuteNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.MUTE_LIST.testTagKey}").fetchSemanticsNode()
        assertEquals(
            listOf(
                app.getString(R.string.tab_mute_list),
                app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 1, 1),
            ),
            badgedMuteNode.config.getOrNull(SemanticsProperties.ContentDescription),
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
