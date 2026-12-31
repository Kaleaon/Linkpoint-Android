package app.linkpoint.viewer.ui

import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal const val NOTECARD_DRAFT_SAVE_DEBOUNCE_MS = 400L

internal object NotecardEditorLogic {
    const val DEFAULT_NEW_NOTECARD_TITLE = "New Notecard"

    fun hasUnsavedEdits(
        mode: NotecardEditMode,
        title: String,
        body: String,
        attachmentsChanged: Boolean = false,
        defaultTitle: String = DEFAULT_NEW_NOTECARD_TITLE,
    ): Boolean = when (mode) {
        is NotecardEditMode.Edit -> body != NotecardParser.encodeBodyForEditing(
            bodyText = mode.initialText,
            embeddedItems = mode.embeddedItems,
        ) || attachmentsChanged

        is NotecardEditMode.EditTask -> body != NotecardParser.encodeBodyForEditing(
            bodyText = mode.initialText,
            embeddedItems = mode.embeddedItems,
        )

        is NotecardEditMode.Create -> body.isNotEmpty() || title.trim() != defaultTitle || attachmentsChanged
    }

    fun resolveWireBody(
        mode: NotecardEditMode,
        editedBody: String,
        attachments: List<NotecardEmbeddedItem>,
        attachmentsChanged: Boolean,
    ): String {
        val markerSource = when {
            mode is NotecardEditMode.Edit && !attachmentsChanged -> mode.initialText
            mode is NotecardEditMode.EditTask -> mode.initialText
            attachments.isEmpty() -> ""
            else -> attachments.joinToString(separator = "") { NotecardParser.markerForIndex(it.extCharIndex) }
        }
        return NotecardParser.restoreEmbeddedMarkers(
            editedText = editedBody,
            originalBodyText = markerSource,
            embeddedItems = attachments,
        )
    }

    fun dismissAction(
        saving: Boolean,
        hasUnsavedEdits: Boolean,
    ): NotecardEditorDismissAction = when {
        saving -> NotecardEditorDismissAction.BLOCK
        hasUnsavedEdits -> NotecardEditorDismissAction.CONFIRM_DISCARD
        else -> NotecardEditorDismissAction.DISMISS
    }
}

/**
 * Serialized single-lane I/O dispatcher shared across [NotecardEditorDialog] draft operations
 * (load, debounced autosave, save-clear, discard-clear, and dispose flush) so rapid edits,
 * closes, discards, and immediate reopens preserve strict ordering off the main thread.
 */
internal object NotecardDraftIo {
    @Volatile
    private var dispatcherOverride: CoroutineDispatcher? = null

    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    val dispatcher: CoroutineDispatcher
        get() = dispatcherOverride ?: defaultDispatcher

    internal fun withDispatcherOverrideForTest(
        dispatcher: CoroutineDispatcher,
        block: () -> Unit,
    ) {
        val previous = dispatcherOverride
        dispatcherOverride = dispatcher.limitedParallelism(1)
        try {
            block()
        } finally {
            dispatcherOverride = previous
        }
    }
}
