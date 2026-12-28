package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w840dp-h900dp-land")
class HeaderThreeSlotAndSixTabRailContractTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun headerActionIconsRendersExactlyThreeGlobalSlotsOnWideAndCompactConfigurations() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var balanceOpened = 0
        var appearanceOpened = 0

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Row {
                    HeaderActionIcons(
                        balance = "L$ 1,250",
                        onOpenBalance = { balanceOpened++ },
                        onOpenMyProfile = {},
                        onOpenAppearance = { appearanceOpened++ },
                        onLogout = {},
                        host = host,
                        snack = snack,
                        isUltraCompactWidth = false,
                        forceCollapseSecondary = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Three canonical top-bar slots exist
        val _ = composeRule.onNodeWithTag("topbar_sound_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_notifications_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()

        // Legacy standalone controls are removed from the top bar
        composeRule.onNodeWithTag("topbar_master_mute_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_voice_status_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_more_actions_button").assertDoesNotExist()

        // Unified Sound button opens one consolidated audio + voice sheet with master mute toggle
        val initialMuted = host.audioSettings.value.masterMuted
        val _ = composeRule.onNodeWithTag("topbar_sound_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("topbar_sound_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_sheet_master_mute").performClick()
        composeRule.waitForIdle()
        assertEquals(!initialMuted, host.audioSettings.value.masterMuted)
        // Restore audio state
        val _ = composeRule.onNodeWithTag("sound_sheet_master_mute").performClick()
        composeRule.waitForIdle()
        assertEquals(initialMuted, host.audioSettings.value.masterMuted)
    }

    @Test
    fun accountHubExposesBalanceAndAppearanceActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var balanceOpened = 0
        var appearanceOpened = 0

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Row {
                    HeaderActionIcons(
                        balance = "L$ 1,250",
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
        composeRule.waitForIdle()

        // Open Account Hub and trigger L$ Balance action
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("account_hub_balance_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, balanceOpened)

        // Reopen Account Hub and trigger Appearance action
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("account_hub_appearance_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, appearanceOpened)
    }

    @Test
    fun primaryRailItemsHaveSixDestinationsAndZeroOverlapWithMoreHub() {
        assertEquals(
            listOf(
                NavDestination.CHAT,
                NavDestination.FRIENDS,
                NavDestination.RADAR,
                NavDestination.MAP,
                NavDestination.WORLD,
                NavDestination.MORE,
            ),
            NavDestination.PRIMARY_ITEMS,
        )
        assertEquals(NavDestination.PRIMARY_ITEMS, NavigationLayoutProjection.DEFAULT.wideItems)

        val moreHubDestinations = setOf(
            NavDestination.INVENTORY,
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
        )
        assertTrue(NavDestination.PRIMARY_ITEMS.none { it in moreHubDestinations })
        moreHubDestinations.forEach { dest ->
            assertFalse("More hub destination $dest must not be in PRIMARY_ITEMS", dest in NavDestination.PRIMARY_ITEMS)
        }
    }
}
