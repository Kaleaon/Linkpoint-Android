package app.linkpoint.core.net

/** Authentication mode for a SOCKS5 proxy server (RFC 1928 / RFC 1929). */
enum class Socks5AuthMode(val storageKey: String) {
    NONE("none"),
    USERNAME_PASSWORD("username_password"),
    ;

    companion object {
        fun fromKey(raw: String?): Socks5AuthMode = when (raw?.trim()?.lowercase()) {
            USERNAME_PASSWORD.storageKey -> USERNAME_PASSWORD
            else -> NONE
        }
    }
}

/** Routing mode for login, capability RPCs, EventQueueGet, and CDN asset HTTP traffic. */
enum class OtherHttpProxyMode(val storageKey: String) {
    DIRECT("direct"),
    USE_HTTP_PROXY("http"),
    USE_SOCKS5_PROXY("socks5"),
    ;

    companion object {
        fun fromKey(raw: String?): OtherHttpProxyMode = when (raw?.trim()?.lowercase()) {
            USE_HTTP_PROXY.storageKey -> USE_HTTP_PROXY
            USE_SOCKS5_PROXY.storageKey -> USE_SOCKS5_PROXY
            else -> DIRECT
        }
    }
}

/** Validated HTTP proxy endpoint. */
data class HttpProxyEndpoint(
    val host: String,
    val port: Int,
    val username: String = "",
    val password: String = "",
) {
    val hasCredentials: Boolean
        get() = username.isNotEmpty() || password.isNotEmpty()

    override fun toString(): String = "HttpProxyEndpoint(host='$host', port=$port, hasCredentials=$hasCredentials)"
}

/** Validated SOCKS5 proxy endpoint with optional RFC 1929 credentials. */
data class Socks5ProxyEndpoint(
    val host: String,
    val port: Int,
    val authMode: Socks5AuthMode = Socks5AuthMode.NONE,
    val username: String = "",
    val password: String = "",
) {
    val usesPasswordAuth: Boolean
        get() = authMode == Socks5AuthMode.USERNAME_PASSWORD

    override fun toString(): String = "Socks5ProxyEndpoint(host='$host', port=$port, authMode=$authMode, username='$username', hasPassword=${password.isNotEmpty()})"
}

/** Validation error codes for proxy configuration forms and runtime checks. */
enum class ProxyValidationError {
    HTTP_HOST_EMPTY,
    HTTP_HOST_INVALID,
    HTTP_PORT_INVALID,
    SOCKS5_HOST_EMPTY,
    SOCKS5_HOST_INVALID,
    SOCKS5_PORT_INVALID,
    SOCKS5_USERNAME_EMPTY,
    SOCKS5_CREDENTIALS_TOO_LONG,
    OTHER_HTTP_REQUIRES_HTTP_PROXY,
    OTHER_HTTP_REQUIRES_SOCKS5_PROXY,
}

/** Result of validating a [ProxyConfig]. */
sealed class ProxyValidationResult {
    data object Valid : ProxyValidationResult()

    data class Invalid(
        val error: ProxyValidationError,
        val message: String,
        val invalidHost: String? = null,
    ) : ProxyValidationResult()
}

/**
 * Full user-configured HTTP and SOCKS5 proxy settings matching Official Second Life Viewer
 * and Firestorm parity (`BrowserProxy*`, `Socks5Proxy*`, `Socks5Auth`, and `OtherHTTP`).
 */
