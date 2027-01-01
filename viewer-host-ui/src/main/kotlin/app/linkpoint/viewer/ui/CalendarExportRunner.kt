package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.calendar.CalendarEventDraft
import app.linkpoint.viewer.calendar.CalendarExportOutcome
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Suspend function that exports a [CalendarEventDraft] to the native Android calendar or `.ics`
 * fallback and returns a typed [CalendarExportOutcome].
 */
typealias CalendarDraftExporter = suspend (Context, CalendarEventDraft) -> CalendarExportOutcome

/**
 * Suspend function that shares a generated `.ics` calendar file and returns a [Result].
 */
typealias CalendarIcsExporter = suspend (Context, String, String) -> Result<Unit>

/**
 * CompositionLocal providing the calendar draft export implementation. Defaults to
 * [EventCalendarIntents.openNativeCalendarOrFallbackIcs] in production and can be overridden in
 * Compose tests to exercise native launch, fallback success, failure, and concurrency paths.
 */
val LocalCalendarDraftExporter = staticCompositionLocalOf<CalendarDraftExporter> {
    { context, draft -> EventCalendarIntents.openNativeCalendarOrFallbackIcs(context, draft) }
}

/**
 * CompositionLocal providing the direct `.ics` share implementation. Defaults to
 * [shareCalendarIcs] in production.
 */
val LocalCalendarIcsExporter = staticCompositionLocalOf<CalendarIcsExporter> {
    { context, fileName, ics -> shareCalendarIcs(context, fileName, ics) }
}

/**
 * Shared Compose state holder for calendar exports across screens.
 *
 * Guards against concurrent taps via [isExporting], preserves [CancellationException] propagation,
 * maps [CalendarExportOutcome.FallbackShareFailed] to the localized `event_error_share_failed`
 * message, exposes inline error state via [errorMessage], and shows a Retry snackbar on
 * [LocalSnackbarHostState] when available.
 */
@Stable
class CalendarExportState internal constructor(
    private var context: Context,
    private var scope: CoroutineScope,
    private var snackbarHostState: SnackbarHostState?,
    private var draftExporter: CalendarDraftExporter,
    private var icsExporter: CalendarIcsExporter,
    private var onError: ((String) -> Unit)?,
) {
    /** True while a calendar export or `.ics` share is actively running. */
    var isExporting: Boolean by mutableStateOf(false)
        private set

    /** Localized error message for the most recent failed export, or `null` if none. */
    var errorMessage: String? by mutableStateOf(null)
        private set

    /** The failed [CalendarEventDraft], if the most recent failure came from [exportDraft]. */
    var failedDraft: CalendarEventDraft? by mutableStateOf(null)
        private set

    private var lastRetryAction: (() -> Unit)? by mutableStateOf(null)
    private var attemptToken: Long = 0L

    /** True when the most recent failed export can be retried. */
    val canRetry: Boolean
        get() = lastRetryAction != null

    internal fun updateDependencies(
        context: Context,
        scope: CoroutineScope,
        snackbarHostState: SnackbarHostState?,
        draftExporter: CalendarDraftExporter,
        icsExporter: CalendarIcsExporter,
        onError: ((String) -> Unit)?,
    ) {
        this.context = context
        this.scope = scope
        this.snackbarHostState = snackbarHostState
        this.draftExporter = draftExporter
        this.icsExporter = icsExporter
        this.onError = onError
    }

    /**
     * Exports [draft] via native calendar insertion or `.ics` fallback. Duplicate calls while
     * [isExporting] is true are ignored. [onSuccess] is invoked only when the outcome succeeds.
     */
    fun exportDraft(
        draft: CalendarEventDraft,
        onSuccess: ((CalendarExportOutcome) -> Unit)? = null,
    ) {
        launchExport(
            failedDraftForRetry = draft,
            retryAction = { exportDraft(draft = draft, onSuccess = onSuccess) },
            onSuccess = onSuccess,
        ) {
            draftExporter(context, draft)
        }
    }

    /**
     * Shares a pre-built `.ics` payload via [shareCalendarIcs]. Duplicate calls while
     * [isExporting] is true are ignored. [onSuccess] is invoked only on success.
     */
    fun exportIcs(
        fileName: String,
        ics: String,
        onSuccess: ((CalendarExportOutcome) -> Unit)? = null,
    ) {
        launchExport(
            failedDraftForRetry = null,
            retryAction = { exportIcs(fileName = fileName, ics = ics, onSuccess = onSuccess) },
            onSuccess = onSuccess,
        ) {
            icsExporter(context, fileName, ics).fold(
                onSuccess = { CalendarExportOutcome.SharedFallbackIcs },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    CalendarExportOutcome.FallbackShareFailed(error)
                },
            )
        }
    }

    /** Re-runs the most recently failed export, if any. */
    fun retryLastExport() {
        val retry = lastRetryAction ?: return
        retry()
    }

    /** Clears any displayed export error and pending retry state. */
    fun clearError() {
        val activeError = errorMessage
        attemptToken += 1L
        errorMessage = null
        failedDraft = null
        lastRetryAction = null
        if (activeError != null) {
            val currentSnackbar = snackbarHostState?.currentSnackbarData
            if (currentSnackbar?.visuals?.message == activeError) {
                currentSnackbar.dismiss()
            }
        }
    }

    private fun launchExport(
        failedDraftForRetry: CalendarEventDraft?,
        retryAction: () -> Unit,
        onSuccess: ((CalendarExportOutcome) -> Unit)?,
        block: suspend () -> CalendarExportOutcome,
    ) {
        if (isExporting) return
        val token = ++attemptToken
        isExporting = true
        errorMessage = null
        failedDraft = null
        lastRetryAction = null
        val _ = scope.launch {
            val outcome = try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                CalendarExportOutcome.FallbackShareFailed(t)
            } finally {
                isExporting = false
            }
            when (outcome) {
                CalendarExportOutcome.LaunchedNativeCalendar,
                CalendarExportOutcome.SharedFallbackIcs,
                -> {
                    if (attemptToken == token) {
                        errorMessage = null
                        failedDraft = null
                        lastRetryAction = null
                    }
                    onSuccess?.invoke(outcome)
                }

                is CalendarExportOutcome.FallbackShareFailed -> {
                    if (attemptToken != token) return@launch
                    val localizedCtx = LocalizedContextProvider.wrap(context)
                    val message = localizedCtx.getString(
                        ViewerResourceBridge.stringResByName(
                            "event_error_share_failed",
                            "Unable to share calendar event on this device.",
                        ),
                    )
                    errorMessage = message
                    failedDraft = failedDraftForRetry
                    lastRetryAction = retryAction
                    onError?.invoke(message)
                    val host = snackbarHostState ?: return@launch
                    val retryLabel = localizedCtx.getString(
                        ViewerResourceBridge.stringResByName("action_retry", "Retry"),
                    )
                    val result = host.showSnackbar(
                        message = message,
                        actionLabel = retryLabel,
                        withDismissAction = true,
                        duration = SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed && attemptToken == token) {
                        retryLastExport()
                    }
                }
            }
        }
    }
}

