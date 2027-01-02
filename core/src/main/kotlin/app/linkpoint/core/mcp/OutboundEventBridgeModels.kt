package app.linkpoint.core.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Allowlisted Android package target for explicit outbound automation broadcasts. */
data class OutboundPackageTarget(
    val packageName: String,
    val label: String = "",
    val signWithHmac: Boolean = true,
) {
    fun sanitized(): OutboundPackageTarget? {
        val cleanPkg = packageName.trim().take(128)
        if (!isValidAndroidPackageName(cleanPkg)) return null
        val cleanLabel = label.trim().take(64).ifBlank { defaultLabelForPackage(cleanPkg) }
        return copy(
            packageName = cleanPkg,
            label = cleanLabel,
        )
    }

    companion object {
        const val TASKER_PACKAGE: String = "net.dinglisch.android.taskerm"
        const val MACRODROID_PACKAGE: String = "com.arlosoft.macrodroid"
        const val AUTOMATE_PACKAGE: String = "com.llamalab.automate"

        private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")

        fun isValidAndroidPackageName(raw: String): Boolean = PACKAGE_REGEX.matches(raw.trim())

        fun defaultLabelForPackage(packageName: String): String = when (packageName.trim()) {
            TASKER_PACKAGE -> "Tasker"
            MACRODROID_PACKAGE -> "MacroDroid"
            AUTOMATE_PACKAGE -> "Automate"
            else -> packageName.trim().substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}

/** Authentication mechanism for outbound webhook HTTP requests. */
enum class OutboundWebhookAuthMode {
    NONE,
    HMAC_SHA256,
    BEARER_TOKEN,
}

/** Saved webhook destination metadata (secrets are stored exclusively in Keystore-backed prefs). */
data class OutboundWebhookEndpoint(
    val id: String,
    val label: String,
    val url: String,
    val allowPrivateHttp: Boolean = false,
    val authMode: OutboundWebhookAuthMode = OutboundWebhookAuthMode.HMAC_SHA256,
    val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) {
    fun sanitized(): OutboundWebhookEndpoint? {
        val cleanId = id.trim().take(64)
        val cleanUrl = url.trim().take(512)
        if (cleanId.isEmpty() || cleanUrl.isEmpty()) return null
        val cleanLabel = label.trim().take(64).ifBlank {
            runCatching { URI(cleanUrl).host.orEmpty() }.getOrDefault("").ifBlank { "Webhook" }
        }
        return copy(
            id = cleanId,
            label = cleanLabel,
            url = cleanUrl,
            timeoutMs = timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS),
        )
    }

    val isPrivateHttp: Boolean
        get() = url.trim().lowercase(Locale.ROOT).startsWith("http://")

    companion object {
        const val MIN_TIMEOUT_MS: Long = 500L
        const val DEFAULT_TIMEOUT_MS: Long = 3_000L
        const val MAX_TIMEOUT_MS: Long = 5_000L
    }
}

/** Complete configuration snapshot for the Outbound Event Bridge (disabled by default). */
data class OutboundBridgeConfig(
    val enabled: Boolean = false,
    val allowlistedPackages: List<OutboundPackageTarget> = emptyList(),
    val webhookEndpoints: List<OutboundWebhookEndpoint> = emptyList(),
)

/**
 * Sanitized, non-PII world/device context included in outbound events when opted in.
 *
 * Explicitly excludes private chat text, avatar UUIDs, friend names/UUIDs, and account credentials.
 */
data class OutboundEventContext(
    val regionName: String? = null,
    val parcelName: String? = null,
    val regionMaturity: String? = null,
    val nearbyAvatarCount: Int? = null,
    val batteryPercent: Int? = null,
    val isCharging: Boolean? = null,
    val networkTransport: String? = null,
) {
    fun toJsonObject(): JsonObject = buildJsonObject {
        regionName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("regionName", it.take(96)) }
        parcelName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("parcelName", it.take(96)) }
        regionMaturity?.trim()?.takeIf { it.isNotEmpty() }?.let { put("regionMaturity", it.take(32)) }
        nearbyAvatarCount?.let { put("nearbyAvatarCount", it.coerceAtLeast(0)) }
        batteryPercent?.let { put("batteryPercent", it.coerceIn(0, 100)) }
        isCharging?.let { put("isCharging", it) }
        networkTransport?.trim()?.takeIf { it.isNotEmpty() }?.let { put("networkTransport", it.take(32)) }
    }

    companion object {
        /** Builds a strictly sanitized [OutboundEventContext] from an [AutomationContextSnapshot]. */
        fun fromSnapshot(snapshot: AutomationContextSnapshot): OutboundEventContext = OutboundEventContext(
            regionName = snapshot.regionName?.trim()?.take(96)?.takeIf { it.isNotEmpty() },
            parcelName = snapshot.parcelName?.trim()?.take(96)?.takeIf { it.isNotEmpty() },
            regionMaturity = snapshot.regionMaturity.name,
            nearbyAvatarCount = snapshot.nearbyAvatarCount.coerceAtLeast(0),
            batteryPercent = snapshot.batteryPercent?.coerceIn(0, 100),
            isCharging = snapshot.isCharging,
            networkTransport = snapshot.networkTransport.name,
        )
    }
}

