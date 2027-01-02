package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.SafetyWatchlistTier
import app.linkpoint.viewer.BouncerBatchAction
import app.linkpoint.viewer.BouncerBatchTarget
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.removeSafetyWatchlistEntry
import app.linkpoint.viewer.safetyWatchlist
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.upsertSafetyWatchlistEntry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class PeopleRadarBouncerAndWatchlistRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun watchlistFilterIsolatesFlaggedAvatarsAndShowsTierBadges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val hostileId = UUID.fromString("aaaaaaaa-1111-1111-1111-111111111111")
        val innocentId = UUID.fromString("bbbbbbbb-2222-2222-2222-222222222222")

        val _ = host.upsertSafetyWatchlistEntry(
            avatarId = hostileId,
            displayName = "Kaelen Voss",
            tier = SafetyWatchlistTier.HOSTILE,
            anomalyKinds = setOf(GriefGuardAnomalyKind.PARTICLE_FLOOD),
        )
        try {
            setSessionFlow(
                host.session,
                "_nearby",
                listOf(
                    NearbyAvatar(id = hostileId, name = "Kaelen Voss", x = 132, y = 128, z = 25, distance = 10.0),
                    NearbyAvatar(id = innocentId, name = "Friendly Resident", x = 130, y = 128, z = 25, distance = 5.0),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RadarScreen(host = host)
                }
            }

            composeRule.onNodeWithTag("radar_watchlist_tier_badge_$hostileId").assertIsDisplayed()
            composeRule.onNodeWithTag("radar_filter_toggle").performClick()
            composeRule.onNodeWithTag("radar_filter_watchlist").performClick()

            composeRule.onNodeWithTag("radar_row_$hostileId").assertIsDisplayed()
            assertEquals(
                0,
                composeRule.onAllNodesWithTag("radar_row_$innocentId").fetchSemanticsNodes().size,
            )
        } finally {
            val _ = host.removeSafetyWatchlistEntry(hostileId)
        }
    }

    @Test
    fun bouncerModeSelectsMultipleAvatarsExcludesSelfAndOpensSingleConfirmationSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val targetA = UUID.fromString("cccccccc-3333-3333-3333-333333333333")
        val targetB = UUID.fromString("dddddddd-4444-4444-4444-444444444444")
        val selfId = host.session.selfId

        try {
            setSessionFlow(
                host.session,
                "_nearby",
                buildList {
                    if (selfId != null) {
                        add(NearbyAvatar(id = selfId, name = "Local Self", x = 128, y = 128, z = 25, distance = 0.0))
                    }
                    add(NearbyAvatar(id = targetA, name = "Vex Disruptor", x = 135, y = 128, z = 25, distance = 7.0))
                    add(NearbyAvatar(id = targetB, name = "NullPointer Bot", x = 140, y = 128, z = 25, distance = 12.0))
                },
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RadarScreen(host = host)
                }
            }

            composeRule.onNodeWithTag("radar_filter_toggle").performClick()
            composeRule.onNodeWithTag("radar_filter_chip_strip")
                .performScrollToNode(hasTestTag("radar_bouncer_mode_toggle"))
            composeRule.onNodeWithTag("radar_bouncer_mode_toggle").performClick()

            if (selfId != null) {
                composeRule.onNodeWithTag("radar_row_$selfId").performClick()
                assertEquals(
                    0,
                    composeRule.onAllNodesWithTag("radar_bouncer_deck").fetchSemanticsNodes().size,
                )
            }

            composeRule.onNodeWithTag("radar_row_$targetA").performClick()
            composeRule.onNodeWithTag("radar_row_$targetB").performClick()

            composeRule.onNodeWithTag("radar_bouncer_deck").assertIsDisplayed()
            composeRule.onNodeWithText("2 selected").assertIsDisplayed()

            composeRule.onNodeWithTag("radar_bouncer_contain_btn").performClick()
            composeRule.onNodeWithTag("radar_bouncer_confirm_dialog").assertIsDisplayed()
            composeRule.onNodeWithTag("radar_bouncer_confirm_skipped").assertIsDisplayed()

            composeRule.onNodeWithTag("radar_bouncer_confirm_btn").performClick()
            composeRule.waitForIdle()

            val watchlistIds = host.safetyWatchlist.value.avatarIds
            assertTrue(targetA in watchlistIds)
            assertTrue(targetB in watchlistIds)
            if (selfId != null) {
                assertTrue(selfId !in watchlistIds)
            }
        } finally {
            val _ = host.removeSafetyWatchlistEntry(targetA)
            val _ = host.removeSafetyWatchlistEntry(targetB)
        }
    }

    @Test
    fun rlvaHideNamesDisablesWatchlistFilterAndHidesTierBadges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val targetId = UUID.fromString("eeeeeeee-5555-5555-5555-555555555555")
        val _ = host.upsertSafetyWatchlistEntry(
            avatarId = targetId,
            displayName = "Hidden Threat",
            tier = SafetyWatchlistTier.BAN_ON_SIGHT,
        )
        host.setRlvaEnabled(true)
        try {
            val _ = host.session.rlva.processCommand(
                UUID.randomUUID(),
                "Lock",
                "@shownames=n",
            )
            setSessionFlow(
                host.session,
                "_nearby",
                listOf(
                    NearbyAvatar(id = targetId, name = "Hidden Threat", x = 132, y = 128, z = 25, distance = 8.0),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RadarScreen(host = host)
                }
            }

            assertEquals(
                0,
                composeRule.onAllNodesWithTag("radar_watchlist_tier_badge_$targetId").fetchSemanticsNodes().size,
            )
            composeRule.onNodeWithTag("radar_filter_toggle").performClick()
            composeRule.onNodeWithTag("radar_filter_watchlist").assertIsNotEnabled()
        } finally {
            host.setRlvaEnabled(false)
            val _ = host.removeSafetyWatchlistEntry(targetId)
        }
    }

    @Test
    fun bouncerConfirmSheetShowsErrorTextAndSemanticsForInvalidBanHours() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedError = app.getString(
            FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_hours_invalid,
        )
        val targetId = UUID.fromString("ffffffff-6666-6666-6666-666666666666")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                BouncerBatchConfirmSheet(
                    pending = PendingBouncerBatchAction(
                        action = BouncerBatchAction.PARCEL_BAN,
                        targets = listOf(
                            BouncerBatchTarget(
                                avatarId = targetId,
                                displayName = "Vex Disruptor",
                            ),
                        ),
                    ),
                    isConnected = true,
                    canModerateParcelAvatars = true,
                    canModerateLand = true,
                    canManageEstate = false,
                    hideNames = false,
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }

        val hoursInput = composeRule.onNodeWithTag("radar_bouncer_ban_hours_input")
        val confirmButton = composeRule.onNodeWithTag("radar_bouncer_confirm_btn")

        assertNull(hoursInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error))
        composeRule.onNodeWithText(expectedError).assertDoesNotExist()
        confirmButton.assertIsEnabled()

        hoursInput.performTextClearance()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(expectedError).assertIsDisplayed()
        assertEquals(
            expectedError,
            hoursInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error),
        )
        confirmButton.assertIsNotEnabled()

        hoursInput.performTextReplacement("0")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(expectedError).assertIsDisplayed()
        assertEquals(
            expectedError,
            hoursInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error),
        )
        confirmButton.assertIsNotEnabled()

        hoursInput.performTextReplacement("9999")
        composeRule.waitForIdle()
        composeRule.onNodeWithText(expectedError).assertIsDisplayed()
        assertEquals(
            expectedError,
            hoursInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error),
        )
        confirmButton.assertIsNotEnabled()

        hoursInput.performTextReplacement("24")
        composeRule.waitForIdle()
        assertNull(hoursInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error))
        composeRule.onNodeWithText(expectedError).assertDoesNotExist()
        confirmButton.assertIsEnabled()
    }
}
