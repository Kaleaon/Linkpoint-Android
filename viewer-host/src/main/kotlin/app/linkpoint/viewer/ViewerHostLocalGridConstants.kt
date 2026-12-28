package app.linkpoint.viewer

/**
 * Local-grid start constants, extracted verbatim from ViewerHost.kt so
 * that file stays within its shrinking file-size ratchet budget. Same
 * package; callers unchanged.
 */
const val LOCAL_GRID_START_TIMEOUT_MS = 10_000L
const val LOCAL_GRID_BACKGROUND_START_MESSAGE =
    "Local Region cannot start while Linkpoint is in the background. Return to the app to resume."
