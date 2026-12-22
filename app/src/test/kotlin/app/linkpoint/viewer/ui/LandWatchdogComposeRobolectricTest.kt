package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.linkpoint.core.model.DetectedRentalSignal
import app.linkpoint.core.model.RentalDetectionSource
import app.linkpoint.core.model.RentalNoticeKind
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.land.LandQuotaAlert
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class LandWatchdogComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quotaHudChipDisplaysPrimAlertAndRoutesOpenAndDismissActions() {
        var opened = false
        var dismissed = false
        val alert = LandQuotaAlert.ParcelPrimQuota(
            throttleKey = "parcel:coral bay:4",
            parcelName = "Sunset Studio",
            totalPrims = 920,
            maxPrims = 1000,
            usagePercent = 92,
            otherCleanTimeMinutes = 10,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LandQuotaHudChip(
                    alert = alert,
                    onOpenTarget = { opened = true },
                    onDismiss = { dismissed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("land_quota_hud_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("land_quota_hud_open_button").performClick()
        assertTrue(opened)
        val _ = composeRule.onNodeWithTag("land_quota_hud_dismiss_button").performClick()
        assertTrue(dismissed)
    }

    @Test
    fun rentLeaseConfirmDialogInvokesConfirmWithEditedValues() {
        var confirmedName = ""
        var confirmedCycle = 0
        val signal = DetectedRentalSignal(
            source = RentalDetectionSource.OBJECT_IM,
            kind = RentalNoticeKind.RECEIPT_OR_RENEWAL,
            rentBoxName = "CasperLet Box #3",
            slurl = "https://maps.secondlife.com/secondlife/Harbor/120/60/25",
            amountLinden = 500,
            estimatedCycleDays = 7,
            estimatedExpiryUtcMs = 1_800_604_800_000L,
            detectedAtUtcMs = 1_800_000_000_000L,
            rawMessage = "Thank you for your payment",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RentLeaseConfirmDialog(
                    signal = signal,
                    onConfirm = { name, _, cycleDays, _ ->
                        confirmedName = name
                        confirmedCycle = cycleDays
                    },
                    onDismiss = {},
                    zoneId = ZoneOffset.UTC,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rent_lease_confirm_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_confirm_track").performClick()
        assertEquals("CasperLet Box #3", confirmedName)
        assertEquals(7, confirmedCycle)
    }

    @Test
    fun landWatchdogPanelContentRendersLeaseCardAndButtons() {
        var teleportedId = ""
        var exportedId = ""
        var deletedId = ""
        val lease = RentLeaseRecord(
            id = "lease-ui-1",
            rentBoxName = "Skyline Penthouse Box",
            parcelName = "Skyline Penthouse",
            slurl = "https://maps.secondlife.com/secondlife/Skyline/100/100/500",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = 1_800_604_800_000L,
            cycleDurationDays = 7,
            amountLinden = 1200,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LandWatchdogPanelContent(
                    leases = listOf(lease),
                    nowMs = 1_800_000_000_000L,
                    onAddLeaseClick = {},
                    onEditLeaseClick = {},
                    onDeleteLeaseClick = { deletedId = it.id },
                    onTeleportLeaseClick = { teleportedId = it.id },
                    onExportCalendarClick = { exportedId = it.id },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("land_watchdog_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_card_lease-ui-1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_teleport_lease-ui-1").performClick()
        val _ = composeRule.onNodeWithTag("rent_lease_calendar_lease-ui-1").performClick()
        val _ = composeRule.onNodeWithTag("rent_lease_delete_lease-ui-1").performClick()
        assertEquals("lease-ui-1", teleportedId)
        assertEquals("lease-ui-1", exportedId)
        assertEquals("lease-ui-1", deletedId)
    }
}
