package app.linkpoint.viewer

import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.FlickrConsumerCredentials
import app.linkpoint.core.net.FlickrOAuthToken
import app.linkpoint.core.net.FlickrSnapshotClient
import app.linkpoint.core.net.Http
import app.linkpoint.viewer.data.FlickrAccountStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedFlickrAccount
import app.linkpoint.viewer.net.OkHttpViewerHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
 * Keeps deep-link delivery decoupled from [ViewerHost] and tracks whether an active
 * `SnapshotPreviewFlickrSection` observer is mounted.
 */
object FlickrOAuthCallbackBus {
    private val _pendingCallback = MutableStateFlow<FlickrOAuthCallback?>(null)
    val pendingCallback: StateFlow<FlickrOAuthCallback?> = _pendingCallback.asStateFlow()

    private val _accountUpdateRevision = MutableStateFlow(0)
    val accountUpdateRevision: StateFlow<Int> = _accountUpdateRevision.asStateFlow()

    private val activeObservers = AtomicInteger(0)

    fun registerObserver(): AutoCloseable {
        val _ = activeObservers.incrementAndGet()
        val closed = AtomicBoolean(false)
        return AutoCloseable {
            if (closed.compareAndSet(false, true)) {
                val _ = activeObservers.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
            }
        }
    }

    fun hasActiveObserver(): Boolean = activeObservers.get() > 0

    fun deliver(callback: FlickrOAuthCallback) {
        _pendingCallback.value = callback
    }

    fun consume(callback: FlickrOAuthCallback): Boolean = _pendingCallback.compareAndSet(callback, null)

    fun notifyAccountUpdated() {
        _accountUpdateRevision.update { it + 1 }
    }

    fun clear() {
        _pendingCallback.value = null
    }
}

/** Outcome of completing a `linkpoint://oauth/flickr` callback without a mounted snapshot sheet. */
internal sealed interface FlickrOAuthColdStartResult {
    data class Connected(val account: SavedFlickrAccount) : FlickrOAuthColdStartResult

    data object MissingOrUnmatchedPendingToken : FlickrOAuthColdStartResult

    data object MissingConsumerCredentials : FlickrOAuthColdStartResult

    data class Failed(val error: Throwable) : FlickrOAuthColdStartResult
}

/**
 * Completes `linkpoint://oauth/flickr` callbacks when no `SnapshotPreviewFlickrSection` observer
 * is mounted (e.g., cold start after process death, Activity recreation, or PiP unmounting).
 */
internal object FlickrOAuthColdStartCompleter {
    internal var exchangeOverrideForTesting:
        (suspend (FlickrConsumerCredentials, String, String, String) -> FlickrOAuthToken)? = null
    internal var buildCredentialsOverrideForTesting: (() -> FlickrConsumerCredentials)? = null
    internal var ioDispatcherOverrideForTesting: CoroutineDispatcher? = null

    private val fallbackHttp: OkHttpViewerHttp by lazy {
        val pool = ConnectionPool(1, 30L, TimeUnit.SECONDS)
        val baseClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectionPool(pool)
            .build()
        val boundedDispatcher = Dispatcher().apply {
            maxRequestsPerHost = 2
            maxRequests = 2
        }
        OkHttpViewerHttp(
            baseClient = baseClient,
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
            connectionPool = pool,
            dispatcher = boundedDispatcher,
        )
    }

    suspend fun complete(
        prefs: Prefs,
        callback: FlickrOAuthCallback,
        http: Http? = null,
        buildConsumerCredentials: FlickrConsumerCredentials = buildCredentialsOverrideForTesting?.invoke()
            ?: FlickrConsumerCredentials(
                consumerKey = BuildConfig.FLICKR_CONSUMER_KEY,
                consumerSecret = BuildConfig.FLICKR_CONSUMER_SECRET,
            ),
        ioDispatcher: CoroutineDispatcher = ioDispatcherOverrideForTesting ?: Dispatchers.IO,
        nowMs: Long = System.currentTimeMillis(),
        exchangeAccessToken: suspend (FlickrConsumerCredentials, String, String, String) -> FlickrOAuthToken =
            exchangeOverrideForTesting ?: { consumer, reqToken, reqSecret, verifier ->
                if (http != null) {
                    FlickrSnapshotClient.exchangeAccessToken(
                        http = http,
                        consumer = consumer,
                        requestToken = reqToken,
                        requestTokenSecret = reqSecret,
                        verifier = verifier,
                        endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
                    )
                } else {
                    try {
                        FlickrSnapshotClient.exchangeAccessToken(
                            http = fallbackHttp,
                            consumer = consumer,
                            requestToken = reqToken,
                            requestTokenSecret = reqSecret,
                            verifier = verifier,
                            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
                        )
                    } finally {
                        fallbackHttp.evictIdleConnections()
                    }
                }
            },
    ): FlickrOAuthColdStartResult {
        // Atomically consume any bus callback and claim the persisted pending request token
        // before suspending so a concurrently mounting UI cannot trigger a duplicate exchange.
        val _ = FlickrOAuthCallbackBus.consume(callback)
        val pending = FlickrAccountStore.claimPendingRequestToken(
            prefs = prefs,
            expectedToken = callback.oauthToken,
            nowMs = nowMs,
        ) ?: return FlickrOAuthColdStartResult.MissingOrUnmatchedPendingToken

        val consumer = FlickrAccountStore.resolveConsumerCredentials(
            prefs = prefs,
            buildConsumerKey = buildConsumerCredentials.consumerKey,
            buildConsumerSecret = buildConsumerCredentials.consumerSecret,
        )
        if (!consumer.isConfigured) {
            return FlickrOAuthColdStartResult.MissingConsumerCredentials
        }

        val accessToken = try {
            withContext(ioDispatcher) {
                exchangeAccessToken(
                    consumer,
                    pending.token,
                    pending.tokenSecret,
                    callback.oauthVerifier,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return FlickrOAuthColdStartResult.Failed(e)
        }

        val saved = FlickrAccountStore.saveAccount(prefs, accessToken)
        FlickrOAuthCallbackBus.notifyAccountUpdated()
        return FlickrOAuthColdStartResult.Connected(saved)
    }
}