/** Structured outbound automation event payload shared by explicit broadcasts and webhooks. */
data class OutboundEventPayload(
    val eventId: String,
    val eventName: String,
    val triggerType: String,
    val ruleId: String? = null,
    val ruleName: String? = null,
    val routineId: String? = null,
    val routineName: String? = null,
    val timestampMs: Long,
    val isTest: Boolean = false,
    val context: OutboundEventContext? = null,
) {
    fun toJsonObject(): JsonObject = buildJsonObject {
        put("schemaVersion", SCHEMA_VERSION)
        put("source", "linkpoint")
        put("eventId", eventId.trim().take(64))
        put("eventName", eventName.trim().take(96))
        put("triggerType", triggerType.trim().take(64))
        ruleId?.trim()?.takeIf { it.isNotEmpty() }?.let { put("ruleId", it.take(64)) }
        ruleName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("ruleName", it.take(64)) }
        routineId?.trim()?.takeIf { it.isNotEmpty() }?.let { put("routineId", it.take(64)) }
        routineName?.trim()?.takeIf { it.isNotEmpty() }?.let { put("routineName", it.take(64)) }
        put("timestampMs", timestampMs)
        put("isTest", isTest)
        if (context != null) {
            put("context", context.toJsonObject())
        }
    }

    fun toJsonString(): String = toJsonObject().toString()

    companion object {
        const val SCHEMA_VERSION: Int = 1
        const val TRIGGER_MANUAL_ROUTINE: String = "MANUAL_ROUTINE"
        const val TRIGGER_TEST_EVENT: String = "TEST_EVENT"
        const val TEST_EVENT_NAME: String = "linkpoint_test_event"
    }
}

/** Metadata passed from [AutomationRuleEngine] / [QuickRoutineRunner] to outbound step dispatchers. */
data class OutboundStepExecutionContext(
    val ruleId: String? = null,
    val ruleName: String? = null,
    val triggerType: String = OutboundEventPayload.TRIGGER_MANUAL_ROUTINE,
    val routineId: String,
    val routineName: String,
    val snapshot: AutomationContextSnapshot? = null,
)

/** Delivery channel for [OutboundDeliveryResult]. */
enum class OutboundDeliveryChannel {
    BROADCAST,
    WEBHOOK,
}

/** Outcome classification for an outbound broadcast or webhook dispatch attempt. */
enum class OutboundDeliveryStatus {
    DELIVERED,
    FAILED,
    BLOCKED_KILL_SWITCH,
    BLOCKED_DISABLED,
    BLOCKED_POLICY,
}

/** Immutable audit/UI record of a single outbound broadcast or webhook attempt. */
data class OutboundDeliveryResult(
    val id: String,
    val timestampMs: Long,
    val channel: OutboundDeliveryChannel,
    val targetLabel: String,
    val eventName: String,
    val status: OutboundDeliveryStatus,
    val httpStatusCode: Int? = null,
    val latencyMs: Long? = null,
    val detail: String = "",
    val isTest: Boolean = false,
) {
    val isSuccess: Boolean
        get() = status == OutboundDeliveryStatus.DELIVERED
}

