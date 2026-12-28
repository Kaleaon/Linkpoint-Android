package app.linkpoint.viewer.media

import app.linkpoint.core.audio.MediaDomainEvaluation
import app.linkpoint.core.audio.MediaDomainPolicy
import app.linkpoint.viewer.net.ParcelMediaHttpGuard
import kotlinx.coroutines.test.runTest
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class PreCastUrlValidatorTest {

    private val publicDns = Dns { hostname ->
        when (hostname.lowercase()) {
            "stream.example.com",
            "cdn.example.com",
            "radio.example.org",
            -> listOf(InetAddress.getByName("93.184.216.34"))

            "internal.example.com" -> listOf(InetAddress.getByName("10.0.0.5"))

            else -> listOf(InetAddress.getByName("93.184.216.34"))
        }
    }

    private fun stubClient(
        handler: (url: String) -> Response,
    ): OkHttpClient = OkHttpClient.Builder()
        .dns(publicDns)
        .addInterceptor { chain -> handler(chain.request().url.toString()) }
        .build()

    private fun dnsGuardingStubClient(
        handler: (url: String) -> Response,
    ): OkHttpClient {
        val guardedDns = ParcelMediaHttpGuard.PublicOnlyDns(publicDns)
        return OkHttpClient.Builder()
            .dns(guardedDns)
            .addInterceptor { chain ->
                val _ = guardedDns.lookup(chain.request().url.host)
                handler(chain.request().url.toString())
            }
            .build()
    }

    private fun responseFor(
        requestUrl: String,
        code: Int = 200,
        contentType: String = "audio/mpeg",
        body: String = "",
        location: String? = null,
    ): Response {
        val request = okhttp3.Request.Builder().url(requestUrl).build()
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Status $code")
            .apply {
                if (location != null) {
                    header("Location", location)
                }
            }
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()
    }

    @Test
    fun rejectsPrivateLoopbackMetadataAndBlockedUrlsBeforeNetwork() = runTest {
        var networkCalls = 0
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                networkCalls++
                responseFor(url)
            },
        )

        val badUrls = listOf(
            "http://127.0.0.1:8000/stream.mp3",
            "http://localhost:8000/stream.mp3",
            "http://10.0.0.1/live.mp3",
            "http://192.168.1.10/video.mp4",
            "http://169.254.169.254/latest/meta-data/",
            "http://[::1]/stream.mp3",
            "http://user:pass@stream.example.com/live.mp3",
            "file:///etc/passwd",
            "javascript:alert(1)",
        )

        for (bad in badUrls) {
            val result = validator.validate(bad)
            assertTrue("Expected rejection for $bad but got $result", result is PreCastValidationResult.Rejected)
            assertEquals(
                PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
                (result as PreCastValidationResult.Rejected).reason,
            )
        }
        assertEquals(0, networkCalls)
    }

    @Test
    fun rejectsDomainBlockedByMediaDomainPolicy() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url -> responseFor(url) },
        )

        val result = validator.validate(
            rawUrl = "https://stream.example.com/live.mp3",
            domainFilterEvaluator = { url ->
                MediaDomainPolicy.evaluate(
                    url = url,
                    filterEnabled = true,
                    allowedDomains = emptySet(),
                    blockedDomains = setOf("stream.example.com"),
                )
            },
        )

        assertTrue(result is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.DOMAIN_BLOCKED,
            (result as PreCastValidationResult.Rejected).reason,
        )
    }

    @Test
    fun rejectsHttpsToHttpDowngradeRedirect() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                if (url == "https://stream.example.com/start.mp3") {
                    responseFor(
                        requestUrl = url,
                        code = 302,
                        location = "http://cdn.example.com/downgraded.mp3",
                    )
                } else {
                    responseFor(url)
                }
            },
        )

        val result = validator.validate("https://stream.example.com/start.mp3")
        assertTrue(result is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.DISALLOWED_REDIRECT,
            (result as PreCastValidationResult.Rejected).reason,
        )
    }

    @Test
    fun rejectsRedirectToPrivateAddress() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                if (url == "https://stream.example.com/start.mp3") {
                    responseFor(
                        requestUrl = url,
                        code = 302,
                        location = "https://192.168.1.50/internal.mp3",
                    )
                } else {
                    responseFor(url)
                }
            },
        )

        val result = validator.validate("https://stream.example.com/start.mp3")
        assertTrue(result is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.DISALLOWED_REDIRECT,
            (result as PreCastValidationResult.Rejected).reason,
        )
    }

    @Test
    fun rejectsPlaylistEntryPointingToPrivateHost() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                when (url) {
                    "https://radio.example.org/listen.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=http://10.0.0.8:8000/secret.mp3\nNumberOfEntries=1\n",
                    )

                    else -> responseFor(url)
                }
            },
        )

        val result = validator.validate("https://radio.example.org/listen.pls")
        assertTrue(result is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
            (result as PreCastValidationResult.Rejected).reason,
        )
    }

    @Test
    fun resolvesValidPublicRedirectAndPlaylist() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                when (url) {
                    "https://radio.example.org/listen.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://stream.example.com/redirect\nTitle1=Lofi Grid\nNumberOfEntries=1\n",
                    )

                    "https://stream.example.com/redirect" -> responseFor(
                        requestUrl = url,
                        code = 302,
                        location = "https://cdn.example.com/final.mp3",
                    )

                    "https://cdn.example.com/final.mp3" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/mpeg",
                    )

                    else -> responseFor(url, code = 404)
                }
            },
        )

        val result = validator.validate(
            rawUrl = "https://radio.example.org/listen.pls",
            domainFilterEvaluator = { MediaDomainEvaluation.ALLOWED },
        )

        assertTrue("Expected Allowed but got $result", result is PreCastValidationResult.Allowed)
        val allowed = result as PreCastValidationResult.Allowed
        assertEquals("https://cdn.example.com/final.mp3", allowed.resolvedUrl)
        assertEquals("audio/mpeg", allowed.mimeType)
    }

    @Test
    fun marksHlsPlaylistAsHlsAllowedTarget() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                responseFor(
                    requestUrl = url,
                    contentType = "application/vnd.apple.mpegurl",
                    body = "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:6.0,\nseg0.ts\n",
                )
            },
        )

        val result = validator.validate("https://cdn.example.com/live/index.m3u8")
        assertTrue(result is PreCastValidationResult.Allowed)
        val allowed = result as PreCastValidationResult.Allowed
        assertEquals("https://cdn.example.com/live/index.m3u8", allowed.resolvedUrl)
        assertTrue(allowed.isHls)
    }

    @Test
    fun nestedHlsTargetMustPassGuardedRequestBeforeHandoff() = runTest {
        val requested = mutableListOf<String>()
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                requested += url
                when (url) {
                    "https://radio.example.org/listen.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://internal.example.com/live.m3u8\n",
                    )

                    else -> throw java.net.UnknownHostException("Blocked non-public media address for internal.example.com")
                }
            },
        )
        val result = validator.validate("https://radio.example.org/listen.pls")
        assertEquals(
            listOf("https://radio.example.org/listen.pls", "https://internal.example.com/live.m3u8"),
            requested,
        )
        assertTrue(result is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
            (result as PreCastValidationResult.Rejected).reason,
        )
    }

    @Test
    fun nestedPublicHlsTargetIsFetchedThenAllowed() = runTest {
        val requested = mutableListOf<String>()
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                requested += url
                if (url.endsWith(".pls")) {
                    responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://cdn.example.com/live.m3u8\n",
                    )
                } else {
                    responseFor(url, contentType = "application/vnd.apple.mpegurl", body = "#EXTM3U\n")
                }
            },
        )
        val result = validator.validate("https://radio.example.org/listen.pls")
        assertEquals(
            listOf("https://radio.example.org/listen.pls", "https://cdn.example.com/live.m3u8"),
            requested,
        )
        assertTrue(result is PreCastValidationResult.Allowed)
        assertTrue((result as PreCastValidationResult.Allowed).isHls)
    }

    @Test
    fun nestedPlaylistsHaveBoundedCandidateBudget() = runTest {
        var calls = 0
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                calls++
                if (calls <= 24) {
                    responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://radio.example.org/list-$calls.pls\n",
                    )
                } else {
                    responseFor(url)
                }
            },
            maxPlaylistDepth = 32,
        )
        val result = validator.validate("https://radio.example.org/start.pls")
        assertTrue(result is PreCastValidationResult.Rejected)
        assertEquals(16, calls)
        assertEquals("Too many media playlist candidates", (result as PreCastValidationResult.Rejected).detail)
    }

    @Test
    fun broadPlaylistCannotQueueUnboundedCandidates() = runTest {
        var calls = 0
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = stubClient { url ->
                calls++
                responseFor(
                    requestUrl = url,
                    contentType = "audio/x-scpls",
                    body = (1..32).joinToString("\n", prefix = "[playlist]\n") {
                        "File$it=https://radio.example.org/stream-$it.mp3"
                    },
                )
            },
            maxPlaylistEntries = 32,
        )
        val result = validator.validate("https://radio.example.org/start.pls")
        assertTrue(result is PreCastValidationResult.Rejected)
        assertEquals(1, calls)
        assertEquals("Too many media playlist candidates", (result as PreCastValidationResult.Rejected).detail)
    }

    @Test
    fun rejectsPlaylistHlsEntryResolvingToPrivateIpViaPublicOnlyDns() = runTest {
        val requestedUrls = mutableListOf<String>()
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = dnsGuardingStubClient { url ->
                requestedUrls += url
                when (url) {
                    "https://radio.example.org/listen.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://internal.example.com/live.m3u8\nNumberOfEntries=1\n",
                    )

                    "https://radio.example.org/listen.m3u" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-mpegurl",
                        body = "#EXTM3U\nhttps://internal.example.com/live.m3u8\n",
                    )

                    "https://radio.example.org/listen.xspf" -> responseFor(
                        requestUrl = url,
                        contentType = "application/xspf+xml",
                        body = "<playlist><trackList><track><location>https://internal.example.com/live.m3u8</location></track></trackList></playlist>",
                    )

                    else -> responseFor(url)
                }
            },
        )

        val playlistUrls = listOf(
            "https://radio.example.org/listen.pls",
            "https://radio.example.org/listen.m3u",
            "https://radio.example.org/listen.xspf",
        )
        for (playlistUrl in playlistUrls) {
            val result = validator.validate(playlistUrl)
            assertTrue("Expected rejection for $playlistUrl but got $result", result is PreCastValidationResult.Rejected)
            assertEquals(
                PreCastRejectionReason.INVALID_OR_NON_PUBLIC_URL,
                (result as PreCastValidationResult.Rejected).reason,
            )
            assertEquals("internal.example.com", result.domain)
        }
        assertTrue(
            "Handler must never be reached for private DNS target",
            requestedUrls.none { it.contains("internal.example.com") },
        )
    }

    @Test
    fun rejectsPlaylistHlsEntryThatDowngradesOrRedirectsToPrivateIp() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = dnsGuardingStubClient { url ->
                when (url) {
                    "https://radio.example.org/downgrade.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://stream.example.com/downgrade.m3u8\nNumberOfEntries=1\n",
                    )

                    "https://stream.example.com/downgrade.m3u8" -> responseFor(
                        requestUrl = url,
                        code = 302,
                        location = "http://cdn.example.com/downgraded.m3u8",
                    )

                    "https://radio.example.org/private-redirect.m3u" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-mpegurl",
                        body = "#EXTM3U\nhttps://stream.example.com/private.m3u8\n",
                    )

                    "https://stream.example.com/private.m3u8" -> responseFor(
                        requestUrl = url,
                        code = 302,
                        location = "https://192.168.1.50/secret.m3u8",
                    )

                    else -> responseFor(url, code = 404)
                }
            },
        )

        val downgradeResult = validator.validate("https://radio.example.org/downgrade.pls")
        assertTrue(downgradeResult is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.DISALLOWED_REDIRECT,
            (downgradeResult as PreCastValidationResult.Rejected).reason,
        )

        val privateRedirectResult = validator.validate("https://radio.example.org/private-redirect.m3u")
        assertTrue(privateRedirectResult is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.DISALLOWED_REDIRECT,
            (privateRedirectResult as PreCastValidationResult.Rejected).reason,
        )
    }

    @Test
    fun fallsBackToPublicHlsEntryWhenPrimaryPlaylistHlsEntryFailsDns() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = dnsGuardingStubClient { url ->
                when (url) {
                    "https://radio.example.org/fallback.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\n" +
                            "File1=https://internal.example.com/private.m3u8\n" +
                            "File2=https://cdn.example.com/public.m3u8\n" +
                            "Title1=Fallback HLS\n" +
                            "NumberOfEntries=2\n",
                    )

                    "https://cdn.example.com/public.m3u8" -> responseFor(
                        requestUrl = url,
                        contentType = "application/vnd.apple.mpegurl",
                        body = "#EXTM3U\n#EXT-X-TARGETDURATION:6\nseg0.ts\n",
                    )

                    else -> responseFor(url, code = 404)
                }
            },
        )

        val result = validator.validate("https://radio.example.org/fallback.pls")
        assertTrue("Expected Allowed but got $result", result is PreCastValidationResult.Allowed)
        val allowed = result as PreCastValidationResult.Allowed
        assertEquals("https://cdn.example.com/public.m3u8", allowed.resolvedUrl)
        assertTrue(allowed.isHls)
        assertEquals("Fallback HLS", allowed.title)
    }

    @Test
    fun allowsValidPublicPlaylistReferencedHlsAndDirectM3uManifestWithoutRefetch() = runTest {
        val requestedUrls = mutableListOf<String>()
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = dnsGuardingStubClient { url ->
                requestedUrls += url
                when (url) {
                    "https://radio.example.org/hls.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://cdn.example.com/live/master.m3u8\nTitle1=Public HLS\nNumberOfEntries=1\n",
                    )

                    "https://cdn.example.com/live/master.m3u8" -> responseFor(
                        requestUrl = url,
                        contentType = "application/vnd.apple.mpegurl",
                        body = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=128000\nchunklist.m3u8\n",
                    )

                    "https://cdn.example.com/live/manifest.m3u" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-mpegurl",
                        body = "#EXTM3U\n#EXT-X-TARGETDURATION:6\nseg0.ts\n",
                    )

                    else -> responseFor(url, code = 404)
                }
            },
        )

        val playlistResult = validator.validate("https://radio.example.org/hls.pls")
        assertTrue("Expected Allowed but got $playlistResult", playlistResult is PreCastValidationResult.Allowed)
        val playlistAllowed = playlistResult as PreCastValidationResult.Allowed
        assertEquals("https://cdn.example.com/live/master.m3u8", playlistAllowed.resolvedUrl)
        assertTrue(playlistAllowed.isHls)
        assertEquals("Public HLS", playlistAllowed.title)
        assertEquals(
            listOf(
                "https://radio.example.org/hls.pls",
                "https://cdn.example.com/live/master.m3u8",
            ),
            requestedUrls,
        )

        requestedUrls.clear()
        val m3uManifestResult = validator.validate("https://cdn.example.com/live/manifest.m3u")
        assertTrue("Expected Allowed but got $m3uManifestResult", m3uManifestResult is PreCastValidationResult.Allowed)
        val m3uAllowed = m3uManifestResult as PreCastValidationResult.Allowed
        assertEquals("https://cdn.example.com/live/manifest.m3u", m3uAllowed.resolvedUrl)
        assertTrue(m3uAllowed.isHls)
        assertEquals(listOf("https://cdn.example.com/live/manifest.m3u"), requestedUrls)
    }

    @Test
    fun rejectsChainedPlaylistsExceedingMaxPlaylistDepth() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = dnsGuardingStubClient { url ->
                when (url) {
                    "https://radio.example.org/p0.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://radio.example.org/p1.pls\nNumberOfEntries=1\n",
                    )

                    "https://radio.example.org/p1.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://radio.example.org/p2.pls\nNumberOfEntries=1\n",
                    )

                    "https://radio.example.org/p2.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://cdn.example.com/final.mp3\nNumberOfEntries=1\n",
                    )

                    else -> responseFor(url)
                }
            },
            maxPlaylistDepth = 2,
        )

        val result = validator.validate("https://radio.example.org/p0.pls")
        assertTrue("Expected Rejected but got $result", result is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.DISALLOWED_REDIRECT,
            (result as PreCastValidationResult.Rejected).reason,
        )
    }

    @Test
    fun redirectsDoNotConsumePlaylistDepthBudget() = runTest {
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = dnsGuardingStubClient { url ->
                when (url) {
                    "https://radio.example.org/start.pls" -> responseFor(
                        requestUrl = url,
                        code = 302,
                        location = "https://radio.example.org/redirected.pls",
                    )

                    "https://radio.example.org/redirected.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\nFile1=https://stream.example.com/hop\nNumberOfEntries=1\n",
                    )

                    "https://stream.example.com/hop" -> responseFor(
                        requestUrl = url,
                        code = 302,
                        location = "https://cdn.example.com/final.mp3",
                    )

                    "https://cdn.example.com/final.mp3" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/mpeg",
                    )

                    else -> responseFor(url, code = 404)
                }
            },
            maxPlaylistDepth = 1,
        )

        val result = validator.validate("https://radio.example.org/start.pls")
        assertTrue("Expected Allowed but got $result", result is PreCastValidationResult.Allowed)
        assertEquals(
            "https://cdn.example.com/final.mp3",
            (result as PreCastValidationResult.Allowed).resolvedUrl,
        )
    }

    @Test
    fun rejectsValidationWhenRequestCapIsExceeded() = runTest {
        var requestCount = 0
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = dnsGuardingStubClient { url ->
                requestCount++
                when (url) {
                    "https://radio.example.org/many.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\n" +
                            "File1=https://cdn.example.com/s1.mp3\n" +
                            "File2=https://cdn.example.com/s2.mp3\n" +
                            "File3=https://cdn.example.com/s3.mp3\n" +
                            "File4=https://cdn.example.com/s4.mp3\n" +
                            "File5=https://cdn.example.com/s5.mp3\n" +
                            "NumberOfEntries=5\n",
                    )

                    else -> responseFor(url, code = 503)
                }
            },
            maxRequests = 3,
            maxPlaylistEntries = 5,
        )

        val result = validator.validate("https://radio.example.org/many.pls")
        assertTrue("Expected Rejected but got $result", result is PreCastValidationResult.Rejected)
        assertEquals(
            PreCastRejectionReason.DISALLOWED_REDIRECT,
            (result as PreCastValidationResult.Rejected).reason,
        )
        assertEquals(3, requestCount)
    }

    @Test
    fun capsPlaylistEntriesEnqueuedPerPlaylist() = runTest {
        val requestedUrls = mutableListOf<String>()
        val validator = PreCastUrlValidator(
            dnsDelegate = publicDns,
            okHttpClientOverride = dnsGuardingStubClient { url ->
                requestedUrls += url
                when (url) {
                    "https://radio.example.org/capped.pls" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/x-scpls",
                        body = "[playlist]\n" +
                            "File1=https://cdn.example.com/s1.mp3\n" +
                            "File2=https://cdn.example.com/s2.mp3\n" +
                            "File3=https://cdn.example.com/s3.mp3\n" +
                            "NumberOfEntries=3\n",
                    )

                    "https://cdn.example.com/s3.mp3" -> responseFor(
                        requestUrl = url,
                        contentType = "audio/mpeg",
                    )

                    else -> responseFor(url, code = 503)
                }
            },
            maxRequests = 10,
            maxPlaylistEntries = 2,
        )

        val result = validator.validate("https://radio.example.org/capped.pls")
        assertTrue("Expected Rejected but got $result", result is PreCastValidationResult.Rejected)
        assertEquals(
            listOf(
                "https://radio.example.org/capped.pls",
                "https://cdn.example.com/s1.mp3",
                "https://cdn.example.com/s2.mp3",
            ),
            requestedUrls,
        )
    }
}
