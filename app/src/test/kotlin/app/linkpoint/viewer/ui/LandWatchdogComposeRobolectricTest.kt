package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.DetectedRentalSignal
import app.linkpoint.core.model.RentalDetectionSource
import app.linkpoint.core.model.RentalNoticeKind
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.land.LandQuotaAlert
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
class LandWatchdogComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        composeRule.onNodeWithTag("rent_lease_card_lease-ui-1").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("land_watchdog_upcoming_accordion").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rent_lease_card_lease-ui-1").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_teleport_lease-ui-1").performClick()
        val _ = composeRule.onNodeWithTag("rent_lease_calendar_lease-ui-1").performClick()
        val _ = composeRule.onNodeWithTag("rent_lease_delete_lease-ui-1").performClick()
        assertEquals("lease-ui-1", teleportedId)
        assertEquals("lease-ui-1", exportedId)
        assertEquals("lease-ui-1", deletedId)
    }

    @Test
    fun rentLeaseEditorDialogUsesNativeExpiryPickersAndNumericCycleInput() {
        var savedLease: RentLeaseRecord? = null
        val initialLease = RentLeaseRecord(
            id = "lease-edit-1",
            rentBoxName = "CasperLet #9",
            parcelName = "Harbor Loft",
            slurl = "https://maps.secondlife.com/secondlife/Harbor/128/64/25",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = 1_800_604_800_000L,
            cycleDurationDays = 7,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RentLeaseEditorDialog(
                    initial = initialLease,
                    defaultSlurl = "",
                    defaultParcelName = "",
                    onSave = { savedLease = it },
                    onDismiss = {},
                    zoneId = ZoneOffset.UTC,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rent_lease_editor_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_editor_expiry_date").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_editor_expiry_time").assertIsDisplayed()

        // Open and confirm native DatePickerDialog for lease expiry.
        val _ = composeRule.onNodeWithTag("rent_lease_editor_expiry_date").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rent_lease_editor_expiry_date_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_editor_expiry_date_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rent_lease_editor_expiry_date_dialog").assertDoesNotExist()

        // Open and confirm native TimePicker dialog for lease expiry.
        val _ = composeRule.onNodeWithTag("rent_lease_editor_expiry_time").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rent_lease_editor_expiry_time_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_editor_expiry_time_confirm").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rent_lease_editor_expiry_time_dialog").assertDoesNotExist()

        // Verify cycle input filters non-digits and saves numeric value.
        composeRule.onNodeWithTag("rent_lease_editor_cycle").performTextClearance()
        composeRule.onNodeWithTag("rent_lease_editor_cycle").performTextInput("14d")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rent_lease_editor_cycle").assertTextContains("14")

        val _ = composeRule.onNodeWithTag("rent_lease_editor_save").performClick()
        composeRule.waitForIdle()

        assertEquals("CasperLet #9", savedLease?.rentBoxName)
        assertEquals(14, savedLease?.cycleDurationDays)
        assertEquals(1_800_604_800_000L, savedLease?.expiryTimeUtcMs)
    }

    @Test
    fun quotaHudChipExposesAssertiveLiveRegionWithoutMergingActionsAndReflowsAtNarrowLargeText() {
        var opened = false
        var dismissed = false
        val alert = LandQuotaAlert.ParcelPrimQuota(
            throttleKey = "parcel:coral bay:4",
            parcelName = "Sunset Studio Gallery & Sandbox",
            totalPrims = 920,
            maxPrims = 1000,
            usagePercent = 92,
            otherCleanTimeMinutes = 10,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        LandQuotaHudChip(
                            alert = alert,
                            onOpenTarget = { opened = true },
                            onDismiss = { dismissed = true },
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("land_quota_hud_alert_message")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        val openButton = composeRule.onNodeWithTag("land_quota_hud_open_button").assertIsDisplayed()
        val dismissButton = composeRule.onNodeWithTag("land_quota_hud_dismiss_button").assertIsDisplayed()

        assertNull(openButton.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        assertNull(dismissButton.fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
        assertTrue(openButton.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue(dismissButton.getUnclippedBoundsInRoot().width >= 48.dp)
        assertTrue(dismissButton.getUnclippedBoundsInRoot().height >= 48.dp)

        val _ = openButton.performClick()
        val _ = dismissButton.performClick()
        assertTrue(opened)
        assertTrue(dismissed)
    }

    @Test
    fun rentLeaseConfirmDialogBindsExpiryErrorAnnouncesBannerAndStacksAtNarrowLargeText() {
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
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        RentLeaseConfirmDialog(
                            signal = signal,
                            onConfirm = { _, _, _, _ -> },
                            onDismiss = {},
                            zoneId = ZoneOffset.UTC,
                        )
                    }
                }
            }
        }

        val expiryField = composeRule.onNodeWithTag("rent_lease_confirm_expiry_field")
        val cycleField = composeRule.onNodeWithTag("rent_lease_confirm_cycle_field")
        val expiryBounds = expiryField.getUnclippedBoundsInRoot()
        val cycleBounds = cycleField.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected cycle field (${cycleBounds.top}) to stack below expiry field (${expiryBounds.bottom}) at 2.0x fontScale",
            cycleBounds.top >= expiryBounds.bottom,
        )

        val _ = expiryField.performScrollTo()
        expiryField.performTextClearance()
        expiryField.performTextInput("invalid-date")
        val _ = composeRule.onNodeWithTag("rent_lease_confirm_track").performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Use YYYY-MM-DD HH:MM for the expiry time.",
            expiryField.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error),
        )
        val _ = composeRule.onNodeWithTag("rent_lease_confirm_error_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        val _ = expiryField.performScrollTo()
        expiryField.performTextClearance()
        expiryField.performTextInput("2027-01-25 00:00")
        composeRule.waitForIdle()

        assertNull(expiryField.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error))
        composeRule.onNodeWithTag("rent_lease_confirm_error_banner").assertDoesNotExist()
    }

    @Test
    fun rentLeaseEditorDialogBindsBlankNameErrorAndAnnouncesAssertiveBanner() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RentLeaseEditorDialog(
                    initial = null,
                    defaultSlurl = "",
                    defaultParcelName = "",
                    onSave = {},
                    onDismiss = {},
                    zoneId = ZoneOffset.UTC,
                )
            }
        }

        val nameField = composeRule.onNodeWithTag("rent_lease_editor_name")
        val _ = composeRule.onNodeWithTag("rent_lease_editor_save").performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Enter a rent box or parcel name.",
            nameField.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error),
        )
        val _ = composeRule.onNodeWithTag("rent_lease_editor_error_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

        val _ = nameField.performScrollTo()
        nameField.performTextInput("Harbor Box #1")
        composeRule.waitForIdle()

        assertNull(nameField.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Error))
        composeRule.onNodeWithTag("rent_lease_editor_error_banner").assertDoesNotExist()
    }

    @Test
    fun rentLeaseCardShowsUrgentBadgeLeaseScopedChipLabelsAndReflowsAtNarrowLargeText() {
        val nowMs = 1_800_000_000_000L
        val urgentLease = RentLeaseRecord(
            id = "lease-urgent",
            rentBoxName = "Harbor Penthouse Rent Box",
            parcelName = "Harbor Penthouse",
            slurl = "https://maps.secondlife.com/secondlife/Harbor/100/100/50",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = nowMs + 6L * 60L * 60_000L,
            cycleDurationDays = 7,
        )
        val fallbackLease = RentLeaseRecord(
            id = "lease-fallback",
            rentBoxName = "",
            parcelName = "Coral Bay Loft",
            slurl = "",
            gridScope = "secondlife_agni",
            expiryTimeUtcMs = nowMs + 72L * 60L * 60_000L,
            cycleDurationDays = 14,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        LandWatchdogPanelContent(
                            leases = listOf(urgentLease, fallbackLease),
                            nowMs = nowMs,
                            onAddLeaseClick = {},
                            onEditLeaseClick = {},
                            onDeleteLeaseClick = {},
                            onTeleportLeaseClick = {},
                            onExportCalendarClick = {},
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("rent_lease_title_lease-urgent").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rent_lease_urgent_badge_lease-urgent")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Urgent")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Urgent"))
        composeRule.onNodeWithTag("rent_lease_urgent_badge_lease-fallback").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("rent_lease_teleport_lease-urgent")
            .assertContentDescriptionEquals("Teleport to Harbor Penthouse Rent Box")
        val _ = composeRule.onNodeWithTag("rent_lease_calendar_lease-urgent")
            .assertContentDescriptionEquals("Export Harbor Penthouse Rent Box to calendar")
        val _ = composeRule.onNodeWithTag("rent_lease_edit_lease-urgent")
            .assertContentDescriptionEquals("Edit Harbor Penthouse Rent Box")
        val _ = composeRule.onNodeWithTag("rent_lease_delete_lease-urgent")
            .assertContentDescriptionEquals("Delete Harbor Penthouse Rent Box")

        composeRule.onNodeWithTag("rent_lease_edit_lease-fallback").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("land_watchdog_upcoming_accordion").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rent_lease_edit_lease-fallback")
            .assertContentDescriptionEquals("Edit Coral Bay Loft")
        val _ = composeRule.onNodeWithTag("rent_lease_delete_lease-fallback")
            .assertContentDescriptionEquals("Delete Coral Bay Loft")
    }

    @Test
    fun landWatchdogPanelDeleteRequiresConfirmationCancelKeepsAndConfirmDeletesLease() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nowMs = 1_800_000_000_000L
        val saved = app.host.landWatchdog.saveManualLease(
            RentLeaseRecord(
                id = "lease-confirm-delete-1",
                rentBoxName = "Harbor Loft Rent Box",
                parcelName = "Harbor Loft",
                slurl = "https://maps.secondlife.com/secondlife/Harbor/128/64/25",
                gridScope = "secondlife_agni",
                expiryTimeUtcMs = nowMs + 72L * 60L * 60_000L,
                cycleDurationDays = 7,
            ),
        )
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LandWatchdogPanel(
                        host = app.host,
                        clock = { nowMs },
                    )
                }
            }

            composeRule.onNodeWithTag("rent_lease_card_${saved.id}").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("land_watchdog_upcoming_accordion").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("rent_lease_card_${saved.id}").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("rent_lease_delete_${saved.id}").performClick()
            composeRule.waitForIdle()

            // Confirmation dialog opens and lease is not yet deleted.
            val _ = composeRule.onNodeWithTag("rent_lease_delete_confirm").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("rent_lease_delete_cancel").assertIsDisplayed()
            assertTrue(app.host.landWatchdog.leases.value.any { it.id == saved.id })

            // Canceling dismisses the dialog and keeps the lease intact.
            val _ = composeRule.onNodeWithTag("rent_lease_delete_cancel").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("rent_lease_delete_confirm").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("rent_lease_card_${saved.id}").assertIsDisplayed()
            assertTrue(app.host.landWatchdog.leases.value.any { it.id == saved.id })

            // Confirming deletes the lease and dismisses the dialog.
            val _ = composeRule.onNodeWithTag("rent_lease_delete_${saved.id}").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("rent_lease_delete_confirm").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("rent_lease_delete_confirm").assertDoesNotExist()
            composeRule.onNodeWithTag("rent_lease_card_${saved.id}").assertDoesNotExist()
            assertFalse(app.host.landWatchdog.leases.value.any { it.id == saved.id })
        } finally {
            app.host.landWatchdog.deleteLease(saved.id)
        }
    }

    @Test
    fun landWatchdogPanelShowsInlineTeleportErrorAndClearsOnDismissOrAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nowMs = 1_800_000_000_000L
        val saved = app.host.landWatchdog.saveManualLease(
            RentLeaseRecord(
                id = "lease-bad-slurl-1",
                rentBoxName = "Broken SLURL Rent Box",
                parcelName = "Broken Parcel",
                slurl = "not-a-valid-slurl",
                gridScope = app.host.activeGridCacheKey.value,
                expiryTimeUtcMs = nowMs + 72L * 60L * 60_000L,
                cycleDurationDays = 7,
            ),
        )
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    LandWatchdogPanel(
                        host = app.host,
                        clock = { nowMs },
                    )
                }
            }

            composeRule.onNodeWithTag("land_watchdog_action_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("land_watchdog_upcoming_accordion").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("rent_lease_teleport_${saved.id}").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("land_watchdog_action_error_banner")
                .assertIsDisplayed()
                .assertTextContains("Could not start teleport", substring = true)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))

            // Explicit dismiss clears the inline error banner.
            val _ = composeRule.onNodeWithTag("land_watchdog_action_error_dismiss").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("land_watchdog_action_error_banner").assertDoesNotExist()

            // Triggering error again and starting another action (Edit) also clears the banner.
            val _ = composeRule.onNodeWithTag("rent_lease_teleport_${saved.id}").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("land_watchdog_action_error_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("rent_lease_edit_${saved.id}").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("land_watchdog_action_error_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("rent_lease_editor_dialog").assertIsDisplayed()
        } finally {
            app.host.landWatchdog.deleteLease(saved.id)
        }
    }

    @Test
    fun parcelGeneralLandWatchdogActionDialogLabelsCloseButtonAndDismissesOnClick() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelGeneralLandWatchdogAction(host = app.host)
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_general_land_watchdog_button").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_land_watchdog_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_land_watchdog_close_button")
            .assertIsDisplayed()
            .assertTextEquals("Close")
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("parcel_land_watchdog_dialog").assertDoesNotExist()
    }
}
