package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NonWorldDetailSummaryDividerGuardComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun policyOmitsSummaryDividerOnlyForRuleAndQuietPacksOnNonHydratingCardInspectors() {
        val cardDestinations = listOf(
            NavDestination.CHAT,
            NavDestination.INVENTORY,
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
        )
        val nonCardDestinations = listOf(
            NavDestination.FRIENDS,
            NavDestination.GROUPS,
        )

        for (style in listOf(CardStyle.RULE, CardStyle.QUIET)) {
            for (dest in cardDestinations) {
                assertFalse(
                    "$style must omit host summary divider for card-backed $dest",
                    shouldShowNonWorldDetailSummaryDivider(style, dest, isDetailHydrating = false),
                )
                assertTrue(
                    "$style must keep host summary divider while $dest is hydrating",
                    shouldShowNonWorldDetailSummaryDivider(style, dest, isDetailHydrating = true),
                )
            }
            for (dest in nonCardDestinations) {
                assertTrue(
                    "$style must keep host summary divider for non-card destination $dest",
                    shouldShowNonWorldDetailSummaryDivider(style, dest, isDetailHydrating = false),
                )
            }
        }

        for (style in CardStyle.entries.filter { it != CardStyle.RULE && it != CardStyle.QUIET }) {
            for (dest in cardDestinations + nonCardDestinations) {
                assertTrue(
                    "Non-rule/non-quiet $style must retain host summary divider for $dest",
                    shouldShowNonWorldDetailSummaryDivider(style, dest, isDetailHydrating = false),
                )
            }
        }
    }

    @Test
    fun swissAndPressSplitHostOmitSummaryDividerForCardInspectorsAndKeepForHydratingAndNonCard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePack by mutableStateOf(LayoutPacks.SWISS)
        var activeDestination by mutableStateOf(NavDestination.CHAT)
        var hydrating by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                NonWorldDetailSidePane(
                    host = app.host,
                    destination = activeDestination,
                    isDetailHydrating = hydrating,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("non_world_detail_summary_divider").assertDoesNotExist()

        for (dest in listOf(
            NavDestination.PARCEL,
            NavDestination.OBJECTS,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
        )) {
            activeDestination = dest
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("non_world_detail_summary_divider").assertDoesNotExist()
        }

        // CardStyle.QUIET (Press) also omits the redundant host divider on card-backed inspectors
        activePack = LayoutPacks.PRESS
        activeDestination = NavDestination.CHAT
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("non_world_detail_summary_divider").assertDoesNotExist()

        // Hydrating skeleton state keeps the host divider even in Swiss Grid
        // SkeletonDetail runs an infinite shimmer animation, so advance frames manually.
        composeRule.mainClock.autoAdvance = false
        try {
            activePack = LayoutPacks.SWISS
            hydrating = true
            repeat(4) {
                ShadowLooper.idleMainLooper()
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
            val _ = composeRule.onNodeWithTag("non_world_detail_summary_divider").assertIsDisplayed()

            // Non-card fallback destination keeps the host divider in Swiss Grid
            hydrating = false
            activeDestination = NavDestination.FRIENDS
            repeat(4) {
                ShadowLooper.idleMainLooper()
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
            val _ = composeRule.onNodeWithTag("non_world_detail_summary_divider").assertIsDisplayed()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }

        // Non-rule pack keeps the host divider on card-backed destinations
        activePack = LayoutPacks.M3_EXPRESSIVE
        activeDestination = NavDestination.CHAT
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("non_world_detail_summary_divider").assertIsDisplayed()
    }
}
