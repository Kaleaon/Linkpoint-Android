package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.NavigationLayoutPreset
import app.linkpoint.viewer.data.NavigationLayoutSettings
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.exportSettingsBackup
import app.linkpoint.viewer.data.importSettingsBackup
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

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
}
