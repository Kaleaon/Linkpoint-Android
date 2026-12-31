package app.linkpoint.viewer.ui

import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import app.linkpoint.viewer.host.ViewerResourceBridge
/**
 * Classification of Shared Media status and failure events for UI presentation and recovery:
 *
 * - [FATAL_CANVAS_RECOVERY]: Replaces the 16:9 media canvas with an in-canvas recovery card
 *   (e.g. WebView render process crash or ExoPlayer playback failure) offering Retry and optional
 *   Open External actions.
 * - [RETRYABLE_BANNER_ERROR]: Renders an assertive error banner with Retry and Dismiss buttons
 *   (e.g. main-frame page load error).
 * - [POLICY_NOTICE]: Renders an assertive error banner with Dismiss only — never a misleading
 *   Retry button (e.g. SSRF/non-public host block, unsupported scheme, prim whitelist bounce-back,
 *   prim permissions, RLVa touch block, missing browser, or disconnected session).
 * - [POLITE_INFO]: Renders a polite non-error status banner with Dismiss only (e.g. face touched).
 */
enum class SharedMediaStatusKind {
    FATAL_CANVAS_RECOVERY,
    RETRYABLE_BANNER_ERROR,
    POLICY_NOTICE,
    POLITE_INFO,
}

/** Recovery action target associated with a retryable or fatal Shared Media status. */
enum class SharedMediaRecoveryTarget {
    WEBVIEW_REMOUNT,
    EXOPLAYER_RECREATE,
    RELOAD_CURRENT,
}

/** Localized string resource message with optional format arguments. */
data class SharedMediaMessage(
    @param:StringRes val resId: Int,
    val formatArgs: List<Any> = emptyList(),
)

/** Resolves a [SharedMediaMessage] against the current Compose resource configuration. */
@Composable
fun SharedMediaMessage.resolve(): String = if (formatArgs.isEmpty()) {
    stringResource(resId)
} else {
    stringResource(resId, *formatArgs.toTypedArray())
}

/** Typed status and recovery state for [SharedMediaSheet]. */
data class SharedMediaStatus(
    val kind: SharedMediaStatusKind,
    val message: SharedMediaMessage,
    val title: SharedMediaMessage? = null,
    val recoveryTarget: SharedMediaRecoveryTarget? = null,
) {
    val isError: Boolean
        get() = kind != SharedMediaStatusKind.POLITE_INFO

    val isRetryable: Boolean
        get() = kind == SharedMediaStatusKind.FATAL_CANVAS_RECOVERY ||
            kind == SharedMediaStatusKind.RETRYABLE_BANNER_ERROR

    val isFatalCanvas: Boolean
        get() = kind == SharedMediaStatusKind.FATAL_CANVAS_RECOVERY
}

/**
 * Pure, unit-testable factories and classifiers for Shared Media error, policy, and recovery states.
 */
object SharedMediaRecovery {

    fun policyNotice(
        @StringRes resId: Int,
        vararg formatArgs: Any,
    ): SharedMediaStatus = SharedMediaStatus(
        kind = SharedMediaStatusKind.POLICY_NOTICE,
        message = SharedMediaMessage(resId = resId, formatArgs = formatArgs.toList()),
    )

    /**
     * RLVa touch-block notice. A known finite reach limit is shown; an
     * unknown, non-finite, or negative limit must never render as a
     * fabricated "0 m" — it uses the distance-free notice instead.
     */
    fun touchBlockedNotice(maxDistanceMeters: Float?): SharedMediaStatus = if (maxDistanceMeters != null && maxDistanceMeters.isFinite() && maxDistanceMeters >= 0f) {
        policyNotice(ViewerResourceBridge.stringResByName("world_shared_media_error_touch_rlva", "Touch is blocked by RLVa beyond %1\$.1f m."), maxDistanceMeters)
    } else {
        policyNotice(ViewerResourceBridge.stringResByName("world_shared_media_error_touch_rlva_unknown_distance", "Touch is blocked by RLVa at this distance."))
    }

    fun politeInfo(
        @StringRes resId: Int,
        vararg formatArgs: Any,
    ): SharedMediaStatus = SharedMediaStatus(
        kind = SharedMediaStatusKind.POLITE_INFO,
        message = SharedMediaMessage(resId = resId, formatArgs = formatArgs.toList()),
    )

    fun pageLoadError(): SharedMediaStatus = SharedMediaStatus(
        kind = SharedMediaStatusKind.RETRYABLE_BANNER_ERROR,
        message = SharedMediaMessage(resId = ViewerResourceBridge.stringResByName("world_shared_media_error_page_load_failed", "Couldn’t load this page. Check your connection and try again.")),
        recoveryTarget = SharedMediaRecoveryTarget.RELOAD_CURRENT,
    )

