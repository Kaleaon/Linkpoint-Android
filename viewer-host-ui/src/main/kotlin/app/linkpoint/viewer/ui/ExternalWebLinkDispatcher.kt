package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.PreferredBrowserBehavior
import kotlinx.coroutines.CancellationException
import java.net.URI
import java.util.Locale

/**
 * Resolved launch target for a validated `http` or `https` link.
 */
enum class WebLinkLaunchMode {
    IN_APP_CUSTOM_TAB,
    EXTERNAL_BROWSER,
}

/**
 * Centralized dispatcher for user-triggered external `http`/`https` links across viewer UI
 * surfaces. Honors the user's [PreferredBrowserBehavior] preference, launching an in-app Custom
 * Tab when requested and falling back cleanly to a standard external `ACTION_VIEW` intent when
 * Custom Tabs cannot be started.
 */
object ExternalWebLinkDispatcher {
    const val CUSTOM_TABS_EXTRA_SESSION: String = "android.support.customtabs.extra.SESSION"

    private val SECOND_LIFE_DOMAINS: Set<String> = setOf(
        "secondlife.com",
        "lindenlab.com",
        "secondlifegrid.net",
        "slurl.com",
    )

    private val GRID_HOST_SUBDOMAIN_PREFIXES: List<String> = listOf(
        "login.",
        "grid.",
        "hg.",
    )

