package app.linkpoint.viewer.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isNotFocusable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.test.platform.app.InstrumentationRegistry
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaFilterPromptRequest
import app.linkpoint.core.audio.MediaFilterSnapshot
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharedMediaFilterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun sharedMediaProberSkipsDnsAndHttpWhenDomainIsBlockedOrPending() = runTest {
        val dnsCalls = AtomicInteger(0)
        val httpCalls = AtomicInteger(0)
        val countingDns =
            Dns { hostname ->
                dnsCalls.incrementAndGet()
                listOf(InetAddress.getByAddress(hostname, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
            }
        val countingClient =
            OkHttpClient.Builder()
                .addInterceptor(
                    Interceptor { chain ->
                        httpCalls.incrementAndGet()
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Content-Type", "text/html")
                            .body("".toResponseBody())
                            .build()
                    },
                ).build()

        val pendingResult =
            SharedMediaProber.probe(
                url = "https://unknown.media.example/video.html",
                dns = countingDns,
                httpClient = countingClient,
                domainFilterCheck = { _ -> MediaDomainEvaluation.PROMPT_REQUIRED },
            )
        assertTrue(pendingResult.blockedByGuard)
        assertTrue(pendingResult.pendingDomainPrompt)
        assertFalse(pendingResult.blockedByDomainFilter)
        assertEquals(0, dnsCalls.get())
        assertEquals(0, httpCalls.get())

        val blockedResult =
            SharedMediaProber.probe(
                url = "https://blocked.media.example/video.html",
                dns = countingDns,
                httpClient = countingClient,
                domainFilterCheck = { _ -> MediaDomainEvaluation.BLOCKED },
            )
        assertTrue(blockedResult.blockedByGuard)
        assertTrue(blockedResult.blockedByDomainFilter)
        assertFalse(blockedResult.pendingDomainPrompt)
        assertEquals(0, dnsCalls.get())
        assertEquals(0, httpCalls.get())
    }

    @Test
    fun sharedMediaProberRechecksRedirectTargetAndPreservesSsrfPrecedence() = runTest {
        val probedHosts = mutableListOf<String>()
        val publicDns =
            Dns { hostname ->
                listOf(InetAddress.getByAddress(hostname, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
            }
        val redirectClient =
            OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .dns(publicDns)
                .addInterceptor(
                    Interceptor { chain ->
                        probedHosts += chain.request().url.host
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("Found")
                            .header("Location", "https://tracker.untrusted.example/embed")
                            .body("".toResponseBody())
                            .build()
                    },
                ).build()

        val redirectBlocked =
            SharedMediaProber.probe(
                url = "https://allowed.example.com/start",
                dns = publicDns,
                httpClient = redirectClient,
                domainFilterCheck = { url ->
                    if (url.contains("allowed.example.com")) {
                        MediaDomainEvaluation.ALLOWED
                    } else {
                        MediaDomainEvaluation.BLOCKED
                    }
                },
            )
        assertTrue(redirectBlocked.blockedByGuard)
        assertTrue(redirectBlocked.blockedByDomainFilter)
        assertEquals(listOf("allowed.example.com"), probedHosts)

        // Even if user domain filter says ALLOWED, SSRF blocks private/loopback IP
        val ssrfBlocked =
            SharedMediaProber.probe(
                url = "http://127.0.0.1/admin",
                dns = publicDns,
                httpClient = redirectClient,
                domainFilterCheck = { _ -> MediaDomainEvaluation.ALLOWED },
            )
        assertTrue(ssrfBlocked.blockedByGuard)
        assertFalse(ssrfBlocked.blockedByDomainFilter)
        assertFalse(ssrfBlocked.pendingDomainPrompt)
    }

    @Test
    fun sharedMediaWebViewGuardEnforcesDomainFilterAndSsrf() {
        val publicDns =
            Dns { hostname ->
                listOf(InetAddress.getByAddress(hostname, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
            }
        assertFalse(
            SharedMediaWebViewGuard.isAllowedPublicHttpUrl(
                url = "https://unknown.example.com/app",
                dns = publicDns,
                domainFilterCheck = { MediaDomainEvaluation.PROMPT_REQUIRED },
            ),
        )
        assertTrue(
            SharedMediaWebViewGuard.isAllowedPublicHttpUrl(
                url = "https://allowed.example.com/app",
                dns = publicDns,
                domainFilterCheck = { MediaDomainEvaluation.ALLOWED },
            ),
        )
        // SSRF still blocks localhost even if domain filter returns ALLOWED
        assertFalse(
            SharedMediaWebViewGuard.isAllowedPublicHttpUrl(
                url = "http://localhost:8080/",
                dns = publicDns,
                domainFilterCheck = { MediaDomainEvaluation.ALLOWED },
            ),
        )
        assertFalse(
            SharedMediaLogic.canOpenExternalUrl(
                url = "https://blocked.example.com/page",
                isBlockedByGuard = false,
                domainFilterCheck = { MediaDomainEvaluation.BLOCKED },
            ),
        )
    }

    @Test
    fun mediaFilterConsentDialogDisplaysDomainAndDispatchesActions() {
        var chosenDecision: MediaDomainDecision? = null
        val prompt =
            MediaFilterPromptRequest(
                domain = "ice1.somafm.com",
                url = "https://ice1.somafm.com/groovesalad-128-mp3",
                source = MediaFilterSource.PARCEL_MUSIC,
                parcelKey = "parcel-42",
            )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MediaFilterConsentDialog(
                    prompt = prompt,
                    onDecision = { chosenDecision = it },
                )
            }
        }

        composeRule.onNodeWithTag("media_filter_consent_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("media_filter_prompt_domain").assertIsDisplayed()
        composeRule.onNodeWithText("ice1.somafm.com").assertIsDisplayed()
        composeRule.onNodeWithTag("media_filter_always_allow").assertIsDisplayed()
        composeRule.onNodeWithTag("media_filter_allow_once").assertIsDisplayed()
        composeRule.onNodeWithTag("media_filter_deny_once").assertIsDisplayed()
        composeRule.onNodeWithTag("media_filter_always_block").assertIsDisplayed()

        composeRule.onNodeWithTag("media_filter_always_allow").performClick()
        assertEquals(MediaDomainDecision.ALWAYS_ALLOW, chosenDecision)

        composeRule.onNodeWithTag("media_filter_allow_once").performClick()
        assertEquals(MediaDomainDecision.ALLOW_ONCE, chosenDecision)

        composeRule.onNodeWithTag("media_filter_deny_once").performClick()
        assertEquals(MediaDomainDecision.DENY_ONCE, chosenDecision)

        composeRule.onNodeWithTag("media_filter_always_block").performClick()
        assertEquals(MediaDomainDecision.ALWAYS_BLOCK, chosenDecision)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun mediaFilterConsentDialogLongDomainPansWithDpadAndEscapesVerticallyAt2xFontScale() {
        val longDomain = "very-long-streaming-audio-subdomain.region-relay-cluster.example.org"
        val prompt =
            MediaFilterPromptRequest(
                domain = longDomain,
                url = "https://$longDomain/stream.mp3",
                source = MediaFilterSource.PARCEL_MUSIC,
                parcelKey = "parcel-dpad-2x",
            )

        RuntimeEnvironment.setFontScale(2.0f)
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MediaFilterConsentDialog(
                        prompt = prompt,
                        onDecision = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val domainNode = composeRule.onNodeWithTag("media_filter_prompt_domain")
            val _ = domainNode.assertIsDisplayed().assert(isFocusable())

            val scrollNode = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange) and
                    hasAnyAncestor(hasTestTag("media_filter_prompt_domain")),
            )
            val initialRange = scrollNode.fetchSemanticsNode()
                .config[SemanticsProperties.HorizontalScrollAxisRange]
            assertTrue("Expected clipped long domain to be horizontally scrollable", initialRange.maxValue() > 0f)
            assertEquals(0f, initialRange.value(), 0.01f)

            val _ = domainNode.requestFocus().performKeyInput {
                pressKey(Key.DirectionRight)
                pressKey(Key.DirectionRight)
            }
            composeRule.waitForIdle()

            val pannedRight = scrollNode.fetchSemanticsNode()
                .config[SemanticsProperties.HorizontalScrollAxisRange].value()
            assertTrue("Expected DirectionRight to pan domain text, offset=$pannedRight", pannedRight > 0f)

            val _ = domainNode.performKeyInput {
                pressKey(Key.DirectionLeft)
            }
            composeRule.waitForIdle()

            val pannedLeft = scrollNode.fetchSemanticsNode()
                .config[SemanticsProperties.HorizontalScrollAxisRange].value()
            assertTrue(
                "Expected DirectionLeft to pan back ($pannedLeft < $pannedRight)",
                pannedLeft < pannedRight,
            )

            // Vertical D-pad must pass through to the consent buttons without a focus trap.
            val _ = domainNode.performKeyInput {
                pressKey(Key.DirectionDown)
            }
            composeRule.waitForIdle()
            val _ = domainNode.assertIsNotFocused()
            val _ = composeRule.onNodeWithTag("media_filter_always_allow").assertIsFocused()
        } finally {
            InstrumentationRegistry.getInstrumentation().setInTouchMode(true)
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun mediaFilterConsentDialogShortDomainStaysNonFocusableAt2xFontScale() {
        val prompt =
            MediaFilterPromptRequest(
                domain = "a.io",
                url = "https://a.io/stream.mp3",
                source = MediaFilterSource.PARCEL_MUSIC,
                parcelKey = "parcel-short-2x",
            )

        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MediaFilterConsentDialog(
                        prompt = prompt,
                        onDecision = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("media_filter_prompt_domain")
                .assertIsDisplayed()
                .assert(isNotFocusable())
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun manageMediaSitesDialogAddsAndRemovesDomainsAcrossTabs() {
        val addedAllowed = mutableListOf<String>()
        val removedAllowed = mutableListOf<String>()
        val addedBlocked = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ManageMediaSitesDialog(
                    snapshot =
                    MediaFilterSnapshot(
                        allowedDomains = listOf("somafm.com"),
                        blockedDomains = listOf("ads.example.net"),
                    ),
                    onAddAllowed = { domain ->
                        addedAllowed += domain
                        true
                    },
                    onAddBlocked = { domain ->
                        addedBlocked += domain
                        true
                    },
                    onRemoveAllowed = {
                        removedAllowed += it
                        true
                    },
                    onRemoveBlocked = { true },
                    onClearSessionDecisions = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("media_filter_manage_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("somafm.com").assertIsDisplayed()

        // Add an allowed domain
        composeRule.onNodeWithTag("media_filter_domain_input").performTextInput("radio.example.org")
        composeRule.onNodeWithTag("media_filter_add_domain_button").performClick()
        assertEquals(listOf("radio.example.org"), addedAllowed)

        // Remove existing allowed domain
        composeRule.onNodeWithTag("media_filter_remove_somafm.com").performClick()
        assertEquals(listOf("somafm.com"), removedAllowed)

        // Switch to Blocked tab and verify blocked domain is shown
        composeRule.onNodeWithTag("media_filter_tab_blocked").performClick()
        composeRule.onNodeWithText("ads.example.net").assertIsDisplayed()
    }
}
