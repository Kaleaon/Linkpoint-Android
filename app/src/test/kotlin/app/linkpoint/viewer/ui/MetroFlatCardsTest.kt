package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class MetroFlatCardsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val metroPack = LayoutPacks.METRO

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun metroNotificationCardSurfaceStyleUsesBorderlessTonalFillsAndSemanticAccentBars() {
        data class NotificationStateCase(
            val label: String,
            val isActive: Boolean,
            val isUnread: Boolean,
            val isCaution: Boolean,
            val severity: NotificationAlertSeverity?,
            val expectVisibleAccent: Boolean,
        )

        val cases = listOf(
            NotificationStateCase("active-caution", true, true, true, NotificationAlertSeverity.CRITICAL, true),
            NotificationStateCase("active-critical", true, false, false, NotificationAlertSeverity.CRITICAL, true),
            NotificationStateCase("active-warning", true, false, false, NotificationAlertSeverity.WARNING, true),
            NotificationStateCase("active-success", true, false, false, NotificationAlertSeverity.SUCCESS, true),
            NotificationStateCase("active-info", true, false, false, NotificationAlertSeverity.INFO, true),
            NotificationStateCase("active-unread-neutral", true, true, false, null, true),
            NotificationStateCase("inactive-unread-warning", false, true, false, NotificationAlertSeverity.WARNING, true),
            NotificationStateCase("inactive-read-success", false, false, false, NotificationAlertSeverity.SUCCESS, false),
            NotificationStateCase("inactive-read-critical", false, false, false, NotificationAlertSeverity.CRITICAL, false),
            NotificationStateCase("inactive-read-neutral", false, false, false, null, false),
            NotificationStateCase("active-read-neutral", true, false, false, null, false),
        )

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, metroPack)
            val extra = buildLinkpointExtraColors(palette, metroPack)
            val look = LookResolver.resolve(metroPack, cs, extra)
            assertEquals(CardStyle.FLAT, look.look.card)

            for (case in cases) {
                val style = resolveNotificationCardSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    isActive = case.isActive,
                    isUnread = case.isUnread,
                    isCautionCard = case.isCaution,
                    alertSeverity = case.severity,
                    successColor = extra.ok,
                )
                assertNull("${palette.key}/${case.label}: Metro notification card must omit 4-sided border", style.border)
                assertNotEquals(
                    "${palette.key}/${case.label}: Metro notification card must keep opaque tonal fill",
                    Color.Transparent,
                    style.containerColor,
                )
                val accent = style.accentBarColor
                assertNotNull(
                    "${palette.key}/${case.label}: Metro notification card must return explicit accentBarColor (never null)",
                    accent,
                )
                if (case.expectVisibleAccent) {
                    assertNotEquals(
                        "${palette.key}/${case.label}: Metro active/unread notification must show semantic accent bar",
                        Color.Transparent,
                        accent,
                    )
                    val effectiveCardBg = ColorContrast.compositeOver(style.containerColor, cs.background)
                    assertTrue(
                        "${palette.key}/${case.label}: Metro accent bar must meet WCAG AA chrome contrast vs background",
                        ColorContrast.contrastRatio(accent!!, cs.background) >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "${palette.key}/${case.label}: Metro accent bar must meet WCAG AA chrome contrast vs card surface",
                        ColorContrast.contrastRatio(accent, effectiveCardBg) >= ColorContrast.WCAG_AA_CHROME,
                    )
                } else {
                    assertEquals(
                        "${palette.key}/${case.label}: Metro inactive/read neutral notification must use Color.Transparent accent bar",
                        Color.Transparent,
                        accent,
                    )
                }
            }
        }
    }

    @Test
    fun metroRadarCardBorderStyleIsBorderlessWithSelectionAccentBar() {
        val selectionStates = listOf(
            false to false,
            true to false,
            false to true,
            true to true,
        )
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, metroPack)
            val extra = buildLinkpointExtraColors(palette, metroPack)
            val look = LookResolver.resolve(metroPack, cs, extra)
            assertEquals(CardStyle.FLAT, look.look.card)

            for ((isSelected, isConferenceSelected) in selectionStates) {
                val style = resolveRadarCardBorderStyle(
                    look = look,
                    colorScheme = cs,
                    isSelected = isSelected,
                    isConferenceSelected = isConferenceSelected,
                )
                assertNull("${palette.key}: Metro radar card must omit 4-sided border", style.border)
                assertNull("${palette.key}: Metro radar card must omit borderColor", style.borderColor)
                val expectedAccent = if (isSelected || isConferenceSelected) cs.primary else Color.Transparent
                assertEquals(
                    "${palette.key}: Metro radar accentBarColor mismatch for selected=$isSelected conference=$isConferenceSelected",
                    expectedAccent,
                    style.accentBarColor,
                )
            }
        }
    }

    @Test
    fun metroNotificationCardSuppressesInnerSeverityBarAndPreservesClickToRead() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        val activeAlertId = "metro-active-alert"
        val inactiveNoticeId = "metro-inactive-notice"
        val cautionId = "metro-caution"
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = activeAlertId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region Restart",
                    subtitle = "Simulator",
                    body = "Region restarting in 5 minutes.",
                    timestampMs = 1_700_000_000_000L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = inactiveNoticeId,
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Archived Bulletin",
                    subtitle = "Builders Guild",
                    body = "Workshop concluded.",
                    timestampMs = 1_700_000_030_000L,
                    status = NotificationStatus.RESOLVED,
                ),
                NotificationRecord(
                    id = cautionId,
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.SCRIPT_PERMISSION,
                    title = "Debit Request",
                    subtitle = "Tip Jar",
                    body = "Requests debit permission.",
                    timestampMs = 1_700_000_060_000L,
                    status = NotificationStatus.UNREAD,
                    requiresCaution = true,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                NotificationCenterDrawer(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("notification_card_simulator_alert").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_card_group_notice").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notification_card_script_permission").assertIsDisplayed()
        composeRule.onNodeWithTag("notification_severity_accent_$activeAlertId", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("notification_severity_accent_$inactiveNoticeId", useUnmergedTree = true).assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("notification_card_simulator_alert").performClick()
        composeRule.waitForIdle()
        val updatedAlert = host.session.notifications.value.first { it.id == activeAlertId }
        assertEquals(NotificationStatus.READ, updatedAlert.status)
    }

    @Test
    fun metroRadarScreenRendersNearbyAvatarRowCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, SELF_ID)
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = PEER_ID,
                    name = "Alex Mercer",
                    x = 130,
                    y = 128,
                    z = 25,
                    distance = 6.0,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PEOPLE, "radar")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = metroPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    RadarScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Alex Mercer").assertIsDisplayed()
    }

    private companion object {
        val SELF_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val PEER_ID: UUID = UUID.fromString("22222222-3333-4444-5555-666666666666")
    }
}