    fun webViewCrash(): SharedMediaStatus = SharedMediaStatus(
        kind = SharedMediaStatusKind.FATAL_CANVAS_RECOVERY,
        title = SharedMediaMessage(resId = ViewerResourceBridge.stringResByName("world_shared_media_recovery_webview_title", "Web view stopped responding")),
        message = SharedMediaMessage(resId = ViewerResourceBridge.stringResByName("world_shared_media_recovery_webview_body", "The web renderer closed unexpectedly. Tap Retry to reload the page.")),
        recoveryTarget = SharedMediaRecoveryTarget.WEBVIEW_REMOUNT,
    )

    /**
     * Classifies a Media3 [PlaybackException] into a fatal in-canvas recovery status with
     * plain-language localized messaging (never exposing raw `PlaybackException.errorCodeName`).
     */
    @OptIn(UnstableApi::class)
    fun classifyPlaybackException(error: PlaybackException): SharedMediaStatus {
        var cur: Throwable? = error
        var httpCode: Int? = null
        while (cur != null) {
            if (cur is HttpDataSource.InvalidResponseCodeException) {
                httpCode = cur.responseCode
                break
            }
            cur = cur.cause
        }
        return classifyPlaybackError(errorCode = error.errorCode, httpStatusCode = httpCode)
    }

    /**
     * Pure classifier for ExoPlayer error codes and optional HTTP status codes.
     */
    fun classifyPlaybackError(
        errorCode: Int,
        httpStatusCode: Int?,
    ): SharedMediaStatus {
        if (errorCode == PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED) {
            return policyNotice(ViewerResourceBridge.stringResByName("world_shared_media_error_video_cleartext_blocked", "This media stream uses unencrypted HTTP and is blocked by security policy."))
        }

        val message = when {
            httpStatusCode != null -> when (httpStatusCode) {
                401, 403 -> SharedMediaMessage(
                    resId = ViewerResourceBridge.stringResByName("world_shared_media_error_video_http_auth", "This media stream requires permission or access was denied (HTTP %1\$d)."),
                    formatArgs = listOf(httpStatusCode),
                )

                404, 410 -> SharedMediaMessage(
                    resId = ViewerResourceBridge.stringResByName("world_shared_media_error_video_http_not_found", "This media stream could not be found (HTTP %1\$d)."),
                    formatArgs = listOf(httpStatusCode),
                )

                in 500..599 -> SharedMediaMessage(
                    resId = ViewerResourceBridge.stringResByName("world_shared_media_error_video_http_server", "The media server is having trouble right now (HTTP %1\$d). Tap Retry to try again."),
                    formatArgs = listOf(httpStatusCode),
                )

                else -> SharedMediaMessage(
                    resId = ViewerResourceBridge.stringResByName("world_shared_media_error_video_http_other", "This media stream is currently unavailable (HTTP %1\$d)."),
                    formatArgs = listOf(httpStatusCode),
                )
            }

            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
                errorCode == PlaybackException.ERROR_CODE_TIMEOUT -> SharedMediaMessage(
                resId = ViewerResourceBridge.stringResByName("world_shared_media_error_video_timeout", "The media stream timed out. Check your connection and tap Retry."),
            )

            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                errorCode == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE ||
                errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                errorCode == PlaybackException.ERROR_CODE_IO_NO_PERMISSION ||
                errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> SharedMediaMessage(
                resId = ViewerResourceBridge.stringResByName("world_shared_media_error_video_network", "Couldn’t connect to the media stream. Check your network and tap Retry."),
            )

            errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ||
                errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DRM_UNSPECIFIED ||
                errorCode == PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED ||
                errorCode == PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR ||
                errorCode == PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION ||
                errorCode == PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR ||
                errorCode == PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED ||
                errorCode == PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED -> SharedMediaMessage(
                resId = ViewerResourceBridge.stringResByName("world_shared_media_error_video_unsupported_format", "This media format isn’t supported on your device. Try opening it externally."),
            )

            else -> SharedMediaMessage(
                resId = ViewerResourceBridge.stringResByName("world_shared_media_error_video_generic", "Couldn’t play this media stream. Tap Retry to try again."),
            )
        }

        return SharedMediaStatus(
            kind = SharedMediaStatusKind.FATAL_CANVAS_RECOVERY,
            title = SharedMediaMessage(resId = ViewerResourceBridge.stringResByName("world_shared_media_recovery_video_title", "Video playback interrupted")),
            message = message,
            recoveryTarget = SharedMediaRecoveryTarget.EXOPLAYER_RECREATE,
        )
    }
}