/** Pure-JVM HMAC-SHA256 signer for outbound broadcasts and webhooks. */
object OutboundHmacSigner {
    private const val ALGORITHM = "HmacSHA256"
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    fun signPayload(payload: String, secret: String): String {
        require(secret.isNotEmpty()) { "HMAC secret must not be empty" }
        val mac = Mac.getInstance(ALGORITHM)
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), ALGORITHM))
        val digest = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
        return toLowerHex(digest)
    }

    fun formatSignatureHeader(signatureHex: String): String = "sha256=$signatureHex"

    fun verifySignature(payload: String, secret: String, expectedHex: String): Boolean {
        if (secret.isEmpty() || expectedHex.isEmpty()) return false
        val actual = signPayload(payload, secret).toByteArray(Charsets.UTF_8)
        val expected = expectedHex.trim().removePrefix("sha256=").lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun toLowerHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }
}

/** Validation result returned by [OutboundWebhookUrlValidator]. */
sealed interface OutboundUrlValidationResult {
    data class Valid(
        val normalizedUrl: String,
        val scheme: String,
        val host: String,
        val isPrivateOrLoopback: Boolean,
    ) : OutboundUrlValidationResult

    data class Invalid(val reason: String) : OutboundUrlValidationResult
}

/**
 * Pure-JVM SSRF and transport validator for outbound webhook URLs.
 *
 * Security invariants:
 * - Only `https://` and (when explicitly opted in via `allowPrivateHttp`) `http://` are accepted.
 * - Cleartext `http://` is permitted ONLY for loopback (`localhost`, `127.0.0.0/8`, `::1`),
 *   RFC1918 private LAN (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`), IPv6 ULA (`fc00::/7`),
 *   or `.local` mDNS hostnames (which must still resolve to a private/loopback IP at connect time).
 * - Link-local / cloud metadata ranges (`169.254.0.0/16`, `fe80::/10`, `0.0.0.0/8`, `::/128`,
 *   multicast, and `metadata.google.internal`) are ALWAYS blocked regardless of scheme.
 * - Embedded URL credentials (`user:pass@host`) are always rejected.
 */
object OutboundWebhookUrlValidator {
    private val BLOCKED_HOSTNAMES = setOf(
        "metadata",
        "metadata.google.internal",
        "metadata.goog",
        "instance-data",
    )

