package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.WebProfileCredentials
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EmailValidator
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.WebProfileSnapshotClient
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class SnapshotSocialDestinationsTest {

    private suspend inline fun <reified T : Throwable> assertFailsWith(block: suspend () -> Unit): T {
        try {
            block()
        } catch (t: Throwable) {
            if (t is T) return t
            throw AssertionError("Expected ${T::class.java.simpleName} but caught ${t::class.java.simpleName}: ${t.message}", t)
        }
        fail("Expected ${T::class.java.simpleName} to be thrown")
        error("Unreachable")
    }

    private data class RecordedRequest(
        val method: String,
        val url: String,
        val body: ByteArray?,
        val contentType: String?,
        val headers: Map<String, String>,
        val noRedirect: Boolean,
    )

    private class RecordingHttp(
        private val handler: (RecordedRequest) -> HttpResponse,
    ) : Http {
        val requests = mutableListOf<RecordedRequest>()

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = record("GET", url, null, null, headers, noRedirect = false)

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = record("POST", url, body, contentType, headers, noRedirect = false)

        override suspend fun requestNoRedirect(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = record(method, url, body, contentType, headers, noRedirect = true)

        private fun record(
            method: String,
            url: String,
            body: ByteArray?,
            contentType: String?,
            headers: Map<String, String>,
            noRedirect: Boolean,
        ): HttpResponse {
            val req = RecordedRequest(method, url, body, contentType, headers, noRedirect)
            requests += req
            return handler(req)
        }
    }

    @Test
    fun parseWebProfileCredentialsAcceptsValidHttpsAndRedactsToString() {
        val parsed = LoginClient.parseWebProfileCredentials(
            mapOf(
                "openid_url" to "https://id.secondlife.com/openid/loginsubmit",
                "openid_token" to "secret-openid-token-12345",
                "web_profile_url" to "https://my.secondlife.com/",
            ),
        )
        assertNotNull(parsed)
        val creds = requireNotNull(parsed)
        assertEquals("https://id.secondlife.com/openid/loginsubmit", creds.openIdUrl)
        assertEquals("secret-openid-token-12345", creds.openIdToken)
        assertEquals("https://my.secondlife.com", creds.webProfileUrl)

        val rendered = creds.toString()
        assertFalse("toString must never leak openIdToken", rendered.contains("secret-openid-token-12345"))
        assertFalse("toString must redact URLs", rendered.contains("id.secondlife.com"))
    }

    @Test
    fun parseWebProfileCredentialsRejectsHttpMissingFieldsAndUserInfo() {
        assertNull(
            LoginClient.parseWebProfileCredentials(
                mapOf(
                    "openid_url" to "http://id.secondlife.com/openid/loginsubmit",
                    "openid_token" to "tok",
                ),
            ),
        )
        assertNull(
            LoginClient.parseWebProfileCredentials(
                mapOf(
                    "openid_url" to "https://user:pass@id.secondlife.com/openid/loginsubmit",
                    "openid_token" to "tok",
                ),
            ),
        )
        assertNull(
            LoginClient.parseWebProfileCredentials(
                mapOf("openid_url" to "https://id.secondlife.com/openid/loginsubmit"),
            ),
        )
        assertNull(
            LoginClient.parseWebProfileCredentials(
                mapOf("openid_token" to "tok"),
            ),
        )
        assertNull(LoginClient.parseWebProfileCredentials(emptyMap()))
    }

    @Test
    fun capsWantedIncludesSendPostcardForSecondLifeAndOpenSim() {
        assertTrue("SendPostcard" in Caps.WANTED)
        assertTrue("SendPostcard" in Caps.wantedFor(GridPlatform.SECOND_LIFE))
        assertTrue("SendPostcard" in Caps.wantedFor(GridPlatform.OPENSIM))
    }

    @Test
    fun emailValidatorValidatesCommonAddressesAndRejectsInvalidOnes() {
        assertTrue(EmailValidator.isValidEmail("resident@example.com"))
        assertTrue(EmailValidator.isValidEmail("first.last+tag@sub.secondlife.com"))
        assertTrue(EmailValidator.isValidEmail("  user@domain.org  "))

        assertFalse(EmailValidator.isValidEmail(""))
        assertFalse(EmailValidator.isValidEmail("not-an-email"))
        assertFalse(EmailValidator.isValidEmail("user@"))
        assertFalse(EmailValidator.isValidEmail("@example.com"))
        assertFalse(EmailValidator.isValidEmail("user@localhost"))
        assertFalse(EmailValidator.isValidEmail("user..name@example.com"))
        assertFalse(EmailValidator.isValidEmail(".user@example.com"))
        assertFalse(EmailValidator.isValidEmail("user name@example.com"))
        assertFalse(EmailValidator.isValidEmail("user@example.c"))
    }

    @Test
    fun profileFeedThreeStepUploadSucceedsAndNeverSendsCookieToS3() = runTest {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val creds = WebProfileCredentials(
            openIdUrl = "https://id.secondlife.com/openid/loginsubmit",
            openIdToken = "super-secret-token",
            webProfileUrl = "https://my.secondlife.com",
        )
        val http = RecordingHttp { req ->
            when {
                req.url == creds.openIdUrl -> HttpResponse(
                    status = 200,
                    body = ByteArray(0),
                    headers = mapOf("set-cookie" to "_sl_session=cookie-secret-val; Path=/; HttpOnly\n_csrf=abc123; Path=/"),
                )

                req.url.startsWith("https://my.secondlife.com/snapshots/s3_upload_config") -> HttpResponse(
                    status = 200,
                    body = """
                        {
                          "url": "https://s3.amazonaws.com/sl-snapshots",
                          "form_elements": {
                            "key": "uploads/snap.png",
                            "acl": "public-read",
                            "policy": "encoded-policy"
                          }
                        }
                    """.trimIndent().toByteArray(Charsets.UTF_8),
                )

                req.url == "https://s3.amazonaws.com/sl-snapshots" -> HttpResponse(
                    status = 303,
                    body = ByteArray(0),
                    headers = mapOf("location" to "https://my.secondlife.com/snapshots/publish?id=42"),
                )

                req.url == "https://my.secondlife.com/snapshots/publish?id=42" -> HttpResponse(
                    status = 200,
                    body = """{"status":"ok"}""".toByteArray(Charsets.UTF_8),
                )

                else -> error("Unexpected request: ${req.method} ${req.url}")
            }
        }

        val (result, cookie) = WebProfileSnapshotClient.uploadSnapshot(
            http = http,
            credentials = creds,
            cachedCookie = null,
            pngBytes = pngBytes,
            caption = "Sunset pier",
            includeLocation = true,
            endpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        )

        assertEquals("https://my.secondlife.com/snapshots/publish", result.publishedUrl)
        assertEquals("_sl_session=cookie-secret-val; _csrf=abc123", cookie)
        assertEquals(4, http.requests.size)

        // Hop 1: OpenID POST with form-urlencoded token
        val openIdReq = http.requests[0]
        assertEquals("POST", openIdReq.method)
        assertTrue(openIdReq.noRedirect)
        assertEquals("openid_token=super-secret-token", openIdReq.body?.toString(Charsets.UTF_8))

        // Hop 2: s3_upload_config GET with caption, add_loc, and Cookie
        val configReq = http.requests[1]
        assertEquals("GET", configReq.method)
        assertTrue(configReq.url.contains("caption=Sunset+pier"))
        assertTrue(configReq.url.contains("add_loc=true"))
        assertEquals(cookie, configReq.headers["Cookie"])

        // Hop 3: S3 multipart POST without Cookie, with file part last
        val s3Req = http.requests[2]
        assertEquals("POST", s3Req.method)
        assertTrue(s3Req.noRedirect)
        assertNull("Web profile cookie must never be transmitted to S3", s3Req.headers["Cookie"])
        val bodyStr = s3Req.body!!.toString(Charsets.ISO_8859_1)
        val policyIdx = bodyStr.indexOf("name=\"policy\"")
        val fileIdx = bodyStr.indexOf("name=\"file\"; filename=\"snapshot.png\"")
        assertTrue("S3 requires form fields before the file part", policyIdx in 0 until fileIdx)

        // Hop 4: Redirect publish GET with Cookie
        val publishReq = http.requests[3]
        assertEquals("GET", publishReq.method)
        assertEquals("https://my.secondlife.com/snapshots/publish?id=42", publishReq.url)
        assertEquals(cookie, publishReq.headers["Cookie"])
    }

    @Test
    fun profileFeedUploadRejectsNonHttpsS3AndRedirectUrls() = runTest {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val creds = WebProfileCredentials(
            openIdUrl = "https://id.secondlife.com/openid/loginsubmit",
            openIdToken = "secret-tok",
            webProfileUrl = "https://my.secondlife.com",
        )

        // Non-HTTPS S3 URL in config JSON
        val httpNonHttpsS3 = RecordingHttp { req ->
            when {
                req.url.contains("s3_upload_config") -> HttpResponse(
                    status = 200,
                    body = """{"url":"http://s3.amazonaws.com/sl","form_elements":{"key":"a"}}""".toByteArray(),
                )

                else -> error("Should not transmit PNG bytes to non-HTTPS S3 URL: ${req.url}")
            }
        }
        assertFailsWith<EndpointBlockedException> {
            WebProfileSnapshotClient.uploadSnapshot(
                http = httpNonHttpsS3,
                credentials = creds,
                cachedCookie = "_sl_session=abc",
                pngBytes = pngBytes,
                caption = "",
                includeLocation = false,
            )
        }
        assertEquals(1, httpNonHttpsS3.requests.size)

        // Non-HTTPS Location redirect from S3
        val httpNonHttpsRedirect = RecordingHttp { req ->
            when {
                req.url.contains("s3_upload_config") -> HttpResponse(
                    status = 200,
                    body = """{"url":"https://s3.amazonaws.com/sl","form_elements":{"key":"a"}}""".toByteArray(),
                )

                req.url == "https://s3.amazonaws.com/sl" -> HttpResponse(
                    status = 303,
                    body = ByteArray(0),
                    headers = mapOf("location" to "http://my.secondlife.com/snapshots/publish"),
                )

                else -> error("Should not transmit Cookie to non-HTTPS redirect URL: ${req.url}")
            }
        }
        assertFailsWith<EndpointBlockedException> {
            WebProfileSnapshotClient.uploadSnapshot(
                http = httpNonHttpsRedirect,
                credentials = creds,
                cachedCookie = "_sl_session=abc",
                pngBytes = pngBytes,
                caption = "",
                includeLocation = false,
            )
        }
        assertEquals(2, httpNonHttpsRedirect.requests.size)
    }

    @Test
    fun profileFeedUploadAllowsSameHostNormalizedSubdomainAndTrustedGridRedirects() = runTest {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val testCases = listOf(
            // Same host with uppercase and trailing DNS root dot
            Triple(
                "https://my.secondlife.com",
                "https://MY.SECONDLIFE.COM./snapshots/publish?id=42",
                "https://MY.SECONDLIFE.COM./snapshots/publish",
            ),
            // Strict subdomain of custom grid baseUrl
            Triple(
                "https://profiles.customgrid.example",
                "https://uploads.profiles.customgrid.example/snapshots/publish?id=7",
                "https://uploads.profiles.customgrid.example/snapshots/publish",
            ),
            // Cross-subdomain on trusted Linden Lab domain
            Triple(
                "https://my.secondlife.com",
                "https://snapshots.secondlife.com/publish?id=9",
                "https://snapshots.secondlife.com/publish",
            ),
            // Cross-domain between trusted Linden Lab domains
            Triple(
                "https://my.secondlife.com",
                "https://web.secondlife.io/snapshots/publish?id=11",
                "https://web.secondlife.io/snapshots/publish",
            ),
        )

        for ((baseUrl, redirectLocation, expectedPublishedUrl) in testCases) {
            val creds = WebProfileCredentials(
                openIdUrl = "https://id.secondlife.com/openid/loginsubmit",
                openIdToken = "secret-tok",
                webProfileUrl = baseUrl,
            )
            val http = RecordingHttp { req ->
                when {
                    req.url.startsWith("$baseUrl/snapshots/s3_upload_config") -> HttpResponse(
                        status = 200,
                        body = """{"url":"https://s3.amazonaws.com/sl","form_elements":{"key":"k"}}""".toByteArray(),
                    )

                    req.url == "https://s3.amazonaws.com/sl" -> HttpResponse(
                        status = 303,
                        body = ByteArray(0),
                        headers = mapOf("location" to redirectLocation),
                    )

                    req.url == redirectLocation -> HttpResponse(
                        status = 200,
                        body = """{"status":"ok"}""".toByteArray(),
                    )

                    else -> error("Unexpected request: ${req.method} ${req.url}")
                }
            }

            val (result, cookie) = WebProfileSnapshotClient.uploadSnapshot(
                http = http,
                credentials = creds,
                cachedCookie = "_sl_session=abc",
                pngBytes = pngBytes,
                caption = "Test",
                includeLocation = false,
            )

            assertEquals(expectedPublishedUrl, result.publishedUrl)
            assertEquals("_sl_session=abc", cookie)
            assertEquals(3, http.requests.size)
            assertEquals(redirectLocation, http.requests[2].url)
            assertEquals("_sl_session=abc", http.requests[2].headers["Cookie"])
        }
    }

    @Test
    fun profileFeedUploadRejectsOffOriginAndSpoofedRedirectHostsBeforeSendingCookie() = runTest {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val blockedCases = listOf(
            // Off-origin HTTPS host from trusted SL baseUrl
            "https://my.secondlife.com" to "https://attacker.example/steal?id=1",
            // Suffix-spoofed host without dot separator
            "https://my.secondlife.com" to "https://evilsecondlife.com/steal",
            // Prefix-spoofed host
            "https://my.secondlife.com" to "https://my.secondlife.com.evil.example/steal",
            // Custom OpenSim grid must not redirect cookies to Linden Lab trusted domains
            "https://profiles.customgrid.example" to "https://my.secondlife.com/snapshots/publish",
            // Suffix-spoofed custom grid host without dot separator
            "https://profiles.customgrid.example" to "https://evilprofiles.customgrid.example/steal",
        )

        for ((baseUrl, redirectLocation) in blockedCases) {
            val creds = WebProfileCredentials(
                openIdUrl = "https://id.secondlife.com/openid/loginsubmit",
                openIdToken = "super-secret-openid-token",
                webProfileUrl = baseUrl,
            )
            val http = RecordingHttp { req ->
                when {
                    req.url == creds.openIdUrl -> HttpResponse(
                        status = 200,
                        body = ByteArray(0),
                        headers = mapOf("set-cookie" to "_sl_session=secret-cookie-value; Path=/; HttpOnly"),
                    )

                    req.url.startsWith("$baseUrl/snapshots/s3_upload_config") -> HttpResponse(
                        status = 200,
                        body = """{"url":"https://s3.amazonaws.com/sl","form_elements":{"key":"k"}}""".toByteArray(),
                    )

                    req.url == "https://s3.amazonaws.com/sl" -> HttpResponse(
                        status = 303,
                        body = ByteArray(0),
                        headers = mapOf("location" to redirectLocation),
                    )

                    else -> error("Should not issue follow-up GET to untrusted redirect host: ${req.url}")
                }
            }

            val err = assertFailsWith<EndpointBlockedException> {
                WebProfileSnapshotClient.uploadSnapshot(
                    http = http,
                    credentials = creds,
                    cachedCookie = null,
                    pngBytes = pngBytes,
                    caption = "Test",
                    includeLocation = false,
                )
            }
            // Only OpenID POST, s3_upload_config GET, and S3 POST should have been sent (no 4th request).
            assertEquals("Expected no 4th request for blocked redirect $redirectLocation", 3, http.requests.size)
            val msg = err.message.orEmpty()
            assertFalse("Error message must not leak openIdToken", msg.contains("super-secret-openid-token"))
            assertFalse("Error message must not leak cookie", msg.contains("secret-cookie-value"))
        }
    }

    @Test
    fun profileFeedUploadHandlesS3AndConfigErrorsWithoutLeakingSecrets() = runTest {
        val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val creds = WebProfileCredentials(
            openIdUrl = "https://id.secondlife.com/openid/loginsubmit",
            openIdToken = "very-secret-token-xyz",
            webProfileUrl = "https://my.secondlife.com",
        )
        val http = RecordingHttp { req ->
            when {
                req.url.contains("s3_upload_config") -> HttpResponse(
                    status = 200,
                    body = """{"url":"https://s3.amazonaws.com/sl","form_elements":{"key":"k"}}""".toByteArray(),
                )

                else -> HttpResponse(status = 403, body = "AccessDenied".toByteArray())
            }
        }
        val err = assertFailsWith<IOException> {
            WebProfileSnapshotClient.uploadSnapshot(
                http = http,
                credentials = creds,
                cachedCookie = "_sl_session=secret-cookie-val",
                pngBytes = pngBytes,
                caption = "Test",
                includeLocation = false,
            )
        }
        val msg = err.message.orEmpty()
        assertTrue(msg.contains("403"))
        assertFalse(msg.contains("very-secret-token-xyz"))
        assertFalse(msg.contains("secret-cookie-val"))
    }

    @Test
    fun sendSnapshotPostcardSubmitsLlsdMetadataAndJpegAndDoesNotLogRecipientEmail() = runTest {
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val http = RecordingHttp { req ->
            when (req.url) {
                "https://sim.agni.secondlife.io/cap/send-postcard" -> HttpResponse(
                    status = 200,
                    body = Llsd.toXml(
                        mapOf(
                            "state" to "upload",
                            "uploader" to "https://sim.agni.secondlife.io/cap/postcard-uploader",
                        ),
                    ).toByteArray(Charsets.UTF_8),
                )

                "https://sim.agni.secondlife.io/cap/postcard-uploader" -> HttpResponse(
                    status = 200,
                    body = Llsd.toXml(mapOf("state" to "complete")).toByteArray(Charsets.UTF_8),
                )

                else -> error("Unexpected request: ${req.url}")
            }
        }
        val session = createTestViewerSession(http, backgroundScope)
        session._state.value = ConnectionState.CONNECTED
        session._capabilities.value = mapOf("SendPostcard" to "https://sim.agni.secondlife.io/cap/send-postcard")
        // Region handle: gridX = 1000 (256000m), gridY = 2000 (512000m)
        val regionHandle = (256_000L shl 32) or 512_000L
        session._region.value = RegionInfo(name = "Test Region", access = 13, handle = regionHandle)

        assertTrue(session.hasSendPostcardCapability())

        session.sendSnapshotPostcard(
            jpegBytes = jpegBytes,
            recipientEmail = "private.friend@example.com",
            senderName = "Test Resident",
            subject = "Hello from SL",
            message = "Wish you were here!",
            globalPosition = Triple(256128.0, 512064.0, 32.5),
        )

        assertEquals(2, http.requests.size)
        val step1Map = Llsd.parseXml(http.requests[0].body!!).asLlsdMap()!!
        assertEquals("private.friend@example.com", step1Map["to"])
        assertEquals("Test Resident", step1Map["name"])
        assertEquals("Hello from SL", step1Map["subject"])
        assertEquals("Wish you were here!", step1Map["msg"])
        val posGlobal = step1Map["pos-global"].asLlsdList()!!
        assertEquals(3, posGlobal.size)
        assertEquals(256128.0, (posGlobal[0] as Number).toDouble(), 0.01)
        assertEquals(512064.0, (posGlobal[1] as Number).toDouble(), 0.01)
        assertEquals(32.5, (posGlobal[2] as Number).toDouble(), 0.01)

        assertEquals("application/octet-stream", http.requests[1].contentType)
        assertTrue(http.requests[1].body!!.contentEquals(jpegBytes))

        // Verify recipient email was never logged to session system chat
        val allChatText = session.chat.value.joinToString("\n") { it.text }
        assertFalse("Recipient email must never be logged", allChatText.contains("private.friend@example.com"))
    }

    @Test
    fun sendSnapshotPostcardRejectsInvalidEmailAndMissingCapability() = runTest {
        val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        val http = RecordingHttp { error("Should not send HTTP requests on validation/capability failure") }
        val session = createTestViewerSession(http, backgroundScope)
        session._state.value = ConnectionState.CONNECTED
        session._capabilities.value = emptyMap()

        assertFalse(session.hasSendPostcardCapability())
        assertFalse(session.hasProfileFeedSupport())

        assertFailsWith<IllegalArgumentException> {
            session.sendSnapshotPostcard(
                jpegBytes = jpegBytes,
                recipientEmail = "invalid-email",
                senderName = "Resident",
            )
        }
        assertFailsWith<IOException> {
            session.sendSnapshotPostcard(
                jpegBytes = jpegBytes,
                recipientEmail = "friend@example.com",
                senderName = "Resident",
            )
        }
        assertEquals(0, http.requests.size)
    }
}
