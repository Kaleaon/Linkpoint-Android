package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w480dp-h1400dp")
class LoginModeAndGridTilesComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun topModeToggleSwitchesBetweenGridLoginAndOfflineAndRestoresLastOnlineGrid() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.prefs.upsertSavedAccount(
            SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Alice Resident"),
        )
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        host.prefs.saveCachedFavoriteLandmarks(
            Grid.AGNI.key,
            "Alice Resident",
            listOf(CachedFavoriteLandmark("Alice Lounge", "Ahern", 128, 128, 30)),
        )
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Mode toggle is visible at top; online presets + custom tile are directly visible without dropdown.
        val _ = composeRule.onNodeWithTag("login_mode_grid").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_mode_offline").assertIsDisplayed()
        for (preset in Grid.ONLINE_PRESETS) {
            val _ = composeRule.onNodeWithTag("login_preset_grid_${preset.key}").assertExists()
        }
        composeRule.onNodeWithTag("login_preset_grid_${Grid.MY_WORLD.key}").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("login_add_custom_grid").assertExists()

        // Pick OSgrid directly from the wrap-grid tiles.
        val _ = composeRule.onNodeWithTag("login_preset_grid_${Grid.OSGRID.key}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_grid_selector").assertTextContains(Grid.OSGRID.label)

        // Switch to Offline mode -> hides online grid tiles, password, and ToS; shows My World + Browse Offline.
        val _ = composeRule.onNodeWithTag("login_mode_offline").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("login_grid_selector").assertDoesNotExist()
        composeRule.onNodeWithTag("login_password_input").assertDoesNotExist()
        composeRule.onNodeWithTag("login_tos_checkbox").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_display_name_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_enter_button").assertIsDisplayed()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("login_browse_offline_button").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("login_browse_offline_button").assertExists()

        // Switch back to Grid Login -> restores OSgrid as the active online grid.
        val _ = composeRule.onNodeWithTag("login_mode_grid").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_grid_selector").assertTextContains(Grid.OSGRID.label)
        val _ = composeRule.onNodeWithTag("login_password_input").assertExists()
    }

    @Test
    fun topModeToggleRemainsVisibleInLcarsLayoutPack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val lcarsPack = LayoutPacks.ALL.first { it.key == "lcars" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = lcarsPack) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_mode_grid").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("login_mode_offline").assertIsDisplayed()
    }

    @Test
    fun addCustomGridTileOpensAddCustomGridDialogDirectly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_add_custom_grid").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("custom_grid_confirm").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("custom_grid_cancel").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun savedAccountsDropdownShowsAtMostOneContextualRemoveButtonAndConfirmsRemoval() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val alice = SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Alice Resident")
        val bob = SavedAccountProfile(gridKey = Grid.OSGRID.key, gridLabel = Grid.OSGRID.label, residentName = "Bob Builder")
        val _ = host.prefs.upsertSavedAccount(alice)
        val _ = host.prefs.upsertSavedAccount(bob)
        host.savedAccounts.value = host.prefs.loadSavedAccounts()
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = ""

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // No saved profile matches initially -> no Remove button is shown.
        val _ = composeRule.onNodeWithTag("login_saved_accounts_selector").assertIsDisplayed()
        composeRule.onNodeWithTag("login_remove_account_${alice.gridKey}_${alice.residentName}").assertDoesNotExist()
        composeRule.onNodeWithTag("login_remove_account_${bob.gridKey}_${bob.residentName}").assertDoesNotExist()

        // Open saved profile dropdown and pick Alice -> only Alice's contextual Remove button appears.
        val _ = composeRule.onNodeWithTag("login_saved_accounts_selector").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_saved_account_${alice.gridKey}_${alice.residentName}").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_remove_account_${alice.gridKey}_${alice.residentName}").assertIsDisplayed()
        composeRule.onNodeWithTag("login_remove_account_${bob.gridKey}_${bob.residentName}").assertDoesNotExist()

        // Tapping Remove opens ConfirmDestructiveDialog and removes Alice upon confirmation.
        val _ = composeRule.onNodeWithTag("login_remove_account_${alice.gridKey}_${alice.residentName}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("login_remove_account_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(bob.residentName), host.savedAccounts.value.map { it.residentName })
        assertEquals(0, composeRule.onAllNodesWithTag("login_remove_account_${alice.gridKey}_${alice.residentName}").fetchSemanticsNodes().size)
    }

    @Test
    fun offlineModeDisplaysSavedOfflineWorldsSeparatelyFromOnlineGrids() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val customWorld = Grid(
            key = "world:custom-island",
            label = "Custom Island",
            loginUrl = "",
            kind = DestinationKind.LINKPOINT_WORLD,
            worldSeed = 777L,
        )
        val _ = host.prefs.addCustomGrid(customWorld)
        host.customGrids.value = host.prefs.loadCustomGrids()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                LoginScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Custom offline world does not appear in Grid Login mode.
        composeRule.onNodeWithTag("login_custom_grid_${customWorld.key}").assertDoesNotExist()

        // Switching to Offline mode displays both My World and the saved offline world.
        val _ = composeRule.onNodeWithTag("login_mode_offline").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("login_preset_grid_${Grid.MY_WORLD.key}").assertExists()
        val _ = composeRule.onNodeWithTag("login_custom_grid_${customWorld.key}").assertExists().performClick()
        composeRule.waitForIdle()
        assertEquals(customWorld.key, host.prefs.gridKey)
    }

    @Test
    fun pspXmbSilkWaveBackdropFillsOuterRootUnderNonZeroSystemAndImeInsets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PSP_XMB) {
                Box(modifier = Modifier.fillMaxSize().testTag("login_psp_xmb_test_root")) {
                    LoginScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val view = checkNotNull(hostView) { "Expected Compose host view to be attached" }
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 80, 0, 0))
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 64))
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, 240))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()
        val rootBounds = composeRule.onNodeWithTag("login_psp_xmb_test_root").getUnclippedBoundsInRoot()
        val backdropBounds = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").getUnclippedBoundsInRoot()
        val modeToggleBounds = composeRule.onNodeWithTag("login_mode_grid").getUnclippedBoundsInRoot()

        assertEquals(rootBounds.left, backdropBounds.left)
        assertEquals(rootBounds.top, backdropBounds.top)
        assertEquals(rootBounds.right, backdropBounds.right)
        assertEquals(rootBounds.bottom, backdropBounds.bottom)
        assertTrue(
            "Expected inset-padded login content (${modeToggleBounds.top}) to sit below full-bleed backdrop top (${backdropBounds.top})",
            modeToggleBounds.top > backdropBounds.top,
        )
    }
}
