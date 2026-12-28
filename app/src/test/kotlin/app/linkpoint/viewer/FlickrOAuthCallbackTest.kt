package app.linkpoint.viewer

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.net.FlickrConsumerCredentials
import app.linkpoint.core.net.FlickrOAuthToken
import app.linkpoint.core.net.FlickrRequestToken
import app.linkpoint.viewer.data.FlickrAccountStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class FlickrOAuthCallbackTest {

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        FlickrAccountStore.disconnect(app.host.prefs)
        FlickrAccountStore.clearCustomConsumerCredentials(app.host.prefs)
        FlickrOAuthCallbackBus.clear()
        FlickrOAuthColdStartCompleter.exchangeOverrideForTesting = null
        FlickrOAuthColdStartCompleter.buildCredentialsOverrideForTesting = null
    }

    @After
    fun tearDown() {
        FlickrOAuthCallbackBus.clear()
        FlickrOAuthColdStartCompleter.exchangeOverrideForTesting = null
        FlickrOAuthColdStartCompleter.buildCredentialsOverrideForTesting = null
    }

    @Test
    fun parsesValidFlickrOAuthCallbackUri() {
        val parsed = FlickrOAuthCallbackParser.parse(
            "linkpoint://oauth/flickr?oauth_token=req-tok-123&oauth_verifier=987-654-321",
        )
        assertEquals(
            FlickrOAuthCallback(oauthToken = "req-tok-123", oauthVerifier = "987-654-321"),
            parsed,
        )
    }

    @Test
    fun ignoresNonFlickrOrIncompleteUris() {
        assertNull(FlickrOAuthCallbackParser.parse(null))
        assertNull(FlickrOAuthCallbackParser.parse(""))
        assertNull(FlickrOAuthCallbackParser.parse("secondlife://Ahern/128/128/25"))
        assertNull(FlickrOAuthCallbackParser.parse("linkpoint://pay/resident"))
        assertNull(FlickrOAuthCallbackParser.parse("linkpoint://oauth/other?oauth_token=a&oauth_verifier=b"))
        assertNull(FlickrOAuthCallbackParser.parse("linkpoint://oauth/flickr?oauth_token=a"))
        assertNull(FlickrOAuthCallbackParser.parse("linkpoint://oauth/flickr?oauth_verifier=b"))
        assertNull(FlickrOAuthCallbackParser.parse("https://maps.secondlife.com/secondlife/Ahern/128/128/25"))
    }

    @Test
    fun observerRegistrationRefCountsAndCloseIsIdempotent() {
        assertFalse(FlickrOAuthCallbackBus.hasActiveObserver())
        val first = FlickrOAuthCallbackBus.registerObserver()
        val second = FlickrOAuthCallbackBus.registerObserver()
        assertTrue(FlickrOAuthCallbackBus.hasActiveObserver())

        first.close()
        first.close() // idempotent close must not decrement twice
        assertTrue(FlickrOAuthCallbackBus.hasActiveObserver())

        second.close()
        assertFalse(FlickrOAuthCallbackBus.hasActiveObserver())
    }

    @Test
    fun coldStartCompleterExchangesPersistedTokenSavesAccountAndPreventsDuplicateExchange() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = app.host.prefs
        val nowMs = 1_700_000_000_000L
        FlickrAccountStore.savePendingRequestToken(
            prefs = prefs,
            requestToken = FlickrRequestToken(
                token = "cold-req-tok",
                tokenSecret = "cold-req-sec",
                authorizeUrl = "https://www.flickr.com/services/oauth/authorize?oauth_token=cold-req-tok&perms=write",
            ),
            nowMs = nowMs,
        )
        val callback = FlickrOAuthCallback(oauthToken = "cold-req-tok", oauthVerifier = "123-456-789")
        FlickrOAuthCallbackBus.deliver(callback)

        val exchangeCalls = AtomicInteger(0)
        val result = FlickrOAuthColdStartCompleter.complete(
            prefs = prefs,
            callback = callback,
            buildConsumerCredentials = FlickrConsumerCredentials("test-key", "test-secret"),
            ioDispatcher = Dispatchers.Unconfined,
            nowMs = nowMs + 1_000L,
            exchangeAccessToken = { consumer, reqToken, reqSecret, verifier ->
                val _ = exchangeCalls.incrementAndGet()
                assertEquals("test-key", consumer.consumerKey)
                assertEquals("cold-req-tok", reqToken)
                assertEquals("cold-req-sec", reqSecret)
                assertEquals("123-456-789", verifier)
                FlickrOAuthToken(
                    accessToken = "cold-acc-tok",
                    accessTokenSecret = "cold-acc-sec",
                    username = "ColdStartPhotographer",
                    userNsid = "99999@N00",
                )
            },
        )

        assertTrue(result is FlickrOAuthColdStartResult.Connected)
        assertEquals(1, exchangeCalls.get())
        assertNull(FlickrOAuthCallbackBus.pendingCallback.value)
        assertNull(FlickrAccountStore.loadPendingRequestToken(prefs, nowMs = nowMs + 2_000L))
        val saved = FlickrAccountStore.loadAccount(prefs)
        assertNotNull(saved)
        assertEquals("@ColdStartPhotographer", saved?.displayHandle())

        // Replaying the same callback cannot trigger a second exchange
        val replay = FlickrOAuthColdStartCompleter.complete(
            prefs = prefs,
            callback = callback,
            buildConsumerCredentials = FlickrConsumerCredentials("test-key", "test-secret"),
            ioDispatcher = Dispatchers.Unconfined,
            nowMs = nowMs + 2_000L,
            exchangeAccessToken = { _, _, _, _ ->
                val _ = exchangeCalls.incrementAndGet()
                error("Duplicate exchange should not run")
            },
        )
        assertEquals(FlickrOAuthColdStartResult.MissingOrUnmatchedPendingToken, replay)
        assertEquals(1, exchangeCalls.get())
    }

    @Test
    fun coldStartCompleterHandlesUnmatchedExpiredAndFailedExchanges() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = app.host.prefs
        val nowMs = 1_700_000_000_000L

        // Missing token
        val missing = FlickrOAuthColdStartCompleter.complete(
            prefs = prefs,
            callback = FlickrOAuthCallback("missing-tok", "111"),
            buildConsumerCredentials = FlickrConsumerCredentials("test-key", "test-secret"),
            ioDispatcher = Dispatchers.Unconfined,
            nowMs = nowMs,
        )
        assertEquals(FlickrOAuthColdStartResult.MissingOrUnmatchedPendingToken, missing)

        // Expired token
        FlickrAccountStore.savePendingRequestToken(
            prefs = prefs,
            requestToken = FlickrRequestToken("exp-tok", "exp-sec", "https://www.flickr.com/services/oauth/authorize?oauth_token=exp-tok&perms=write"),
            nowMs = nowMs,
        )
        val expired = FlickrOAuthColdStartCompleter.complete(
            prefs = prefs,
            callback = FlickrOAuthCallback("exp-tok", "222"),
            buildConsumerCredentials = FlickrConsumerCredentials("test-key", "test-secret"),
            ioDispatcher = Dispatchers.Unconfined,
            nowMs = nowMs + FlickrAccountStore.PENDING_REQUEST_TOKEN_TTL_MS + 1L,
        )
        assertEquals(FlickrOAuthColdStartResult.MissingOrUnmatchedPendingToken, expired)

        // Exchange network failure returns Failed without saving account
        FlickrAccountStore.savePendingRequestToken(
            prefs = prefs,
            requestToken = FlickrRequestToken("fail-tok", "fail-sec", "https://www.flickr.com/services/oauth/authorize?oauth_token=fail-tok&perms=write"),
            nowMs = nowMs,
        )
        val failed = FlickrOAuthColdStartCompleter.complete(
            prefs = prefs,
            callback = FlickrOAuthCallback("fail-tok", "333"),
            buildConsumerCredentials = FlickrConsumerCredentials("test-key", "test-secret"),
            ioDispatcher = Dispatchers.Unconfined,
            nowMs = nowMs + 1_000L,
            exchangeAccessToken = { _, _, _, _ -> throw IOException("Flickr unavailable") },
        )
        assertTrue(failed is FlickrOAuthColdStartResult.Failed)
        assertNull(FlickrAccountStore.loadAccount(prefs))
    }

    @Test
    fun mainActivityCompletesColdStartCallbackWhenSavedInstanceStateIsNonNullAndClearsIntentData() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = app.host.prefs
        FlickrAccountStore.savePendingRequestToken(
            prefs = prefs,
            requestToken = FlickrRequestToken(
                token = "recreate-tok",
                tokenSecret = "recreate-sec",
                authorizeUrl = "https://www.flickr.com/services/oauth/authorize?oauth_token=recreate-tok&perms=write",
            ),
        )
        val exchangeCalls = AtomicInteger(0)
        FlickrOAuthColdStartCompleter.buildCredentialsOverrideForTesting = {
            FlickrConsumerCredentials("test-key", "test-secret")
        }
        FlickrOAuthColdStartCompleter.exchangeOverrideForTesting = { _, reqToken, reqSecret, verifier ->
            val _ = exchangeCalls.incrementAndGet()
            assertEquals("recreate-tok", reqToken)
            assertEquals("recreate-sec", reqSecret)
            assertEquals("444-555-666", verifier)
            FlickrOAuthToken(
                accessToken = "recreate-acc",
                accessTokenSecret = "recreate-acc-sec",
                username = "RecreatedUser",
                userNsid = "12345@N00",
            )
        }

        val callbackIntent = Intent(app, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.parse("linkpoint://oauth/flickr?oauth_token=recreate-tok&oauth_verifier=444-555-666")
        }

        val completed = CompletableDeferred<Unit>()
        val isCallbackPersisted = {
            FlickrAccountStore.loadAccount(prefs) != null &&
                FlickrAccountStore.loadPendingRequestToken(prefs) == null
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            if (isCallbackPersisted()) {
                val _ = completed.complete(Unit)
            }
        }
        prefs.sp.registerOnSharedPreferenceChangeListener(listener)
        try {
            Robolectric.buildActivity(MainActivity::class.java, callbackIntent).use { controller ->
                val savedState = Bundle().apply { putBoolean("recreated", true) }
                val _ = controller.create(savedState).start().resume()

                // Wait for background IO coroutine + main looper toast dispatch
                if (isCallbackPersisted()) {
                    val _ = completed.complete(Unit)
                }
                runBlocking { withTimeout(5_000L) { completed.await() } }
                ShadowLooper.idleMainLooper()

                // Intent data must be cleared to prevent replays on rotation
                assertNull(controller.get().intent.data)
                assertNull(controller.get().intent.action)
                assertEquals(1, exchangeCalls.get())
                assertEquals("@RecreatedUser", FlickrAccountStore.loadAccount(prefs)?.displayHandle())
                assertNull(FlickrAccountStore.loadPendingRequestToken(prefs))
            }
        } finally {
            prefs.sp.unregisterOnSharedPreferenceChangeListener(listener)
        }
    }
}
