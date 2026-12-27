package app.linkpoint.core.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Flickr OAuth 1.0a consumer (application) credentials. */
data class FlickrConsumerCredentials(
    val consumerKey: String,
    val consumerSecret: String,
) {
    val isConfigured: Boolean
        get() = consumerKey.isNotBlank() && consumerSecret.isNotBlank()
}

/** Temporary OAuth 1.0a request token returned by Flickr's `request_token` endpoint. */
data class FlickrRequestToken(
    val token: String,
    val tokenSecret: String,
    val authorizeUrl: String,
)

/** Linked Flickr account credentials returned by Flickr's `access_token` endpoint. */
data class FlickrOAuthToken(
    val accessToken: String,
    val accessTokenSecret: String,
    val username: String,
    val fullName: String? = null,
    val userNsid: String? = null,
)

/** Flickr photo safety level matching `safety_level` upload parameter (`1` = Safe, `2` = Moderate, `3` = Restricted). */
enum class FlickrSafetyLevel(val apiValue: String) {
    SAFE("1"),
    MODERATE("2"),
    RESTRICTED("3"),
    ;

    companion object {
        fun fromApiValue(raw: String?): FlickrSafetyLevel = when (raw?.trim()) {
            MODERATE.apiValue -> MODERATE
            RESTRICTED.apiValue -> RESTRICTED
            else -> SAFE
        }
    }
}

/** Optional Second Life location metadata used to format SLURLs and Firestorm-compatible machine tags. */
data class FlickrLocationMetadata(
    val regionName: String? = null,
    val parcelName: String? = null,
    val x: Int? = null,
    val y: Int? = null,
    val z: Int? = null,
    val slurl: String? = null,
)

/** Metadata and image parameters for uploading a snapshot to Flickr. */
data class FlickrUploadRequest(
    val title: String = "",
    val description: String = "",
    val tags: String = "",
    val safetyLevel: FlickrSafetyLevel = FlickrSafetyLevel.SAFE,
    val includeLocation: Boolean = true,
    val location: FlickrLocationMetadata? = null,
    val mimeType: String = "image/jpeg",
    val fileName: String = "snapshot.jpg",
)

/** Successful Flickr photo upload response. */
data class FlickrUploadResult(
    val photoId: String,
    val photoUrl: String,
)

/** Thrown when Flickr rejects credentials with HTTP 401 or API error code 98 (invalid/revoked auth token). */
class FlickrUnauthorizedException(message: String) : IOException(message)

/** Thrown when Flickr returns a non-success HTTP status or XML error payload. */
class FlickrApiException(
    val statusCode: Int,
    val flickrErrorCode: Int? = null,
    message: String,
) : IOException(message)

/**
 * Pure-JVM Flickr OAuth 1.0a (HMAC-SHA1) and multipart photo upload client matching
 * Firestorm's `llfloaterflickr.cpp` / `exoflickr.cpp` workflow.
 *
 * Enforces strict HTTPS + [EndpointPolicy.PUBLIC_ONLY] on every Flickr URL and uses
 * [Http.requestNoRedirect] on authenticated hops so OAuth headers are never leaked across redirects.
 * Tokens and secrets are never included in exception messages.
 */
object FlickrSnapshotClient {
    const val REQUEST_TOKEN_URL: String = "https://www.flickr.com/services/oauth/request_token"
    const val AUTHORIZE_URL: String = "https://www.flickr.com/services/oauth/authorize"
    const val ACCESS_TOKEN_URL: String = "https://www.flickr.com/services/oauth/access_token"
    const val UPLOAD_URL: String = "https://up.flickr.com/services/upload/"
    const val DEFAULT_CALLBACK_URI: String = "linkpoint://oauth/flickr"

    const val MAX_TITLE_LENGTH: Int = 255
    const val MAX_DESCRIPTION_LENGTH: Int = 4096
    const val MAX_TAGS_LENGTH: Int = 1024

    private const val MAX_RESPONSE_BYTES: Int = 256 * 1024
    private const val OAUTH_SIGNATURE_METHOD: String = "HMAC-SHA1"
    private const val OAUTH_VERSION: String = "1.0"
    private const val FLICKR_ERR_INVALID_AUTH_TOKEN: Int = 98

