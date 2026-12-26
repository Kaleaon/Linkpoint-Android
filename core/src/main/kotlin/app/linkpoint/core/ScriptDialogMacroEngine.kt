package app.linkpoint.core

import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogMacroHaltReason
import app.linkpoint.core.model.ScriptDialogMacroReplayState
import app.linkpoint.core.model.ScriptDialogMacroStep
import app.linkpoint.core.model.ScriptDialogMacroStepKind
import app.linkpoint.core.model.ScriptDialogRecordingState
import java.util.UUID

/**
 * Pure-Kotlin state machine for recording and sequentially replaying multi-step `llDialog` /
 * `llTextBox` macros for a single scripted object.
 *
 * Guardrails enforced here:
 * - Maximum [MAX_MACRO_STEPS] (8) steps per macro.
 * - [STEP_TIMEOUT_MS] (4 seconds) per-step timeout.
 * - Exact button label matching on the active [ScriptDialog].
 * - Immediate halt on missing button, text-box mismatch, disconnect, mute, timeout, or prompt
 *   arrival from a different `objectId`.
 */
class ScriptDialogMacroEngine(
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /** Result of evaluating a replay step against an active [ScriptDialog]. */
    sealed class ReplayDispatch {
        data object None : ReplayDispatch()

        data class SendButton(
            val dialog: ScriptDialog,
            val wireIndex: Int,
            val label: String,
            val stepIndex: Int,
            val isFinalStep: Boolean,
        ) : ReplayDispatch()

        data class SendText(
            val dialog: ScriptDialog,
            val text: String,
            val stepIndex: Int,
            val isFinalStep: Boolean,
        ) : ReplayDispatch()

        data class Halted(
            val state: ScriptDialogMacroReplayState.Halted,
        ) : ReplayDispatch()
    }

    /** Draft produced when the resident finishes recording a macro. */
    data class RecordedMacroDraft(
        val name: String,
        val objectId: UUID,
        val objectName: String,
        val ownerId: UUID?,
        val steps: List<ScriptDialogMacroStep>,
    )

    private val lock = Any()
    private var recordingState: ScriptDialogRecordingState = ScriptDialogRecordingState.Idle
    private var replayState: ScriptDialogMacroReplayState = ScriptDialogMacroReplayState.Idle

    fun currentRecording(): ScriptDialogRecordingState = synchronized(lock) { recordingState }
    fun currentReplay(): ScriptDialogMacroReplayState = synchronized(lock) { replayState }

    fun startRecording(dialog: ScriptDialog): ScriptDialogRecordingState = synchronized(lock) {
        if (replayState is ScriptDialogMacroReplayState.Running) {
            val running = replayState as ScriptDialogMacroReplayState.Running
            replayState = ScriptDialogMacroReplayState.Halted(
                macroName = running.macroName,
                reason = ScriptDialogMacroHaltReason.CANCELLED,
                stepIndex = running.currentStepIndex,
            )
        }
        recordingState = ScriptDialogRecordingState.Recording(
            objectId = dialog.objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
            steps = emptyList(),
        )
        recordingState
    }

    fun recordButtonStep(dialog: ScriptDialog, label: String): ScriptDialogRecordingState = synchronized(lock) {
        val current = recordingState as? ScriptDialogRecordingState.Recording ?: return@synchronized recordingState
        if (current.objectId != dialog.objectId) return@synchronized current
        if (current.steps.size >= MAX_MACRO_STEPS) return@synchronized current
        if (label.toByteArray(Charsets.UTF_8).size > ScriptDialog.MAX_REPLY_BYTES) return@synchronized current
        recordingState = current.copy(
            steps = current.steps + ScriptDialogMacroStep(ScriptDialogMacroStepKind.BUTTON, label),
        )
        recordingState
    }

    fun recordTextStep(dialog: ScriptDialog, text: String): ScriptDialogRecordingState = synchronized(lock) {
        val current = recordingState as? ScriptDialogRecordingState.Recording ?: return@synchronized recordingState
        if (current.objectId != dialog.objectId) return@synchronized current
        if (current.steps.size >= MAX_MACRO_STEPS) return@synchronized current
        if (text.toByteArray(Charsets.UTF_8).size > ScriptDialog.MAX_REPLY_BYTES) return@synchronized current
        recordingState = current.copy(
            steps = current.steps + ScriptDialogMacroStep(ScriptDialogMacroStepKind.TEXT, text),
        )
        recordingState
    }

    fun cancelRecording(): ScriptDialogRecordingState = synchronized(lock) {
        recordingState = ScriptDialogRecordingState.Idle
        recordingState
    }

    fun finishRecording(name: String): Pair<RecordedMacroDraft?, ScriptDialogRecordingState> = synchronized(lock) {
        val current = recordingState as? ScriptDialogRecordingState.Recording
            ?: return@synchronized (null to recordingState)
        recordingState = ScriptDialogRecordingState.Idle
        if (current.steps.isEmpty()) {
            return@synchronized (null to recordingState)
        }
        val cleanName = name.trim().ifEmpty {
            current.steps.last().value.trim().ifEmpty { "Macro" }
        }.take(MAX_MACRO_NAME_CHARS)
        val draft = RecordedMacroDraft(
            name = cleanName,
            objectId = current.objectId,
            objectName = current.objectName,
            ownerId = current.ownerId,
            steps = current.steps.take(MAX_MACRO_STEPS),
        )
        draft to recordingState
    }

    /**
     * Begins replaying [steps] named [macroName] starting on [activeDialog].
     * Returns the immediate [ReplayDispatch] action for step 0 and updates [replayState].
     */
    fun startReplay(
        macroName: String,
        steps: List<ScriptDialogMacroStep>,
        activeDialog: ScriptDialog,
        isConnected: Boolean,
        isMuted: Boolean,
    ): ReplayDispatch = synchronized(lock) {
        recordingState = ScriptDialogRecordingState.Idle
        val boundedSteps = steps.take(MAX_MACRO_STEPS)
        if (boundedSteps.isEmpty()) {
            replayState = ScriptDialogMacroReplayState.Idle
            return@synchronized ReplayDispatch.None
        }
        if (!isConnected) {
            val halted = ScriptDialogMacroReplayState.Halted(
                macroName = macroName,
                reason = ScriptDialogMacroHaltReason.DISCONNECTED,
                stepIndex = 0,
            )
            replayState = halted
            return@synchronized ReplayDispatch.Halted(halted)
        }
        if (isMuted) {
            val halted = ScriptDialogMacroReplayState.Halted(
                macroName = macroName,
                reason = ScriptDialogMacroHaltReason.MUTED,
                stepIndex = 0,
            )
            replayState = halted
            return@synchronized ReplayDispatch.Halted(halted)
        }
        val running = ScriptDialogMacroReplayState.Running(
            macroName = macroName,
            objectId = activeDialog.objectId,
            steps = boundedSteps,
            currentStepIndex = 0,
            waitingForNextDialog = false,
            stepStartedAtMs = clock(),
        )
        replayState = running
        evaluateStepLocked(running, activeDialog)
    }

    /**
     * Called when an incoming [ScriptDialog] arrives while replay may be waiting for the next
     * chained prompt. Halts immediately if [dialog] originates from a different `objectId`, if
     * disconnected, or if muted.
     */
    fun onIncomingDialog(
        dialog: ScriptDialog,
        isConnected: Boolean,
        isMuted: Boolean,
    ): ReplayDispatch = synchronized(lock) {
        val running = replayState as? ScriptDialogMacroReplayState.Running ?: return@synchronized ReplayDispatch.None
        if (!running.waitingForNextDialog) return@synchronized ReplayDispatch.None
        if (!isConnected) {
            val halted = ScriptDialogMacroReplayState.Halted(
                macroName = running.macroName,
                reason = ScriptDialogMacroHaltReason.DISCONNECTED,
                stepIndex = running.currentStepIndex,
            )
            replayState = halted
            return@synchronized ReplayDispatch.Halted(halted)
        }
        if (isMuted) {
            val halted = ScriptDialogMacroReplayState.Halted(
                macroName = running.macroName,
                reason = ScriptDialogMacroHaltReason.MUTED,
                stepIndex = running.currentStepIndex,
            )
            replayState = halted
            return@synchronized ReplayDispatch.Halted(halted)
        }
        if (dialog.objectId != running.objectId) {
            val halted = ScriptDialogMacroReplayState.Halted(
                macroName = running.macroName,
                reason = ScriptDialogMacroHaltReason.DIFFERENT_OBJECT,
                stepIndex = running.currentStepIndex,
            )
            replayState = halted
            return@synchronized ReplayDispatch.Halted(halted)
        }
        evaluateStepLocked(running, dialog)
    }

    /**
     * Called after the caller attempts to send the [ReplayDispatch] reply for [stepIndex].
     * Advances replay to waiting for the next prompt, completes on the final step, or halts on
     * send failure.
     */
    fun onStepDispatched(stepIndex: Int, sent: Boolean): ScriptDialogMacroReplayState = synchronized(lock) {
        val running = replayState as? ScriptDialogMacroReplayState.Running ?: return@synchronized replayState
        if (running.currentStepIndex != stepIndex) return@synchronized replayState
        if (!sent) {
            val halted = ScriptDialogMacroReplayState.Halted(
                macroName = running.macroName,
                reason = ScriptDialogMacroHaltReason.REPLY_FAILED,
                stepIndex = stepIndex,
                expectedValue = running.steps.getOrNull(stepIndex)?.value,
            )
            replayState = halted
            return@synchronized halted
        }
        val nextIndex = stepIndex + 1
        if (nextIndex >= running.steps.size) {
            val completed = ScriptDialogMacroReplayState.Completed(
                macroName = running.macroName,
                stepsExecuted = running.steps.size,
            )
            replayState = completed
            return@synchronized completed
        }
        val nextRunning = running.copy(
            currentStepIndex = nextIndex,
            waitingForNextDialog = true,
            stepStartedAtMs = clock(),
        )
        replayState = nextRunning
        nextRunning
    }

    /** Called when the 4-second per-step timeout fires for [expectedStepIndex]. */
    fun onStepTimeout(expectedStepIndex: Int): ScriptDialogMacroReplayState = synchronized(lock) {
        val running = replayState as? ScriptDialogMacroReplayState.Running ?: return@synchronized replayState
        if (!running.waitingForNextDialog || running.currentStepIndex != expectedStepIndex) {
            return@synchronized replayState
        }
        val halted = ScriptDialogMacroReplayState.Halted(
            macroName = running.macroName,
            reason = ScriptDialogMacroHaltReason.TIMEOUT,
            stepIndex = expectedStepIndex,
            expectedValue = running.steps.getOrNull(expectedStepIndex)?.value,
        )
        replayState = halted
        halted
    }

    fun onDisconnected(): ScriptDialogMacroReplayState = synchronized(lock) {
        recordingState = ScriptDialogRecordingState.Idle
        val running = replayState as? ScriptDialogMacroReplayState.Running
        if (running != null) {
            val halted = ScriptDialogMacroReplayState.Halted(
                macroName = running.macroName,
                reason = ScriptDialogMacroHaltReason.DISCONNECTED,
                stepIndex = running.currentStepIndex,
            )
            replayState = halted
            halted
        } else {
            replayState
        }
    }

    fun cancelReplay(): ScriptDialogMacroReplayState = synchronized(lock) {
        val running = replayState as? ScriptDialogMacroReplayState.Running
        if (running != null) {
            val halted = ScriptDialogMacroReplayState.Halted(
                macroName = running.macroName,
                reason = ScriptDialogMacroHaltReason.CANCELLED,
                stepIndex = running.currentStepIndex,
            )
            replayState = halted
            halted
        } else {
            replayState = ScriptDialogMacroReplayState.Idle
            replayState
        }
    }

    fun clearReplayStatus(): ScriptDialogMacroReplayState = synchronized(lock) {
        if (replayState !is ScriptDialogMacroReplayState.Running) {
            replayState = ScriptDialogMacroReplayState.Idle
        }
        replayState
    }

    fun resetAll() = synchronized(lock) {
        recordingState = ScriptDialogRecordingState.Idle
        replayState = ScriptDialogMacroReplayState.Idle
    }

    private fun evaluateStepLocked(
        running: ScriptDialogMacroReplayState.Running,
        dialog: ScriptDialog,
    ): ReplayDispatch {
        val step = running.steps.getOrNull(running.currentStepIndex) ?: run {
            replayState = ScriptDialogMacroReplayState.Completed(running.macroName, running.steps.size)
            return ReplayDispatch.None
        }
        val isFinal = running.currentStepIndex == running.steps.lastIndex
        return when (step.kind) {
            ScriptDialogMacroStepKind.BUTTON -> {
                if (dialog.isTextBox) {
                    val halted = ScriptDialogMacroReplayState.Halted(
                        macroName = running.macroName,
                        reason = ScriptDialogMacroHaltReason.MISSING_BUTTON,
                        stepIndex = running.currentStepIndex,
                        expectedValue = step.value,
                    )
                    replayState = halted
                    ReplayDispatch.Halted(halted)
                } else {
                    val wireIndex = dialog.effectiveButtons.indexOfFirst { it == step.value }
                    if (wireIndex < 0) {
                        val halted = ScriptDialogMacroReplayState.Halted(
                            macroName = running.macroName,
                            reason = ScriptDialogMacroHaltReason.MISSING_BUTTON,
                            stepIndex = running.currentStepIndex,
                            expectedValue = step.value,
                        )
                        replayState = halted
                        ReplayDispatch.Halted(halted)
                    } else {
                        ReplayDispatch.SendButton(
                            dialog = dialog,
                            wireIndex = wireIndex,
                            label = step.value,
                            stepIndex = running.currentStepIndex,
                            isFinalStep = isFinal,
                        )
                    }
                }
            }

            ScriptDialogMacroStepKind.TEXT -> {
                val bytes = step.value.toByteArray(Charsets.UTF_8).size
                if (!dialog.isTextBox || bytes > ScriptDialog.MAX_REPLY_BYTES) {
                    val halted = ScriptDialogMacroReplayState.Halted(
                        macroName = running.macroName,
                        reason = ScriptDialogMacroHaltReason.TEXT_BOX_MISMATCH,
                        stepIndex = running.currentStepIndex,
                        expectedValue = step.value,
                    )
                    replayState = halted
                    ReplayDispatch.Halted(halted)
                } else {
                    ReplayDispatch.SendText(
                        dialog = dialog,
                        text = step.value,
                        stepIndex = running.currentStepIndex,
                        isFinalStep = isFinal,
                    )
                }
            }
        }
    }

    companion object {
        const val MAX_MACRO_STEPS = 8
        const val STEP_TIMEOUT_MS = 4_000L
        const val MAX_MACRO_NAME_CHARS = 48
    }
}
