package app.linkpoint.core.net

import java.util.Locale

/**
 * Canonical registry of official Linden Lab / Second Life domain suffixes.
 *
 * Shared by [EndpointPolicy.isTrustedGridHost], [GridPlatform.detect], and the Android
 * `network_security_config.xml` parity test so Kotlin security checks and platform
 * cleartext-denial rules cannot drift out of sync.
 */
object TrustedGridDomains {
    /**
     * Official Linden Lab domain suffixes (lowercase, no leading dot).
     * Kept in alphabetical order to match `network_security_config.xml`.
     */
    val DOMAINS: Set<String> = linkedSetOf(
        "lindenlab.com",
        "secondlife.com",
        "secondlife.io",
        "secondlifegrid.net",
    )

    /**
     * Returns true only when [rawHost] is an exact match or strict subdomain of a domain in
     * [DOMAINS]. Leading/trailing whitespace, IPv6 brackets, and trailing DNS root dots are
     * normalized using [Locale.US] before comparison. Suffix-spoofed hosts such as
     * `evilsecondlife.io` or `simhost.agni.secondlife.io.evil.example` never match.
     */
    fun isTrustedHost(rawHost: String?): Boolean {
        val host = rawHost
            ?.trim()
            ?.lowercase(Locale.US)
            ?.removeSurrounding("[", "]")
            ?.trimEnd('.')
            ?: return false
        if (host.isEmpty() || host.startsWith('.') || ".." in host) return false
        return DOMAINS.any { domain ->
            host == domain || host.endsWith(".$domain")
        }
    }
}
