package app.linkpoint.viewer.ui

import android.view.KeyEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * End-to-end Compose Robolectric tests mounting [Main] (`Root`) across compact, medium, and
 * expanded widths to verify live [NavigationLayoutSettings] projection updates (reorder, swap,
 * hide, preset, reset, settings backup restore) and dynamic `MoreScreen` recovery of hidden tabs.
 */
@RunWith(RobolectricTestRunner::class)
class RootNavigationLayoutProjectionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @After
    fun tearDown() {
        val host = testHost()
        host.setCompactGroupsSlot("")
        host.resetNavigationLayoutSettings()
    }

    private fun mountMain() {
        val host = testHost()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Main(
                    host = host,
                    state = ConnectionState.CONNECTED,
                    worldViewportOverride = { _, _, _, _ ->
                        Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactRootUpdatesLiveForSwapHidePresetResetAndSurfacesHiddenTabsInMoreScreen() {
        val host = testHost()
        host.setCompactGroupsSlot("")
        host.resetNavigationLayoutSettings()
        mountMain()

        // Default compact bar renders Chat, Friends, Map, World, Inventory, More (not Groups or Radar).
        val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_map").assertIsDisplayed()
        composeRule.onAllNodesWithTag("nav_tab_groups").assertCountEquals(0)
        composeRule.onAllNodesWithTag("nav_tab_radar").assertCountEquals(0)

        // Swap Groups into Map slot -> live compact bar immediately swaps Map for Groups.
        composeRule.runOnUiThread {
            host.updateNavigationLayoutSettings {
                it.swap(NavigationLayoutSettings.KEY_MAP, NavigationLayoutSettings.KEY_GROUPS)
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertIsDisplayed()
        composeRule.onAllNodesWithTag("nav_tab_map").assertCountEquals(0)

        // Hide Inventory -> removed from compact bar while World and More remain visible.
        composeRule.runOnUiThread {
            host.updateNavigationLayoutSettings {
                it.withHidden(NavigationLayoutSettings.KEY_INVENTORY, true)
            }
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("nav_tab_inventory").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_world").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_more").assertIsDisplayed()

        // Open More hub -> both hidden Inventory and displaced Map surface for recovery.
        val _ = composeRule.onNodeWithTag("nav_tab_more").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_item_inventory").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("more_item_nav_map").performScrollTo().assertIsDisplayed()

        // Apply EXPLORER preset -> Map, Inventory, and People appear in compact bar; Radar & Groups stay absent.
        composeRule.runOnUiThread {
            host.applyNavigationLayoutPreset(NavigationLayoutPreset.EXPLORER)
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("nav_tab_radar").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_map").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_people").assertIsDisplayed()
        composeRule.onAllNodesWithTag("nav_tab_groups").assertCountEquals(0)

        // Reset -> restores default 6 compact tabs.
        composeRule.runOnUiThread {
            host.resetNavigationLayoutSettings()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_map").assertIsDisplayed()
        composeRule.onAllNodesWithTag("nav_tab_radar").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun mediumWideRailReflectsLiveHidePresetAndReset() {
        val host = testHost()
        host.setCompactGroupsSlot("")
        host.resetNavigationLayoutSettings()
        mountMain()

        // Default wide rail projects a 6-slot primary slice (Chat, Friends, Map, World, Inventory, More).
        val _ = composeRule.onNodeWithTag("nav_tab_map").assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertExists()
        composeRule.onAllNodesWithTag("nav_tab_groups").assertCountEquals(0)
        composeRule.onAllNodesWithTag("nav_tab_outfits").assertCountEquals(0)

        // Apply EXPLORER preset -> wide rail still projects a 6-slot primary slice
        // (World, Map, Chat, Inventory, Friends, More), keeping Groups and Outfits off-rail.
        composeRule.runOnUiThread {
            host.applyNavigationLayoutPreset(NavigationLayoutPreset.EXPLORER)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_map").assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertExists()
        composeRule.onAllNodesWithTag("nav_tab_groups").assertCountEquals(0)
        composeRule.onAllNodesWithTag("nav_tab_outfits").assertCountEquals(0)

        // Hide Outfits (off-rail) and Inventory (on-rail) -> Inventory leaves the 6-slot rail
        // and Groups promotes into the freed slot while World and More remain visible.
        composeRule.runOnUiThread {
            host.updateNavigationLayoutSettings {
                it.withHidden(NavigationLayoutSettings.KEY_OUTFITS, true)
                    .withHidden(NavigationLayoutSettings.KEY_INVENTORY, true)
            }
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("nav_tab_outfits").assertCountEquals(0)
        composeRule.onAllNodesWithTag("nav_tab_inventory").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_world").assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_more").assertExists()

        // Reset restores the default 6-slot wide rail.
        composeRule.runOnUiThread {
            host.resetNavigationLayoutSettings()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_map").assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertExists()
        composeRule.onAllNodesWithTag("nav_tab_groups").assertCountEquals(0)
        composeRule.onAllNodesWithTag("nav_tab_outfits").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun mediumWideRailSelectsMoreWhenOffRailDestinationOpenedFromMoreHub() {
        val host = testHost()
        host.setCompactGroupsSlot("")
        host.resetNavigationLayoutSettings()
        mountMain()

        // Open More hub and select off-rail Groups -> More stays selected in wide rail semantics.
        val _ = composeRule.onNodeWithTag("nav_tab_more").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_item_groups").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("nav_tab_more").assertIsSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_world").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("nav_tab_chat").assertIsNotSelected()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun expandedRootSyncsAndRerendersNavigationLayoutAfterSettingsBackupRestore() {
        val host = testHost()
        host.setCompactGroupsSlot("")
        host.resetNavigationLayoutSettings()
        mountMain()

        // Configure a custom layout (EXPLORER + hidden Inventory) and export backup.
        val customLayout = NavigationLayoutPreset.EXPLORER.toSettings()
            .withHidden(NavigationLayoutSettings.KEY_INVENTORY, true)
        composeRule.runOnUiThread {
            host.updateNavigationLayoutSettings { customLayout }
        }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("nav_tab_inventory").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertExists()
        composeRule.onAllNodesWithTag("nav_tab_outfits").assertCountEquals(0)

        val backup = host.prefs.exportSettingsBackup(
            appVersion = "2.5.0",
            now = Instant.parse("2026-12-27T12:00:00Z"),
        )

        // Reset back to Default and confirm the default 6-slot wide rail returns in live shell.
        composeRule.runOnUiThread {
            host.resetNavigationLayoutSettings()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_map").assertExists()
        val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertExists()
        composeRule.onAllNodesWithTag("nav_tab_groups").assertCountEquals(0)

        // Import backup and trigger reloadPreferencesFromStore() -> host flow and live Root re-render.
        composeRule.runOnUiThread {
            val importResult = host.prefs.importSettingsBackup(
                backup,
                setOf(SettingsCategory.APPEARANCE_UI),
            )
            assertTrue(importResult.appliedEntryCount >= 1)
            host.reloadPreferencesFromStore()
        }
        composeRule.waitForIdle()

        assertEquals(customLayout, host.navigationLayoutSettings.value)
        composeRule.onAllNodesWithTag("nav_tab_inventory").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_groups").assertExists()
        composeRule.onAllNodesWithTag("nav_tab_outfits").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun hiddenChatStartupKeypadBackAndDisconnectedSafeHomeRouteToFirstVisibleTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setCompactGroupsSlot("")
        host.updateNavigationLayoutSettings {
            NavigationLayoutSettings.DEFAULT.withHidden(NavigationLayoutSettings.KEY_CHAT, true)
        }
        val softKeyHost = SoftKeyHost()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalKeypadMode provides KeypadModeState(
                    hasNoTouchscreen = true,
                    hasDpadNavigation = true,
                    has12KeyKeyboard = true,
                ),
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.DISCONNECTED,
                        worldViewportOverride = { _, _, _, onExit ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport")) {
                                Button(
                                    onClick = onExit,
                                    modifier = Modifier.testTag("stub_world_exit"),
                                ) {
                                    Text("Exit World")
                                }
                            }
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Boots directly onto Friends (first visible primary tab) instead of hidden Chat,
        // and hides the right Back soft key while on that home destination.
        composeRule.onAllNodesWithTag("nav_tab_chat").assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("nav_tab_people").assertIsSelected()
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("")

        // Navigating to World shows the right Back soft key, and invoking it returns to Friends.
        val _ = composeRule.onNodeWithTag("nav_tab_world").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_world").assertIsSelected()
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals(app.getString(UiComponentsR.string.shell_soft_key_back))
        composeRule.runOnIdle {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_people").assertIsSelected()
        val _ = composeRule.onNodeWithTag("soft_key_right").assertTextEquals("")

        // Foreground World viewport exit routes to Friends, never hidden Chat.
        val _ = composeRule.onNodeWithTag("nav_tab_world").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("stub_world_exit").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_people").assertIsSelected()

        // Disconnected Safe Home recovery routes to Friends, never hidden Chat.
        val _ = composeRule.onNodeWithTag("nav_tab_world").performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            runBlocking {
                host.errorRecoveryManager.setOnlineStatus(true)
                host.errorRecoveryManager.enqueueRetry(
                    category = "network",
                    code = "NET_HIDDEN_CHAT_SAFE_HOME",
                    description = "Simulated disconnected recovery",
                    maxRetries = 1,
                    reportErrorOnFailure = true,
                ) {
                    throw IOException("simulated failure")
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(app.getString(WorldToolsR.string.shell_error_recovery_safe_home)).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_people").assertIsSelected()
        composeRule.onAllNodesWithTag("nav_tab_chat").assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun builderPresetBootsIntoWorldAndPipExitNavigatesToNextVisibleNonWorldTab() {
        val host = testHost()
        host.setCompactGroupsSlot("")
        host.applyNavigationLayoutPreset(NavigationLayoutPreset.BUILDER)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Main(
                    host = host,
                    state = ConnectionState.CONNECTED,
                    isInPictureInPictureMode = true,
                    worldViewportOverride = { _, _, _, onExit ->
                        Box(Modifier.fillMaxSize().testTag("stub_pip_world_viewport")) {
                            Button(
                                onClick = onExit,
                                modifier = Modifier.testTag("stub_pip_world_exit"),
                            ) {
                                Text("Exit PiP")
                            }
                        }
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // BUILDER places WORLD first, so PiP boots directly into the 3D viewport.
        val _ = composeRule.onNodeWithTag("stub_pip_world_viewport").assertIsDisplayed()

        // Exiting PiP viewport routes to INVENTORY (the first visible non-WORLD tab in BUILDER).
        val _ = composeRule.onNodeWithTag("stub_pip_world_exit").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("nav_tab_inventory").assertIsSelected()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun rootDestinationBodyViewportExitNeverRoutesToHiddenChatInForegroundOrBackground() {
        val host = testHost()
        val hiddenChatProjection = NavigationLayoutSettings.DEFAULT
            .withHidden(NavigationLayoutSettings.KEY_CHAT, true)
            .toProjection()
        val expectedExit = resolveWorldViewportExitDestination(
            navLayout = hiddenChatProjection,
            chromeMode = RenderedNavChromeMode.COMPACT_BAR,
        )
        assertEquals(NavDestination.FRIENDS, expectedExit)

        var currentDest by androidx.compose.runtime.mutableStateOf(NavDestination.MORE)
        var capturedExitCallback: (() -> Unit)? = null
        var selectedDestination: NavDestination? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                RootDestinationBody(
                    host = host,
                    currentDestination = currentDest,
                    isZen = false,
                    canSplit = false,
                    splitMode = SplitCockpitMode.NONE,
                    splitCockpitEnabled = false,
                    mountWorldViewport = true,
                    returnDestination = null,
                    toggleZen = {},
                    onExpandSplitCockpit = {},
                    onSelectDestination = { selectedDestination = it },
                    onReturnToDestination = {},
                    visibleNavDestinations = hiddenChatProjection.compactItems,
                    worldViewportExitDestination = expectedExit,
                    worldViewport = { _, _, _, onExit ->
                        capturedExitCallback = onExit
                        Box(Modifier.fillMaxSize().testTag("stub_body_world_viewport"))
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Background viewport exit callback (currentDestination != WORLD) routes to Friends.
        composeRule.runOnIdle {
            checkNotNull(capturedExitCallback).invoke()
        }
        assertEquals(NavDestination.FRIENDS, selectedDestination)

        // Foreground viewport exit callback (currentDestination == WORLD) also routes to Friends.
        selectedDestination = null
        capturedExitCallback = null
        composeRule.runOnIdle {
            currentDest = NavDestination.WORLD
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            checkNotNull(capturedExitCallback).invoke()
        }
        assertEquals(NavDestination.FRIENDS, selectedDestination)
    }
}
