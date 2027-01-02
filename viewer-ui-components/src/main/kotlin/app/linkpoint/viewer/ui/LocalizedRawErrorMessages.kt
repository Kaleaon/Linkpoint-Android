package app.linkpoint.viewer.ui

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.RlvaLocationRestrictedException
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.viewer.host.ViewerResourceBridge
import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLException
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

fun AutoReconnectState.formatStatusLocalized(context: Context): String? = when (this) {
    is AutoReconnectState.WaitingForNetwork ->
        context.getString(ViewerResourceBridge.stringResByName("error_recovery_waiting_network", "Waiting for network to reconnect…"))

    is AutoReconnectState.Scheduled ->
        context.getString(ViewerResourceBridge.stringResByName("error_recovery_reconnecting_attempt", "Reconnecting (attempt %1\$d of %2\$d)…"), attempt, maxAttempts)

    is AutoReconnectState.Attempting ->
        context.getString(ViewerResourceBridge.stringResByName("error_recovery_reconnecting_attempt", "Reconnecting (attempt %1\$d of %2\$d)…"), attempt, maxAttempts)

    AutoReconnectState.Idle, is AutoReconnectState.Exhausted -> null
}

private val HTTP_STATUS_ERROR_PATTERN = Regex("""\b(?:http|status)\s*[:=]?\s*[45]\d{2}\b""", RegexOption.IGNORE_CASE)

@StringRes
private fun classifyRawErrorMessageResId(
    rawMessage: String?,
    @StringRes fallbackResId: Int,
): Int {
    val msg = rawMessage?.trim()?.takeIf { it.isNotEmpty() } ?: return fallbackResId
    val lower = msg.lowercase(Locale.getDefault())
    return when {
        lower.contains("timed out") || lower.contains("timeout") ->
            ViewerResourceBridge.stringResByName("core_error_timeout", "The request timed out. Please try again.")

        lower.contains("not connected") || lower.contains("disconnected") ->
            UiComponentsR.string.core_notice_not_connected

        lower.contains("insufficient permissions") ->
            ViewerResourceBridge.stringResByName("core_error_insufficient_permissions", "Access denied (insufficient permissions).")

        lower.contains("no capability") ||
            (
                lower.contains("capability") && (
                    lower.contains("unavailable") ||
                        lower.contains("not available") ||
                        lower.contains("missing")
                    )
                ) ||
            lower.contains("missing scriptresourcesummary") ||
            lower.contains("scriptresourcedetails") ||
            lower.contains("fetchinventorydescendents2") ||
            lower.contains("fetchlibdescendents2") ||
            lower.contains("does not advertise extenvironment") ->
            ViewerResourceBridge.stringResByName("core_error_capability_unavailable", "This feature is currently unavailable in this region.")

        HTTP_STATUS_ERROR_PATTERN.containsMatchIn(msg) ||
            lower.contains("byte limit") ||
            lower.contains("empty response") ||
            lower.contains("unrecognized") ->
            ViewerResourceBridge.stringResByName("core_error_server_request_failed", "The server could not complete this request. Please try again.")

        lower.contains("unable to resolve host") ||
            lower.contains("network is unreachable") ||
            lower.contains("connection refused") ||
            lower.contains("connection reset") ||
            lower.contains("no route to host") ->
            ViewerResourceBridge.stringResByName("core_error_offline", "Unable to reach the server. Check your internet connection and try again.")

        else -> fallbackResId
    }
}

