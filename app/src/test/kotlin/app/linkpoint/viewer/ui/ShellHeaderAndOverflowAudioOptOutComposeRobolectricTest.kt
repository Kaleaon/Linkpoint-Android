package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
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
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.ThemedOverflowActionMenu
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class ShellHeaderAndOverflowAudioOptOutComposeRobolectricTest {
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
    fun themedOverflowActionMenuRespectsPerActionPlayInteractionSoundIndependentlyOfTrigger() {
        val captured = mutableListOf<UiInteractionSound>()
        var loudClicks = 0
        var silentClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Column {
                        ThemedOverflowActionMenu(
                            actions = listOf(
                                OverflowMenuAction(
                                    label = "Loud Action",
                                    icon = Icons.Filled.Info,
                                    onClick = { loudClicks++ },
                                    testTag = "overflow_loud_item",
                                ),
                                OverflowMenuAction(
                                    label = "Modal Action",
                                    icon = Icons.Filled.Settings,
                                    onClick = { silentClicks++ },
                                    testTag = "overflow_silent_item",
                                    playInteractionSound = false,
                                ),
                            ),
                            triggerTestTag = "overflow_mixed_trigger",
                        )
                    }
                }
            }
        }

        // Opening the overflow menu still emits BUTTON_TAP on the trigger button.
        val _ = composeRule.onNodeWithTag("overflow_mixed_trigger").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

        // Default playInteractionSound = true item emits BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("overflow_loud_item").performClick()
        composeRule.waitForIdle()
        assertEquals(1, loudClicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

        // Re-open menu (trigger emits BUTTON_TAP), then select opted-out item (zero sound).
        captured.clear()
        val _ = composeRule.onNodeWithTag("overflow_mixed_trigger").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("overflow_silent_item").performClick()
        composeRule.waitForIdle()
        assertEquals(1, silentClicks)
        assertEquals(emptyList<UiInteractionSound>(), captured)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun expandedTopBarModalTriggersAndBadgesEmitZeroButtonTapBeforeDrawerOpen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var balanceOpened = 0
        var appearanceOpened = 0
        var altMonitorOpened = 0
        var showNotifications by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Column {
                        Row {
                            HeaderActionIcons(
                                balance = "L$ 2,500",
                                onOpenBalance = { balanceOpened++ },
                                onOpenMyProfile = {},
                                onOpenAppearance = { appearanceOpened++ },
                                onLogout = {},
                                host = host,
                                forceCollapseSecondary = false,
                            )
                            CompanionAltMonitorBadge(
                                activeCount = 1,
                                unreadCount = 2,
                                onOpen = { altMonitorOpened++ },
                            )
                            NotificationBellButton(
                                host = host,
                                onClick = { showNotifications = true },
                                tonalFloating = true,
                                testTagName = "zen_hud_notifications_button",
                            )
                        }
                        if (showNotifications) {
                            NotificationCenterDrawer(
                                host = host,
                                onDismiss = { showNotifications = false },
                                onOpenNotificationSettings = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Account Hub balance entry suppresses BUTTON_TAP (hub opens with
        // only DRAWER_OPEN, asserted separately below).
        captured.clear()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        captured.clear()
        val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, balanceOpened)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // topbar_alt_monitor_badge suppresses BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("topbar_alt_monitor_badge").performClick()
        composeRule.waitForIdle()
        assertEquals(1, altMonitorOpened)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Account Hub appearance entry suppresses BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        captured.clear()
        val _ = composeRule.onNodeWithTag("account_hub_appearance_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, appearanceOpened)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // topbar_sound_button opens UnifiedSoundSheetDialog with only DRAWER_OPEN (zero BUTTON_TAP).
        captured.clear()
        val _ = composeRule.onNodeWithTag("topbar_sound_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // topbar_account_hub_button opens account_hub_sheet with only DRAWER_OPEN (zero BUTTON_TAP).
        captured.clear()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // Standard top-bar NotificationBellButton suppresses BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("topbar_notifications_button").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Zen HUD tonalFloating NotificationBellButton opens NotificationCenterDrawer with only DRAWER_OPEN.
        captured.clear()
        val _ = composeRule.onNodeWithTag("zen_hud_notifications_button").performClick()
        composeRule.waitForIdle()
        assertTrue(showNotifications)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun collapsedTopBarOverflowSuppressesModalItemsWhileKeepingImmediateActionTapSounds() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionConnectionState(host.session, ConnectionState.CONNECTED)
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

        val captured = mutableListOf<UiInteractionSound>()
        var balanceOpened = 0
        var appearanceOpened = 0

        try {
            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        Row {
                            HeaderActionIcons(
                                balance = "L$ 900",
                                onOpenBalance = { balanceOpened++ },
                                onOpenMyProfile = {},
                                onOpenAppearance = { appearanceOpened++ },
                                onLogout = {},
                                host = host,
                                snack = snack,
                                isUltraCompactWidth = true,
                                forceCollapseSecondary = true,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Modal-opening Account Hub entries emit zero BUTTON_TAP; opening
            // the hub sheet itself emits only DRAWER_OPEN.
            captured.clear()
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
            captured.clear()
            val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(1, balanceOpened)
            assertEquals(emptyList<UiInteractionSound>(), captured)

            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()
            captured.clear()
            val _ = composeRule.onNodeWithTag("account_hub_appearance_button").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(1, appearanceOpened)
            assertEquals(emptyList<UiInteractionSound>(), captured)

            // Notifications bell stays inline in the compact header and
            // suppresses BUTTON_TAP.
            captured.clear()
            val _ = composeRule.onNodeWithTag("topbar_notifications_button").performClick()
            composeRule.waitForIdle()
            assertEquals(emptyList<UiInteractionSound>(), captured)

            // Unified topbar_sound_button stays visible on compact header and emits only DRAWER_OPEN.
            captured.clear()
            val _ = composeRule.onNodeWithTag("topbar_sound_button").performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

            // Immediate non-modal actions keep their cues inside the hub sheet,
            // which stays open across them: Pocket Mode toggle, Teleport Back/Forward.
            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()
            val pocketWasEnabled = host.pocketModeEnabled.value
            captured.clear()
            val _ = composeRule.onNodeWithTag("account_hub_pocket_mode_switch").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(!pocketWasEnabled, host.pocketModeEnabled.value)
            assertEquals(
                listOf(if (pocketWasEnabled) UiInteractionSound.TOGGLE_OFF else UiInteractionSound.TOGGLE_ON),
                captured,
            )

            captured.clear()
            val _ = composeRule.onNodeWithTag("topbar_teleport_back_button").performScrollTo().assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

            captured.clear()
            val _ = composeRule.onNodeWithTag("topbar_teleport_forward_button").performScrollTo().assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)
        } finally {
            setSessionTeleportHistory(host.session, TeleportHistoryState())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun shellCompactRailHeaderSectionTriggerPlaysTapWhileModalItemsEmitZeroButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var balanceOpened = 0
        var appearanceOpened = 0
        var profileOpened = 0

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    val state = ShellChromeState(
                        title = "Welcome Island",
                        subtitle = "Welcome Island · 128,128",
                        balance = "L$ 500",
                        isWide = true,
                        snack = snack,
                        host = host,
                        onOpenBalance = { balanceOpened++ },
                        onOpenMyProfile = { profileOpened++ },
                        onOpenAppearance = { appearanceOpened++ },
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    ShellCompactRailHeaderSection(state = state)
                }
            }
        }
        composeRule.waitForIdle()

        val callbackDrivenTags = listOf(
            "topbar_balance_pill",
            "topbar_notifications_menu_item",
            "topbar_appearance_button",
            "topbar_my_profile_button",
        )
        for (tag in callbackDrivenTags) {
            captured.clear()
            val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Opening rail header overflow menu before $tag must emit BUTTON_TAP",
                listOf(UiInteractionSound.BUTTON_TAP),
                captured,
            )

            captured.clear()
            val _ = composeRule.onNodeWithTag(tag).performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Selecting modal-opening rail header item $tag must emit zero BUTTON_TAP",
                emptyList<UiInteractionSound>(),
                captured,
            )
        }
        assertEquals(1, balanceOpened)
        assertEquals(1, appearanceOpened)
        assertEquals(1, profileOpened)

        // Logout item opens the confirmation dialog and emits only DRAWER_OPEN (zero BUTTON_TAP).
        captured.clear()
        val _ = composeRule.onNodeWithTag("shell_rail_header_actions_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("topbar_logout_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }

    @Test
    fun metroOverflowMenuActionsEmitOnlyTabSwitchOnChangeQuietOnReselectAndZeroTapOnModals() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var selected by mutableStateOf(NavDestination.WORLD)
        var balanceOpened = 0
        var profileOpened = 0
        var appearanceOpened = 0
        var logoutOpened = 0

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("metro")) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    val state = ShellChromeState(
                        title = "Welcome Island",
                        subtitle = "Welcome Island · 128,128",
                        balance = "L$ 1,250",
                        isWide = false,
                        snack = snack,
                        host = host,
                        onOpenBalance = { balanceOpened++ },
                        onOpenMyProfile = { profileOpened++ },
                        onOpenAppearance = { appearanceOpened++ },
                        onLogout = { logoutOpened++ },
                        selectedDestination = selected,
                        onSelectDestination = { tapped ->
                            val resolved = selectShellDestinationWithAudio(
                                tapped = tapped,
                                currentDestination = selected,
                                currentSplitPane = SplitCockpitPane.CHAT,
                                isSplitCockpitOpen = false,
                                performUiAudio = { captured += it },
                            )
                            selected = resolved.destination
                        },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    val actions = metroOverflowMenuActions(state = state, includeHeaderActions = true)
                    MetroCompactAppBarRow(
                        statusText = "world",
                        actions = actions,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Opening Metro overflow menu emits BUTTON_TAP; selecting secondary destination MAP emits only TAB_SWITCH.
        captured.clear()
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), captured)

        // Re-selecting already-active MAP destination remains completely quiet (zero BUTTON_TAP, zero TAB_SWITCH).
        captured.clear()
        val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("metro_appbar_dest_${NavDestination.MAP.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MAP, selected)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Modal-opening header actions in Metro overflow emit zero BUTTON_TAP.
        val modalTags = listOf(
            "metro_appbar_action_balance",
            "metro_appbar_action_profile",
            "metro_appbar_action_appearance",
            "metro_appbar_action_logout",
        )
        for (tag in modalTags) {
            val _ = composeRule.onNodeWithTag("metro_appbar_more_button").performClick()
            composeRule.waitForIdle()
            captured.clear()
            val _ = composeRule.onNodeWithTag(tag).performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Selecting Metro modal action $tag must emit zero BUTTON_TAP",
                emptyList<UiInteractionSound>(),
                captured,
            )
        }
        assertEquals(1, balanceOpened)
        assertEquals(1, profileOpened)
        assertEquals(1, appearanceOpened)
        assertEquals(1, logoutOpened)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun topBarPocketModeAndPrivacyShieldPillsEmitSingleButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()

        host.setPocketModeEnabled(true)
        host.setPrivacyShieldManualEnabled(true)
        try {
            composeRule.setContent {
                val snack = remember { SnackbarHostState() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        Row {
                            HeaderActionIcons(
                                balance = "L$ 1,000",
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

            // PocketModeHeaderPill applies Modifier.audioClickable; Root.kt must not duplicate BUTTON_TAP.
            captured.clear()
            val _ = composeRule.onNodeWithTag("topbar_pocket_mode_pill").performClick()
            composeRule.waitForIdle()
            assertTrue(!host.pocketModeEnabled.value)
            assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

            // PrivacyShieldHeaderPill applies Modifier.audioClickable; Root.kt must not duplicate BUTTON_TAP.
            captured.clear()
            val _ = composeRule.onNodeWithTag("topbar_privacy_shield_pill").performClick()
            composeRule.waitForIdle()
            assertTrue(!host.privacyShieldState.value.isActive)
            assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)
        } finally {
            host.setPocketModeEnabled(false)
            host.setPrivacyShieldManualEnabled(false)
        }
    }
}