    /** Returns true only for `http` or `https` URIs with a non-blank host. */
    fun isAllowedWebScheme(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        return (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    }

    /** Extracts a normalized lowercase hostname from [rawUrl], or null if invalid or blank. */
    fun extractHost(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parsed = runCatching { URI.create(trimmed) }.getOrNull() ?: return null
        return normalizeHost(parsed.host)
    }

    /** Extracts the primary hostname for [grid] (preferring `loginUrl`, falling back to `splashUrl`). */
    fun extractGridHost(grid: Grid?): String? {
        if (grid == null) return null
        return extractHost(grid.loginUrl) ?: extractHost(grid.splashUrl)
    }

    /**
     * Returns true if [uriHost] belongs to an official Second Life / Linden Lab domain or matches
     * [activeGridHost] (exact host, subdomain, or base domain when [activeGridHost] uses a common
     * `login.`/`grid.`/`hg.` prefix).
     */
    fun isSecondLifeOrGridHost(
        uriHost: String?,
        activeGridHost: String? = null,
    ): Boolean {
        val normalizedHost = normalizeHost(uriHost) ?: return false
        if (SECOND_LIFE_DOMAINS.any { domain -> matchesDomainOrSubdomain(normalizedHost, domain) }) {
            return true
        }
        val normalizedGridHost = normalizeHost(activeGridHost) ?: return false
        if (matchesDomainOrSubdomain(normalizedHost, normalizedGridHost)) {
            return true
        }
        val baseGridDomain = stripKnownGridPrefix(normalizedGridHost)
        return baseGridDomain != null && matchesDomainOrSubdomain(normalizedHost, baseGridDomain)
    }

    /** Resolves whether [uriHost] should launch in an in-app Custom Tab or the external browser. */
    fun resolveLaunchMode(
        behavior: PreferredBrowserBehavior,
        uriHost: String?,
        activeGridHost: String? = null,
    ): WebLinkLaunchMode = when (behavior) {
        PreferredBrowserBehavior.IN_APP_ALL -> WebLinkLaunchMode.IN_APP_CUSTOM_TAB

        PreferredBrowserBehavior.IN_APP_SECOND_LIFE_ONLY -> {
            if (isSecondLifeOrGridHost(uriHost, activeGridHost)) {
                WebLinkLaunchMode.IN_APP_CUSTOM_TAB
            } else {
                WebLinkLaunchMode.EXTERNAL_BROWSER
            }
        }

        PreferredBrowserBehavior.SYSTEM_BROWSER -> WebLinkLaunchMode.EXTERNAL_BROWSER
    }

    /** Builds an `ACTION_VIEW` intent configured with the Custom Tabs session extra. */
    fun buildCustomTabIntent(uri: Uri): Intent = Intent(Intent.ACTION_VIEW, uri).apply {
        putExtras(Bundle().apply { putBinder(CUSTOM_TABS_EXTRA_SESSION, null) })
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Builds a standard external browser `ACTION_VIEW` intent. */
    fun buildExternalBrowserIntent(uri: Uri): Intent = Intent(Intent.ACTION_VIEW, uri)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Launches [uri] according to [behavior] and [activeGridHost]. Falls back to a standard
     * external `ACTION_VIEW` intent if a Custom Tab launch fails.
     */
    fun openUri(
        context: Context,
        uri: Uri,
        behavior: PreferredBrowserBehavior,
        activeGridHost: String? = null,
        startActivity: (Intent) -> Unit = { intent -> context.startActivity(intent) },
    ): Result<Unit> {
        if (!isAllowedWebScheme(uri)) {
            return Result.failure(IllegalArgumentException("Unsupported web URI scheme: ${uri.scheme}"))
        }
        return when (resolveLaunchMode(behavior, uri.host, activeGridHost)) {
            WebLinkLaunchMode.IN_APP_CUSTOM_TAB -> {
                val customTabResult = launchIntentSafely(buildCustomTabIntent(uri), startActivity)
                if (customTabResult.isSuccess) {
                    customTabResult
                } else {
                    launchIntentSafely(buildExternalBrowserIntent(uri), startActivity)
                }
            }

            WebLinkLaunchMode.EXTERNAL_BROWSER -> {
                launchIntentSafely(buildExternalBrowserIntent(uri), startActivity)
            }
        }
    }

    /** Launches [uri] using the active [host]'s browser preference and grid host. */
    fun openUri(
        context: Context,
        uri: Uri,
        host: ViewerHost,
    ): Result<Unit> = openUri(
        context = context,
        uri = uri,
        behavior = host.preferredBrowserBehavior.value,
        activeGridHost = extractGridHost(host.activeGrid.value),
    )

    /** Validates [rawUrl] as an `http`/`https` URI and launches it using [behavior] and [activeGridHost]. */
    fun openUrl(
        context: Context,
        rawUrl: String,
        behavior: PreferredBrowserBehavior,
        activeGridHost: String? = null,
        startActivity: (Intent) -> Unit = { intent -> context.startActivity(intent) },
    ): Result<Unit> {
        val uri = parseSafeHttpUri(rawUrl)
            ?: return Result.failure(IllegalArgumentException("Unsupported web URL"))
        return openUri(
            context = context,
            uri = uri,
            behavior = behavior,
            activeGridHost = activeGridHost,
            startActivity = startActivity,
        )
    }

    /** Validates [rawUrl] as an `http`/`https` URI and launches it using [host]'s browser preference. */
    fun openUrl(
        context: Context,
        rawUrl: String,
        host: ViewerHost,
    ): Result<Unit> = openUrl(
        context = context,
        rawUrl = rawUrl,
        behavior = host.preferredBrowserBehavior.value,
        activeGridHost = extractGridHost(host.activeGrid.value),
    )

    private fun launchIntentSafely(
        intent: Intent,
        startActivity: (Intent) -> Unit,
    ): Result<Unit> = try {
        startActivity(intent)
        Result.success(Unit)
    } catch (err: CancellationException) {
        throw err
    } catch (err: Throwable) {
        Result.failure(err)
    }

    private fun normalizeHost(raw: String?): String? = raw
        ?.trim()
        ?.lowercase(Locale.ROOT)
        ?.trimEnd('.')
        ?.takeIf { it.isNotEmpty() }

    private fun matchesDomainOrSubdomain(host: String, domain: String): Boolean = host == domain || host.endsWith(".$domain")

    private fun stripKnownGridPrefix(gridHost: String): String? {
        for (prefix in GRID_HOST_SUBDOMAIN_PREFIXES) {
            if (gridHost.startsWith(prefix)) {
                val remainder = gridHost.removePrefix(prefix)
                if (remainder.contains('.')) {
                    return remainder
                }
            }
        }
        return null
    }
}