    fun validateUrl(
        rawUrl: String,
        allowPrivateHttp: Boolean,
    ): OutboundUrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return OutboundUrlValidationResult.Invalid("Webhook URL is required.")
        }
        if (trimmed.length > 512) {
            return OutboundUrlValidationResult.Invalid("Webhook URL is too long.")
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return OutboundUrlValidationResult.Invalid("Malformed webhook URL.")
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        if (scheme != "https" && scheme != "http") {
            return OutboundUrlValidationResult.Invalid("Only https:// (or opted-in local http://) URLs are allowed.")
        }
        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return OutboundUrlValidationResult.Invalid("Credentials in webhook URLs are not permitted.")
        }
        val rawHost = uri.host?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (rawHost.isEmpty()) {
            return OutboundUrlValidationResult.Invalid("Webhook URL must include a host.")
        }
        val host = rawHost.removePrefix("[").removeSuffix("]")
        if (host in BLOCKED_HOSTNAMES || host.endsWith(".internal")) {
            return OutboundUrlValidationResult.Invalid("Metadata or internal host '$host' is blocked.")
        }

        val literalIp = parseIpLiteralOrNull(host)
        if (literalIp != null) {
            val ipCheck = validateResolvedAddress(literalIp, scheme, allowPrivateHttp)
            if (ipCheck is OutboundUrlValidationResult.Invalid) return ipCheck
            return OutboundUrlValidationResult.Valid(
                normalizedUrl = trimmed,
                scheme = scheme,
                host = host,
                isPrivateOrLoopback = isPrivateOrLoopbackAddress(literalIp),
            )
        }

        val isLocalHostname = host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")
        if (scheme == "http") {
            if (!allowPrivateHttp) {
                return OutboundUrlValidationResult.Invalid(
                    "Cleartext http:// requires enabling Private LAN HTTP for loopback or RFC1918 hosts.",
                )
            }
            if (!isLocalHostname) {
                return OutboundUrlValidationResult.Invalid(
                    "Cleartext http:// is allowed only for loopback, RFC1918 private LAN IPs, or .local hosts.",
                )
            }
        }

        return OutboundUrlValidationResult.Valid(
            normalizedUrl = trimmed,
            scheme = scheme,
            host = host,
            isPrivateOrLoopback = isLocalHostname,
        )
    }

    /**
     * Validates a resolved [InetAddress] right before establishing a socket connection to prevent
     * DNS-rebinding attacks against cloud metadata or public cleartext hosts.
     */
    fun validateResolvedAddress(
        address: InetAddress,
        scheme: String,
        allowPrivateHttp: Boolean,
    ): OutboundUrlValidationResult {
        val normalizedScheme = scheme.lowercase(Locale.ROOT)
        if (isAlwaysBlockedAddress(address)) {
            return OutboundUrlValidationResult.Invalid(
                "Blocked link-local, metadata, unspecified, or multicast IP address (${address.hostAddress}).",
            )
        }
        val isPrivateOrLoopback = isPrivateOrLoopbackAddress(address)
        if (normalizedScheme == "http") {
            if (!allowPrivateHttp) {
                return OutboundUrlValidationResult.Invalid(
                    "Cleartext http:// requires enabling Private LAN HTTP.",
                )
            }
            if (!isPrivateOrLoopback) {
                return OutboundUrlValidationResult.Invalid(
                    "Cleartext http:// is blocked for public IP address (${address.hostAddress}).",
                )
            }
        }
        return OutboundUrlValidationResult.Valid(
            normalizedUrl = "",
            scheme = normalizedScheme,
            host = address.hostAddress.orEmpty(),
            isPrivateOrLoopback = isPrivateOrLoopback,
        )
    }

    fun isAlwaysBlockedAddress(address: InetAddress): Boolean {
        val v4 = extractIpv4Bytes(address)
        if (v4 != null) {
            val b0 = v4[0].toInt() and 0xFF
            val b1 = v4[1].toInt() and 0xFF
            // 0.0.0.0/8 (unspecified / "this network")
            if (b0 == 0) return true
            // 169.254.0.0/16 (link-local & cloud metadata 169.254.169.254)
            if (b0 == 169 && b1 == 254) return true
            // 100.64.0.0/10 (CGNAT / Alibaba metadata 100.100.100.200)
            if (b0 == 100 && (b1 and 0xC0) == 64) return true
            // 224.0.0.0/4 multicast & 240.0.0.0/4 reserved/broadcast
            if (b0 >= 224) return true
            return false
        }
        if (address is Inet6Address) {
            val bytes = address.address
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // ::/128 unspecified
            if (address.isAnyLocalAddress) return true
            // fe80::/10 link-local
            if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
            // ff00::/8 multicast
            if (b0 == 0xFF) return true
            return false
        }
        return address.isAnyLocalAddress || address.isLinkLocalAddress || address.isMulticastAddress
    }

    fun isPrivateOrLoopbackAddress(address: InetAddress): Boolean {
        val v4 = extractIpv4Bytes(address)
        if (v4 != null) {
            val b0 = v4[0].toInt() and 0xFF
            val b1 = v4[1].toInt() and 0xFF
            // 127.0.0.0/8 loopback
            if (b0 == 127) return true
            // 10.0.0.0/8 RFC1918
            if (b0 == 10) return true
            // 172.16.0.0/12 RFC1918
            if (b0 == 172 && b1 in 16..31) return true
            // 192.168.0.0/16 RFC1918
            if (b0 == 192 && b1 == 168) return true
            return false
        }
        if (address is Inet6Address) {
            if (address.isLoopbackAddress) return true
            val b0 = address.address[0].toInt() and 0xFF
            // fc00::/7 Unique Local Address (ULA)
            if ((b0 and 0xFE) == 0xFC) return true
        }
        return false
    }

    private fun extractIpv4Bytes(address: InetAddress): ByteArray? = when (address) {
        is Inet4Address -> address.address

        is Inet6Address -> {
            val bytes = address.address
            // Check IPv4-mapped IPv6 (::ffff:a.b.c.d)
            val isMapped = bytes.size == 16 &&
                (0 until 10).all { bytes[it] == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() &&
                bytes[11] == 0xFF.toByte()
            if (isMapped) bytes.copyOfRange(12, 16) else null
        }

        else -> null
    }

    private fun parseIpLiteralOrNull(host: String): InetAddress? {
        val ipv4Parts = host.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { it.isNotEmpty() && it.all(Char::isDigit) }) {
            val octets = ipv4Parts.map { it.toIntOrNull() ?: return null }
            if (octets.any { it !in 0..255 }) return null
            val bytes = ByteArray(4) { idx -> octets[idx].toByte() }
            return runCatching { InetAddress.getByAddress(bytes) }.getOrNull()
        }
        if (':' in host) {
            val clean = host.substringBefore('%')
            return runCatching { InetAddress.getByName(clean) }.getOrNull()
        }
        return null
    }
}

