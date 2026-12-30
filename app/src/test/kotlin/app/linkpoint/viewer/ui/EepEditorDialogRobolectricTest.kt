package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose tests verifying that [EepEditorDialog] pins its mode tabs and
 * action footer outside the inner scrollable slider body, resets scroll on tab switches, and
 * exposes inventory Load and Save actions from Sky, Water, and Day Cycle tabs.
 */
@RunWith(RobolectricTestRunner::class)
class EepEditorDialogRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun mountConstrainedEepEditor(heightDp: Int = 480) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(heightDp.dp),
                ) {
                    EepEditorDialog(
                        host = app.host,
                        onDismiss = {},
                        embeddedInSheet = true,
                    )
                }
            }
        }
    }

    @Test
    fun modeTabsAndFooterStayPinnedWhileSkySlidersScroll() {
        mountConstrainedEepEditor(heightDp = 560)

        val skyTab = composeRule.onNodeWithTag("eep_tab_sky")
        val waterTab = composeRule.onNodeWithTag("eep_tab_water")
        val dayCycleTab = composeRule.onNodeWithTag("eep_tab_day_cycle")
        val loadButton = composeRule.onNodeWithTag("eep_load_inventory_button")
        val saveTrigger = composeRule.onNodeWithTag("eep_open_save_dialog_button")
        val revertButton = composeRule.onNodeWithTag("eep_revert_local")
        val parcelButton = composeRule.onNodeWithTag("eep_apply_parcel")
        val regionButton = composeRule.onNodeWithTag("eep_apply_region")

        val _ = skyTab.assertIsDisplayed().assertIsSelected()
        val _ = waterTab.assertIsDisplayed()
        val _ = dayCycleTab.assertIsDisplayed()
        val _ = loadButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = saveTrigger.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = revertButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = parcelButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = regionButton.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val tabBoundsBefore = skyTab.getUnclippedBoundsInRoot()
        val footerBoundsBefore = composeRule.onNodeWithTag("eep_pinned_footer").getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("eep_tab_body").getUnclippedBoundsInRoot()
        assertTrue(
            "Pinned footer must sit below the scrollable tab body",
            footerBoundsBefore.top >= bodyBounds.bottom - 2.dp,
        )

        // Scroll all the way down to the last Sky slider (17th slider).
        val _ = composeRule.onNodeWithTag("eep_probe_amb").performScrollTo().assertIsDisplayed()

        // Tabs and footer must remain pinned at the exact same vertical coordinates.
        val tabBoundsAfter = skyTab.getUnclippedBoundsInRoot()
        val footerBoundsAfter = composeRule.onNodeWithTag("eep_pinned_footer").getUnclippedBoundsInRoot()
        assertEquals(tabBoundsBefore.top.value, tabBoundsAfter.top.value, 1f)
        assertEquals(footerBoundsBefore.top.value, footerBoundsAfter.top.value, 1f)
        val _ = loadButton.assertIsDisplayed()
        val _ = saveTrigger.assertIsDisplayed()
        val _ = revertButton.assertIsDisplayed()

        // Switching to Day Cycle resets scroll so Day Cycle controls are immediately visible.
        val _ = dayCycleTab.performClick()
        val _ = composeRule.onNodeWithTag("eep_mode_fixed").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_day_scrub").assertIsDisplayed()
        val _ = loadButton.assertIsDisplayed()
        val _ = saveTrigger.assertIsDisplayed()
    }

    @Test
    fun saveDialogIsReachableFromAllTabsAndDefaultsTargetToActiveTab() {
        mountConstrainedEepEditor(heightDp = 480)

        // Sky tab (initial) -> Save dialog defaults to Sky target
        val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("eep_save_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_asset_name_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_save_inventory_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("eep_save_target_sky").assertIsSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_water").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_day_cycle").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_cancel").performClick()

        // Water tab -> Save dialog defaults to Water target
        val _ = composeRule.onNodeWithTag("eep_tab_water").performClick()
        val _ = composeRule.onNodeWithTag("eep_load_inventory_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("eep_save_target_water").assertIsSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_sky").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_cancel").performClick()

        // Day Cycle tab -> Save dialog defaults to Day Cycle target
        val _ = composeRule.onNodeWithTag("eep_tab_day_cycle").performClick()
        val _ = composeRule.onNodeWithTag("eep_load_inventory_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("eep_open_save_dialog_button").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("eep_save_target_day_cycle").assertIsSelected()
        val _ = composeRule.onNodeWithTag("eep_save_target_sky").assertIsNotSelected()
        val _ = composeRule.onNodeWithTag("eep_save_cancel").performClick()
    }
}
