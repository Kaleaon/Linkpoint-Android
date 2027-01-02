package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Shared world-action result dispatcher in `:viewer-host-ui` that standardizes:
 * - `CancellationException`-safe wrapping via [runCatchingCancellable]
 * - Localized, raw-error-free exception mapping via [Throwable.toUserFacingError]
 * - Disconnected-session checks with localized notices
 * - Gesture playback with usage recording gated strictly on success
 * - [OutfitActionResult] failure reporting without duplicating already-emitted notices
 * - Sit/stand boolean outcome checks with localized RLVa/disconnected feedback
 */
@Stable
class WorldActionResultDispatcher internal constructor(
    private var context: Context,
    private var scope: CoroutineScope,
    private var snackbarHostState: SnackbarHostState?,
    private var defaultOnFeedback: ((String) -> Unit)? = null,
) {
    internal fun updateDependencies(
        context: Context,
        scope: CoroutineScope,
        snackbarHostState: SnackbarHostState?,
        defaultOnFeedback: ((String) -> Unit)?,
    ) {
        this.context = context
        this.scope = scope
        this.snackbarHostState = snackbarHostState
        this.defaultOnFeedback = defaultOnFeedback
    }

    /**
     * Emits a localized user-facing feedback [message] via [onFeedback] (or the dispatcher's
     * default callback) and/or [SnackbarHostState].
     */
    fun reportFeedback(
        message: String,
        onFeedback: ((String) -> Unit)? = null,
        showSnackbar: Boolean = (onFeedback == null),
    ) {
        if (message.isBlank()) return
        val callback = onFeedback ?: defaultOnFeedback
        callback?.invoke(message)
        if (showSnackbar) {
            val host = snackbarHostState ?: return
            val _ = scope.launch {
                val _ = host.showSnackbar(
                    message = message,
                    duration = SnackbarDuration.Short,
                )
            }
        }
    }

    /**
     * Returns `true` when [session] is in [ConnectionState.CONNECTED]; otherwise surfaces a
     * localized disconnected notice and returns `false`.
     */
    fun requireConnected(
        session: ViewerSession,
        onFeedback: ((String) -> Unit)? = null,
        showSnackbar: Boolean = (onFeedback == null),
    ): Boolean {
        if (session.state.value == ConnectionState.CONNECTED) return true
        reportFeedback(
            message = resolveNotConnectedMessage(),
            onFeedback = onFeedback,
            showSnackbar = showSnackbar,
        )
        return false
    }

    /**
     * Executes a synchronous world action [block] inside [runCatchingCancellable].
     *
     * When [requireConnectedSession] is non-null and not [ConnectionState.CONNECTED], surfaces
     * a localized disconnected notice without running [block].
     *
     * On success, invokes [onSuccess]. On failure, maps the error via [Throwable.toUserFacingError]
     * and surfaces localized feedback via [onError] and/or [SnackbarHostState].
     */
    fun dispatchAction(
        requireConnectedSession: ViewerSession? = null,
        @StringRes fallbackResId: Int = defaultErrorFallbackResId(),
        logTag: String = LOG_TAG,
        onSuccess: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null,
        showSnackbarOnError: Boolean = (onError == null),
        block: () -> Unit,
    ) {
        if (requireConnectedSession != null &&
            !requireConnected(
                session = requireConnectedSession,
                onFeedback = onError,
                showSnackbar = showSnackbarOnError,
            )
        ) {
            return
        }
        val _ = runCatchingCancellable(block)
            .onSuccess { onSuccess?.invoke() }
            .onFailure { error ->
                val message = formatError(error, fallbackResId, logTag)
                reportFeedback(
                    message = message,
                    onFeedback = onError,
                    showSnackbar = showSnackbarOnError,
                )
            }
    }

    /**
     * Launches a suspend world action [block] on [scope] wrapped in [runCatchingCancellable].
     */
    fun dispatchSuspendAction(
        requireConnectedSession: ViewerSession? = null,
        @StringRes fallbackResId: Int = defaultErrorFallbackResId(),
        logTag: String = LOG_TAG,
        onSuccess: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null,
        showSnackbarOnError: Boolean = (onError == null),
        block: suspend () -> Unit,
    ) {
        if (requireConnectedSession != null &&
            !requireConnected(
                session = requireConnectedSession,
                onFeedback = onError,
                showSnackbar = showSnackbarOnError,
            )
        ) {
            return
        }
        val _ = scope.launch {
            val _ = runCatchingCancellable { block() }
                .onSuccess { onSuccess?.invoke() }
                .onFailure { error ->
                    val message = formatError(error, fallbackResId, logTag)
                    reportFeedback(
                        message = message,
                        onFeedback = onError,
                        showSnackbar = showSnackbarOnError,
                    )
                }
        }
    }

    /**
     * Plays [gesture] and records usage in [ViewerHost.gestureSoundboardStore] strictly inside
     * the success branch, matching `WorldGesturesSheet`.
     */
    fun dispatchPlayGesture(
        host: ViewerHost,
        gesture: ActiveGesture,
        accountScope: String = host.activeAccountKey(),
        requireConnected: Boolean = false,
        playAction: (ActiveGesture) -> Unit = { host.session.playGesture(it) },
        onSuccess: (() -> Unit)? = null,
        onError: ((String) -> Unit)? = null,
        showSnackbarOnError: Boolean = (onError == null),
    ) {
        if (requireConnected &&
            !requireConnected(
                session = host.session,
                onFeedback = onError,
                showSnackbar = showSnackbarOnError,
            )
        ) {
            return
        }
        val _ = runCatchingCancellable { playAction(gesture) }
            .onSuccess {
                val usedAtMs = System.currentTimeMillis()
                val _ = host.scope.launch(GestureSoundboardIo.dispatcher) {
                    val _ = host.gestureSoundboardStore.recordUsage(
                        accountScope = accountScope,
                        gestureId = gesture.itemId,
                        usedAtMs = usedAtMs,
                    )
                }
                onSuccess?.invoke()
            }
            .onFailure { error ->
                val message = formatError(error, defaultErrorFallbackResId(), LOG_TAG)
                reportFeedback(
                    message = message,
                    onFeedback = onError,
                    showSnackbar = showSnackbarOnError,
                )
            }
    }

    /**
     * Evaluates a completed [OutfitActionResult] and surfaces [OutfitActionResult.toUserMessage]
     * only when `!result.isSuccess && !result.noticeAlreadyEmitted`, preventing duplicate banners.
     */
    fun handleOutfitActionResult(
        result: OutfitActionResult,
        onSuccess: ((OutfitActionResult.Success) -> Unit)? = null,
        onError: ((String) -> Unit)? = null,
        showSnackbarOnError: Boolean = (onError == null),
    ) {
        if (result is OutfitActionResult.Success) {
            onSuccess?.invoke(result)
            return
        }
        if (!result.noticeAlreadyEmitted) {
            val message = result.toUserMessage().takeIf { it.isNotBlank() }
                ?: ViewerResourceBridge.getStringByName(
                    context = localizedContext(),
                    name = "core_error_generic",
                    fallbackText = DEFAULT_ERROR_FALLBACK_TEXT,
                )
            reportFeedback(
                message = message,
                onFeedback = onError,
                showSnackbar = showSnackbarOnError,
            )
        }
    }

    /**
     * Launches a suspend outfit action returning [OutfitActionResult] on [scope], handling both
     * thrown exceptions (via [runCatchingCancellable]) and failure results (via [handleOutfitActionResult]).
     */
    fun dispatchOutfitAction(
        @StringRes fallbackResId: Int = defaultErrorFallbackResId(),
        logTag: String = LOG_TAG,
        onSuccess: ((OutfitActionResult.Success) -> Unit)? = null,
        onError: ((String) -> Unit)? = null,
        showSnackbarOnError: Boolean = (onError == null),
        action: suspend () -> OutfitActionResult,
    ) {
        val _ = scope.launch {
            val _ = runCatchingCancellable { action() }
                .onSuccess { result ->
                    handleOutfitActionResult(
                        result = result,
                        onSuccess = onSuccess,
                        onError = onError,
                        showSnackbarOnError = showSnackbarOnError,
                    )
                }
                .onFailure { error ->
                    val message = formatError(error, fallbackResId, logTag)
                    reportFeedback(
                        message = message,
                        onFeedback = onError,
                        showSnackbar = showSnackbarOnError,
                    )
                }
        }
    }

    /**
     * Toggles sit/stand on [session], checking connectivity and boolean outcomes from
     * [ViewerSession.standUp], [ViewerSession.sitOn], and [ViewerSession.sitOnGround].
     *
     * Surfaces a localized disconnected notice when not connected, and localized RLVa/blocked
     * feedback when the sit or stand request returns `false` or throws.
     */
    fun dispatchSitOrStand(
        session: ViewerSession,
        sitTargetId: UUID? = null,
        standUpAction: () -> Boolean = { session.standUp() },
        sitOnAction: (UUID) -> Boolean = { targetId -> session.sitOn(targetId) },
        sitOnGroundAction: () -> Boolean = { session.sitOnGround() },
        onError: ((String) -> Unit)? = null,
        showSnackbarOnError: Boolean = (onError == null),
    ) {
        if (!requireConnected(
                session = session,
                onFeedback = onError,
                showSnackbar = showSnackbarOnError,
            )
        ) {
            return
        }
        val isSeated = session.isSeated.value || session.isGroundSitting.value
        val _ = runCatchingCancellable {
            if (isSeated) {
                standUpAction()
            } else if (sitTargetId != null) {
                sitOnAction(sitTargetId)
            } else {
                sitOnGroundAction()
            }
        }
            .onSuccess { succeeded ->
                if (!succeeded) {
                    val message = if (isSeated) {
                        resolveStandBlockedMessage()
                    } else {
                        resolveSitBlockedMessage()
                    }
                    reportFeedback(
                        message = message,
                        onFeedback = onError,
                        showSnackbar = showSnackbarOnError,
                    )
                }
            }
            .onFailure { error ->
                val message = formatError(error, defaultErrorFallbackResId(), LOG_TAG)
                reportFeedback(
                    message = message,
                    onFeedback = onError,
                    showSnackbar = showSnackbarOnError,
                )
            }
    }

    private fun localizedContext(): Context = LocalizedContextProvider.wrap(context)

    private fun formatError(
        error: Throwable,
        @StringRes fallbackResId: Int,
        logTag: String,
    ): String = error.toUserFacingError(
        context = localizedContext(),
        fallbackResId = fallbackResId,
        logTag = logTag,
    )

    private fun resolveNotConnectedMessage(): String = localizedContext().getString(UiComponentsR.string.core_notice_not_connected)

    private fun resolveStandBlockedMessage(): String = ViewerResourceBridge.getStringByName(
        context = localizedContext(),
        name = "world_action_stand_blocked_rlva",
        fallbackText = "Stand blocked by RLVa",
    )

    private fun resolveSitBlockedMessage(): String = ViewerResourceBridge.getStringByName(
        context = localizedContext(),
        name = "world_action_sit_blocked_rlva",
        fallbackText = "Sit blocked by RLVa",
    )

    companion object {
        private const val LOG_TAG = "WorldActionDispatcher"
        private const val DEFAULT_ERROR_FALLBACK_TEXT = "Something went wrong. Please try again."

        @StringRes
        private fun defaultErrorFallbackResId(): Int = ViewerResourceBridge.stringResByName(
            name = "core_error_generic",
            fallbackText = DEFAULT_ERROR_FALLBACK_TEXT,
        )

        /**
         * Creates a non-Composable [WorldActionResultDispatcher] for host/menu dispatchers.
         */
        fun create(
            context: Context,
            scope: CoroutineScope,
            snackbarHostState: SnackbarHostState? = null,
            onFeedback: ((String) -> Unit)? = null,
        ): WorldActionResultDispatcher = WorldActionResultDispatcher(
            context = context,
            scope = scope,
            snackbarHostState = snackbarHostState,
            defaultOnFeedback = onFeedback,
        )
    }
}

/**
 * Remembers a [WorldActionResultDispatcher] bound to the current [LocalContext],
 * [LocalSnackbarHostState], and coroutine scope.
 */
@Composable
fun rememberWorldActionResultDispatcher(
    snackbarHostState: SnackbarHostState? = LocalSnackbarHostState.current,
    scope: CoroutineScope = rememberCoroutineScope(),
    onFeedback: ((String) -> Unit)? = null,
): WorldActionResultDispatcher {
    val context = LocalContext.current
    val dispatcher = remember {
        WorldActionResultDispatcher(
            context = context,
            scope = scope,
            snackbarHostState = snackbarHostState,
            defaultOnFeedback = onFeedback,
        )
    }
    dispatcher.updateDependencies(
        context = context,
        scope = scope,
        snackbarHostState = snackbarHostState,
        defaultOnFeedback = onFeedback,
    )
    return dispatcher
}