/** Versioned JSON serializer/deserializer for Outbound Event Bridge targets and webhook endpoints. */
object OutboundBridgeStorageCodec {
    const val SCHEMA_VERSION: Int = 1
    const val MAX_PACKAGES: Int = 16
    const val MAX_WEBHOOKS: Int = 16

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    fun encodePackages(packages: List<OutboundPackageTarget>): String {
        val sanitized = packages
            .mapNotNull { it.sanitized() }
            .distinctBy { it.packageName }
            .take(MAX_PACKAGES)
        return buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put(
                "packages",
                buildJsonArray {
                    for (pkg in sanitized) {
                        add(
                            buildJsonObject {
                                put("packageName", pkg.packageName)
                                put("label", pkg.label)
                                put("signWithHmac", pkg.signWithHmac)
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun decodePackages(raw: String?): List<OutboundPackageTarget> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val version = root["schemaVersion"]?.jsonPrimitive?.intOrNull ?: return emptyList()
            if (version != SCHEMA_VERSION) return emptyList()
            val array = root["packages"]?.jsonArray ?: return emptyList()
            array.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val pkg = obj["packageName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val label = obj["label"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val signWithHmac = obj["signWithHmac"]?.jsonPrimitive?.booleanOrNull ?: true
                OutboundPackageTarget(
                    packageName = pkg,
                    label = label,
                    signWithHmac = signWithHmac,
                ).sanitized()
            }.distinctBy { it.packageName }.take(MAX_PACKAGES)
        }.getOrDefault(emptyList())
    }

    fun encodeWebhooks(endpoints: List<OutboundWebhookEndpoint>): String {
        val sanitized = endpoints
            .mapNotNull { it.sanitized() }
            .distinctBy { it.id }
            .take(MAX_WEBHOOKS)
        return buildJsonObject {
            put("schemaVersion", SCHEMA_VERSION)
            put(
                "webhooks",
                buildJsonArray {
                    for (ep in sanitized) {
                        add(
                            buildJsonObject {
                                put("id", ep.id)
                                put("label", ep.label)
                                put("url", ep.url)
                                put("allowPrivateHttp", ep.allowPrivateHttp)
                                put("authMode", ep.authMode.name)
                                put("timeoutMs", ep.timeoutMs)
                            },
                        )
                    }
                },
            )
        }.toString()
    }

    fun decodeWebhooks(raw: String?): List<OutboundWebhookEndpoint> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = json.parseToJsonElement(raw).jsonObject
            val version = root["schemaVersion"]?.jsonPrimitive?.intOrNull ?: return emptyList()
            if (version != SCHEMA_VERSION) return emptyList()
            val array = root["webhooks"] as? JsonArray ?: return emptyList()
            array.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val label = obj["label"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val url = obj["url"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val allowPrivateHttp = obj["allowPrivateHttp"]?.jsonPrimitive?.booleanOrNull ?: false
                val authModeRaw = obj["authMode"]?.jsonPrimitive?.contentOrNull
                val authMode = authModeRaw?.let {
                    runCatching { OutboundWebhookAuthMode.valueOf(it) }.getOrNull()
                } ?: OutboundWebhookAuthMode.HMAC_SHA256
                val timeoutMs = obj["timeoutMs"]?.jsonPrimitive?.longOrNull
                    ?: OutboundWebhookEndpoint.DEFAULT_TIMEOUT_MS
                OutboundWebhookEndpoint(
                    id = id,
                    label = label,
                    url = url,
                    allowPrivateHttp = allowPrivateHttp,
                    authMode = authMode,
                    timeoutMs = timeoutMs,
                ).sanitized()
            }.distinctBy { it.id }.take(MAX_WEBHOOKS)
        }.getOrDefault(emptyList())
    }
}