@StringRes
fun Throwable.classifyUserFacingErrorResId(
    @StringRes fallbackResId: Int = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
): Int {
    val visited = HashSet<Throwable>()
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        when (current) {
            is SocketTimeoutException,
            is TimeoutCancellationException,
            is TimeoutException,
            -> return ViewerResourceBridge.stringResByName("core_error_timeout", "The request timed out. Please try again.")

            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is SocketException,
            is SSLException,
            -> return ViewerResourceBridge.stringResByName("core_error_offline", "Unable to reach the server. Check your internet connection and try again.")

            is InventoryFetchException -> return when {
                current.statusCode != null -> ViewerResourceBridge.stringResByName("core_error_server_request_failed", "The server could not complete this request. Please try again.")

                else -> classifyRawErrorMessageResId(
                    rawMessage = current.message,
                    fallbackResId = ViewerResourceBridge.stringResByName("core_error_capability_unavailable", "This feature is currently unavailable in this region."),
                )
            }

            is InterruptedIOException -> return ViewerResourceBridge.stringResByName("core_error_timeout", "The request timed out. Please try again.")

            is IOException -> {
                val classified = classifyRawErrorMessageResId(current.message, fallbackResId)
                if (classified != fallbackResId) return classified
            }

            is IllegalStateException -> {
                val classified = classifyRawErrorMessageResId(current.message, fallbackResId)
                if (classified != fallbackResId) return classified
            }

            else -> {
                val classified = classifyRawErrorMessageResId(current.message, fallbackResId)
                if (classified != fallbackResId) return classified
            }
        }
        current = current.cause
        depth++
    }
    return fallbackResId
}

fun SessionNoticeReason.toLocalizedMessage(context: Context): String = toSpec().resolve(context)

@Composable
fun SessionNoticeReason.toLocalizedMessage(): String = toSpec().resolveComposable()

private fun Throwable.findInventoryGuardReason(): SessionNoticeReason? {
    val visited = HashSet<Throwable>()
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        if (current is InventoryGuardException) return current.noticeReason
        if (current is RlvaLocationRestrictedException) return current.reason
        current = current.cause
        depth++
    }
    return null
}

/**
 * Logs [this] exception internally with full diagnostic detail and maps it to a plain,
 * localized user-facing error message without leaking raw exception text, UUIDs, capability
 * names, or HTTP status codes.
 */
fun Throwable.toUserFacingErrorUiText(
    @StringRes fallbackResId: Int = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
    logTag: String = "LinkpointUiError",
): UiText {
    try {
        val _ = Log.w(logTag, "User-facing error (${this::class.java.simpleName}): ${message.orEmpty()}", this)
    } catch (_: Throwable) {
        // Non-Android unit tests without android.util.Log stubbing.
    }
    findInventoryGuardReason()?.let { return it.toSpec().toUiText() }
    return UiText.StringResource(classifyUserFacingErrorResId(fallbackResId))
}

fun Throwable.toUserFacingError(
    context: Context,
    @StringRes fallbackResId: Int = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
    logTag: String = "LinkpointUiError",
): String = toUserFacingErrorUiText(fallbackResId = fallbackResId, logTag = logTag).asString(context)

fun Throwable.toUserFacingError(
    context: Context,
    fallbackMessage: String,
    logTag: String = "LinkpointUiError",
): String {
    try {
        val _ = Log.w(logTag, "User-facing error (${this::class.java.simpleName}): ${message.orEmpty()}", this)
    } catch (_: Throwable) {
        // Non-Android unit tests without android.util.Log stubbing.
    }
    findInventoryGuardReason()?.let { return it.toLocalizedMessage(context) }
    val classified = classifyUserFacingErrorResId(ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."))
    return if (classified != ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again.")) {
        context.getString(classified)
    } else {
        fallbackMessage.takeIf { it.isNotBlank() } ?: context.getString(ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."))
    }
}

@Composable
fun Throwable.toUserFacingError(
    @StringRes fallbackResId: Int = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
): String {
    findInventoryGuardReason()?.let { return it.toLocalizedMessage() }
    return stringResource(classifyUserFacingErrorResId(fallbackResId))
}

fun CapabilityResourceResult.Error.toUserFacingError(
    context: Context,
    @StringRes fallbackResId: Int = ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."),
    logTag: String = "LinkpointUiError",
): String {
    try {
        val _ = Log.w(logTag, "Capability resource error: $message")
    } catch (_: Throwable) {
        // Non-Android unit tests without android.util.Log stubbing.
    }
    return context.getString(classifyRawErrorMessageResId(message, fallbackResId))
}
