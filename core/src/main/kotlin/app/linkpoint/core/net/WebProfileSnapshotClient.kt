package app.linkpoint.core.net

import app.linkpoint.core.login.WebProfileCredentials
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID

/** Pure-JVM email format validator used by Postcard snapshot delivery. */
object EmailValidator {
    private val LOCAL_PART_REGEX = Regex("^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+$")
    private val DOMAIN_LABEL_REGEX = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
    private val TLD_REGEX = Regex("^[A-Za-z]{2,63}$")

    fun isValidEmail(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 254) return false
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 }) return false
        val atIndex = trimmed.indexOf('@')
        if (atIndex <= 0 || atIndex != trimmed.lastIndexOf('@') || atIndex == trimmed.lastIndex) return false
        val local = trimmed.substring(0, atIndex)
        val domain = trimmed.substring(atIndex + 1)
        if (local.length > 64 || domain.length > 253) return false
        if (local.startsWith('.') || local.endsWith('.') || ".." in local) return false
        if (!LOCAL_PART_REGEX.matches(local)) return false
        val labels = domain.split('.')
        if (labels.size < 2) return false
        if (labels.any { !DOMAIN_LABEL_REGEX.matches(it) }) return false
        return TLD_REGEX.matches(labels.last())
    }
}

/** Result of publishing a PNG snapshot to the resident's Second Life Profile Feed. */
data class ProfileFeedUploadResult(
    val publishedUrl: String? = null,
)

/**
 * Pure-JVM implementation of Second Life's three-step Profile Feed PNG upload flow
 * (matching Firestorm `llwebprofile.cpp:L99-L212`):
 * 1. Authenticate OpenID token for an in-memory web profile session cookie.
 * 2. Fetch S3 upload configuration (`url` + `form_elements`) from `snapshots/s3_upload_config`.
 * 3. POST `multipart/form-data` PNG bytes to S3 (without cookies) and follow the HTTPS `Location`
 *    redirect with the web profile cookie to publish the feed post.
 *
 * Enforces strict HTTPS-only URLs at every hop and never includes tokens or cookies in errors.
 */
object WebProfileSnapshotClient {
    const val DEFAULT_WEB_PROFILE_BASE_URL: String = "https://my.secondlife.com"
    const val MAX_PROFILE_CAPTION_LENGTH: Int = 255
    private const val MAX_CONFIG_RESPONSE_BYTES: Int = 512 * 1024
    private const val MAX_PUBLISH_RESPONSE_BYTES: Int = 512 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    internal data class S3UploadConfig(
        val uploadUrl: String,
        val formElements: Map<String, String>,
    )

