package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.crystal.TeleportModalSheet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class TeleportDisconnectedGuardsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionConnectionState(session: ViewerSession, state: ConnectionState) {
        val stateField = session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionTeleportHistory(session: ViewerSession, history: TeleportHistoryState) {
        val historyField = session.javaClass.getDeclaredField("_teleportHistory").apply { isAccessible = true }
        (historyField.get(session) as MutableStateFlow<TeleportHistoryState>).value = history
    }

    @Test
    fun teleportScreenRecoverySheetDisablesHomeAndShowsNoticeWhileDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.session.cancelTeleportSession()
        setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        host.session.failTeleportSession("Simulator connection dropped")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TeleportScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_recovery_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_disconnected_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_recovery_home").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("teleport_recovery_retry").assertIsDisplayed().assertIsNotEnabled()

        composeRule.runOnUiThread {
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("teleport_recovery_disconnected_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("teleport_recovery_home").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("teleport_recovery_retry").assertIsEnabled()

        host.session.cancelTeleportSession()
    }

    @Test
    fun teleportModalSheetDisablesRecoveryButtonsAndGuardsRecentLocationSelectionWhileDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        session.cancelTeleportSession()
        setSessionConnectionState(session, ConnectionState.DISCONNECTED)
        session.failTeleportSession("Connection lost during teleport")
        val recentEntry = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = MapTiles.regionHandle(1000, 1000),
            x = 128f,
            y = 128f,
            z = 30f,
            timestampMs = 10_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    TeleportModalSheet(
                        session = session,
                        modifier = Modifier.align(Alignment.TopCenter),
                        recentLocations = listOf(recentEntry),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_status_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_banner_disconnected_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("teleport_banner_home_button").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("teleport_banner_retry_button").assertIsDisplayed().assertIsNotEnabled()

        // Selecting a recent location via the default callback while disconnected must not throw.
        val _ = composeRule.onNodeWithTag("teleport_banner_history_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("teleport_banner_history_item_0").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("teleport_banner_disconnected_notice").assertIsDisplayed()
        session.cancelTeleportSession()
    }

    @Test
    fun topBarOverflowMenuDisablesTeleportHistoryActionsWhileDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        val backEntry = TeleportHistoryEntry(
            regionName = "Morris",
            regionHandle = MapTiles.regionHandle(1001, 1000),
            x = 128f,
            y = 128f,
            z = 30f,
            timestampMs = 1_000L,
        )
        val forwardEntry = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = MapTiles.regionHandle(1000, 1000),
            x = 64f,
            y = 64f,
            z = 25f,
            timestampMs = 2_000L,
        )
        setSessionTeleportHistory(
            host.session,
            TeleportHistoryState(backStack = listOf(backEntry), forwardStack = listOf(forwardEntry)),
        )

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Box(Modifier.fillMaxSize()) {
                        HeaderActionIcons(
                            balance = "L$0",
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            host = host,
                            snack = snack,
                            forceCollapseSecondary = true,
                        )
                        LinkpointSnackbarHost(
                            hostState = snack,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_teleport_back_button").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("topbar_teleport_forward_button").assertIsDisplayed().assertIsNotEnabled()

        composeRule.runOnUiThread {
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_teleport_back_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("topbar_teleport_forward_button").assertIsEnabled()

        setSessionTeleportHistory(host.session, TeleportHistoryState())
    }

    @Test
    fun accountHubDisablesTeleportHistoryButtonsWhileDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        val backEntry = TeleportHistoryEntry(
            regionName = "Morris",
            regionHandle = MapTiles.regionHandle(1001, 1000),
            x = 128f,
            y = 128f,
            z = 30f,
            timestampMs = 1_000L,
        )
        val forwardEntry = TeleportHistoryEntry(
            regionName = "Ahern",
            regionHandle = MapTiles.regionHandle(1000, 1000),
            x = 64f,
            y = 64f,
            z = 25f,
            timestampMs = 2_000L,
        )
        setSessionTeleportHistory(
            host.session,
            TeleportHistoryState(backStack = listOf(backEntry), forwardStack = listOf(forwardEntry)),
        )

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snack) {
                    Box(Modifier.fillMaxSize()) {
                        HeaderActionIcons(
                            balance = "L$0",
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            host = host,
                            snack = snack,
                            forceCollapseSecondary = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_teleport_back_button").assertIsDisplayed().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("topbar_teleport_forward_button").assertIsDisplayed().assertIsNotEnabled()

        composeRule.runOnUiThread {
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("topbar_teleport_back_button").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("topbar_teleport_forward_button").assertIsEnabled()

        setSessionTeleportHistory(host.session, TeleportHistoryState())
    }

    @Test
    fun commandPaletteTeleportHomeShortcutEmitsDisconnectedNoticeWithoutThrowing() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)

        val collectedNotices = mutableListOf<ViewerNotice>()
        val collector = launch {
            host.session.notices.collect { collectedNotices += it }
        }
        kotlinx.coroutines.yield()

        dispatchCommandPaletteShortcut(
            actionId = "teleport_home",
            host = host,
            onOpenMoreDestination = {},
            onOpenWorldMap = {},
            onOpenWorldTool = {},
        )
        kotlinx.coroutines.yield()
        collector.cancel()

        val expectedMsg = host.cacheOperationMessage(UiComponentsR.string.shell_reconnecting_action_unavailable)
        val errorNotices = collectedNotices.filterIsInstance<ViewerNotice.Error>()
        assertTrue("Expected a disconnected ViewerNotice.Error", errorNotices.isNotEmpty())
        assertEquals(expectedMsg, errorNotices.last().text)
    }
}
