package app.linkpoint.core

import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogHistoryOutcome
import app.linkpoint.core.model.ScriptDialogMacroHaltReason
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.core.model.ScriptDialogRecordingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ScriptDialogHistoryAndMacroTest {

    private inline fun <reified T> assertIs(value: Any?): T {
        assertTrue("Expected ${T::class.java.simpleName} but got ${value?.javaClass?.simpleName}", value is T)
        return value as T
    }

    private fun sampleDialog(
        objectId: UUID = UUID.randomUUID(),
        objectName: String = "Cozy Lounge Sofa v4",
        ownerId: UUID? = UUID.randomUUID(),
        ownerName: String = "Maya Linden",
        channel: Int = -9001,
        message: String = "Select a category or pose menu:",
        buttons: List<String> = listOf("Singles", "Cuddles", "Adjust", "Props", "Texture", "Security", "Sync", "Swap", "Stand"),
        receivedAt: Long = 10_000L,
        isFromWornHud: Boolean = false,
    ) = ScriptDialog(
        objectId = objectId,
        objectName = objectName,
        ownerName = ownerName,
        message = message,
        channel = channel,
        imageId = UUID(0, 0),
        buttons = buttons,
        ownerId = ownerId,
        receivedAt = receivedAt,
        isFromWornHud = isFromWornHud,
    )

    @Test
    fun historyBufferBoundsCapacityOrdersNewestFirstAndPreservesMetadata() {
        val buffer = ScriptDialogHistoryBuffer(capacity = 3)
        val objId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        val d1 = sampleDialog(objectId = objId, ownerId = ownerId, channel = -1, receivedAt = 1_000L, isFromWornHud = true)
        val d2 = sampleDialog(objectId = objId, ownerId = ownerId, channel = -2, receivedAt = 2_000L)
        val d3 = sampleDialog(objectId = objId, ownerId = ownerId, channel = -3, receivedAt = 3_000L)
        val d4 = sampleDialog(objectId = objId, ownerId = ownerId, channel = -4, receivedAt = 4_000L)

        val _ = buffer.record("ref-1", d1, ScriptDialogHistoryOutcome.SELECTED, archivedAtMs = 1_500L, selectedResponse = "Singles")
        val _ = buffer.record("ref-2", d2, ScriptDialogHistoryOutcome.DISMISSED, archivedAtMs = 2_500L)
        val _ = buffer.record("ref-3", d3, ScriptDialogHistoryOutcome.SUPERSEDED, archivedAtMs = 3_500L)
        val snapshot = buffer.record("ref-4", d4, ScriptDialogHistoryOutcome.REPLIED, archivedAtMs = 4_500L, selectedResponse = "Hello")

        assertEquals(3, snapshot.size)
        assertEquals(listOf("ref-4", "ref-3", "ref-2"), snapshot.map { it.referenceId })
        assertEquals(ScriptDialogHistoryOutcome.REPLIED, snapshot[0].outcome)
        assertEquals("Hello", snapshot[0].selectedResponse)
        assertEquals(objId, snapshot[0].objectId)
        assertEquals(ownerId, snapshot[0].ownerId)
        assertEquals(-4, snapshot[0].channel)
        assertNull(buffer.findByReferenceId("ref-1"))

        val reopened = snapshot[0].toScriptDialog(reopenedFromHistory = true)
        assertTrue(reopened.isReopenedFromHistory)
        assertEquals(d4.channel, reopened.channel)
        assertEquals(d4.buttons, reopened.buttons)
        assertFalse(snapshot[0].isPotentiallyStale(nowMs = 4_000L + 59_999L))
        assertTrue(snapshot[0].isPotentiallyStale(nowMs = 4_000L + 60_000L))
    }

    @Test
    fun macroRecorderCapturesOrderedStepsForSameObjectAndCapsAtEightSteps() {
        val engine = ScriptDialogMacroEngine(clock = { 1_000L })
        val sofaId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val sofaDialog = sampleDialog(objectId = sofaId)
        val otherDialog = sampleDialog(objectId = otherId, objectName = "Other Prim")

        val started = assertIs<ScriptDialogRecordingState.Recording>(engine.startRecording(sofaDialog))
        assertEquals(0, started.steps.size)

        // Steps from another object are ignored.
        val afterOther = assertIs<ScriptDialogRecordingState.Recording>(engine.recordButtonStep(otherDialog, "IgnoreMe"))
        assertEquals(0, afterOther.steps.size)

        // Record 9 steps (7 buttons + 1 text + 1 overflow button); only 8 should be kept.
        repeat(7) { i ->
            val _ = engine.recordButtonStep(sofaDialog, "Step $i")
        }
        val _ = engine.recordTextStep(sofaDialog, "Custom note")
        val capped = assertIs<ScriptDialogRecordingState.Recording>(engine.recordButtonStep(sofaDialog, "Step 9 overflow"))
        assertEquals(ScriptDialogMacroEngine.MAX_MACRO_STEPS, capped.steps.size)
        assertEquals(ScriptDialogMacroStepKind.TEXT, capped.steps.last().kind)
        assertEquals("Custom note", capped.steps.last().value)

        val (draft, afterFinish) = engine.finishRecording("  Book Read  ")
        val _ = assertIs<ScriptDialogRecordingState.Idle>(afterFinish)
        assertNotNull(draft)
        assertEquals("Book Read", draft!!.name)
        assertEquals(sofaId, draft.objectId)
        assertEquals(8, draft.steps.size)
    }

    @Test
    fun macroReplayExecutesThreeStepFurniturePosePathToCompletion() {
        var now = 10_000L
        val engine = ScriptDialogMacroEngine(clock = { now })
        val sofaId = UUID.randomUUID()
        val steps = listOf(
            ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Singles"),
            ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Lounge"),
            ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Book Read"),
        )

        val menu1 = sampleDialog(objectId = sofaId, buttons = listOf("Singles", "Cuddles", "Adjust"))
        val d1 = assertIs<ScriptDialogMacroEngine.ReplayDispatch.SendButton>(
            engine.startReplay("Book Read", steps, menu1, isConnected = true, isMuted = false),
        )
        assertEquals(0, d1.wireIndex)
        assertEquals("Singles", d1.label)
        assertFalse(d1.isFinalStep)

        val s1 = assertIs<ScriptDialogMacroReplayState.Running>(engine.onStepDispatched(stepIndex = 0, sent = true))
        assertEquals(1, s1.currentStepIndex)
        assertTrue(s1.waitingForNextDialog)

        now += 500L
        val menu2 = sampleDialog(objectId = sofaId, buttons = listOf("Back", "Lounge", "Nap"))
        val d2 = assertIs<ScriptDialogMacroEngine.ReplayDispatch.SendButton>(
            engine.onIncomingDialog(menu2, isConnected = true, isMuted = false),
        )
        assertEquals(1, d2.wireIndex)
        assertEquals("Lounge", d2.label)
        assertFalse(d2.isFinalStep)

        val s2 = assertIs<ScriptDialogMacroReplayState.Running>(engine.onStepDispatched(stepIndex = 1, sent = true))
        assertEquals(2, s2.currentStepIndex)
        assertTrue(s2.waitingForNextDialog)

        now += 500L
        val menu3 = sampleDialog(objectId = sofaId, buttons = listOf("Back", "Coffee", "Book Read"))
        val d3 = assertIs<ScriptDialogMacroEngine.ReplayDispatch.SendButton>(
            engine.onIncomingDialog(menu3, isConnected = true, isMuted = false),
        )
        assertEquals(2, d3.wireIndex)
        assertEquals("Book Read", d3.label)
        assertTrue(d3.isFinalStep)

        val completed = assertIs<ScriptDialogMacroReplayState.Completed>(engine.onStepDispatched(stepIndex = 2, sent = true))
        assertEquals("Book Read", completed.macroName)
        assertEquals(3, completed.stepsExecuted)
    }

    @Test
    fun macroReplayHaltsSafelyOnMissingButtonTimeoutDisconnectDifferentObjectAndMute() {
        val sofaId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val steps = listOf(
            ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Singles"),
            ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, "Lounge"),
        )

        // 1. Missing button on step 0
        val engineMissing = ScriptDialogMacroEngine()
        val missingDispatch = assertIs<ScriptDialogMacroEngine.ReplayDispatch.Halted>(
            engineMissing.startReplay(
                macroName = "Book Read",
                steps = steps,
                activeDialog = sampleDialog(objectId = sofaId, buttons = listOf("Other")),
                isConnected = true,
                isMuted = false,
            ),
        )
        assertEquals(ScriptDialogMacroHaltReason.MISSING_BUTTON, missingDispatch.state.reason)
        assertEquals("Singles", missingDispatch.state.expectedValue)

        // 2. Timeout waiting for step 1
        val engineTimeout = ScriptDialogMacroEngine()
        val _ = engineTimeout.startReplay("Book Read", steps, sampleDialog(objectId = sofaId), isConnected = true, isMuted = false)
        val _ = engineTimeout.onStepDispatched(stepIndex = 0, sent = true)
        val timedOut = assertIs<ScriptDialogMacroReplayState.Halted>(engineTimeout.onStepTimeout(expectedStepIndex = 1))
        assertEquals(ScriptDialogMacroHaltReason.TIMEOUT, timedOut.reason)

        // 3. Different objectId prompt arrives mid-replay
        val engineOtherObj = ScriptDialogMacroEngine()
        val _ = engineOtherObj.startReplay("Book Read", steps, sampleDialog(objectId = sofaId), isConnected = true, isMuted = false)
        val _ = engineOtherObj.onStepDispatched(stepIndex = 0, sent = true)
        val diffDispatch = assertIs<ScriptDialogMacroEngine.ReplayDispatch.Halted>(
            engineOtherObj.onIncomingDialog(sampleDialog(objectId = otherId), isConnected = true, isMuted = false),
        )
        assertEquals(ScriptDialogMacroHaltReason.DIFFERENT_OBJECT, diffDispatch.state.reason)

        // 4. Disconnected
        val engineDisc = ScriptDialogMacroEngine()
        val discDispatch = assertIs<ScriptDialogMacroEngine.ReplayDispatch.Halted>(
            engineDisc.startReplay("Book Read", steps, sampleDialog(objectId = sofaId), isConnected = false, isMuted = false),
        )
        assertEquals(ScriptDialogMacroHaltReason.DISCONNECTED, discDispatch.state.reason)

        // 5. Muted
        val engineMuted = ScriptDialogMacroEngine()
        val mutedDispatch = assertIs<ScriptDialogMacroEngine.ReplayDispatch.Halted>(
            engineMuted.startReplay("Book Read", steps, sampleDialog(objectId = sofaId), isConnected = true, isMuted = true),
        )
        assertEquals(ScriptDialogMacroHaltReason.MUTED, mutedDispatch.state.reason)
    }
}
