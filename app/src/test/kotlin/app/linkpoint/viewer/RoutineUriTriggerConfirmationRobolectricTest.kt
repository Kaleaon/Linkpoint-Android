package app.linkpoint.viewer

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitState
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.wear.WearCompanionKeys
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.ui.LocalizedQuickRoutines
import app.linkpoint.viewer.wear.WearCompanionPublisher
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.wear.WearableAvailabilityChecker
import app.linkpoint.viewer.wear.WearableDataGateway
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import app.linkpoint.viewer.host.R as ViewerHostR

@RunWith(RobolectricTestRunner::class)
class RoutineUriTriggerConfirmationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val app: TestLinkpointApp
        get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        val host = app.host
        host.dismissPendingRoutineTrigger()
        host.stopQuickRoutine()
        host.dismissQuickRoutineStatus()
        host.setAppLanguage("")
        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
    }

    @Test
    fun routingRoutineUriQueuesPendingRoutineTriggerWithoutStartingRunnerUntilConfirmed() {
        val host = app.host
        host.dismissPendingRoutineTrigger()
        host.stopQuickRoutine()
        host.dismissQuickRoutineStatus()

        val uri = PairingPayloadCodec.encodeRoutineTrigger(BuiltInRoutines.PHOTO_STUDIO.id)!!
        assertTrue(host.uriRouter.route(uri))

        val pending = host.pendingRoutineTrigger.value
        assertNotNull("Routine URI must queue pendingRoutineTrigger", pending)
        assertEquals(BuiltInRoutines.PHOTO_STUDIO.id, pending!!.routineId)
        assertEquals(BuiltInRoutines.PHOTO_STUDIO.name, pending.routineName)
        assertEquals(BuiltInRoutines.PHOTO_STUDIO.summary, pending.routineSummary)
        assertEquals(BuiltInRoutines.PHOTO_STUDIO.steps.map { it.label }, pending.stepSummaries)
        assertEquals(TriggerSource.Uri, pending.triggerSource)
        assertTrue(pending.isBuiltIn)
        assertFalse(
            "QuickRoutineRunner must not start before user confirmation",
            host.quickRoutineRunner.isRunning,
        )
        assertEquals(QuickRoutineStatus.Idle, host.quickRoutineRunner.status.value)

        // Dismissing clears the pending prompt without starting the routine.
        host.dismissPendingRoutineTrigger()
        assertNull(host.pendingRoutineTrigger.value)
        assertEquals(QuickRoutineStatus.Idle, host.quickRoutineRunner.status.value)

        // Re-queueing and confirming clears the prompt and dispatches the routine.
        assertTrue(host.uriRouter.route(uri, triggerSource = TriggerSource.Qr(title = "Visual Lens")))
        assertEquals(TriggerSource.Qr(title = "Visual Lens"), host.pendingRoutineTrigger.value?.triggerSource)
        assertEquals(QuickRoutineStatus.Idle, host.quickRoutineRunner.status.value)

        host.confirmPendingRoutineTrigger()
        assertNull(host.pendingRoutineTrigger.value)

        // Wait for the launched routine coroutine to transition out of Idle.
        runBlocking {
            host.quickRoutineRunner.status.awaitState(
                timeoutMs = 2_000L,
                what = "quick routine leaving Idle",
            ) { it != QuickRoutineStatus.Idle }
        }
        assertTrue(
            "Confirmed routine must transition QuickRoutineRunner out of Idle",
            host.quickRoutineRunner.status.value != QuickRoutineStatus.Idle,
        )
    }

    @Test
    fun ndefRoutineIntentQueuesPendingRoutineTriggerWithNfcSourceWithoutStartingRunner() {
        val host = app.host
        host.dismissPendingRoutineTrigger()
        host.stopQuickRoutine()
        host.dismissQuickRoutineStatus()

        val uri = PairingPayloadCodec.encodeRoutineTrigger(BuiltInRoutines.PHOTO_STUDIO.id)!!
        val ndefMessage = NdefMessage(arrayOf(NdefRecord.createUri(uri)))
        val ndefIntent = Intent(NfcAdapter.ACTION_NDEF_DISCOVERED).apply {
            putExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, arrayOf(ndefMessage))
        }

        assertTrue(host.handleNdefIntent(ndefIntent))

        val pending = host.pendingRoutineTrigger.value
        assertNotNull(pending)
        assertEquals(BuiltInRoutines.PHOTO_STUDIO.id, pending!!.routineId)
        assertEquals(TriggerSource.Nfc, pending.triggerSource)
        assertTrue(pending.isBuiltIn)
        assertFalse(host.quickRoutineRunner.isRunning)
        assertEquals(QuickRoutineStatus.Idle, host.quickRoutineRunner.status.value)
    }

    @Test
    fun localizedTriggerSourceResolvesUriNfcQrAndCustomInNonEnglishLocale() {
        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")

        assertEquals(
            jaContext.getString(ViewerHostR.string.quick_routine_trigger_source_uri),
            LocalizedQuickRoutines.localizedTriggerSource(jaContext, TriggerSource.Uri),
        )
        assertEquals(
            jaContext.getString(ViewerHostR.string.quick_routine_trigger_source_nfc),
            LocalizedQuickRoutines.localizedTriggerSource(jaContext, TriggerSource.Nfc),
        )
        assertEquals(
            jaContext.getString(ViewerHostR.string.visual_lens_qr_source),
            LocalizedQuickRoutines.localizedTriggerSource(jaContext, TriggerSource.Qr()),
        )
        assertEquals(
            jaContext.getString(ViewerHostR.string.visual_lens_qr_source_with_title, "Stage Poster"),
            LocalizedQuickRoutines.localizedTriggerSource(jaContext, TriggerSource.Qr(title = "Stage Poster")),
        )
        assertEquals(
            "Club Notice",
            LocalizedQuickRoutines.localizedTriggerSource(jaContext, TriggerSource.Custom("Club Notice")),
        )
    }

    @Test
    fun updatingAppLanguageTagRepublishesLocalizedWearRoutinesSnapshotImmediately() {
        val host = app.host
        val publishedSnapshots = MutableStateFlow<List<WearRoutinesSnapshot>>(emptyList())
        var now = 900_000L

        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.resetForTesting()
        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            if (path == WearDataLayerPaths.ROUTINES_STATE_DATA_PATH) {
                val snap = WearRoutinesSnapshot.fromJsonString(map.getString(WearCompanionKeys.PAYLOAD_JSON))
                publishedSnapshots.value = publishedSnapshots.value + snap
            }
        }

        // Put session into CONNECTED state so WearCompanionSnapshotMapper publishes non-empty routines.
        val stateField = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val sessionStateFlow = stateField.get(host.session) as MutableStateFlow<ConnectionState>
        val previousState = sessionStateFlow.value
        try {
            // Advance past any initial DISCONNECTED publish throttle so CONNECTED snapshot publishes immediately.
            now += 60_000L
            sessionStateFlow.value = ConnectionState.CONNECTED
            val expectedEnName = app.getString(ViewerHostR.string.quick_routine_photo_studio_name)
            runBlocking {
                publishedSnapshots.awaitState(
                    timeoutMs = 2_000L,
                    what = "initial connected Wear routines snapshot",
                ) { list -> list.any { snap -> snap.connected && snap.routines.any { it.id == BuiltInRoutines.PHOTO_STUDIO.id } } }
            }
            val initialPhoto = publishedSnapshots.value.last().routines.first { it.id == BuiltInRoutines.PHOTO_STUDIO.id }
            assertEquals(expectedEnName, initialPhoto.name)

            // Switch language within the throttle window (+100ms) and verify immediate localized republish.
            now += 100L
            host.setAppLanguage("ja")
            val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
            val expectedJaName = jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_name)
            val expectedJaSummary = jaContext.getString(ViewerHostR.string.quick_routine_photo_studio_summary)

            runBlocking {
                publishedSnapshots.awaitState(
                    timeoutMs = 2_000L,
                    what = "Japanese localized Wear routines snapshot",
                ) { list ->
                    list.lastOrNull()?.routines?.firstOrNull { it.id == BuiltInRoutines.PHOTO_STUDIO.id }?.name == expectedJaName
                }
            }
            val jaPhoto = publishedSnapshots.value.last().routines.first { it.id == BuiltInRoutines.PHOTO_STUDIO.id }
            assertEquals(expectedJaName, jaPhoto.name)
            assertEquals(expectedJaSummary, jaPhoto.summary)
        } finally {
            sessionStateFlow.value = previousState
        }
    }

    @Test
    fun runRoutineFromTriggerDefaultsToNonUserInitiatedAndEnforcesAskPolicy() {
        val host = app.host
        host.stopQuickRoutine()
        host.dismissQuickRoutineStatus()
        host.mcpPolicy.setPermission("set_camera_preset", McpToolPermission.ASK)

        val started = host.runRoutineFromTrigger(
            routineId = BuiltInRoutines.PHOTO_STUDIO.id,
            triggerSource = "External Trigger",
        )
        assertTrue(started)

        runBlocking {
            host.mcpPolicy.pendingApprovals.awaitState(
                timeoutMs = 2_000L,
                what = "MCP approval queued",
            ) { it.isNotEmpty() }
        }
        assertTrue(
            "Unconfirmed runRoutineFromTrigger must queue MCP approval for ASK tool",
            host.mcpPolicy.pendingApprovals.value.any { it.toolName == "set_camera_preset" },
        )
    }
}
