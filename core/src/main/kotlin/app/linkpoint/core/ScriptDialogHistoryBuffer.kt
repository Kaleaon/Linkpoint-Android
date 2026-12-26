package app.linkpoint.core

import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptDialogHistoryEntry
import app.linkpoint.core.model.ScriptDialogHistoryOutcome
import java.util.ArrayDeque

/**
 * Bounded per-session ring buffer storing recent [ScriptDialog] snapshots newest-first so
 * residents can inspect and reopen answered, replied, dismissed, or superseded prompts.
 */
class ScriptDialogHistoryBuffer(
    val capacity: Int = DEFAULT_CAPACITY,
) {
    private val effectiveCapacity = capacity.coerceAtLeast(1)
    private val lock = Any()
    private val entries = ArrayDeque<ScriptDialogHistoryEntry>(effectiveCapacity)

    /**
     * Records a snapshot of [dialog] with [outcome] at [archivedAtMs]. If an older entry with the
     * same [referenceId] already exists (e.g. reopened and answered again), it is replaced and
     * moved to the head. Returns the newest-first snapshot list.
     */
    fun record(
        referenceId: String,
        dialog: ScriptDialog,
        outcome: ScriptDialogHistoryOutcome,
        archivedAtMs: Long,
        selectedResponse: String? = null,
    ): List<ScriptDialogHistoryEntry> {
        val entry = ScriptDialogHistoryEntry(
            referenceId = referenceId,
            objectId = dialog.objectId,
            objectName = dialog.objectName,
            ownerId = dialog.ownerId,
            ownerName = dialog.ownerName,
            channel = dialog.channel,
            imageId = dialog.imageId,
            message = dialog.message,
            buttons = dialog.buttons.toList(),
            isTextBox = dialog.isTextBox,
            isFromWornHud = dialog.isFromWornHud,
            receivedAt = dialog.receivedAt,
            archivedAt = archivedAtMs,
            outcome = outcome,
            selectedResponse = selectedResponse,
        )
        synchronized(lock) {
            val iterator = entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().referenceId == referenceId) {
                    iterator.remove()
                    break
                }
            }
            entries.addFirst(entry)
            while (entries.size > effectiveCapacity) {
                val _ = entries.removeLast()
            }
            return entries.toList()
        }
    }

    fun snapshot(): List<ScriptDialogHistoryEntry> = synchronized(lock) {
        entries.toList()
    }

    fun findByReferenceId(referenceId: String): ScriptDialogHistoryEntry? = synchronized(lock) {
        entries.firstOrNull { it.referenceId == referenceId }
    }

    fun clear(): List<ScriptDialogHistoryEntry> = synchronized(lock) {
        entries.clear()
        emptyList()
    }

    companion object {
        const val DEFAULT_CAPACITY = 50
    }
}
