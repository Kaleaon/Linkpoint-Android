package app.linkpoint.viewer.ui

import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class InventoryUndoFeedbackRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

    private val sampleTrashCommand = InventoryUndoCommand.Trash(
        entries = listOf(
            InventoryUndoCommand.TrashedEntry(
                id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
                isFolder = false,
                name = "Jacket",
                previousParentId = UUID.fromString("00000000-0000-4000-8000-000000000010"),
            ),
        ),
    )

    @Test
    fun formatUndoAppliedMessageUsesGenericMessageWhenNoFailuresOrMissingTargets() {
        val undoMsg = formatUndoAppliedMessage(
            context = context,
            outcome = InventoryUndoOutcome.Applied(
                command = sampleTrashCommand,
                isRedo = false,
                appliedCount = 3,
            ),
            actionLabel = "move to Trash",
        )
        assertEquals("Undid move to Trash", undoMsg)

        val redoMsg = formatUndoAppliedMessage(
            context = context,
            outcome = InventoryUndoOutcome.Applied(
                command = sampleTrashCommand,
                isRedo = true,
                appliedCount = 3,
            ),
            actionLabel = "move to Trash",
        )
        assertEquals("Redid move to Trash", redoMsg)
    }

    @Test
    fun formatUndoAppliedMessageReportsPartialFailuresAndMissingTargets() {
        val redoPartialFailed = formatUndoAppliedMessage(
            context = context,
            outcome = InventoryUndoOutcome.Applied(
                command = sampleTrashCommand,
                isRedo = true,
                appliedCount = 3,
                failedCount = 1,
                failureDetails = listOf("Detach worn item before moving to Trash."),
            ),
            actionLabel = "move to Trash",
        )
        assertEquals("Redid move to Trash for 3 items (1 failed).", redoPartialFailed)

        val undoPartialMissing = formatUndoAppliedMessage(
            context = context,
            outcome = InventoryUndoOutcome.Applied(
                command = sampleTrashCommand,
                isRedo = false,
                appliedCount = 1,
                skippedMissingCount = 2,
            ),
            actionLabel = "move",
        )
        assertEquals("Undid move for 1 item (2 missing).", undoPartialMissing)

        val undoPartialBoth = formatUndoAppliedMessage(
            context = context,
            outcome = InventoryUndoOutcome.Applied(
                command = sampleTrashCommand,
                isRedo = false,
                appliedCount = 2,
                skippedMissingCount = 1,
                failedCount = 1,
                failureDetails = listOf("Timed out"),
            ),
            actionLabel = "move",
        )
        assertEquals("Undid move for 2 items (1 failed, 1 missing).", undoPartialBoth)
    }

    @Test
    fun resolveUndoFailureFeedbackSurfacesBulkErrorsInsteadOfMissingTargetMessage() {
        val redoMissingMsg = context.getString(FeatureInventoryR.string.inventory_redo_target_missing)
        val feedback = resolveUndoFailureFeedback(
            context = context,
            outcome = InventoryUndoOutcome.Failed(
                command = sampleTrashCommand,
                isRedo = true,
                cause = IllegalStateException("Cannot move worn item to Trash."),
                failedCount = 2,
                failureDetails = listOf(
                    " Cannot move worn item to Trash. ",
                    "",
                    "Cannot move worn item to Trash.",
                    "Network timeout",
                ),
            ),
        )

        assertEquals("Cannot move worn item to Trash.", feedback.message)
        assertNotEquals(redoMissingMsg, feedback.message)
        assertEquals(
            listOf("Cannot move worn item to Trash.", "Network timeout"),
            feedback.failureDetails,
        )
    }

    @Test
    fun resolveUndoFailureFeedbackFallsBackToCauseClassificationWhenFailureDetailsEmpty() {
        val feedback = resolveUndoFailureFeedback(
            context = context,
            outcome = InventoryUndoOutcome.Failed(
                command = sampleTrashCommand,
                isRedo = false,
                cause = IOException("Request timed out"),
            ),
        )

        assertTrue(feedback.failureDetails.isEmpty())
        assertEquals(context.getString(R.string.core_error_timeout), feedback.message)
    }
}
