package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChild
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ChatUnreadState
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class ShellDestinationBadgesRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun sessionFlowSubscriptionCount(
        session: ViewerSession,
        fieldName: String,
    ): Int {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return (field.get(session) as MutableStateFlow<Any?>).subscriptionCount.value
    }

    @Test
    fun rememberShellDestinationBadges_tracksIncrementalChatUnreadStateWithoutSubscribingToTranscripts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        // Isolated session, not the shared app.host.session: ViewerHost keeps
        // permanent collectors on its session (e.g. the presence-snapshot
        // combine over chatUnreadState) that subscribe asynchronously on the
        // host scope, so a subscription-count delta measured on the shared
        // session races those collectors landing during composition.
        // Unconfined makes this session's own init collectors subscribe
        // eagerly, before the baseline counts below are captured.
        val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(
            http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
            scope = sessionScope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val imSessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val conferenceId = UUID.randomUUID()

        setSessionFlow(session, "_chat", emptyList<ChatEntry>())
        setSessionFlow(session, "_groupChat", emptyMap<UUID, List<GroupChatEntry>>())
        setSessionFlow(session, "_chatUnreadState", ChatUnreadState())
        setSessionFlow(session, "_unreadNoticeCount", 0)
        setSessionFlow(session, "_offers", emptyList<PendingOffer>())

        val chatSubsBefore = sessionFlowSubscriptionCount(session, "_chat")
        val groupChatSubsBefore = sessionFlowSubscriptionCount(session, "_groupChat")
        val chatUnreadSubsBefore = sessionFlowSubscriptionCount(session, "_chatUnreadState")

        var latestBadges: Map<NavDestination, Int> = emptyMap()
        var recompositions = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val badges = rememberShellDestinationBadges(session = session)
                latestBadges = badges
                recompositions++
                Box(Modifier.width(960.dp).height(720.dp)) {
                    PspXmbShell(
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Region",
                            balance = "L$ 0",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            destinationBadges = badges,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chatLabel = app.getString(NavDestination.CHAT.railLabelRes)
        val friendsLabel = app.getString(NavDestination.FRIENDS.railLabelRes)

        // Must subscribe to incremental chatUnreadState, never adding subscribers to full chat/groupChat transcripts.
        assertEquals(chatSubsBefore, sessionFlowSubscriptionCount(session, "_chat"))
        assertEquals(groupChatSubsBefore, sessionFlowSubscriptionCount(session, "_groupChat"))
        assertEquals(chatUnreadSubsBefore + 1, sessionFlowSubscriptionCount(session, "_chatUnreadState"))
        assertEquals(0, latestBadges[NavDestination.CHAT])
        val initialChatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        assertEquals(listOf(chatLabel), initialChatNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertNull(initialChatNode.config.getOrNull(SemanticsProperties.ContentDescription))

        // Appending raw transcript entries without changing chatUnreadState must not recompose or create badges.
        val recompositionsBeforeTranscriptMutation = recompositions
        composeRule.runOnUiThread {
            setSessionFlow(
                session,
                "_chat",
                listOf(
                    ChatEntry(
                        id = 1L,
                        kind = ChatKind.LOCAL,
                        fromId = UUID.randomUUID(),
                        fromName = "Alice",
                        text = "Transcript entry",
                        outgoing = false,
                        timestampMs = 1_000L,
                    ),
                ),
            )
            setSessionFlow(
                session,
                "_groupChat",
                mapOf(
                    groupId to listOf(
                        GroupChatEntry(
                            id = 2L,
                            groupId = groupId,
                            fromId = UUID.randomUUID(),
                            fromName = "Bob",
                            text = "Group transcript entry",
                            outgoing = false,
                            timestampMs = 2_000L,
                        ),
                    ),
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(recompositionsBeforeTranscriptMutation, recompositions)
        assertEquals(0, latestBadges[NavDestination.CHAT])
        val afterTranscriptChatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        assertEquals(listOf(chatLabel), afterTranscriptChatNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertNull(afterTranscriptChatNode.config.getOrNull(SemanticsProperties.ContentDescription))

        // Updating incremental chatUnreadState across all channels immediately updates the rendered chat badge.
        composeRule.runOnUiThread {
            setSessionFlow(
                session,
                "_chatUnreadState",
                ChatUnreadState(
                    localCount = 2,
                    imCounts = mapOf(imSessionId to 3),
                    groupCounts = mapOf(groupId to 1),
                    conferenceCounts = mapOf(conferenceId to 4),
                ),
            )
            setSessionFlow(session, "_unreadNoticeCount", 2)
        }
        composeRule.waitForIdle()

        assertEquals(10, latestBadges[NavDestination.CHAT])
        assertEquals(2, latestBadges[NavDestination.FRIENDS])
        val expectedChatSemantics = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 10, 10)
        val badgedChatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        assertEquals(listOf(chatLabel), badgedChatNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertEquals(
            listOf(expectedChatSemantics),
            badgedChatNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val expectedFriendsSemantics = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 2, 2)
        val badgedFriendsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").fetchSemanticsNode()
        assertEquals(listOf(friendsLabel), badgedFriendsNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertEquals(
            listOf(expectedFriendsSemantics),
            badgedFriendsNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        // Updating chatUnreadState updates badge semantics and clearing it removes the badge.
        composeRule.runOnUiThread {
            setSessionFlow(
                session,
                "_chatUnreadState",
                ChatUnreadState(localCount = 120),
            )
        }
        composeRule.waitForIdle()
        assertEquals(120, latestBadges[NavDestination.CHAT])
        val expectedOverflowSemantics = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 120, 120)
        val overflowChatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        assertEquals(listOf(chatLabel), overflowChatNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertEquals(
            listOf(expectedOverflowSemantics),
            overflowChatNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        composeRule.runOnUiThread {
            setSessionFlow(session, "_chatUnreadState", ChatUnreadState())
            setSessionFlow(session, "_unreadNoticeCount", 0)
        }
        composeRule.waitForIdle()
        assertEquals(0, latestBadges[NavDestination.CHAT])
        assertEquals(0, latestBadges[NavDestination.FRIENDS])
        val clearedChatNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").fetchSemanticsNode()
        assertEquals(listOf(chatLabel), clearedChatNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertNull(clearedChatNode.config.getOrNull(SemanticsProperties.ContentDescription))
        val clearedFriendsNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.FRIENDS.testTagKey}").fetchSemanticsNode()
        assertEquals(listOf(friendsLabel), clearedFriendsNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text })
        assertNull(clearedFriendsNode.config.getOrNull(SemanticsProperties.ContentDescription))
        sessionScope.cancel()
    }

    @Test
    fun moreBadgeRollup_coversDefaultBuilderHiddenChatHiddenFriendsAndWideRail() {
        val baseBadges = resolveShellDestinationBadges(
            chatUnread = ChatUnreadState(localCount = 3),
            unreadNotices = 4,
            pendingOffersCount = 2,
        )
        val defaultProjection = NavigationLayoutPreset.DEFAULT.toSettings().toProjection()
        val builderProjection = NavigationLayoutPreset.BUILDER.toSettings().toProjection()
        val hiddenChatProjection = NavigationLayoutSettings(
            destinationOrder = NavigationLayoutSettings.CANONICAL_DESTINATION_ORDER,
            compactPrimarySlots = NavigationLayoutSettings.MIN_COMPACT_PRIMARY_SLOTS,
        ).toProjection()

        assertEquals(
            0,
            resolveShellDestinationBadgesWithMoreRollup(
                baseBadges = baseBadges,
                visibleNavDestinations = resolveVisibleNavDestinations(defaultProjection, RenderedNavChromeMode.COMPACT_BAR),
            )[NavDestination.MORE],
        )
        assertEquals(
            6,
            resolveShellDestinationBadgesWithMoreRollup(
                baseBadges = baseBadges,
                visibleNavDestinations = resolveVisibleNavDestinations(builderProjection, RenderedNavChromeMode.COMPACT_BAR),
            )[NavDestination.MORE],
        )
        assertEquals(
            9,
            resolveShellDestinationBadgesWithMoreRollup(
                baseBadges = baseBadges,
                visibleNavDestinations = resolveVisibleNavDestinations(hiddenChatProjection, RenderedNavChromeMode.COMPACT_BAR),
            )[NavDestination.MORE],
        )
        assertEquals(
            2,
            resolveShellDestinationBadgesWithMoreRollup(
                baseBadges = baseBadges,
                visibleNavDestinations = listOf(NavDestination.WORLD, NavDestination.CHAT, NavDestination.GROUPS, NavDestination.MORE),
            )[NavDestination.MORE],
        )
        assertEquals(
            0,
            resolveShellDestinationBadgesWithMoreRollup(
                baseBadges = baseBadges,
                visibleNavDestinations = resolveVisibleNavDestinations(defaultProjection, RenderedNavChromeMode.START_RAIL),
            )[NavDestination.MORE],
        )
    }

    @Test
    fun moreScreen_hiddenPrimaryRecoveryTilesRenderBadgesInMetroAndStandardHubLayouts() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var useMetro by mutableStateOf(false)
        var badges by mutableStateOf(
            mapOf(
                NavDestination.CHAT to 7,
                NavDestination.FRIENDS to 5,
            ),
        )
        val visibleDestinations = listOf(NavDestination.WORLD, NavDestination.MAP, NavDestination.INVENTORY, NavDestination.MORE)

        composeRule.setContent {
            val layoutPack = if (useMetro) LayoutPacks.byKey("metro") else LayoutPacks.DEFAULT
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                Box(Modifier.size(width = 600.dp, height = 960.dp)) {
                    MoreScreen(
                        host = app.host,
                        visibleNavDestinations = visibleDestinations,
                        destinationBadges = badges,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Standard hub layout
        val _ = composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertTextEquals("7")
        val _ = composeRule.onNodeWithTag("more_item_nav_friends_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("more_item_nav_friends_badge", useUnmergedTree = true).assertTextEquals("5")

        // Metro layout
        composeRule.runOnUiThread { useMetro = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertTextEquals("7")
        val _ = composeRule.onNodeWithTag("more_item_nav_friends_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("more_item_nav_friends_badge", useUnmergedTree = true).assertTextEquals("5")

        // Zero badges omit recovery tile badge nodes.
        composeRule.runOnUiThread { badges = emptyMap() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("more_item_nav_friends_badge", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun win95StartButton_rendersBadgeAndTalkBackSemanticsInClassicShellAndDesktopTaskbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var moreBadge by mutableIntStateOf(0)
        var renderDesktopTaskbar by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("win95")) {
                val chromeState = ShellChromeState(
                    title = "World",
                    subtitle = "Region",
                    balance = "L$ 0",
                    isWide = renderDesktopTaskbar,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.MORE to moreBadge),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    desktopChrome = DesktopChromeState(enabled = renderDesktopTaskbar, clockText = "12:00"),
                    splitMode = if (renderDesktopTaskbar) SplitCockpitMode.DESKTOP_FLOATERS else SplitCockpitMode.NONE,
                )
                if (renderDesktopTaskbar) {
                    Box(Modifier.size(width = 1024.dp, height = 160.dp)) {
                        DesktopTaskbar(state = chromeState)
                    }
                } else {
                    Box(Modifier.size(width = 412.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(navChrome = NavChrome.WIN95_CLASSIC, state = chromeState) {
                            Text("Win95 body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Classic shell at 0: no badge and no extra ContentDescription.
        composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertDoesNotExist()
        val zeroClassicNode = composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode()
        assertNull(zeroClassicNode.config.getOrNull(SemanticsProperties.ContentDescription))

        // Classic shell at 6: badge rendered and localized TalkBack unread semantics exposed.
        composeRule.runOnUiThread { moreBadge = 6 }
        composeRule.waitForIdle()
        val expectedUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 6, 6)
        val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
        val badgedClassicNode = composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode()
        assertEquals(listOf(expectedUnread), badgedClassicNode.config.getOrNull(SemanticsProperties.ContentDescription))

        // Desktop taskbar at 6: badge rendered and localized TalkBack unread semantics exposed.
        composeRule.runOnUiThread { renderDesktopTaskbar = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
        val badgedDesktopNode = composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode()
        assertEquals(listOf(expectedUnread), badgedDesktopNode.config.getOrNull(SemanticsProperties.ContentDescription))

        // Desktop taskbar at 0: badge omitted and no extra ContentDescription.
        composeRule.runOnUiThread { moreBadge = 0 }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertDoesNotExist()
        val zeroDesktopNode = composeRule.onNodeWithTag("win95_start_button").fetchSemanticsNode()
        assertNull(zeroDesktopNode.config.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun frutigerAeroStartOrb_rendersBadgeAndTalkBackSemanticsAcrossRailCompactBarAndDesktopTaskbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var mode by mutableIntStateOf(0) // 0 = compact bar, 1 = wide rail, 2 = desktop taskbar
        var moreBadge by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("frutiger_aero")) {
                val isWide = mode != 0
                val isDesktop = mode == 2
                val chromeState = ShellChromeState(
                    title = "World",
                    subtitle = "Region",
                    balance = "L$ 0",
                    isWide = isWide,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.MORE to moreBadge),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    desktopChrome = DesktopChromeState(enabled = isDesktop, clockText = "12:00"),
                    splitMode = if (isDesktop) SplitCockpitMode.DESKTOP_FLOATERS else SplitCockpitMode.NONE,
                )
                if (isDesktop) {
                    Box(Modifier.size(width = 1024.dp, height = 160.dp)) {
                        DesktopTaskbar(state = chromeState)
                    }
                } else {
                    val width = if (isWide) 1024.dp else 412.dp
                    Box(Modifier.size(width = width, height = 768.dp)) {
                        LinkpointNavChromeShell(navChrome = NavChrome.FRUTIGER_AERO, state = chromeState) {
                            Text("Aero body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val startMenuLabel = app.getString(R.string.shell_classic_start_menu)
        val expectedUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 4, 4)

        for (targetMode in listOf(0, 1, 2)) {
            composeRule.runOnUiThread {
                mode = targetMode
                moreBadge = 0
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertDoesNotExist()
            val zeroNode = composeRule.onNodeWithTag("aero_start_orb_button").fetchSemanticsNode()
            assertEquals(listOf(startMenuLabel), zeroNode.config.getOrNull(SemanticsProperties.ContentDescription))

            composeRule.runOnUiThread { moreBadge = 4 }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
            val badgedNode = composeRule.onNodeWithTag("aero_start_orb_button").fetchSemanticsNode()
            val descriptions = badgedNode.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            assertTrue("Expected start menu label in $descriptions", startMenuLabel in descriptions)
            assertTrue("Expected localized unread semantics in $descriptions", expectedUnread in descriptions)
        }
    }

    @Test
    fun metroPivotOnly_rendersRolledUpMoreBadgeOverflowMenuBadgesAndSingleSpeechPivotSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pivotItems = listOf(
            NavDestination.WORLD,
            NavDestination.CHAT,
            NavDestination.INVENTORY,
        )
        val navLayout = NavigationLayoutProjection(
            pivotItems = pivotItems,
            overflowItems = NavDestination.ALL_ITEMS.filterNot { it in pivotItems },
        )
        var selected by mutableStateOf(NavDestination.WORLD)
        var badges by mutableStateOf<Map<NavDestination, Int>>(emptyMap())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                val chromeState = ShellChromeState(
                    title = "World",
                    subtitle = "Region",
                    balance = "L$ 0",
                    isWide = false,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = badges,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = { selected = it },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    navLayout = navLayout,
                )
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(navChrome = NavChrome.TOP_PIVOT, state = chromeState) {
                        Text("Metro body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Zero unread + pivot tab active: no MORE badge and null stateDescription.
        composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertDoesNotExist()
        val zeroNode = composeRule.onNodeWithTag("metro_appbar_more_button").fetchSemanticsNode()
        assertNull(zeroNode.config.getOrNull(SemanticsProperties.StateDescription))

        // 2. Unread rolled onto MORE + unread on pivot tab CHAT + unread on overflow tab GROUPS.
        composeRule.runOnUiThread {
            badges = mapOf(
                NavDestination.CHAT to 4,
                NavDestination.GROUPS to 3,
                NavDestination.MORE to 3,
            )
        }
        composeRule.waitForIdle()

        val expectedMoreUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 3, 3)
        val expectedChatUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 4, 4)

        // Rolled-up MORE badge renders visually with cleared speech semantics so TalkBack speaks once.
        val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
        val moreBadgeNode = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).fetchSemanticsNode()
        assertNull(moreBadgeNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertNull(moreBadgeNode.config.getOrNull(SemanticsProperties.Text))

        // metro_appbar_more_button announces unread count via stateDescription and preserves 48.dp touch target.
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").assertHeightIsAtLeast(48.dp)
        val unreadOnlyNode = composeRule.onNodeWithTag("metro_appbar_more_button").fetchSemanticsNode()
        assertEquals(expectedMoreUnread, unreadOnlyNode.config.getOrNull(SemanticsProperties.StateDescription))

        // MetroCompactPivotTab uses ShellTabBadge so TalkBack speaks unread count once (no raw number in Text).
        val _ = composeRule.onNodeWithTag("nav_tab_badge_chat", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("nav_badge_chat", useUnmergedTree = true).assertDoesNotExist()
        val chatTabNode = composeRule.onNodeWithTag("nav_tab_chat").fetchSemanticsNode()
        assertEquals(listOf(expectedChatUnread), chatTabNode.config.getOrNull(SemanticsProperties.ContentDescription))
        val chatTabTexts = chatTabNode.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertTrue("Expected chat tab label in $chatTabTexts", chatTabTexts.isNotEmpty())
        assertTrue("Expected no raw badge count '4' in merged tab text $chatTabTexts", "4" !in chatTabTexts)

        // 3. Active overflow destination + unread MORE count combines both in stateDescription.
        composeRule.runOnUiThread { selected = NavDestination.GROUPS }
        composeRule.waitForIdle()
        val groupsLabel = app.getString(R.string.tab_groups)
        val activeAndUnreadNode = composeRule.onNodeWithTag("metro_appbar_more_button").fetchSemanticsNode()
        assertEquals(
            "$groupsLabel, $expectedMoreUnread",
            activeAndUnreadNode.config.getOrNull(SemanticsProperties.StateDescription),
        )

        // 4. Open overflow menu: per-destination badge renders for GROUPS (3) and is omitted for MAP (0).
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_groups_badge", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("metro_appbar_dest_map_badge", useUnmergedTree = true).assertDoesNotExist()
        val groupsMenuItemNode = composeRule.onNodeWithTag("metro_appbar_dest_groups").fetchSemanticsNode()
        assertEquals(
            listOf(expectedMoreUnread),
            groupsMenuItemNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        // 5. Clearing unread while overflow destination remains active keeps destination-only stateDescription.
        composeRule.runOnUiThread { badges = emptyMap() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertDoesNotExist()
        val activeOnlyNode = composeRule.onNodeWithTag("metro_appbar_more_button").fetchSemanticsNode()
        assertEquals(groupsLabel, activeOnlyNode.config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test
    fun metroPivotOnly_overflowMenuOmitsMoreBadgeWhenAllBadgedTabsVisibleInOverflow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pivotItems = listOf(
            NavDestination.WORLD,
            NavDestination.INVENTORY,
        )
        val navLayout = NavigationLayoutProjection(
            pivotItems = pivotItems,
            overflowItems = NavDestination.ALL_ITEMS.filterNot { it in pivotItems },
        )
        val rolledBadges = resolveShellDestinationBadgesWithMoreRollup(
            baseBadges = mapOf(
                NavDestination.CHAT to 4,
                NavDestination.FRIENDS to 5,
                NavDestination.GROUPS to 3,
            ),
            visibleNavDestinations = pivotItems,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                val chromeState = ShellChromeState(
                    title = "World",
                    subtitle = "Region",
                    balance = "L$ 0",
                    isWide = false,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = rolledBadges,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    navLayout = navLayout,
                )
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(navChrome = NavChrome.TOP_PIVOT, state = chromeState) {
                        Text("Metro body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedClosedRollup = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 9, 9)
        val expectedChatUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 4, 4)
        val expectedFriendsUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 5, 5)
        val expectedGroupsUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 3, 3)

        // Closed ellipsis button keeps the full rolled-up overflow total (4 chat + 2 offers + 3 notices = 9).
        val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
        val closedMoreButton = composeRule.onNodeWithTag("metro_appbar_more_button").fetchSemanticsNode()
        assertEquals(expectedClosedRollup, closedMoreButton.config.getOrNull(SemanticsProperties.StateDescription))

        // Open overflow menu: CHAT, FRIENDS, and GROUPS keep their own badges while More omits its badge.
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        val friendsTag = "metro_appbar_dest_${NavDestination.FRIENDS.testTagKey}"
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_chat_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("${friendsTag}_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_groups_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_more").assertExists()
        composeRule.onNodeWithTag("metro_appbar_dest_more_badge", useUnmergedTree = true).assertDoesNotExist()

        assertEquals(
            listOf(expectedChatUnread),
            composeRule.onNodeWithTag("metro_appbar_dest_chat").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            listOf(expectedFriendsUnread),
            composeRule.onNodeWithTag(friendsTag).fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            listOf(expectedGroupsUnread),
            composeRule.onNodeWithTag("metro_appbar_dest_groups").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertNull(
            composeRule.onNodeWithTag("metro_appbar_dest_more").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun metroPivotOnly_overflowMenuScopesMoreBadgeToHiddenTabsWithoutDoubleCountingNotices() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pivotItems = listOf(
            NavDestination.WORLD,
            NavDestination.CHAT,
            NavDestination.INVENTORY,
        )
        // GROUPS is shown in the overflow dropdown while FRIENDS is hidden behind More.
        val navLayout = NavigationLayoutProjection(
            pivotItems = pivotItems,
            overflowItems = listOf(
                NavDestination.GROUPS,
                NavDestination.MAP,
                NavDestination.MORE,
            ),
        )
        val rolledBadges = resolveShellDestinationBadgesWithMoreRollup(
            baseBadges = mapOf(
                NavDestination.CHAT to 4,
                NavDestination.FRIENDS to 5,
                NavDestination.GROUPS to 3,
            ),
            visibleNavDestinations = pivotItems,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                val chromeState = ShellChromeState(
                    title = "World",
                    subtitle = "Region",
                    balance = "L$ 0",
                    isWide = false,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = rolledBadges,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    navLayout = navLayout,
                )
                Box(Modifier.size(width = 360.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(navChrome = NavChrome.TOP_PIVOT, state = chromeState) {
                        Text("Metro body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedClosedRollup = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 5, 5)
        val expectedGroupsUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 3, 3)
        val expectedHiddenOffersUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 2, 2)

        // Closed ellipsis button keeps the full overflow rollup (2 pending offers + 3 group notices = 5).
        val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
        val closedMoreButton = composeRule.onNodeWithTag("metro_appbar_more_button").fetchSemanticsNode()
        assertEquals(expectedClosedRollup, closedMoreButton.config.getOrNull(SemanticsProperties.StateDescription))

        // Open overflow menu: GROUPS shows 3 notices and More shows only the 2 hidden friend offers.
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_groups_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_more_badge", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("metro_appbar_dest_map_badge", useUnmergedTree = true).assertDoesNotExist()

        assertEquals(
            listOf(expectedGroupsUnread),
            composeRule.onNodeWithTag("metro_appbar_dest_groups").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            listOf(expectedHiddenOffersUnread),
            composeRule.onNodeWithTag("metro_appbar_dest_more").fetchSemanticsNode()
                .config.getOrNull(SemanticsProperties.ContentDescription),
        )
    }

    @Test
    fun desktopMenuBarUnreadTrigger_surfacesAcrossAllNonStartPacksWithTalkBackAndClickCallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nonStartPacks = LayoutPacks.ALL.filter {
            it.navChrome != NavChrome.WIN95_CLASSIC && it.navChrome != NavChrome.FRUTIGER_AERO
        }
        assertEquals(19, nonStartPacks.size)

        var activePack by mutableStateOf(nonStartPacks.first())
        var moreBadge by mutableIntStateOf(0)
        var selectedDestination: NavDestination? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                val chromeState = ShellChromeState(
                    title = "World",
                    subtitle = "Region",
                    balance = "L$ 100",
                    isWide = true,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.MORE to moreBadge),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = { selectedDestination = it },
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    desktopChrome = DesktopChromeState(enabled = true, clockText = "12:00"),
                    splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                )
                Box(Modifier.size(width = 1024.dp, height = 160.dp)) {
                    DesktopMenuBar(state = chromeState)
                }
            }
        }
        composeRule.waitForIdle()

        val moreLabel = app.getString(NavDestination.MORE.labelRes)
        val expectedUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 5, 5)

        for (pack in nonStartPacks) {
            composeRule.runOnUiThread {
                activePack = pack
                moreBadge = 0
                selectedDestination = null
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("desktop_status_unread_trigger").assertDoesNotExist()
            composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertDoesNotExist()

            composeRule.runOnUiThread { moreBadge = 5 }
            composeRule.waitForIdle()

            val triggerNode = composeRule.onNodeWithTag("desktop_status_unread_trigger")
            val _ = triggerNode.assertIsDisplayed()
            val bounds = triggerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "${pack.navChrome}: unread trigger width ${bounds.width} must be >= 48.dp",
                bounds.width >= 48.dp,
            )
            assertTrue(
                "${pack.navChrome}: unread trigger height ${bounds.height} must be >= 48.dp",
                bounds.height >= 48.dp,
            )

            val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertExists()
            val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true)
                .assertContentDescriptionEquals(expectedUnread)

            val descriptions = triggerNode.fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription)
                .orEmpty()
            assertTrue("${pack.navChrome}: expected More label in $descriptions", moreLabel in descriptions)
            assertTrue("${pack.navChrome}: expected localized unread semantics in $descriptions", expectedUnread in descriptions)

            val _ = triggerNode.performClick()
            composeRule.waitForIdle()
            assertEquals("${pack.navChrome}: clicking trigger must select MORE", NavDestination.MORE, selectedDestination)

            // Returning count to 0 hides trigger and removes unread semantics.
            composeRule.runOnUiThread { moreBadge = 0 }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_status_unread_trigger").assertDoesNotExist()
            composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun desktopWorkspaceShell_doesNotDuplicateMoreBadgeOnWin95AndFrutigerAero() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val startButtonPacks = listOf(
            LayoutPacks.byKey("win95"),
            LayoutPacks.byKey("frutiger_aero"),
        )
        var activePack by mutableStateOf(startButtonPacks.first())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                val chromeState = ShellChromeState(
                    title = "World",
                    subtitle = "Region",
                    balance = "L$ 100",
                    isWide = true,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.MORE to 7),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    desktopChrome = DesktopChromeState(enabled = true, clockText = "12:00"),
                    splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                )
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(navChrome = activePack.navChrome, state = chromeState) {
                        Text("Desktop workspace body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (pack in startButtonPacks) {
            composeRule.runOnUiThread { activePack = pack }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("desktop_status_unread_trigger").assertDoesNotExist()
            composeRule.onAllNodesWithTag("nav_tab_badge_more", useUnmergedTree = true).assertCountEquals(1)
        }
    }

    @Test
    fun desktopMenuBarUnreadTrigger_staysVisibleAndUnclippedAtNarrowWidthAndLargeType() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var containerWidth by mutableStateOf(640.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    val chromeState = ShellChromeState(
                        title = "World",
                        subtitle = "Region",
                        balance = "L$ 250",
                        isWide = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        destinationBadges = mapOf(NavDestination.MORE to 12),
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                        desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                        splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                    )
                    Box(Modifier.size(width = containerWidth, height = 160.dp)) {
                        DesktopMenuBar(state = chromeState)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedUnread = app.resources.getQuantityString(R.plurals.shell_tab_unread_count, 12, 12)
        for ((width, scale) in listOf(640.dp to 1.0f, 640.dp to 1.5f, 520.dp to 1.5f)) {
            composeRule.runOnUiThread {
                containerWidth = width
                fontScale = scale
            }
            composeRule.waitForIdle()

            val barBounds = composeRule.onNodeWithTag("desktop_menu_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val triggerBounds = composeRule.onNodeWithTag("desktop_status_unread_trigger")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "width=$width scale=$scale: unread trigger left (${triggerBounds.left}) clipped outside menu bar (${barBounds.left})",
                triggerBounds.left >= barBounds.left - 1.dp,
            )
            assertTrue(
                "width=$width scale=$scale: unread trigger right (${triggerBounds.right}) clipped outside menu bar (${barBounds.right})",
                triggerBounds.right <= barBounds.right + 1.dp,
            )
            val _ = composeRule.onNodeWithTag("nav_tab_badge_more", useUnmergedTree = true)
                .assertContentDescriptionEquals(expectedUnread)
        }
    }

    @Test
    fun desktopFloaterFallbackMoreScreen_forwardsHoistedDestinationBadges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var badges by mutableStateOf(
            mapOf(
                NavDestination.CHAT to 9,
            ),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalRenderedNavChromeMode provides RenderedNavChromeMode.DESKTOP_WORKSPACE,
                ) {
                    Box(Modifier.size(width = 600.dp, height = 768.dp)) {
                        DesktopFloaterPanelContent(
                            host = app.host,
                            panelId = "unknown_more_fallback",
                            destinationBadges = badges,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_nav_chat"))
        val _ = composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true)
            .onChild()
            .assertTextEquals("9")

        composeRule.runOnUiThread { badges = emptyMap() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("more_item_nav_chat_badge", useUnmergedTree = true).assertDoesNotExist()
    }
}
