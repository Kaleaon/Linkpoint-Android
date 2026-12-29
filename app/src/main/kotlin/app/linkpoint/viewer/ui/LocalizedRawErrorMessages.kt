package app.linkpoint.viewer.ui

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.viewer.R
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

internal fun AutoReconnectState.formatStatusLocalized(context: Context): String? = when (this) {
    is AutoReconnectState.WaitingForNetwork ->
        context.getString(R.string.error_recovery_waiting_network)

    is AutoReconnectState.Scheduled ->
        context.getString(R.string.error_recovery_reconnecting_attempt, attempt, maxAttempts)

    is AutoReconnectState.Attempting ->
        context.getString(R.string.error_recovery_reconnecting_attempt, attempt, maxAttempts)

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
            R.string.core_error_timeout

        lower.contains("not connected") || lower.contains("disconnected") ->
            R.string.core_notice_not_connected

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
            lower.contains("fetchlibdescendents2") ->
            R.string.core_error_capability_unavailable

        HTTP_STATUS_ERROR_PATTERN.containsMatchIn(msg) ||
            lower.contains("byte limit") ||
            lower.contains("empty response") ||
            lower.contains("unrecognized") ->
            R.string.core_error_server_request_failed

        lower.contains("unable to resolve host") ||
            lower.contains("network is unreachable") ||
            lower.contains("connection refused") ||
            lower.contains("connection reset") ||
            lower.contains("no route to host") ->
            R.string.core_error_offline

        else -> fallbackResId
    }
}

@StringRes
internal fun Throwable.classifyUserFacingErrorResId(
    @StringRes fallbackResId: Int = R.string.core_error_generic,
): Int {
    val visited = HashSet<Throwable>()
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        when (current) {
            is SocketTimeoutException,
            is TimeoutCancellationException,
            is TimeoutException,
            -> return R.string.core_error_timeout

            is UnknownHostException,
            is ConnectException,
            is NoRouteToHostException,
            is SocketException,
            is SSLException,
            -> return R.string.core_error_offline

            is InventoryFetchException -> return when {
                current.statusCode != null -> R.string.core_error_server_request_failed

                else -> classifyRawErrorMessageResId(
                    rawMessage = current.message,
                    fallbackResId = R.string.core_error_capability_unavailable,
                )
            }

            is InterruptedIOException -> return R.string.core_error_timeout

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

internal fun SessionNoticeReason.toLocalizedMessage(context: Context): String = toSpec().resolve(context)

@Composable
internal fun SessionNoticeReason.toLocalizedMessage(): String = toSpec().resolveComposable()

private fun Throwable.findInventoryGuardReason(): SessionNoticeReason? {
    val visited = HashSet<Throwable>()
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        if (current is InventoryGuardException) return current.noticeReason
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
internal fun Throwable.toUserFacingError(
    context: Context,
    @StringRes fallbackResId: Int = R.string.core_error_generic,
    logTag: String = "LinkpointUiError",
): String {
    try {
        val _ = Log.w(logTag, "User-facing error (${this::class.java.simpleName}): ${message.orEmpty()}", this)
    } catch (_: Throwable) {
        // Non-Android unit tests without android.util.Log stubbing.
    }
    findInventoryGuardReason()?.let { return it.toLocalizedMessage(context) }
    return context.getString(classifyUserFacingErrorResId(fallbackResId))
}

internal fun Throwable.toUserFacingError(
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
    val classified = classifyUserFacingErrorResId(R.string.core_error_generic)
    return if (classified != R.string.core_error_generic) {
        context.getString(classified)
    } else {
        fallbackMessage.takeIf { it.isNotBlank() } ?: context.getString(R.string.core_error_generic)
    }
}

@Composable
internal fun Throwable.toUserFacingError(
    @StringRes fallbackResId: Int = R.string.core_error_generic,
): String {
    findInventoryGuardReason()?.let { return it.toLocalizedMessage() }
    return stringResource(classifyUserFacingErrorResId(fallbackResId))
}

internal fun CapabilityResourceResult.Error.toUserFacingError(
    context: Context,
    @StringRes fallbackResId: Int = R.string.core_error_generic,
    logTag: String = "LinkpointUiError",
): String {
    try {
        val _ = Log.w(logTag, "Capability resource error: $message")
    } catch (_: Throwable) {
        // Non-Android unit tests without android.util.Log stubbing.
    }
    return context.getString(classifyRawErrorMessageResId(message, fallbackResId))
}
