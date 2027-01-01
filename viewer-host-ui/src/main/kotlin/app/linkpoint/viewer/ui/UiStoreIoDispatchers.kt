package app.linkpoint.viewer.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Serialized single-lane I/O dispatcher shared across gesture soundboard UI reads and mutations
 * (`ChatComposerAssistUi`, `WorldGesturesSheet`, and `WorldQuickSoundboardStripHost`) so soundboard
 * loads, usage recordings, favorites, packs, styles, and quick-strip toggles preserve strict
 * ordering off the Android main thread.
 */
object GestureSoundboardIo {
    @Volatile
    private var dispatcherOverride: CoroutineDispatcher? = null

    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    val dispatcher: CoroutineDispatcher
        get() = dispatcherOverride ?: defaultDispatcher

    fun withDispatcherOverrideForTest(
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

/**
 * Serialized single-lane I/O dispatcher shared across group notice composer and scheduled notice
 * UI reads and mutations (`PostGroupNoticeDialog`, `GroupDetailView`) so draft loads, debounced
 * autosaves, clears, template edits, and scheduled-notice operations stay strictly ordered off
 * the Android main thread.
 */
object GroupNoticeComposerIo {
    @Volatile
    private var dispatcherOverride: CoroutineDispatcher? = null

    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    val dispatcher: CoroutineDispatcher
        get() = dispatcherOverride ?: defaultDispatcher

    fun withDispatcherOverrideForTest(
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

/**
 * Serialized single-lane I/O dispatcher shared across script dialog shortcut UI reads and
 * mutations (`SystemDialogScriptSheet`) so per-object shortcut loads, pin toggles, and macro
 * saves/deletes stay strictly ordered off the Android main thread.
 */
object ScriptDialogShortcutsIo {
    @Volatile
    private var dispatcherOverride: CoroutineDispatcher? = null

    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    val dispatcher: CoroutineDispatcher
        get() = dispatcherOverride ?: defaultDispatcher

    fun withDispatcherOverrideForTest(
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
