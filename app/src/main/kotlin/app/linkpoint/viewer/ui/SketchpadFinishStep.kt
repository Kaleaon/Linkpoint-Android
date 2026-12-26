package app.linkpoint.viewer.ui

internal enum class SketchpadFinishAction {
    CLOSE,
    PROMOTE,
}

internal enum class SketchpadFinishStep {
    WAIT,
    FLUSH,
    FAILED,
    COMPLETE,
}

/** A close or promotion must not consume a stale local texture while edits are still in flight. */
internal fun resolveSketchpadFinishStep(
    activeFlush: Boolean,
    dirty: Boolean,
    failed: Boolean,
): SketchpadFinishStep = when {
    activeFlush -> SketchpadFinishStep.WAIT
    failed -> SketchpadFinishStep.FAILED
    dirty -> SketchpadFinishStep.FLUSH
    else -> SketchpadFinishStep.COMPLETE
}