    private val HEX_DIGITS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9',
        'A', 'B', 'C', 'D', 'E', 'F',
    )
    private val secureRandom = SecureRandom()
    private val photoIdRegex = Regex("<photoid>\\s*([^<\\s]+)\\s*</photoid>", RegexOption.IGNORE_CASE)
    private val rspStatRegex = Regex("<rsp\\b[^>]*\\bstat=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val errCodeRegex = Regex("<err\\b[^>]*\\bcode=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val errMsgRegex = Regex("<err\\b[^>]*\\bmsg=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE)

    /** Strict HTTPS + [EndpointPolicy] validation matching [WebProfileSnapshotClient.validateStrictHttpsUrl]. */
    fun validateStrictHttpsUrl(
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

    /** RFC 5849 Section 3.6 / RFC 3986 percent-encoding (spaces encoded as `%20`, uppercase hex). */
    fun percentEncode(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            val isUnreserved = (v in 'A'.code..'Z'.code) ||
                (v in 'a'.code..'z'.code) ||
                (v in '0'.code..'9'.code) ||
                v == '-'.code || v == '.'.code || v == '_'.code || v == '~'.code
            if (isUnreserved) {
                sb.append(v.toChar())
            } else {
                sb.append('%')
                sb.append(HEX_DIGITS[v ushr 4])
                sb.append(HEX_DIGITS[v and 0x0F])
            }
        }
        return sb.toString()
    }

    /** Normalize base URL (scheme + authority + path, stripping query/fragment and default HTTPS port). */
    internal fun normalizeBaseUrl(rawUrl: String): String {
        val uri = URI(rawUrl.trim())
        val scheme = uri.scheme.lowercase()
        val host = uri.host.lowercase()
        val port = uri.port
        val includePort = port != -1 && !((scheme == "https" && port == 443) || (scheme == "http" && port == 80))
        val authority = if (includePort) "$host:$port" else host
        val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        return "$scheme://$authority$path"
    }

    /** Builds the RFC 5849 Section 3.4.1 signature base string. */
    fun buildSignatureBaseString(
        httpMethod: String,
        url: String,
        parameters: List<Pair<String, String>>,
    ): String {
        val normalizedUrl = normalizeBaseUrl(url)
        val encodedParams = parameters
            .map { (k, v) -> percentEncode(k) to percentEncode(v) }
            .sortedWith(compareBy<Pair<String, String>> { it.first }.thenBy { it.second })
            .joinToString("&") { (k, v) -> "$k=$v" }
        return "${httpMethod.uppercase()}&${percentEncode(normalizedUrl)}&${percentEncode(encodedParams)}"
    }

    /** Computes an RFC 5849 Section 3.4.2 HMAC-SHA1 signature encoded as Base64. */
    fun signHmacSha1(
        baseString: String,
        consumerSecret: String,
        tokenSecret: String = "",
    ): String {
        val keyString = "${percentEncode(consumerSecret)}&${percentEncode(tokenSecret)}"
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(keyString.toByteArray(Charsets.UTF_8), "HmacSHA1"))
        val digest = mac.doFinal(baseString.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(digest)
    }

    /** Builds an RFC 5849 `Authorization: OAuth ...` header from OAuth parameters and signature. */
    fun buildAuthorizationHeader(oauthParams: Map<String, String>): String {
        val joined = oauthParams.entries
            .sortedBy { it.key }
            .joinToString(", ") { (k, v) -> "${percentEncode(k)}=\"${percentEncode(v)}\"" }
        return "OAuth $joined"
    }

    internal fun generateNonce(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        val sb = StringBuilder(32)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_DIGITS[v ushr 4])
            sb.append(HEX_DIGITS[v and 0x0F])
        }
        return sb.toString()
    }

    /** Builds the HTTPS Flickr authorization URL to launch in the system browser. */
    fun buildAuthorizeUrl(
        requestToken: String,
        permissions: String = "write",
        authorizeBaseUrl: String = AUTHORIZE_URL,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
    ): String {
        require(requestToken.isNotBlank()) { "Flickr request token is blank" }
        val cleanBase = authorizeBaseUrl.trim().trimEnd('?')
        val _ = validateStrictHttpsUrl(cleanBase, "Flickr authorize", endpointPolicy)
        val fullUrl = "$cleanBase?oauth_token=${percentEncode(requestToken.trim())}&perms=${percentEncode(permissions)}"
        val _ = validateStrictHttpsUrl(fullUrl, "Flickr authorize", endpointPolicy)
        return fullUrl
    }

    /** Formats a Flickr photo permalink from [photoId] and optional [userNsid]. */
    fun buildPhotoUrl(photoId: String, userNsid: String? = null): String {
        val cleanId = photoId.trim()
        val cleanNsid = userNsid?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanNsid != null) {
            "https://www.flickr.com/photos/${percentEncode(cleanNsid)}/${percentEncode(cleanId)}/"
        } else {
            "https://www.flickr.com/photo.gne?id=${percentEncode(cleanId)}"
        }
    }

    /**
     * Builds the effective photo description, appending the canonical SLURL when
     * [includeLocation] is true and [location] supplies a non-blank SLURL.
     */
    fun formatEffectiveDescription(
        description: String,
        includeLocation: Boolean,
        location: FlickrLocationMetadata?,
    ): String {
        val cleanDescription = description.trim().take(MAX_DESCRIPTION_LENGTH)
        if (!includeLocation) return cleanDescription
        val slurl = location?.slurl?.trim()?.takeIf { it.isNotEmpty() } ?: return cleanDescription
        return if (cleanDescription.isEmpty()) {
            slurl
        } else if (cleanDescription.contains(slurl)) {
            cleanDescription
        } else {
            "$cleanDescription\n\n$slurl"
        }
    }

    /**
     * Builds Flickr's space-delimited tag string from user tags (comma- or space-separated)
     * plus Firestorm-compatible `secondlife:*` machine tags when [includeLocation] is enabled.
     */
    fun formatEffectiveTags(
        rawUserTags: String,
        includeLocation: Boolean,
        location: FlickrLocationMetadata?,
    ): String {
        val tokens = LinkedHashSet<String>()
        parseUserTags(rawUserTags).forEach { tag ->
            tokens.add(formatFlickrTagToken(tag))
        }
        if (includeLocation && location != null) {
            val region = sanitizeMachineTagValue(location.regionName)
            if (region != null) {
                tokens.add(formatMachineTag("region", region))
            }
            val parcel = sanitizeMachineTagValue(location.parcelName)
            if (parcel != null) {
                tokens.add(formatMachineTag("parcel", parcel))
            }
            location.x?.let { tokens.add("secondlife:x=$it") }
            location.y?.let { tokens.add("secondlife:y=$it") }
            location.z?.let { tokens.add("secondlife:z=$it") }
        }
        return tokens.joinToString(" ").take(MAX_TAGS_LENGTH)
    }

    private fun parseUserTags(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val hasCommas = ',' in trimmed
        if (hasCommas) {
            return trimmed.split(',')
                .map { it.trim().replace("\"", "") }
                .filter { it.isNotEmpty() }
        }
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in trimmed) {
            when {
                ch == '"' -> {
                    inQuotes = !inQuotes
                }

                ch.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.setLength(0)
                    }
                }

                else -> {
                    current.append(ch)
                }
            }
        }
        if (current.isNotEmpty()) {
            result.add(current.toString())
        }
        return result
    }

    private fun formatFlickrTagToken(tag: String): String {
        val clean = tag.replace("\r", " ").replace("\n", " ").replace("\"", "").trim()
        return if (clean.any { it.isWhitespace() }) "\"$clean\"" else clean
    }

    private fun sanitizeMachineTagValue(raw: String?): String? = raw
        ?.replace("\r", " ")
        ?.replace("\n", " ")
        ?.replace("\"", "")
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    private fun formatMachineTag(predicate: String, value: String): String = if (value.any { it.isWhitespace() }) {
        "\"secondlife:$predicate=$value\""
    } else {
        "secondlife:$predicate=$value"
    }

    internal fun buildUploadFormFields(request: FlickrUploadRequest): LinkedHashMap<String, String> {
        val fields = LinkedHashMap<String, String>()
        val cleanTitle = request.title.trim().take(MAX_TITLE_LENGTH)
        if (cleanTitle.isNotEmpty()) {
            fields["title"] = cleanTitle
        }
        val effectiveDescription = formatEffectiveDescription(
            description = request.description,
            includeLocation = request.includeLocation,
            location = request.location,
        )
        if (effectiveDescription.isNotEmpty()) {
            fields["description"] = effectiveDescription
        }
        val effectiveTags = formatEffectiveTags(
            rawUserTags = request.tags,
            includeLocation = request.includeLocation,
            location = request.location,
        )
        if (effectiveTags.isNotEmpty()) {
            fields["tags"] = effectiveTags
        }
        fields["safety_level"] = request.safetyLevel.apiValue
        return fields
    }

    internal fun buildMultipartBody(
        boundary: String,
        formFields: Map<String, String>,
        photoBytes: ByteArray,
        fileName: String = "snapshot.jpg",
        mimeType: String = "image/jpeg",
    ): ByteArray {
        val out = ByteArrayOutputStream(photoBytes.size + 1024)
        for ((rawKey, value) in formFields) {
            val safeKey = rawKey.replace("\r", "").replace("\n", "").replace("\"", "")
            out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
            out.write("Content-Disposition: form-data; name=\"$safeKey\"\r\n\r\n".toByteArray(Charsets.UTF_8))
            out.write(value.toByteArray(Charsets.UTF_8))
            out.write("\r\n".toByteArray(Charsets.UTF_8))
        }
        val safeFileName = fileName.replace("\r", "").replace("\n", "").replace("\"", "")
        val safeMimeType = mimeType.replace("\r", "").replace("\n", "")
        out.write("--$boundary\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Disposition: form-data; name=\"photo\"; filename=\"$safeFileName\"\r\n".toByteArray(Charsets.UTF_8))
        out.write("Content-Type: $safeMimeType\r\n\r\n".toByteArray(Charsets.UTF_8))
        out.write(photoBytes)
        out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    internal fun parseFormEncodedBody(body: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (pair in body.trim().split('&')) {
            if (pair.isBlank()) continue
            val eqIndex = pair.indexOf('=')
            if (eqIndex <= 0) continue
            val key = decodeFormComponent(pair.substring(0, eqIndex))
            val value = decodeFormComponent(pair.substring(eqIndex + 1))
            result[key] = value
        }
        return result
    }

    private fun decodeFormComponent(raw: String): String = try {
        URLDecoder.decode(raw, Charsets.UTF_8.name())
    } catch (_: Exception) {
        raw
    }

    internal fun parseUploadXmlResponse(
        xmlText: String,
        userNsid: String? = null,
    ): FlickrUploadResult {
        val stat = rspStatRegex.find(xmlText)?.groupValues?.getOrNull(1)?.lowercase()
        if (stat == "fail") {
            val code = errCodeRegex.find(xmlText)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val msg = errMsgRegex.find(xmlText)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                .ifEmpty { "Flickr rejected the upload" }
            if (code == FLICKR_ERR_INVALID_AUTH_TOKEN) {
                throw FlickrUnauthorizedException("Flickr authorization expired or revoked")
            }
            throw FlickrApiException(
                statusCode = 200,
                flickrErrorCode = code,
                message = if (code != null) "Flickr upload failed (code $code): $msg" else "Flickr upload failed: $msg",
            )
        }
        val photoId = photoIdRegex.find(xmlText)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (stat != "ok" || photoId.isEmpty()) {
            throw IOException("Malformed Flickr upload response")
        }
        return FlickrUploadResult(
            photoId = photoId,
            photoUrl = buildPhotoUrl(photoId = photoId, userNsid = userNsid),
        )
    }

    private fun signOAuthRequest(
        httpMethod: String,
        url: String,
        consumer: FlickrConsumerCredentials,
        tokenSecret: String,
        extraOAuthParams: Map<String, String>,
        bodyFormParams: Map<String, String> = emptyMap(),
        nonceProvider: () -> String = ::generateNonce,
        timestampProvider: () -> Long = { System.currentTimeMillis() / 1000L },
    ): String {
        val oauthParams = LinkedHashMap<String, String>()
        oauthParams["oauth_consumer_key"] = consumer.consumerKey.trim()
        oauthParams["oauth_nonce"] = nonceProvider()
        oauthParams["oauth_signature_method"] = OAUTH_SIGNATURE_METHOD
        oauthParams["oauth_timestamp"] = timestampProvider().toString()
        oauthParams["oauth_version"] = OAUTH_VERSION
        oauthParams.putAll(extraOAuthParams)

        val allSigningParams = ArrayList<Pair<String, String>>(oauthParams.size + bodyFormParams.size)
        oauthParams.forEach { (k, v) -> allSigningParams.add(k to v) }
        bodyFormParams.forEach { (k, v) -> allSigningParams.add(k to v) }

        val baseString = buildSignatureBaseString(httpMethod, url, allSigningParams)
        oauthParams["oauth_signature"] = signHmacSha1(
            baseString = baseString,
            consumerSecret = consumer.consumerSecret.trim(),
            tokenSecret = tokenSecret,
        )
        return buildAuthorizationHeader(oauthParams)
    }

    /** Step 1 of Flickr OAuth 1.0a: obtain a temporary request token and authorization URL. */
    suspend fun requestToken(
        http: Http,
        consumer: FlickrConsumerCredentials,
        callbackUri: String = DEFAULT_CALLBACK_URI,
        requestTokenUrl: String = REQUEST_TOKEN_URL,
        authorizeBaseUrl: String = AUTHORIZE_URL,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        nonceProvider: () -> String = ::generateNonce,
        timestampProvider: () -> Long = { System.currentTimeMillis() / 1000L },
    ): FlickrRequestToken {
        require(consumer.isConfigured) { "Flickr API consumer credentials are not configured" }
        val _ = validateStrictHttpsUrl(requestTokenUrl, "Flickr request_token", endpointPolicy)
        val authHeader = signOAuthRequest(
            httpMethod = "POST",
            url = requestTokenUrl,
            consumer = consumer,
            tokenSecret = "",
            extraOAuthParams = mapOf("oauth_callback" to callbackUri),
            nonceProvider = nonceProvider,
            timestampProvider = timestampProvider,
        )
        val resp = http.requestNoRedirect(
            method = "POST",
            url = requestTokenUrl,
            body = ByteArray(0),
            contentType = "application/x-www-form-urlencoded",
            headers = mapOf(
                "Authorization" to authHeader,
                "Accept" to "text/plain",
            ),
            timeoutMs = 30_000,
            maxResponseBytes = MAX_RESPONSE_BYTES,
        )
        if (resp.status == 401) {
            throw FlickrUnauthorizedException("Flickr rejected OAuth consumer credentials (HTTP 401)")
        }
        if (!resp.ok) {
            throw FlickrApiException(
                statusCode = resp.status,
                message = "Flickr request_token failed (HTTP ${resp.status})",
            )
        }
        val parsed = parseFormEncodedBody(resp.text)
        val token = parsed["oauth_token"]?.trim().orEmpty()
        val tokenSecret = parsed["oauth_token_secret"]?.trim().orEmpty()
        if (token.isEmpty() || tokenSecret.isEmpty()) {
            throw IOException("Flickr request_token response is missing token credentials")
        }
        val authorizeUrl = buildAuthorizeUrl(
            requestToken = token,
            authorizeBaseUrl = authorizeBaseUrl,
            endpointPolicy = endpointPolicy,
        )
        return FlickrRequestToken(
            token = token,
            tokenSecret = tokenSecret,
            authorizeUrl = authorizeUrl,
        )
    }

    /** Step 3 of Flickr OAuth 1.0a: exchange request token + verifier for an access token. */
    suspend fun exchangeAccessToken(
        http: Http,
        consumer: FlickrConsumerCredentials,
        requestToken: String,
        requestTokenSecret: String,
        verifier: String,
        accessTokenUrl: String = ACCESS_TOKEN_URL,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        nonceProvider: () -> String = ::generateNonce,
        timestampProvider: () -> Long = { System.currentTimeMillis() / 1000L },
    ): FlickrOAuthToken {
        require(consumer.isConfigured) { "Flickr API consumer credentials are not configured" }
        val cleanToken = requestToken.trim()
        val cleanSecret = requestTokenSecret.trim()
        val cleanVerifier = verifier.trim()
        require(cleanToken.isNotEmpty() && cleanSecret.isNotEmpty()) { "Missing Flickr request token" }
        require(cleanVerifier.isNotEmpty()) { "Missing Flickr OAuth verifier code" }
        val _ = validateStrictHttpsUrl(accessTokenUrl, "Flickr access_token", endpointPolicy)

        val authHeader = signOAuthRequest(
            httpMethod = "POST",
            url = accessTokenUrl,
            consumer = consumer,
            tokenSecret = cleanSecret,
            extraOAuthParams = mapOf(
                "oauth_token" to cleanToken,
                "oauth_verifier" to cleanVerifier,
            ),
            nonceProvider = nonceProvider,
            timestampProvider = timestampProvider,
        )
        val resp = http.requestNoRedirect(
            method = "POST",
            url = accessTokenUrl,
            body = ByteArray(0),
            contentType = "application/x-www-form-urlencoded",
            headers = mapOf(
                "Authorization" to authHeader,
                "Accept" to "text/plain",
            ),
            timeoutMs = 30_000,
            maxResponseBytes = MAX_RESPONSE_BYTES,
        )
        if (resp.status == 401) {
            throw FlickrUnauthorizedException("Flickr rejected the verification code (HTTP 401)")
        }
        if (!resp.ok) {
            throw FlickrApiException(
                statusCode = resp.status,
                message = "Flickr access_token failed (HTTP ${resp.status})",
            )
        }
        val parsed = parseFormEncodedBody(resp.text)
        val accessToken = parsed["oauth_token"]?.trim().orEmpty()
        val accessTokenSecret = parsed["oauth_token_secret"]?.trim().orEmpty()
        if (accessToken.isEmpty() || accessTokenSecret.isEmpty()) {
            throw IOException("Flickr access_token response is missing access credentials")
        }
        val username = parsed["username"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: parsed["fullname"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: parsed["user_nsid"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Flickr"
        return FlickrOAuthToken(
            accessToken = accessToken,
            accessTokenSecret = accessTokenSecret,
            username = username,
            fullName = parsed["fullname"]?.trim()?.takeIf { it.isNotEmpty() },
            userNsid = parsed["user_nsid"]?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    /** Uploads an encoded snapshot image to Flickr via OAuth 1.0a signed multipart/form-data POST. */
    suspend fun uploadPhoto(
        http: Http,
        consumer: FlickrConsumerCredentials,
        token: FlickrOAuthToken,
        photoBytes: ByteArray,
        request: FlickrUploadRequest,
        uploadUrl: String = UPLOAD_URL,
        endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
        nonceProvider: () -> String = ::generateNonce,
        timestampProvider: () -> Long = { System.currentTimeMillis() / 1000L },
    ): FlickrUploadResult {
        require(consumer.isConfigured) { "Flickr API consumer credentials are not configured" }
        require(token.accessToken.isNotBlank() && token.accessTokenSecret.isNotBlank()) { "Flickr account is not linked" }
        require(photoBytes.isNotEmpty()) { "Encoded snapshot image is empty" }
        val _ = validateStrictHttpsUrl(uploadUrl, "Flickr upload", endpointPolicy)

        val formFields = buildUploadFormFields(request)
        val authHeader = signOAuthRequest(
            httpMethod = "POST",
            url = uploadUrl,
            consumer = consumer,
            tokenSecret = token.accessTokenSecret.trim(),
            extraOAuthParams = mapOf("oauth_token" to token.accessToken.trim()),
            bodyFormParams = formFields,
            nonceProvider = nonceProvider,
            timestampProvider = timestampProvider,
        )
        val boundary = "----LinkpointFlickr${generateNonce()}"
        val multipartBody = buildMultipartBody(
            boundary = boundary,
            formFields = formFields,
            photoBytes = photoBytes,
            fileName = request.fileName,
            mimeType = request.mimeType,
        )
        val resp = http.requestNoRedirect(
            method = "POST",
            url = uploadUrl,
            body = multipartBody,
            contentType = "multipart/form-data; boundary=$boundary",
            headers = mapOf(
                "Authorization" to authHeader,
                "Accept" to "application/xml",
            ),
            timeoutMs = 60_000,
            maxResponseBytes = MAX_RESPONSE_BYTES,
        )
        if (resp.status == 401) {
            throw FlickrUnauthorizedException("Flickr authorization expired or revoked (HTTP 401)")
        }
        if (!resp.ok) {
            throw FlickrApiException(
                statusCode = resp.status,
                message = "Flickr upload failed (HTTP ${resp.status})",
            )
        }
        return parseUploadXmlResponse(resp.text, userNsid = token.userNsid)
    }
}
