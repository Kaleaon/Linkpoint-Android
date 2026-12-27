package app.linkpoint.viewer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI
import java.net.URLDecoder

/** Parsed OAuth 1.0a callback payload delivered via `linkpoint://oauth/flickr`. */
data class FlickrOAuthCallback(
    val oauthToken: String,
    val oauthVerifier: String,
)

/** Parses `linkpoint://oauth/flickr?oauth_token=...&oauth_verifier=...` deep links. */
object FlickrOAuthCallbackParser {
    fun parse(rawUri: String?): FlickrOAuthCallback? {
        val trimmed = rawUri?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }
        if (!uri.scheme.equals("linkpoint", ignoreCase = true)) return null
        if (!uri.host.equals("oauth", ignoreCase = true)) return null
        val path = uri.path?.trimEnd('/').orEmpty()
        if (!path.equals("/flickr", ignoreCase = true)) return null
        val query = uri.rawQuery?.takeIf { it.isNotBlank() } ?: return null
        var token: String? = null
        var verifier: String? = null
        for (pair in query.split('&')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = decodeQueryComponent(pair.substring(0, eqIdx))
            val value = decodeQueryComponent(pair.substring(eqIdx + 1)).trim()
            when (key) {
                "oauth_token" -> token = value
                "oauth_verifier" -> verifier = value
            }
        }
        val cleanToken = token?.takeIf { it.isNotEmpty() } ?: return null
        val cleanVerifier = verifier?.takeIf { it.isNotEmpty() } ?: return null
        return FlickrOAuthCallback(
            oauthToken = cleanToken,
            oauthVerifier = cleanVerifier,
        )
    }

    private fun decodeQueryComponent(raw: String): String = try {
        URLDecoder.decode(raw, Charsets.UTF_8.name())
    } catch (_: Exception) {
        raw
    }
}

/**
 * In-process handoff bus for `linkpoint://oauth/flickr` callbacks delivered to [MainActivity].
 * Keeps deep-link delivery decoupled from [ViewerHost].
 */
object FlickrOAuthCallbackBus {
    private val _pendingCallback = MutableStateFlow<FlickrOAuthCallback?>(null)
    val pendingCallback: StateFlow<FlickrOAuthCallback?> = _pendingCallback.asStateFlow()

    fun deliver(callback: FlickrOAuthCallback) {
        _pendingCallback.value = callback
    }

    fun consume(callback: FlickrOAuthCallback) {
        if (_pendingCallback.value == callback) {
            _pendingCallback.value = null
        }
    }

    fun clear() {
        _pendingCallback.value = null
    }
}
