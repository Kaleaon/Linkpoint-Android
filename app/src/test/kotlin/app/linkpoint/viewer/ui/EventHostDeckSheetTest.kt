package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.EventHostDeckUiState
import app.linkpoint.viewer.EventSplitPayoutPrecheck
import app.linkpoint.viewer.data.EventAttendeeRecord
import app.linkpoint.viewer.data.EventPayoutItem
import app.linkpoint.viewer.data.EventPayoutStatus
import app.linkpoint.viewer.data.EventSession
import app.linkpoint.viewer.data.EventWinnerRecord
import app.linkpoint.viewer.data.ParcelVenueKey
import app.linkpoint.viewer.data.SpendGuardrailEvaluation
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.data.TipSplitPreset
import app.linkpoint.viewer.data.TipSplitRecipient
import app.linkpoint.viewer.data.TipSplitRemainderPolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-xxhdpi")
class EventHostDeckSheetTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val djId = "11111111-1111-1111-1111-111111111111"
    private val hostId = "22222222-2222-2222-2222-222222222222"
    private val venueId = "33333333-3333-3333-3333-333333333333"
    private val guest1Id = "44444444-4444-4444-4444-444444444444"
    private val guest2Id = "55555555-5555-5555-5555-555555555555"

    private fun sampleDeckState(): EventHostDeckUiState {
        val preset = TipSplitPreset(
            name = "Club Night 60/30/10",
            recipients = listOf(
                TipSplitRecipient(name = "DJ Nova", recipientId = djId, role = "DJ", percentage = 60),
                TipSplitRecipient(name = "Maya Host", recipientId = hostId, role = "Host", percentage = 30),
                TipSplitRecipient(name = "Midnight Lounge", recipientId = venueId, role = "Venue", percentage = 10),
            ),
            remainderPolicy = TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
        )
        val attendees = listOf(
            EventAttendeeRecord(
                avatarId = guest1Id,
                displayName = "Aria Starlight",
                firstSeenMs = 1_700_000_000_000L,
                lastSeenMs = 1_700_001_500_000L,
                cumulativeDwellMs = 1_500_000L,
                currentlyOnParcel = true,
                isStaff = false,
            ),
            EventAttendeeRecord(
                avatarId = guest2Id,
                displayName = "Kaelen Vance",
                firstSeenMs = 1_700_000_300_000L,
                lastSeenMs = 1_700_001_500_000L,
                cumulativeDwellMs = 1_200_000L,
                currentlyOnParcel = true,
                isStaff = false,
            ),
            EventAttendeeRecord(
                avatarId = djId,
                displayName = "DJ Nova",
                firstSeenMs = 1_700_000_000_000L,
                lastSeenMs = 1_700_001_500_000L,
                cumulativeDwellMs = 1_500_000L,
                currentlyOnParcel = true,
                isStaff = true,
            ),
        )
        val payouts = listOf(
            EventPayoutItem(
                id = "pay_0_dj",
                recipientName = "DJ Nova",
                recipientId = djId,
                role = "DJ",
                percentage = 60,
                amountLinden = 2_550,
                status = EventPayoutStatus.CONFIRMED,
                ledgerRecordKey = "tx-dj-1",
            ),
            EventPayoutItem(
                id = "pay_1_host",
                recipientName = "Maya Host",
                recipientId = hostId,
                role = "Host",
                percentage = 30,
                amountLinden = 1_275,
                status = EventPayoutStatus.QUEUED,
            ),
            EventPayoutItem(
                id = "pay_2_venue",
                recipientName = "Midnight Lounge",
                recipientId = venueId,
                role = "Venue",
                percentage = 10,
                amountLinden = 425,
                status = EventPayoutStatus.QUEUED,
            ),
        )
        val session = EventSession(
            id = "session-midnight-1",
            venueKey = ParcelVenueKey(gridScope = "secondlife", regionHandle = 1000L, parcelLocalId = 42),
            parcelName = "Midnight Lounge",
            regionName = "Club Island",
            startedAtMs = 1_700_000_000_000L,
            attendees = attendees,
            winners = listOf(
                EventWinnerRecord(
                    id = "win-1",
                    avatarId = guest1Id,
                    displayName = "Aria Starlight",
                    drawnAtMs = 1_700_001_400_000L,
                    dwellMsAtDraw = 1_400_000L,
                ),
            ),
            detectedTipPotLinden = 4_250,
            detectedTipCount = 18,
            manualTipAdjustmentLinden = 0,
            activePresetName = preset.name,
            payouts = payouts,
        )
        return EventHostDeckUiState(
            activeSession = session,
            currentVenueKey = session.venueKey,
            currentParcelName = "Midnight Lounge",
            currentRegionName = "Club Island",
            loadedVenuePreset = preset,
            latestWinner = session.winners.last(),
        )
    }

    private fun samplePrecheck(
        state: EventHostDeckUiState,
        hardBlocked: Boolean = false,
        softWarning: Boolean = false,
    ): EventSplitPayoutPrecheck {
        val pending = state.activeSession!!.payouts.filter { it.status != EventPayoutStatus.CONFIRMED }
        val remaining = pending.sumOf { it.amountLinden }
        val eval = SpendGuardrailEvaluation(
            todayOutflowLinden = 0,
            projectedDailyOutflowLinden = remaining,
            dailyCapLinden = if (hardBlocked || softWarning) 1_000 else 0,
            singlePaymentThresholdLinden = 0,
            exceedsDailyCap = hardBlocked || softWarning,
            exceedsSinglePaymentThreshold = false,
            recentDuplicate = null,
            mode = if (hardBlocked) SpendGuardrailMode.HARD_BLOCK else SpendGuardrailMode.SOFT_WARNING,
        )
        return EventSplitPayoutPrecheck(
            unpaidItems = pending,
            remainingTotalLinden = remaining,
            guardrailEvaluation = eval,
            unverifiedRecipientNames = emptyList(),
            insufficientFunds = false,
            blockedByRlva = false,
            blockedByGuestHandoff = false,
            disconnected = false,
        )
    }

    @Test
    fun tipSplitTabDisplaysSummaryRowsGuardrailNoteAndFooterActions() {
        val state = sampleDeckState()
        val precheck = samplePrecheck(state)
        var tab by mutableStateOf(EventHostDeckTab.TIP_SPLIT)
        var payClicked = false
        var exportClicked = false
        var editClicked = false

        val darkPalette = Palettes.ALL.firstOrNull { it.key == Palettes.MATERIAL_YOU_DARK_FALLBACK_KEY } ?: Palettes.ALL.first()
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette) {
                Column(
                    modifier = Modifier
                        .width(390.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp)
                        .testTag("event_host_deck_capture_root"),
                ) {
                    EventHostDeckBody(
                        deckState = state,
                        selectedTab = tab,
                        onSelectTab = { tab = it },
                        precheck = precheck,
                        gateDecision = GateDecision.RequirePrompt,
                        guardrailAcknowledged = false,
                        onGuardrailAcknowledgedChange = {},
                        onAdjustGuardrails = {},
                        payBlockedByRlva = false,
                        payBlockedMessage = null,
                        guestHandoffActive = false,
                        isConnected = true,
                        nowMs = 1_700_001_500_000L,
                        localErrorBanner = null,
                        localInfoBanner = null,
                        onStartSession = {},
                        onEndSession = {},
                        onSelectMinDwellMinutes = {},
                        onToggleExcludeStaff = {},
                        onToggleAttendeeStaff = {},
                        onDrawWinner = {},
                        onAnnounceWinner = {},
                        onPayWinnerPrize = {},
                        onOpenEditSplit = { editClicked = true },
                        onOpenExportRecap = { exportClicked = true },
                    )
                    EventHostDeckTipSplitFooter(
                        precheck = precheck,
                        isRunningPayouts = false,
                        guardrailAcknowledged = false,
                        payBlockedByRlva = false,
                        guestHandoffActive = false,
                        hasFailedItems = false,
                        onPayRemaining = { payClicked = true },
                        onExportRecap = { exportClicked = true },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("event_host_deck_tip_pot_card").assertIsDisplayed()
        composeRule.onNodeWithTag("event_host_deck_payout_row_$djId").assertIsDisplayed()
        composeRule.onNodeWithTag("event_host_deck_payout_row_$hostId").assertIsDisplayed()
        composeRule.onNodeWithTag("event_host_deck_payout_row_$venueId").assertIsDisplayed()
        composeRule.onNodeWithTag("event_host_deck_guardrail_ok_note").assertIsDisplayed()
        composeRule.onNodeWithTag("event_host_deck_pay_remaining_button").assertIsDisplayed().assertIsEnabled()

        System.getenv("LINKPOINT_CAPTURE_EVENT_HOST_DECK_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
            composeRule.onNodeWithTag("event_host_deck_capture_root").captureRoboImage(
                filePath = File(dir, "event_host_deck_tip_split.png").absolutePath,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
            )
        }

        composeRule.onNodeWithTag("event_host_deck_edit_split_button").performClick()
        assertTrue(editClicked)

        composeRule.onNodeWithTag("event_host_deck_pay_remaining_button").performClick()
        assertTrue(payClicked)

        composeRule.onNodeWithTag("event_host_deck_export_recap_button").performClick()
        assertTrue(exportClicked)
    }

    @Test
    fun rollCallTabDisplaysAttendanceDwellFiltersAndWinnerActions() {
        val state = sampleDeckState()
        val precheck = samplePrecheck(state)
        var tab by mutableStateOf(EventHostDeckTab.ROLL_CALL)
        var selectedMinutes = 0
        var announcedWinnerName: String? = null

        val darkPalette = Palettes.ALL.firstOrNull { it.key == Palettes.MATERIAL_YOU_DARK_FALLBACK_KEY } ?: Palettes.ALL.first()
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette) {
                Column(
                    modifier = Modifier
                        .width(390.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp)
                        .testTag("event_host_deck_roll_call_root"),
                ) {
                    EventHostDeckBody(
                        deckState = state,
                        selectedTab = tab,
                        onSelectTab = { tab = it },
                        precheck = precheck,
                        gateDecision = GateDecision.AllowDirectly,
                        guardrailAcknowledged = false,
                        onGuardrailAcknowledgedChange = {},
                        onAdjustGuardrails = {},
                        payBlockedByRlva = false,
                        payBlockedMessage = null,
                        guestHandoffActive = false,
                        isConnected = true,
                        nowMs = 1_700_001_500_000L,
                        localErrorBanner = null,
                        localInfoBanner = null,
                        onStartSession = {},
                        onEndSession = {},
                        onSelectMinDwellMinutes = { selectedMinutes = it },
                        onToggleExcludeStaff = {},
                        onToggleAttendeeStaff = {},
                        onDrawWinner = {},
                        onAnnounceWinner = { announcedWinnerName = it.displayName },
                        onPayWinnerPrize = {},
                        onOpenEditSplit = {},
                        onOpenExportRecap = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("event_host_deck_roll_call_metrics").assertIsDisplayed()
        composeRule.onNodeWithTag("event_host_deck_winner_name")
            .assertIsDisplayed()
            .assertTextContains("Aria Starlight", substring = true)

        System.getenv("LINKPOINT_CAPTURE_EVENT_HOST_DECK_DIR")?.takeIf { it.isNotBlank() }?.let { dir ->
            composeRule.onNodeWithTag("event_host_deck_roll_call_root").captureRoboImage(
                filePath = File(dir, "event_host_deck_roll_call.png").absolutePath,
                roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
            )
        }

        composeRule.onNodeWithTag("event_host_deck_dwell_10").performClick()
        assertEquals(10, selectedMinutes)

        composeRule.onNodeWithTag("event_host_deck_announce_winner_button").performClick()
        assertEquals("Aria Starlight", announcedWinnerName)
    }

    @Test
    fun hardBlockedGuardrailDisablesPayRemainingButton() {
        val state = sampleDeckState()
        val blockedPrecheck = samplePrecheck(state, hardBlocked = true)

        val darkPalette = Palettes.ALL.firstOrNull { it.key == Palettes.MATERIAL_YOU_DARK_FALLBACK_KEY } ?: Palettes.ALL.first()
        composeRule.setContent {
            LinkpointTheme(palette = darkPalette) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    EventHostDeckBody(
                        deckState = state,
                        selectedTab = EventHostDeckTab.TIP_SPLIT,
                        onSelectTab = {},
                        precheck = blockedPrecheck,
                        gateDecision = GateDecision.AllowDirectly,
                        guardrailAcknowledged = false,
                        onGuardrailAcknowledgedChange = {},
                        onAdjustGuardrails = {},
                        payBlockedByRlva = false,
                        payBlockedMessage = null,
                        guestHandoffActive = false,
                        isConnected = true,
                        nowMs = 1_700_001_500_000L,
                        localErrorBanner = null,
                        localInfoBanner = null,
                        onStartSession = {},
                        onEndSession = {},
                        onSelectMinDwellMinutes = {},
                        onToggleExcludeStaff = {},
                        onToggleAttendeeStaff = {},
                        onDrawWinner = {},
                        onAnnounceWinner = {},
                        onPayWinnerPrize = {},
                        onOpenEditSplit = {},
                        onOpenExportRecap = {},
                    )
                    EventHostDeckTipSplitFooter(
                        precheck = blockedPrecheck,
                        isRunningPayouts = false,
                        guardrailAcknowledged = false,
                        payBlockedByRlva = false,
                        guestHandoffActive = false,
                        hasFailedItems = false,
                        onPayRemaining = {},
                        onExportRecap = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("event_host_deck_guardrail_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("event_host_deck_pay_remaining_button").assertIsNotEnabled()
    }
}
