package app.linkpoint.viewer.audio

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaDomainFilterStore
import app.linkpoint.core.audio.MediaFilterRules
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadMediaFilterRules
import app.linkpoint.viewer.data.mediaFilterEnabled
import app.linkpoint.viewer.data.saveMediaFilterRules
import app.linkpoint.viewer.data.vramBudgetMb
import app.linkpoint.viewer.media.ActiveExoPlayerRegistry
import app.linkpoint.viewer.media.MediaPlayerFactory
import kotlinx.coroutines.test.TestScope
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class MediaFilterIntegrationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val _ = app.getSharedPreferences("linkpoint_prefs", Application.MODE_PRIVATE).edit().clear().commit()
    }

    private fun testMediaPlayerFactory(): MediaPlayerFactory {
        val prefs = Prefs(app)
        return MediaPlayerFactory(
            deviceTierProvider = { prefs.deviceTierDefaults.tier },
            memoryBudgetProvider = {
                MemoryBudgetProfile.forAndroidContext(
                    context = app,
                    vramBudgetMb = prefs.vramBudgetMb,
                )
            },
            registry = ActiveExoPlayerRegistry(),
        )
    }

    @Test
    fun prefsMediaFilterToggleAndPerAccountRulesPersistIndependently() {
        val prefs = Prefs(app)
        assertFalse(prefs.mediaFilterEnabled)
        assertFalse(AudioSettings.load(prefs).mediaFilterEnabled)

        prefs.mediaFilterEnabled = true
        assertTrue(AudioSettings.load(prefs).mediaFilterEnabled)

        val accountA = "secondlife_alice"
        val accountB = "secondlife_bob"

        prefs.saveMediaFilterRules(
            accountA,
            MediaFilterRules(
                allowedDomains = listOf("somafm.com", "ice1.somafm.com"),
                blockedDomains = listOf("ads.example.net"),
            ),
        )
        prefs.saveMediaFilterRules(
            accountB,
            MediaFilterRules(
                allowedDomains = listOf("radio.example.org"),
                blockedDomains = listOf("somafm.com"),
            ),
        )

        val loadedA = prefs.loadMediaFilterRules(accountA)
        val loadedB = prefs.loadMediaFilterRules(accountB)

        assertEquals(listOf("ice1.somafm.com", "somafm.com"), loadedA.allowedDomains)
        assertEquals(listOf("ads.example.net"), loadedA.blockedDomains)
        assertEquals(listOf("radio.example.org"), loadedB.allowedDomains)
        assertEquals(listOf("somafm.com"), loadedB.blockedDomains)
    }

    @Test
    fun streamPlayerProbeBlocksUnknownDomainBeforeNetworkCall() {
        val networkCalls = AtomicInteger(0)
        val fakeClient =
            OkHttpClient.Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        networkCalls.incrementAndGet()
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("".toResponseBody())
                            .build()
                    },
                ).build()

        val player =
            StreamPlayer(
                context = app,
                scope = TestScope(),
                mediaPlayerFactory = testMediaPlayerFactory(),
                domainFilterEvaluator = { _ -> MediaDomainEvaluation.PROMPT_REQUIRED },
                okHttpOverride = fakeClient,
                onChange = { _, _, _ -> },
            )

        val outcome =
            player.probePlayableCandidates(
                initialUrls = listOf("https://unknown.example.com/stream.mp3"),
                initialIsHls = false,
                initialTitle = null,
            )
        assertTrue(
            "Expected DomainPromptRequired outcome, got $outcome",
            outcome is StreamPlayer.ProbeOutcome.DomainPromptRequired,
        )
        assertEquals("unknown.example.com", (outcome as StreamPlayer.ProbeOutcome.DomainPromptRequired).domain)
        assertEquals("No network request should be made for unapproved domain", 0, networkCalls.get())
    }

    @Test
    fun streamPlayerProbeRechecksRedirectTargetAgainstDomainFilterBeforeConnecting() {
        val requestedHosts = mutableListOf<String>()
        val fakeClient =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .dns { hostname ->
                    listOf(InetAddress.getByAddress(hostname, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
                }
                .addInterceptor(
                    Interceptor { chain ->
                        val host = chain.request().url.host
                        requestedHosts += host
                        if (host == "allowed.example.com") {
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(302)
                                .message("Found")
                                .header("Location", "https://cdn-untrusted.example.net/audio.mp3")
                                .body("".toResponseBody())
                                .build()
                        } else {
                            Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .header("Content-Type", "audio/mpeg")
                                .body("".toResponseBody())
                                .build()
                        }
                    },
                ).build()

        val store = MediaDomainFilterStore(MediaFilterRules(allowedDomains = listOf("allowed.example.com")))
        val player =
            StreamPlayer(
                context = app,
                scope = TestScope(),
                mediaPlayerFactory = testMediaPlayerFactory(),
                domainFilterEvaluator = { url ->
                    store.evaluateUrl(url = url, filterEnabled = true)
                },
                okHttpOverride = fakeClient,
                onChange = { _, _, _ -> },
            )

        val outcome =
            player.probePlayableCandidates(
                initialUrls = listOf("https://allowed.example.com/live.mp3"),
                initialIsHls = false,
                initialTitle = null,
            )
        assertTrue(
            "Expected DomainPromptRequired for redirect target, got $outcome",
            outcome is StreamPlayer.ProbeOutcome.DomainPromptRequired,
        )
        assertEquals("cdn-untrusted.example.net", (outcome as StreamPlayer.ProbeOutcome.DomainPromptRequired).domain)
        assertEquals(listOf("allowed.example.com"), requestedHosts)
    }

    @Test
    fun streamPlayerProbeSsrfAlwaysOverridesAllowlist() {
        val networkCalls = AtomicInteger(0)
        val fakeClient =
            OkHttpClient.Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        networkCalls.incrementAndGet()
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body("".toResponseBody())
                            .build()
                    },
                ).build()

        val player =
            StreamPlayer(
                context = app,
                scope = TestScope(),
                mediaPlayerFactory = testMediaPlayerFactory(),
                domainFilterEvaluator = { _ -> MediaDomainEvaluation.ALLOWED },
                okHttpOverride = fakeClient,
                onChange = { _, _, _ -> },
            )

        val outcome =
            player.probePlayableCandidates(
                initialUrls = listOf("http://127.0.0.1:8000/stream.mp3"),
                initialIsHls = false,
                initialTitle = null,
            )
        assertTrue("Expected Failed outcome for SSRF host, got $outcome", outcome is StreamPlayer.ProbeOutcome.Failed)
        assertEquals(0, networkCalls.get())
    }

    @Test
    fun storeAllowOnceAndParcelChangeExpiryWorkflow() {
        val store = MediaDomainFilterStore()
        val first =
            store.evaluateUrl(
                url = "https://ice1.somafm.com/groovesalad",
                filterEnabled = true,
            )
        assertEquals(MediaDomainEvaluation.PROMPT_REQUIRED, first)
        val _ =
            store.requestPrompt(
                url = "https://ice1.somafm.com/groovesalad",
                source = MediaFilterSource.PARCEL_MUSIC,
                parcelKey = "parcel-1",
            )
        assertEquals("ice1.somafm.com", store.state.value.activePrompt?.domain)

        // Responding Allow Once immediately permits playback in this session
        val _ = store.resolvePrompt("ice1.somafm.com", MediaDomainDecision.ALLOW_ONCE)
        val afterAllow =
            store.evaluateUrl(
                url = "https://ice1.somafm.com/groovesalad",
                filterEnabled = true,
            )
        assertEquals(MediaDomainEvaluation.ALLOWED, afterAllow)
        assertTrue(store.state.value.allowedDomains.isEmpty())
    }
}
