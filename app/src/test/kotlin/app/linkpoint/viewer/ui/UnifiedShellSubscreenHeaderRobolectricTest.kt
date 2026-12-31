package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class UnifiedShellSubscreenHeaderRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        pack: LayoutPack,
        selected: NavDestination,
        subscreenHeader: ShellSubscreenHeader?,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = false,
        isCompactHeight = false,
        viewportWidthDp = 411.dp,
        snack = remember { SnackbarHostState() },
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
        subscreenHeader = subscreenHeader,
    )

    @Test
    fun shouldHostMoreHeaderInShellReturnsTrueForAllNavChromesWhenTopBarVisible() {
        val phonePolicy = resolveShellCompactHeightPolicy(
            isWide = false,
            isCompactHeight = false,
            windowWidthDp = 411.dp,
        )
        val wideCompactPolicy = resolveShellCompactHeightPolicy(
            isWide = true,
            isCompactHeight = true,
            windowWidthDp = 800.dp,
        )
        assertFalse(phonePolicy.mergeHeaderIntoRail)
        assertTrue(wideCompactPolicy.mergeHeaderIntoRail)

        for (chrome in NavChrome.entries) {
            assertTrue(
                "Expected shell header hosting enabled for $chrome on phone viewport",
                shouldHostMoreHeaderInShell(
                    effectiveNavChrome = chrome,
                    isDesktopShellActive = false,
                    zenMode = false,
                    compactPolicy = phonePolicy,
                ),
            )
            assertFalse(
                "Expected shell header hosting disabled for $chrome in desktop shell",
                shouldHostMoreHeaderInShell(
                    effectiveNavChrome = chrome,
                    isDesktopShellActive = true,
                    zenMode = false,
                    compactPolicy = phonePolicy,
                ),
            )
            assertFalse(
                "Expected shell header hosting disabled for $chrome in zen mode",
                shouldHostMoreHeaderInShell(
                    effectiveNavChrome = chrome,
                    isDesktopShellActive = false,
                    zenMode = true,
                    compactPolicy = phonePolicy,
                ),
            )
            assertFalse(
                "Expected shell header hosting disabled for $chrome when header merges into rail",
                shouldHostMoreHeaderInShell(
                    effectiveNavChrome = chrome,
                    isDesktopShellActive = false,
                    zenMode = false,
                    compactPolicy = wideCompactPolicy,
                ),
            )
        }
    }

    @Test
    fun shellSubscreenHeaderControllerStackPushesReplacesAndPopsInOrder() {
        val controller = ShellSubscreenHeaderController()
        assertNull(controller.activeHeader)

        val moreHeader = ShellSubscreenHeader(title = "Groups", onBack = {})
        val detailHeader = ShellSubscreenHeader(title = "Builders United", onBack = {})
        val rolesHeader = ShellSubscreenHeader(title = "Roles & Titles", onBack = {})

        controller.set("more_subscreen", moreHeader)
        assertEquals("Groups", controller.activeHeader?.title)

        controller.set("group_detail", detailHeader)
        assertEquals("Builders United", controller.activeHeader?.title)

        controller.set("groups_roles", rolesHeader)
        assertEquals("Roles & Titles", controller.activeHeader?.title)

        controller.set("groups_roles", null)
        assertEquals("Builders United", controller.activeHeader?.title)

        controller.set("group_detail", null)
        assertEquals("Groups", controller.activeHeader?.title)

        controller.set("more_subscreen", null)
        assertNull(controller.activeHeader)
    }

    @Test
    fun nonBottomDockShellsHostMoreSubscreenHeaderInSingleTopBarWithoutInlineDuplicate() {
        val chromesToVerify = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be verified", 21, chromesToVerify.size)
        val host = testHost()
        var activeChrome by mutableStateOf(chromesToVerify.first())
        var returnedTo: NavDestination? = null

        composeRule.setContent {
            val pack = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            androidx.compose.runtime.key(activeChrome) {
                val controller = remember { ShellSubscreenHeaderController() }
                val moreHeaderHostCallback: (ShellSubscreenHeader?) -> Unit = remember(controller) {
                    { header -> controller.set("more_subscreen", header) }
                }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    CompositionLocalProvider(
                        LocalShellSubscreenHeaderController provides controller,
                        LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                    ) {
                        Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = activeChrome,
                                state = makeState(
                                    pack = pack,
                                    selected = NavDestination.MORE,
                                    subscreenHeader = controller.activeHeader,
                                ),
                            ) {
                                Box(Modifier.fillMaxSize()) {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = NavDestination.WORLD,
                                        onReturnToDestination = { returnedTo = it },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        try {
            for (chrome in chromesToVerify) {
                returnedTo = null
                composeRule.runOnUiThread {
                    activeChrome = chrome
                    val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
                }
                composeRule.waitForIdle()

                composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
                val _ = composeRule.onNodeWithTag("more_back_button")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
                val _ = composeRule.onNodeWithTag("more_return_tab_chip")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)

                val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
                composeRule.waitForIdle()
                assertEquals("Return chip should route back to WORLD in $chrome", NavDestination.WORLD, returnedTo)
            }
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    @Test
    fun win95ClassicShellHostsNestedBomLayerManagerHeaderWithoutDuplicateBackButton() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC }
        val host = testHost()
        var backedOut = false

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            var showBom by remember { mutableStateOf(true) }
            LinkpointTheme(palette = Palettes.byKey("win95_classic"), layout = pack) {
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                ) {
                    Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.WIN95_CLASSIC,
                            state = makeState(
                                pack = pack,
                                selected = NavDestination.OUTFITS,
                                subscreenHeader = controller.activeHeader,
                            ),
                        ) {
                            if (showBom) {
                                BomLayerManagerTab(
                                    host = host,
                                    onBackToOutfits = {
                                        backedOut = true
                                        showBom = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("bom_back_to_outfits_button").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("bom_back_to_outfits_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Win95 shell-hosted BOM back button must invoke onBackToOutfits", backedOut)
        composeRule.onAllNodesWithTag("bom_back_to_outfits_button").assertCountEquals(0)
        // Silver menu bar remains intact beneath the Win95 titlebar
        val _ = composeRule.onNodeWithTag("win95_menu_file").assertIsDisplayed()
    }

    @Test
    fun win95ClassicShellHostsMoreSubscreenHeaderOnPortraitPreservingMenuBar() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC }
        val host = testHost()
        var returnedTo: NavDestination? = null

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            val moreHeaderHostCallback: (ShellSubscreenHeader?) -> Unit = remember(controller) {
                { header -> controller.set("more_subscreen", header) }
            }
            LinkpointTheme(palette = Palettes.byKey("win95_classic"), layout = pack) {
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                    LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                ) {
                    Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.WIN95_CLASSIC,
                            state = makeState(
                                pack = pack,
                                selected = NavDestination.MORE,
                                subscreenHeader = controller.activeHeader,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                MoreScreen(
                                    host = host,
                                    returnDestination = NavDestination.WORLD,
                                    onReturnToDestination = { returnedTo = it },
                                )
                            }
                        }
                    }
                }
            }
        }

        try {
            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("more_back_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithText("Settings & appearance", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.onAllNodesWithTag("shell_win95_compact_action_tray").assertCountEquals(0)
            composeRule.onAllNodesWithTag("shell_win95_titlebar_icon").assertCountEquals(0)
            listOf("win95_menu_file", "win95_menu_view", "win95_menu_world", "win95_menu_help").forEach { tag ->
                val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
            }

            val _ = composeRule.onNodeWithTag("more_back_button").performClick()
            composeRule.waitForIdle()
            composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(0)
            composeRule.onAllNodesWithTag("shell_win95_titlebar_icon").assertCountEquals(1)

            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Return chip should route back to WORLD in WIN95_CLASSIC portrait",
                NavDestination.WORLD,
                returnedTo,
            )
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun win95ClassicShellHostsMoreSubscreenHeaderOnTabletPreservingMenuBar() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC }
        val host = testHost()
        var returnedTo: NavDestination? = null

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            val moreHeaderHostCallback: (ShellSubscreenHeader?) -> Unit = remember(controller) {
                { header -> controller.set("more_subscreen", header) }
            }
            LinkpointTheme(palette = Palettes.byKey("win95_classic"), layout = pack) {
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                    LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.WIN95_CLASSIC,
                            state = makeState(
                                pack = pack,
                                selected = NavDestination.MORE,
                                subscreenHeader = controller.activeHeader,
                            ).copy(
                                isWide = true,
                                viewportWidthDp = 1024.dp,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                MoreScreen(
                                    host = host,
                                    returnDestination = NavDestination.WORLD,
                                    onReturnToDestination = { returnedTo = it },
                                )
                            }
                        }
                    }
                }
            }
        }

        try {
            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("more_back_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithText("Settings & appearance", useUnmergedTree = true)
                .assertIsDisplayed()
            composeRule.onAllNodesWithTag("shell_win95_compact_action_tray").assertCountEquals(0)
            composeRule.onAllNodesWithTag("shell_win95_titlebar_icon").assertCountEquals(0)
            listOf("win95_menu_file", "win95_menu_view", "win95_menu_world", "win95_menu_help").forEach { tag ->
                val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
            }

            val _ = composeRule.onNodeWithTag("more_back_button").performClick()
            composeRule.waitForIdle()
            composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(0)
            composeRule.onAllNodesWithTag("shell_win95_titlebar_icon").assertCountEquals(1)

            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("more_return_tab_chip").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Return chip should route back to WORLD in WIN95_CLASSIC tablet",
                NavDestination.WORLD,
                returnedTo,
            )
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }

    @Test
    fun nestedBomLayerManagerRegistersHeaderInShellTopBarWithoutDuplicateBackButton() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.M3_EXPRESSIVE }
        val host = testHost()
        var backedOut = false

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            var showBom by remember { mutableStateOf(true) }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                ) {
                    Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.M3_EXPRESSIVE,
                            state = makeState(
                                pack = pack,
                                selected = NavDestination.OUTFITS,
                                subscreenHeader = controller.activeHeader,
                            ),
                        ) {
                            if (showBom) {
                                BomLayerManagerTab(
                                    host = host,
                                    onBackToOutfits = {
                                        backedOut = true
                                        showBom = false
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("bom_back_to_outfits_button").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("bom_back_to_outfits_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertTrue("Shell-hosted BOM back button must invoke onBackToOutfits", backedOut)
        composeRule.onAllNodesWithTag("bom_back_to_outfits_button").assertCountEquals(0)
    }

    @Test
    fun metroShellHostsSubscreenHeaderWithPivotTypographyAndLowercaseTitle() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.TOP_PIVOT }
        val host = testHost()
        var expectedHeadlineSmallSize = TextUnit.Unspecified
        var expectedOnBackground = Color.Unspecified

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            val moreHeaderHostCallback: (ShellSubscreenHeader?) -> Unit = remember(controller) {
                { header -> controller.set("more_subscreen", header) }
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                expectedHeadlineSmallSize = MaterialTheme.typography.headlineSmall.fontSize
                expectedOnBackground = MaterialTheme.colorScheme.onBackground
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                    LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                ) {
                    Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.TOP_PIVOT,
                            state = makeState(
                                pack = pack,
                                selected = NavDestination.MORE,
                                subscreenHeader = controller.activeHeader,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                MoreScreen(
                                    host = host,
                                    returnDestination = NavDestination.WORLD,
                                    onReturnToDestination = {},
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
        }
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
        composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
        composeRule.onAllNodesWithTag("more_subscreen_title").assertCountEquals(0)

        val headingNode = composeRule.onNodeWithText("settings", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Hosted Metro subscreen title should expose heading semantics",
            headingNode.config.getOrNull(SemanticsProperties.Heading) != null,
        )
        val layouts = mutableListOf<TextLayoutResult>()
        val layoutAction = headingNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue(
            "Expected TextLayoutResult on Metro hosted subscreen heading",
            layoutAction?.invoke(layouts) == true && layouts.isNotEmpty(),
        )
        val style = layouts.first().layoutInput.style
        assertEquals(expectedHeadlineSmallSize, style.fontSize)
        assertEquals(FontWeight.Light, style.fontWeight)
        assertEquals(pack.headerLetterSpacing.sp, style.letterSpacing)
        if (style.color != Color.Unspecified) {
            assertEquals(expectedOnBackground, style.color)
        }
    }

    @Test
    fun pressShellAndInlineMoreHeadersRenderReturnToTabActionWithMinTouchTarget() {
        val host = testHost()
        var hostInShell by mutableStateOf(true)
        var returnedTo: NavDestination? = null

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            val moreHeaderHostCallback: ((ShellSubscreenHeader?) -> Unit)? = remember(controller, hostInShell) {
                if (hostInShell) {
                    { header -> controller.set("more_subscreen", header) }
                } else {
                    null
                }
            }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                    LocalMoreSubscreenHeaderHost provides moreHeaderHostCallback,
                ) {
                    Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                        if (hostInShell) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.BOTTOM_EDITORIAL,
                                state = makeState(
                                    pack = LayoutPacks.PRESS,
                                    selected = NavDestination.MORE,
                                    subscreenHeader = controller.activeHeader,
                                ),
                            ) {
                                Box(Modifier.fillMaxSize()) {
                                    MoreScreen(
                                        host = host,
                                        returnDestination = NavDestination.WORLD,
                                        onReturnToDestination = { returnedTo = it },
                                    )
                                }
                            }
                        } else {
                            MoreScreen(
                                host = host,
                                returnDestination = NavDestination.WORLD,
                                onReturnToDestination = { returnedTo = it },
                            )
                        }
                    }
                }
            }
        }

        try {
            composeRule.runOnUiThread {
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
            composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals("Press shell header return chip should route back to WORLD", NavDestination.WORLD, returnedTo)

            returnedTo = null
            composeRule.runOnUiThread {
                hostInShell = false
                val _ = host.requestAppNavigation(moreScreen = MoreScreen.SETTINGS.name)
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithTag("more_back_button").assertCountEquals(1)
            composeRule.onAllNodesWithTag("more_return_tab_chip").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("more_return_tab_chip")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals("Press inline header return chip should route back to WORLD", NavDestination.WORLD, returnedTo)
        } finally {
            host.pendingMoreNavigation.value = null
        }
    }
}
