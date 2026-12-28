package app.linkpoint.core.net

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FlickrSnapshotClientTest {

    private val testConsumer = FlickrConsumerCredentials(
        consumerKey = "dpf43f3p2l4k3l03",
        consumerSecret = "kd94hf93k423kf44",
    )

    private val testToken = FlickrOAuthToken(
        accessToken = "nnch734d00sl2jdk",
        accessTokenSecret = "pfkkdhi9sl3r4s00",
        username = "AriaLens",
        userNsid = "12345678@N00",
    )

    private class FakeFlickrHttp(
        private val responder: (method: String, url: String, body: ByteArray?, contentType: String?, headers: Map<String, String>) -> HttpResponse,
    ) : Http {
        val requests = mutableListOf<RecordedRequest>()

        data class RecordedRequest(
            val method: String,
            val url: String,
            val body: ByteArray?,
            val contentType: String?,
            val headers: Map<String, String>,
            val noRedirect: Boolean,
        )

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            requests.add(RecordedRequest("GET", url, null, null, headers, noRedirect = false))
            return responder("GET", url, null, null, headers)
        }

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            requests.add(RecordedRequest("POST", url, body, contentType, headers, noRedirect = false))
            return responder("POST", url, body, contentType, headers)
        }

        override suspend fun requestNoRedirect(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse {
            requests.add(RecordedRequest(method, url, body, contentType, headers, noRedirect = true))
            return responder(method, url, body, contentType, headers)
        }
    }

    @Test
    fun rfc5849HmacSha1SignatureMatchesReferenceVector() {
        // RFC 5849 Section 3.4.1 / Appendix A reference vector
        val params = listOf(
            "oauth_consumer_key" to "dpf43f3p2l4k3l03",
            "oauth_token" to "nnch734d00sl2jdk",
            "oauth_nonce" to "kllo9940pd9333jh",
            "oauth_timestamp" to "1191242096",
            "oauth_signature_method" to "HMAC-SHA1",
            "oauth_version" to "1.0",
            "size" to "original",
            "file" to "vacation.jpg",
        )
        val baseString = FlickrSnapshotClient.buildSignatureBaseString(
            httpMethod = "GET",
            url = "http://photos.example.net/photos",
            parameters = params,
        )
        val expectedBaseString =
            "GET&http%3A%2F%2Fphotos.example.net%2Fphotos&file%3Dvacation.jpg%26" +
                "oauth_consumer_key%3Ddpf43f3p2l4k3l03%26oauth_nonce%3Dkllo9940pd9333jh%26" +
                "oauth_signature_method%3DHMAC-SHA1%26oauth_timestamp%3D1191242096%26" +
                "oauth_token%3Dnnch734d00sl2jdk%26oauth_version%3D1.0%26size%3Doriginal"
        assertEquals(expectedBaseString, baseString)

        val signature = FlickrSnapshotClient.signHmacSha1(
            baseString = baseString,
            consumerSecret = "kd94hf93k423kf44",
            tokenSecret = "pfkkdhi9sl3r4s00",
        )
        assertEquals("tR3+Ty81lMeYAr/Fid0kMTYa/WM=", signature)
    }

    @Test
    fun percentEncodeUsesRfc3986AndUppercaseHex() {
        assertEquals("hello%20world%21%2A%27%28%29", FlickrSnapshotClient.percentEncode("hello world!*'()"))
        assertEquals("AZaz09-._~", FlickrSnapshotClient.percentEncode("AZaz09-._~"))
    }

    @Test
    fun requestTokenAndAccessTokenExchangeUseNoRedirectAndParseCredentials() = runTest {
        val http = FakeFlickrHttp { _, url, _, _, _ ->
            when {
                url.contains("request_token") -> HttpResponse(
                    status = 200,
                    body = "oauth_callback_confirmed=true&oauth_token=req-tok-1&oauth_token_secret=req-sec-1".toByteArray(),
                )

                url.contains("access_token") -> HttpResponse(
                    status = 200,
                    body = "fullname=Aria%20Lens&oauth_token=acc-tok-2&oauth_token_secret=acc-sec-2&user_nsid=998877%40N01&username=AriaLens".toByteArray(),
                )

                else -> HttpResponse(status = 404, body = ByteArray(0))
            }
        }

        val requestToken = FlickrSnapshotClient.requestToken(
            http = http,
            consumer = testConsumer,
            nonceProvider = { "fixednonce1" },
            timestampProvider = { 1700000000L },
        )
        assertEquals("req-tok-1", requestToken.token)
        assertEquals("req-sec-1", requestToken.tokenSecret)
        assertEquals(
            "https://www.flickr.com/services/oauth/authorize?oauth_token=req-tok-1&perms=write",
            requestToken.authorizeUrl,
        )
        assertTrue(http.requests[0].noRedirect)
        val reqAuth = http.requests[0].headers["Authorization"].orEmpty()
        assertTrue(reqAuth.startsWith("OAuth "))
        assertTrue(reqAuth.contains("oauth_callback=\"linkpoint%3A%2F%2Foauth%2Fflickr\""))
        assertTrue(reqAuth.contains("oauth_signature_method=\"HMAC-SHA1\""))

        val accessToken = FlickrSnapshotClient.exchangeAccessToken(
            http = http,
            consumer = testConsumer,
            requestToken = requestToken.token,
            requestTokenSecret = requestToken.tokenSecret,
            verifier = "123-456-789",
            nonceProvider = { "fixednonce2" },
            timestampProvider = { 1700000005L },
        )
        assertEquals("acc-tok-2", accessToken.accessToken)
        assertEquals("acc-sec-2", accessToken.accessTokenSecret)
        assertEquals("AriaLens", accessToken.username)
        assertEquals("Aria Lens", accessToken.fullName)
        assertEquals("998877@N01", accessToken.userNsid)
        assertTrue(http.requests[1].noRedirect)
        val accAuth = http.requests[1].headers["Authorization"].orEmpty()
        assertTrue(accAuth.contains("oauth_token=\"req-tok-1\""))
        assertTrue(accAuth.contains("oauth_verifier=\"123-456-789\""))
    }

    @Test
    fun uploadPhotoBuildsMultipartPayloadWithSlurlAndMachineTags() = runTest {
        val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x01, 0x02)
        val http = FakeFlickrHttp { _, _, _, _, _ ->
            HttpResponse(
                status = 200,
                body = "<?xml version=\"1.0\" encoding=\"utf-8\" ?><rsp stat=\"ok\"><photoid>53910421882</photoid></rsp>".toByteArray(),
            )
        }

        val result = FlickrSnapshotClient.uploadPhoto(
            http = http,
            consumer = testConsumer,
            token = testToken,
            photoBytes = fakeJpeg,
            request = FlickrUploadRequest(
                title = "Sunset over Bellisseria Pier",
                description = "Golden hour reflections",
                tags = "secondlife, virtualphotography, sunset",
                safetyLevel = FlickrSafetyLevel.MODERATE,
                includeLocation = true,
                location = FlickrLocationMetadata(
                    regionName = "Bellisseria Pier",
                    parcelName = "Harbor Watch",
                    x = 128,
                    y = 64,
                    z = 25,
                    slurl = "https://maps.secondlife.com/secondlife/Bellisseria%20Pier/128/64/25",
                ),
            ),
            nonceProvider = { "uploadnonce1" },
            timestampProvider = { 1700000100L },
        )

        assertEquals("53910421882", result.photoId)
        assertEquals("https://www.flickr.com/photos/12345678%40N00/53910421882/", result.photoUrl)
        assertEquals(1, http.requests.size)

        val recorded = http.requests.single()
        assertTrue(recorded.noRedirect)
        assertEquals(FlickrSnapshotClient.UPLOAD_URL, recorded.url)
        assertTrue(recorded.contentType.orEmpty().startsWith("multipart/form-data; boundary="))
        assertTrue(recorded.headers["Authorization"].orEmpty().startsWith("OAuth "))

        val bodyText = requireNotNull(recorded.body).toString(Charsets.UTF_8)
        assertTrue(bodyText.contains("name=\"title\"\r\n\r\nSunset over Bellisseria Pier"))
        assertTrue(
            bodyText.contains(
                "name=\"description\"\r\n\r\nGolden hour reflections\n\nhttps://maps.secondlife.com/secondlife/Bellisseria%20Pier/128/64/25",
            ),
        )
        assertTrue(bodyText.contains("name=\"safety_level\"\r\n\r\n2"))
        assertTrue(bodyText.contains("secondlife virtualphotography sunset"))
        assertTrue(bodyText.contains("\"secondlife:region=Bellisseria Pier\""))
        assertTrue(bodyText.contains("\"secondlife:parcel=Harbor Watch\""))
        assertTrue(bodyText.contains("secondlife:x=128"))
        assertTrue(bodyText.contains("secondlife:y=64"))
        assertTrue(bodyText.contains("secondlife:z=25"))
        assertTrue(bodyText.contains("name=\"photo\"; filename=\"snapshot.jpg\""))
        assertTrue(bodyText.contains("Content-Type: image/jpeg"))
    }

    @Test
    fun locationToggleOffOmitsSlurlAndMachineTags() {
        val location = FlickrLocationMetadata(
            regionName = "Private Estate",
            parcelName = "Secret Garden",
            x = 42,
            y = 84,
            z = 300,
            slurl = "https://maps.secondlife.com/secondlife/Private%20Estate/42/84/300",
        )
        val desc = FlickrSnapshotClient.formatEffectiveDescription(
            description = "Quiet studio shot",
            includeLocation = false,
            location = location,
        )
        assertEquals("Quiet studio shot", desc)
        assertFalse(desc.contains("maps.secondlife.com"))

        val tags = FlickrSnapshotClient.formatEffectiveTags(
            rawUserTags = "portrait, studio",
            includeLocation = false,
            location = location,
        )
        assertEquals("portrait studio", tags)
        assertFalse(tags.contains("secondlife:"))
    }

    @Test
    fun uploadPhotoThrowsUnauthorizedOnHttp401AndErrorCode98() = runTest {
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val http401 = FakeFlickrHttp { _, _, _, _, _ ->
            HttpResponse(status = 401, body = "oauth_problem=token_rejected".toByteArray())
        }
        try {
            val _ = FlickrSnapshotClient.uploadPhoto(
                http = http401,
                consumer = testConsumer,
                token = testToken,
                photoBytes = fakePng,
                request = FlickrUploadRequest(title = "Test"),
            )
            fail("Expected FlickrUnauthorizedException for HTTP 401")
        } catch (e: FlickrUnauthorizedException) {
            assertFalse(e.message.orEmpty().contains(testToken.accessToken))
            assertFalse(e.message.orEmpty().contains(testToken.accessTokenSecret))
        }

        val httpXml98 = FakeFlickrHttp { _, _, _, _, _ ->
            HttpResponse(
                status = 200,
                body = "<rsp stat=\"fail\"><err code=\"98\" msg=\"Invalid auth token\" /></rsp>".toByteArray(),
            )
        }
        try {
            val _ = FlickrSnapshotClient.uploadPhoto(
                http = httpXml98,
                consumer = testConsumer,
                token = testToken,
                photoBytes = fakePng,
                request = FlickrUploadRequest(title = "Test"),
            )
            fail("Expected FlickrUnauthorizedException for Flickr XML error 98")
        } catch (_: FlickrUnauthorizedException) {
            // Expected
        }
    }

    @Test
    fun strictHttpsRejectsHttpAndPrivateEndpoints() {
        val invalidUrls = listOf(
            "http://up.flickr.com/services/upload/",
            "http://www.flickr.com/services/oauth/request_token",
            "https://127.0.0.1/services/upload/",
            "https://10.0.0.1/services/upload/",
            "https://user:pass@up.flickr.com/services/upload/",
            "ftp://up.flickr.com/services/upload/",
        )
        for (url in invalidUrls) {
            try {
                val _ = FlickrSnapshotClient.validateStrictHttpsUrl(url, "test", EndpointPolicy.PUBLIC_ONLY)
                fail("Expected EndpointBlockedException for $url")
            } catch (_: EndpointBlockedException) {
                // Expected
            }
        }
    }
}