/**
 * Remembers a [CalendarExportState] wired to the current [LocalContext], [LocalSnackbarHostState],
 * and [LocalCalendarDraftExporter] / [LocalCalendarIcsExporter].
 */
@Composable
fun rememberCalendarExportState(
    key: Any? = Unit,
    scope: CoroutineScope = rememberCoroutineScope(),
    snackbarHostState: SnackbarHostState? = LocalSnackbarHostState.current,
    onError: ((String) -> Unit)? = null,
): CalendarExportState {
    val context = LocalContext.current
    val draftExporter = LocalCalendarDraftExporter.current
    val icsExporter = LocalCalendarIcsExporter.current
    val state = remember(key) {
        CalendarExportState(
            context = context,
            scope = scope,
            snackbarHostState = snackbarHostState,
            draftExporter = draftExporter,
            icsExporter = icsExporter,
            onError = onError,
        )
    }
    state.updateDependencies(
        context = context,
        scope = scope,
        snackbarHostState = snackbarHostState,
        draftExporter = draftExporter,
        icsExporter = icsExporter,
        onError = onError,
    )
    return state
}

/**
 * Shared inline assertive error banner for calendar export failures with an accessible Retry
 * action button. Renders nothing when [state.errorMessage] is `null`.
 */
@Composable
fun CalendarExportErrorBanner(
    state: CalendarExportState,
    modifier: Modifier = Modifier,
    retryButtonTestTag: String? = null,
) {
    val error = state.errorMessage ?: return
    val retryLabel = stringResource(
        ViewerResourceBridge.stringResByName("action_retry", "Retry"),
    )
    ThemedInlineStatusBanner(
        message = error,
        tone = StatusBadgeTone.ERROR,
        liveRegionMode = LiveRegionMode.Assertive,
        trailingAction = if (state.canRetry) {
            {
                ThemedButton(
                    onClick = { state.retryLastExport() },
                    enabled = !state.isExporting,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .then(
                            if (retryButtonTestTag != null) {
                                Modifier.testTag(retryButtonTestTag)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    Text(retryLabel)
                }
            }
        } else {
            null
        },
        modifier = modifier,
    )
}
