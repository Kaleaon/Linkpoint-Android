package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class RadarInlineMetadataAndAgeAlertsRobolectricTest {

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
    fun radarCardShowsInlineAgeDwellTimeStatusBadgesAndAgeAlertIndicator() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val nowMs = System.currentTimeMillis()
        host.setRadarAlertYoungAvatarEnabled(true)
        host.setRadarAlertYoungAvatarMaxDays(7)
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = avatarId,
                    name = "Aria Vance",
                    x = 134,
                    y = 132,
                    z = 25,
                    distance = 12.0,
                    firstSeenMs = nowMs - 134_000L,
                    ageDays = 3,
                    isSitting = true,
                    isTyping = true,
                    isOnSameParcel = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                RadarScreen(host = host)
            }
        }

        composeRule.onNodeWithText("Age 3d", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("radar_young_avatar_badge_$avatarId").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_sitting_badge_$avatarId").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_typing_badge_$avatarId").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_on_parcel_badge_$avatarId").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_filter_chip_strip").performScrollToNode(hasTestTag("radar_filter_same_parcel"))
        composeRule.onNodeWithTag("radar_filter_same_parcel").assertIsDisplayed()
        composeRule.onNodeWithTag("radar_filter_chip_strip").performScrollToNode(hasTestTag("radar_age_alert_indicator"))
        composeRule.onNodeWithTag("radar_age_alert_indicator").assertIsDisplayed()
    }

    @Test
    fun rlvaRestrictionsHideAgeAndParcelMetadataOnRadar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val avatarId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val nowMs = System.currentTimeMillis()
        host.setRadarAlertYoungAvatarEnabled(true)
        host.setRadarAlertYoungAvatarMaxDays(7)
        host.setRlvaEnabled(true)
        try {
            val _ = host.session.rlva.processCommand(
                UUID.randomUUID(),
                "Lock",
                "@shownames=n,showloc=n",
            )
            setSessionFlow(
                host.session,
                "_nearby",
                listOf(
                    NearbyAvatar(
                        id = avatarId,
                        name = "Aria Vance",
                        x = 134,
                        y = 132,
                        z = 25,
                        distance = 12.0,
                        firstSeenMs = nowMs - 60_000L,
                        ageDays = 3,
                        isSitting = true,
                        isTyping = false,
                        isOnSameParcel = true,
                    ),
                ),
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    RadarScreen(host = host)
                }
            }

            assertEquals(0, composeRule.onAllNodesWithTag("radar_young_avatar_badge_$avatarId").fetchSemanticsNodes().size)
            assertEquals(0, composeRule.onAllNodesWithTag("radar_on_parcel_badge_$avatarId").fetchSemanticsNodes().size)
            composeRule.onNodeWithTag("radar_sitting_badge_$avatarId").assertIsDisplayed()
            composeRule.onNodeWithTag("radar_filter_chip_strip").performScrollToNode(hasTestTag("radar_filter_same_parcel"))
            composeRule.onNodeWithTag("radar_filter_same_parcel").assertIsNotEnabled()
            assertEquals(0, composeRule.onAllNodesWithTag("radar_age_alert_indicator").fetchSemanticsNodes().size)
        } finally {
            host.session.rlva.clearAll()
            host.setRlvaEnabled(false)
        }
    }

    @Test
    fun radarAlertsSheetConfiguresYoungAvatarAlertAndThreshold() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRadarAlertYoungAvatarEnabled(false)
        host.setRadarAlertYoungAvatarMaxDays(7)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                RadarScreen(host = host)
            }
        }

        composeRule.onNodeWithTag("radar_filter_chip_strip").performScrollToNode(hasTestTag("radar_alerts_chip"))
        composeRule.onNodeWithTag("radar_alerts_chip").performClick()
        composeRule.onNodeWithTag("radar_alert_young_avatar_switch").performScrollTo().performClick()
        assertTrue(host.radarAlertYoungAvatarEnabled.value)

        composeRule.onNodeWithTag("radar_alert_young_avatar_preset_14").performScrollTo().performClick()
        assertEquals(14, host.radarAlertYoungAvatarMaxDays.value)

        composeRule.onNodeWithTag("radar_alert_young_avatar_increment").performScrollTo().performClick()
        assertEquals(15, host.radarAlertYoungAvatarMaxDays.value)
    }

    @Test
    fun radarAlertSheetChipsEmitOnlyModalOpenWithoutOverlappingTapAudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousEnabled = host.radarAlertYoungAvatarEnabled.value
        val previousMaxDays = host.radarAlertYoungAvatarMaxDays.value
        host.setRadarAlertYoungAvatarEnabled(true)
        host.setRadarAlertYoungAvatarMaxDays(7)

        val captured = mutableListOf<UiInteractionSound>()
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        RadarScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("radar_filter_toggle").performClick()
            composeRule.waitForIdle()

            // Age alert indicator chip opens RadarPresenceAlertsBottomSheet with only DRAWER_OPEN.
            val _ = composeRule.onNodeWithTag("radar_filter_chip_strip")
                .performScrollToNode(hasTestTag("radar_age_alert_indicator"))
            composeRule.waitForIdle()
            captured.clear()
            val _ = composeRule.onNodeWithTag("radar_age_alert_indicator").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("radar_alerts_sheet").assertIsDisplayed()
            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

            // Dismiss the alerts sheet before testing the main alerts chip.
            val _ = composeRule.onNodeWithTag("radar_alerts_sheet_close").performClick()
            composeRule.waitForIdle()

            // Alerts chip opens RadarPresenceAlertsBottomSheet with only DRAWER_OPEN.
            val _ = composeRule.onNodeWithTag("radar_filter_chip_strip")
                .performScrollToNode(hasTestTag("radar_alerts_chip"))
            composeRule.waitForIdle()
            captured.clear()
            val _ = composeRule.onNodeWithTag("radar_alerts_chip").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("radar_alerts_sheet").assertIsDisplayed()
            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        } finally {
            host.setRadarAlertYoungAvatarEnabled(previousEnabled)
            host.setRadarAlertYoungAvatarMaxDays(previousMaxDays)
        }
    }
}