data class ProxyConfig(
    val httpEnabled: Boolean = false,
    val httpHost: String = "",
    val httpPort: Int = DEFAULT_HTTP_PORT,
    val httpUsername: String = "",
    val httpPassword: String = "",
    val socks5Enabled: Boolean = false,
    val socks5Host: String = "",
    val socks5Port: Int = DEFAULT_SOCKS5_PORT,
    val socks5AuthMode: Socks5AuthMode = Socks5AuthMode.NONE,
    val socks5Username: String = "",
    val socks5Password: String = "",
    val otherHttpMode: OtherHttpProxyMode = OtherHttpProxyMode.DIRECT,
) {
    /** True when any proxy path (HTTP or SOCKS5 UDP) is enabled. */
    val isAnyProxyEnabled: Boolean
        get() = httpEnabled || socks5Enabled

    /** Active HTTP proxy endpoint for HTTP/HTTPS traffic when selected and valid, or `null`. */
    fun activeHttpProxyForOtherTraffic(): HttpProxyEndpoint? {
        if (!httpEnabled || otherHttpMode != OtherHttpProxyMode.USE_HTTP_PROXY) return null
        val trimmedHost = normalizeHost(httpHost)
        if (!isValidHostSyntax(trimmedHost) || httpPort !in MIN_PORT..MAX_PORT) return null
        return HttpProxyEndpoint(
            host = trimmedHost,
            port = httpPort,
            username = httpUsername,
            password = httpPassword,
        )
    }

    /** Active SOCKS5 proxy endpoint for HTTP/HTTPS traffic when selected and valid, or `null`. */
    fun activeSocks5ProxyForOtherTraffic(): Socks5ProxyEndpoint? {
        if (!socks5Enabled || otherHttpMode != OtherHttpProxyMode.USE_SOCKS5_PROXY) return null
        return buildValidSocks5Endpoint()
    }

    /** Active SOCKS5 proxy endpoint for simulator UDP `Circuit` relay when enabled and valid, or `null`. */
    fun activeSocks5UdpProxy(): Socks5ProxyEndpoint? {
        if (!socks5Enabled) return null
        return buildValidSocks5Endpoint()
    }

    private fun buildValidSocks5Endpoint(): Socks5ProxyEndpoint? {
        val trimmedHost = normalizeHost(socks5Host)
        if (!isValidHostSyntax(trimmedHost) || socks5Port !in MIN_PORT..MAX_PORT) return null
        if (socks5AuthMode == Socks5AuthMode.USERNAME_PASSWORD) {
            val userBytes = socks5Username.toByteArray(Charsets.UTF_8).size
            val passBytes = socks5Password.toByteArray(Charsets.UTF_8).size
            if (userBytes == 0 || userBytes > MAX_SOCKS5_CREDENTIAL_BYTES || passBytes > MAX_SOCKS5_CREDENTIAL_BYTES) {
                return null
            }
        }
        return Socks5ProxyEndpoint(
            host = trimmedHost,
            port = socks5Port,
            authMode = socks5AuthMode,
            username = if (socks5AuthMode == Socks5AuthMode.USERNAME_PASSWORD) socks5Username else "",
            password = if (socks5AuthMode == Socks5AuthMode.USERNAME_PASSWORD) socks5Password else "",
        )
    }

    /** Validates all enabled fields and cross-field routing selections. */
    fun validate(): ProxyValidationResult {
        if (socks5Enabled) {
            val host = normalizeHost(socks5Host)
            if (host.isEmpty()) {
                return ProxyValidationResult.Invalid(
                    ProxyValidationError.SOCKS5_HOST_EMPTY,
                    "Enter a SOCKS5 proxy host.",
                )
            }
            if (!isValidHostSyntax(host)) {
                return ProxyValidationResult.Invalid(
                    error = ProxyValidationError.SOCKS5_HOST_INVALID,
                    message = "SOCKS5 proxy host '$host' is not a valid hostname or IP address.",
                    invalidHost = host,
                )
            }
            if (socks5Port !in MIN_PORT..MAX_PORT) {
                return ProxyValidationResult.Invalid(
                    ProxyValidationError.SOCKS5_PORT_INVALID,
                    "SOCKS5 proxy port must be between $MIN_PORT and $MAX_PORT.",
                )
            }
            if (socks5AuthMode == Socks5AuthMode.USERNAME_PASSWORD) {
                val userBytes = socks5Username.toByteArray(Charsets.UTF_8).size
                val passBytes = socks5Password.toByteArray(Charsets.UTF_8).size
                if (userBytes == 0) {
                    return ProxyValidationResult.Invalid(
                        ProxyValidationError.SOCKS5_USERNAME_EMPTY,
                        "Enter a SOCKS5 username or switch authentication to None.",
                    )
                }
                if (userBytes > MAX_SOCKS5_CREDENTIAL_BYTES || passBytes > MAX_SOCKS5_CREDENTIAL_BYTES) {
                    return ProxyValidationResult.Invalid(
                        ProxyValidationError.SOCKS5_CREDENTIALS_TOO_LONG,
                        "SOCKS5 username and password must each be at most $MAX_SOCKS5_CREDENTIAL_BYTES UTF-8 bytes.",
                    )
                }
            }
        }

        if (httpEnabled) {
            val host = normalizeHost(httpHost)
            if (host.isEmpty()) {
                return ProxyValidationResult.Invalid(
                    ProxyValidationError.HTTP_HOST_EMPTY,
                    "Enter an HTTP proxy host.",
                )
            }
            if (!isValidHostSyntax(host)) {
                return ProxyValidationResult.Invalid(
                    error = ProxyValidationError.HTTP_HOST_INVALID,
                    message = "HTTP proxy host '$host' is not a valid hostname or IP address.",
                    invalidHost = host,
                )
            }
            if (httpPort !in MIN_PORT..MAX_PORT) {
                return ProxyValidationResult.Invalid(
                    ProxyValidationError.HTTP_PORT_INVALID,
                    "HTTP proxy port must be between $MIN_PORT and $MAX_PORT.",
                )
            }
        }

        if (otherHttpMode == OtherHttpProxyMode.USE_HTTP_PROXY && !httpEnabled) {
            return ProxyValidationResult.Invalid(
                ProxyValidationError.OTHER_HTTP_REQUIRES_HTTP_PROXY,
                "Enable HTTP Proxy to route other HTTP traffic through it.",
            )
        }
        if (otherHttpMode == OtherHttpProxyMode.USE_SOCKS5_PROXY && !socks5Enabled) {
            return ProxyValidationResult.Invalid(
                ProxyValidationError.OTHER_HTTP_REQUIRES_SOCKS5_PROXY,
                "Enable SOCKS5 UDP Proxy to route other HTTP traffic through SOCKS5.",
            )
        }

        return ProxyValidationResult.Valid
    }

    override fun toString(): String = "ProxyConfig(" +
        "httpEnabled=$httpEnabled, httpHost='$httpHost', httpPort=$httpPort, " +
        "socks5Enabled=$socks5Enabled, socks5Host='$socks5Host', socks5Port=$socks5Port, " +
        "socks5AuthMode=$socks5AuthMode, socks5Username='$socks5Username', " +
        "hasSocks5Password=${socks5Password.isNotEmpty()}, otherHttpMode=$otherHttpMode)"

    companion object {
        const val MIN_PORT: Int = 1
        const val MAX_PORT: Int = 65_535
        const val DEFAULT_HTTP_PORT: Int = 8080
        const val DEFAULT_SOCKS5_PORT: Int = 1080
        const val MAX_SOCKS5_CREDENTIAL_BYTES: Int = 255

        val DISABLED: ProxyConfig = ProxyConfig()

        fun normalizeHost(raw: String): String = raw.trim().removeSurrounding("[", "]")

        /**
         * Validates host syntax without performing DNS lookups: rejects empty strings,
         * whitespace, schemes (`://`), paths (`/`), userinfo (`@`), and malformed IPv6 literals.
         */
        fun isValidHostSyntax(rawHost: String): Boolean {
            val host = normalizeHost(rawHost)
            if (host.isEmpty() || host.length > 255) return false
            if (host.any { it.isWhitespace() || it == '/' || it == '@' || it == '?' || it == '#' || it == '\\' }) {
                return false
            }
            if (':' in host) {
                return EndpointPolicy.parseIpv6LiteralBytes(host) != null
            }
            if (host.startsWith('.') || host.endsWith('.') || ".." in host) return false
            val labels = host.split('.')
            return labels.all { label ->
                label.isNotEmpty() &&
                    label.length <= 63 &&
                    !label.startsWith('-') &&
                    !label.endsWith('-') &&
                    label.all { ch -> ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '-' }
            }
        }
    }
}
