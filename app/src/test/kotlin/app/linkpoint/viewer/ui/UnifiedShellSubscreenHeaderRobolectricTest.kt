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
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ExternalPresentationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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

    @Test
    fun activeImThreadLiftsHeaderIntoShellTopBarAndClearsOnBack() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.M3_EXPRESSIVE }
        val host = testHost()
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        val previousContactSets = host.contactSetState.value
        var observedController: ShellSubscreenHeaderController? = null

        try {
            host.contactSetState.value = ContactSetState(
                notes = mapOf(peerId.toString() to "Builder · Mainland Parcel"),
            )
            host.chatNavigationState.clearAll()
            host.chatNavigationState.openImPeer(peerId, "Aria Vance")
            host.imTarget.value = null
            host.groupTarget.value = null
            host.conferenceTarget.value = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

            composeRule.setContent {
                val controller = remember { ShellSubscreenHeaderController() }
                observedController = controller
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    CompositionLocalProvider(
                        LocalShellSubscreenHeaderController provides controller,
                        LocalInSplitCockpitPane provides false,
                    ) {
                        Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.M3_EXPRESSIVE,
                                state = makeState(
                                    pack = pack,
                                    selected = NavDestination.CHAT,
                                    subscreenHeader = controller.activeHeader,
                                ),
                            ) {
                                ChatScreen(host = host)
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals("Aria Vance", observedController?.activeHeader?.title)
            assertEquals("Builder · Mainland Parcel", observedController?.activeHeader?.subtitle)
            composeRule.onAllNodesWithTag("im_thread_header").assertCountEquals(0)
            val _ = composeRule.onNodeWithTag("im_header_back_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("im_search_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("im_header_more_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("im_header_more_menu").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("im_open_profile_button").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("im_header_back_button").performClick()
            composeRule.waitForIdle()

            assertNull(host.chatNavigationState.state.value.activeImPeer)
            assertNull(observedController?.activeHeader)
        } finally {
            host.contactSetState.value = previousContactSets
            host.chatNavigationState.clearAll()
        }
    }

    @Test
    fun activeGroupChatThreadLiftsHeaderIntoShellTopBarAndClearsOnBack() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.M3_EXPRESSIVE }
        val host = testHost()
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000102")
        var observedController: ShellSubscreenHeaderController? = null

        try {
            host.chatNavigationState.clearAll()
            host.chatNavigationState.openGroup(groupId, "Alpha Builders")
            host.imTarget.value = null
            host.groupTarget.value = null
            host.conferenceTarget.value = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

            composeRule.setContent {
                val controller = remember { ShellSubscreenHeaderController() }
                observedController = controller
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    CompositionLocalProvider(
                        LocalShellSubscreenHeaderController provides controller,
                        LocalInSplitCockpitPane provides false,
                    ) {
                        Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.M3_EXPRESSIVE,
                                state = makeState(
                                    pack = pack,
                                    selected = NavDestination.CHAT,
                                    subscreenHeader = controller.activeHeader,
                                ),
                            ) {
                                ChatScreen(host = host)
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            assertEquals("Alpha Builders", observedController?.activeHeader?.title)
            assertTrue(
                "Expected group chat status subtitle in shell header",
                !observedController?.activeHeader?.subtitle.isNullOrBlank(),
            )
            composeRule.onAllNodesWithTag("group_thread_header").assertCountEquals(0)
            val _ = composeRule.onNodeWithTag("group_header_back_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("group_search_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("group_header_more_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("group_header_more_menu").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("group_roster_toggle_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("group_voice_call_button").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("group_overflow_mute_item").assertIsDisplayed()

            val _ = composeRule.onNodeWithTag("group_header_back_button").performClick()
            composeRule.waitForIdle()

            assertNull(host.chatNavigationState.state.value.activeGroup)
            assertNull(observedController?.activeHeader)
        } finally {
            host.chatNavigationState.clearAll()
        }
    }

    @Test
    fun activeConferenceThreadLiftsHeaderIntoShellTopBarAndClearsOnBack() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.M3_EXPRESSIVE }
        val host = testHost()
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000103")
        val memberA = UUID.fromString("00000000-0000-0000-0000-000000000104")
        val memberB = UUID.fromString("00000000-0000-0000-0000-000000000105")
        val conference = ConferenceSession(
            sessionId = sessionId,
            title = "Build Sync",
            participantIds = setOf(memberA, memberB),
            participantNames = mapOf(memberA to "Maya Lin", memberB to "Samir Patel"),
        )
        var observedController: ShellSubscreenHeaderController? = null
        var backedOut = false

        composeRule.setContent {
            val controller = remember { ShellSubscreenHeaderController() }
            var showConference by remember { mutableStateOf(true) }
            observedController = controller
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                CompositionLocalProvider(
                    LocalShellSubscreenHeaderController provides controller,
                    LocalInSplitCockpitPane provides false,
                ) {
                    Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.M3_EXPRESSIVE,
                            state = makeState(
                                pack = pack,
                                selected = NavDestination.CHAT,
                                subscreenHeader = controller.activeHeader,
                            ),
                        ) {
                            if (showConference) {
                                ConferenceConversationView(
                                    host = host,
                                    conference = conference,
                                    entries = emptyList(),
                                    mutedIds = emptySet(),
                                    knownNames = conference.participantNames,
                                    onBack = {
                                        backedOut = true
                                        showConference = false
                                    },
                                    onLeave = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("Build Sync", observedController?.activeHeader?.title)
        assertTrue(
            "Expected conference participant count subtitle in shell header",
            observedController?.activeHeader?.subtitle?.contains("2") == true,
        )
        composeRule.onAllNodesWithTag("conference_thread_header").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("conference_header_back_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("conference_search_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("conference_header_more_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_header_more_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_header_back_button").performClick()
        composeRule.waitForIdle()

        assertTrue("Shell-hosted conference back button must invoke onBack", backedOut)
        assertNull(observedController?.activeHeader)
    }

    @Test
    fun chatThreadsKeepInlineHeadersInSplitCockpitAndWhenControllerIsNull() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.M3_EXPRESSIVE }
        val host = testHost()
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000106")
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000107")
        val confId = UUID.fromString("00000000-0000-0000-0000-000000000108")
        val conference = ConferenceSession(
            sessionId = confId,
            title = "Split Sync",
            participantIds = setOf(peerId),
            participantNames = mapOf(peerId to "Aria Vance"),
        )
        var mode by mutableStateOf("im")
        var inSplit by mutableStateOf(true)
        var provideController by mutableStateOf(true)
        var observedController: ShellSubscreenHeaderController? = null

        try {
            host.chatNavigationState.clearAll()
            host.chatNavigationState.openImPeer(peerId, "Aria Vance")
            host.chatNavigationState.openGroup(groupId, "Alpha Builders")
            host.imTarget.value = null
            host.groupTarget.value = null
            host.conferenceTarget.value = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

            composeRule.setContent {
                val controller = remember { ShellSubscreenHeaderController() }
                observedController = controller
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    CompositionLocalProvider(
                        LocalShellSubscreenHeaderController provides if (provideController) controller else null,
                        LocalInSplitCockpitPane provides inSplit,
                    ) {
                        Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                            when (mode) {
                                "im" -> ChatScreen(host = host)

                                "group" -> ChatScreen(host = host)

                                else -> ConferenceConversationView(
                                    host = host,
                                    conference = conference,
                                    entries = emptyList(),
                                    mutedIds = emptySet(),
                                    knownNames = conference.participantNames,
                                    onBack = {},
                                    onLeave = {},
                                )
                            }
                        }
                    }
                }
            }

            for ((splitFlag, controllerFlag) in listOf(true to true, false to false)) {
                composeRule.runOnUiThread {
                    inSplit = splitFlag
                    provideController = controllerFlag
                    mode = "im"
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("im_thread_header").assertIsDisplayed()
                assertNull(observedController?.activeHeader)

                composeRule.runOnUiThread {
                    mode = "group"
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("group_thread_header").assertIsDisplayed()
                assertNull(observedController?.activeHeader)

                composeRule.runOnUiThread {
                    mode = "conference"
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("conference_thread_header").assertIsDisplayed()
                assertNull(observedController?.activeHeader)
            }
        } finally {
            host.chatNavigationState.clearAll()
        }
    }

    @Test
    fun worldTouchCockpitChatTabIsolatesInlineHeaderFromOuterShellController() {
        val pack = LayoutPacks.ALL.first { it.navChrome == NavChrome.M3_EXPRESSIVE }
        val host = testHost()
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000109")
        var observedController: ShellSubscreenHeaderController? = null

        try {
            host.chatNavigationState.clearAll()
            host.chatNavigationState.openImPeer(peerId, "Aria Vance")
            host.imTarget.value = null
            host.groupTarget.value = null
            host.conferenceTarget.value = null
            host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")

            composeRule.setContent {
                val controller = remember { ShellSubscreenHeaderController() }
                val cameraRig = remember { CameraRig() }
                observedController = controller
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    CompositionLocalProvider(
                        LocalShellSubscreenHeaderController provides controller,
                        LocalInSplitCockpitPane provides false,
                    ) {
                        Box(Modifier.size(width = 411.dp, height = 840.dp)) {
                            WorldTouchCockpit(
                                host = host,
                                presentationState = ExternalPresentationState(),
                                cameraRig = cameraRig,
                                phototoolsContent = {},
                                selectedTab = TouchCockpitTab.CHAT,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("im_thread_header").assertIsDisplayed()
            assertNull(
                "WorldTouchCockpit chat tab must not replace the outer shell header",
                observedController?.activeHeader,
            )
        } finally {
            host.chatNavigationState.clearAll()
        }
    }
}
