package app.linkpoint.viewer

import android.content.Intent
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.awaitState
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.tools.PairingPayloadCodec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class RoutineUriTriggerConfirmationRobolectricTest {
    private val app: TestLinkpointApp
        get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        val host = app.host
        host.dismissPendingRoutineTrigger()
        host.stopQuickRoutine()
        host.dismissQuickRoutineStatus()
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
        assertEquals("URI", pending.sourceLabel)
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
        assertTrue(host.uriRouter.route(uri, sourceLabel = "QR (Visual Lens)"))
        assertEquals("QR (Visual Lens)", host.pendingRoutineTrigger.value?.sourceLabel)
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
        assertEquals("NFC", pending.sourceLabel)
        assertFalse(host.quickRoutineRunner.isRunning)
        assertEquals(QuickRoutineStatus.Idle, host.quickRoutineRunner.status.value)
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