    internal fun validateStrictHttpsUrl(
        rawUrl: String,
        label: String,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    ): URI {
        val trimmed = rawUrl.trim()
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            throw EndpointBlockedException("Malformed $label URL")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "https" || uri.rawUserInfo != null || uri.userInfo != null || uri.host.isNullOrBlank()) {
            throw EndpointBlockedException("Rejected non-HTTPS or invalid $label URL")
        }
        val _ = endpointPolicy.validateUrl(trimmed, allowUnresolvedHost = true)
        return uri
    }

    private fun normalizeHost(rawHost: String?): String? {
        val host = rawHost
            ?.trim()
            ?.lowercase(Locale.US)
            ?.removeSurrounding("[", "]")
            ?.trimEnd('.')
            ?: return null
        if (host.isEmpty() || host.startsWith('.') || ".." in host) return null
        return host
    }

    internal fun validateRedirectOrigin(redirectUri: URI, baseUri: URI) {
        val baseHost = normalizeHost(baseUri.host)
            ?: throw EndpointBlockedException("Rejected Profile Feed redirect with invalid base host")
        val redirectHost = normalizeHost(redirectUri.host)
            ?: throw EndpointBlockedException("Rejected Profile Feed redirect with invalid target host")
        val allowed = redirectHost == baseHost ||
            redirectHost.endsWith(".$baseHost") ||
            (TrustedGridDomains.isTrustedHost(baseHost) && TrustedGridDomains.isTrustedHost(redirectHost))
        if (!allowed) {
            throw EndpointBlockedException("Rejected Profile Feed redirect to untrusted host")
        }
    }

    internal fun extractCookieHeader(setCookieRaw: String?): String? {
        if (setCookieRaw.isNullOrBlank()) return null
        val pairs = linkedMapOf<String, String>()
        for (line in setCookieRaw.split('\n')) {
            val firstSegment = line.substringBefore(';').trim()
            val eqIdx = firstSegment.indexOf('=')
            if (eqIdx <= 0) continue
            val name = firstSegment.substring(0, eqIdx).trim()
            val value = firstSegment.substring(eqIdx + 1).trim()
            if (name.isNotEmpty()) {
                pairs[name] = value
            }
        }
        if (pairs.isEmpty()) return null
        return pairs.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    internal fun parseS3UploadConfig(
        jsonText: String,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    ): S3UploadConfig {
        val root: JsonObject = try {
            json.parseToJsonElement(jsonText).jsonObject
        } catch (_: Exception) {
            throw IOException("Malformed Profile Feed upload config response")
        }
        val uploadUrl = (root["url"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (uploadUrl.isEmpty()) {
            throw IOException("Profile Feed upload config is missing upload URL")
        }
        val _ = validateStrictHttpsUrl(uploadUrl, "S3 upload", endpointPolicy)
        val rawElements = (root["form_elements"] ?: root["fields"]) as? JsonObject
            ?: throw IOException("Profile Feed upload config is missing form elements")
        val formElements = LinkedHashMap<String, String>()
        for ((key, value) in rawElements) {
            val content = runCatching { value.jsonPrimitive.contentOrNull }.getOrNull() ?: continue
            formElements[key] = content
        }
        return S3UploadConfig(
            uploadUrl = uploadUrl,
            formElements = formElements,
        )
    }

    internal fun buildS3ConfigUrl(
        baseUrl: String,
        caption: String,
        includeLocation: Boolean,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    ): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val _ = validateStrictHttpsUrl(cleanBase, "web profile base", endpointPolicy)
        val cleanCaption = caption.trim().take(MAX_PROFILE_CAPTION_LENGTH)
        val encodedCaption = URLEncoder.encode(cleanCaption, Charsets.UTF_8.name())
        val addLoc = if (includeLocation) "true" else "false"
        val fullUrl = "$cleanBase/snapshots/s3_upload_config?caption=$encodedCaption&add_loc=$addLoc"
        val _ = validateStrictHttpsUrl(fullUrl, "s3_upload_config", endpointPolicy)
        return fullUrl
    }

    internal fun buildMultipartBody(
        boundary: String,
        formElements: Map<String, String>,
        pngBytes: ByteArray,
    ): ByteArray {
        val out = ByteArrayOutputStream(pngBytes.size + 1024)
        for ((rawKey, value) in formElements) {
            val safeKey = rawKey.replace("\r", "").replace("\n", "").replace("\"", "")
            out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            out.write("Content-Disposition: form-data; name=\"$safeKey\"\r\n\r\n".toByteArray(Charsets.UTF_8))
            out.write(value.toByteArray(Charsets.UTF_8))
            out.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        // S3 requires the uploaded file field to appear last in the multipart form.
        out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Disposition: form-data; name=\"file\"; filename=\"snapshot.png\"\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Type: image/png\r\n\r\n".toByteArray(Charsets.UTF_8))
        out.write(pngBytes)
        out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    suspend fun authenticateOpenId(
        http: Http,
        credentials: WebProfileCredentials,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    ): String {
        val _ = validateStrictHttpsUrl(credentials.openIdUrl, "OpenID", endpointPolicy)
        if (credentials.openIdToken.isBlank()) {
            throw IOException("OpenID credentials are unavailable for this session")
        }
        val encodedToken = URLEncoder.encode(credentials.openIdToken, Charsets.UTF_8.name())
        val body = "openid_token=$encodedToken".toByteArray(Charsets.UTF_8)
        val resp = http.requestNoRedirect(
            method = "POST",
            url = credentials.openIdUrl,
            body = body,
            contentType = "application/x-www-form-urlencoded",
            headers = mapOf("Accept" to "text/html, application/json"),
            timeoutMs = 30_000,
            maxResponseBytes = MAX_CONFIG_RESPONSE_BYTES,
        )
        if (resp.status !in 200..399) {
            throw IOException("Web profile authentication failed (HTTP ${resp.status})")
        }
        return extractCookieHeader(resp.header("set-cookie"))
            ?: throw IOException("Web profile authentication did not return a session cookie")
    }

    suspend fun uploadSnapshot(
        http: Http,
        credentials: WebProfileCredentials,
        cachedCookie: String?,
        pngBytes: ByteArray,
        caption: String,
        includeLocation: Boolean,
        webProfileBaseUrl: String? = null,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    ): Pair<ProfileFeedUploadResult, String> {
        require(pngBytes.isNotEmpty()) { "Encoded PNG snapshot is empty" }
        val baseUrl = webProfileBaseUrl?.takeIf { it.isNotBlank() }
            ?: credentials.webProfileUrl?.takeIf { it.isNotBlank() }
            ?: DEFAULT_WEB_PROFILE_BASE_URL
        val baseUri = validateStrictHttpsUrl(baseUrl.trim().trimEnd('/'), "web profile base", endpointPolicy)
        val configUrl = buildS3ConfigUrl(
            baseUrl = baseUrl,
            caption = caption,
            includeLocation = includeLocation,
            endpointPolicy = endpointPolicy,
        )

        var activeCookie = cachedCookie?.takeIf { it.isNotBlank() }
            ?: authenticateOpenId(http, credentials, endpointPolicy)

        // Step 1: Fetch S3 upload config JSON. Retry auth once if cached cookie expired.
        var configResp = http.get(
            url = configUrl,
            headers = mapOf(
                "Cookie" to activeCookie,
                "Accept" to "application/json",
            ),
            timeoutMs = 30_000,
            maxResponseBytes = MAX_CONFIG_RESPONSE_BYTES,
        )
        if ((configResp.status == 401 || configResp.status == 403) && !cachedCookie.isNullOrBlank()) {
            activeCookie = authenticateOpenId(http, credentials, endpointPolicy)
            configResp = http.get(
                url = configUrl,
                headers = mapOf(
                    "Cookie" to activeCookie,
                    "Accept" to "application/json",
                ),
                timeoutMs = 30_000,
                maxResponseBytes = MAX_CONFIG_RESPONSE_BYTES,
            )
        }
        if (!configResp.ok) {
            throw IOException("Profile Feed upload config failed (HTTP ${configResp.status})")
        }
        val config = parseS3UploadConfig(configResp.text, endpointPolicy)

        // Step 2: POST multipart PNG bytes directly to S3 without sending web profile cookies.
        val boundary = "----LinkpointSnapshot${UUID.randomUUID().toString().replace("-", "")}"
        val multipartBody = buildMultipartBody(boundary, config.formElements, pngBytes)
        val s3Resp = http.requestNoRedirect(
            method = "POST",
            url = config.uploadUrl,
            body = multipartBody,
            contentType = "multipart/form-data; boundary=$boundary",
            headers = mapOf("Accept" to "*/*"),
            timeoutMs = 60_000,
            maxResponseBytes = MAX_PUBLISH_RESPONSE_BYTES,
        )

        // Step 3: Follow HTTPS Location redirect back to web profile with the authenticated cookie.
        if (s3Resp.status in 300..399) {
            val location = s3Resp.header("location")?.trim().orEmpty()
            if (location.isEmpty()) {
                throw IOException("Profile Feed upload redirect is missing Location header")
            }
            val redirectUri = validateStrictHttpsUrl(location, "Profile Feed redirect", endpointPolicy)
            validateRedirectOrigin(redirectUri = redirectUri, baseUri = baseUri)
            val publishResp = http.get(
                url = location,
                headers = mapOf(
                    "Cookie" to activeCookie,
                    "Accept" to "application/json, text/html",
                ),
                timeoutMs = 30_000,
                maxResponseBytes = MAX_PUBLISH_RESPONSE_BYTES,
            )
            if (!publishResp.ok) {
                throw IOException("Profile Feed publish failed (HTTP ${publishResp.status})")
            }
            return ProfileFeedUploadResult(publishedUrl = location.substringBefore('?')) to activeCookie
        }
        if (!s3Resp.ok) {
            throw IOException("Profile Feed image upload failed (HTTP ${s3Resp.status})")
        }
        return ProfileFeedUploadResult(publishedUrl = null) to activeCookie
    }
}
