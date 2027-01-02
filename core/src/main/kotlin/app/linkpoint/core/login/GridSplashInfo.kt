package app.linkpoint.core.login

import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import java.net.URI

/** Re-exported from [app.linkpoint.core.tools.SlurlDestination] for backwards compatibility. */
typealias SlurlDestination = app.linkpoint.core.tools.SlurlDestination

/** Re-exported from [app.linkpoint.core.tools.SlurlParser] for backwards compatibility. */
typealias SlurlParser = app.linkpoint.core.tools.SlurlParser

/** High-level health state derived from a [GridLiveInfo] probe result. */
enum class GridHealthStatus {
    /** Grid info or status endpoint responded cleanly with no active degradation. */
    ONLINE,

    /** Status API reported minor/major/critical degradation or active incidents. */
    DEGRADED,

    /** Probe failed, timed out, returned an HTTP error, or violated transport policy. */
    UNREACHABLE,

    /** Custom or local development grid with no remote health endpoint configured. */
    LOCAL,
}

/** Result of probing a single grid's reachability, status, and round-trip latency. */
data class GridHealthProbeResult(
    val gridKey: String,
    val gridLabel: String,
    val status: GridHealthStatus,
    val latencyMs: Long?,
    val info: GridLiveInfo,
    val probedAtMs: Long,
)

/**
 * Short-lived in-memory cache (default 60 seconds) for [GridHealthProbeResult] entries.
 * Entries are invalidated automatically when a grid's endpoint or transport security flags change.
 */
class GridHealthProbeCache(
    private val ttlMs: Long = GridInfoClient.DEFAULT_HEALTH_CACHE_TTL_MS,
) {
    private data class CachedEntry(
        val configFingerprint: String,
        val result: GridHealthProbeResult,
    )

    private val entries = LinkedHashMap<String, CachedEntry>()

    @Synchronized
    fun getFresh(grid: Grid, nowMs: Long = System.currentTimeMillis()): GridHealthProbeResult? {
        val key = normalizedKey(grid.key)
        val cached = entries[key] ?: return null
        if (cached.configFingerprint != configFingerprint(grid)) {
            val _ = entries.remove(key)
            return null
        }
        if (nowMs - cached.result.probedAtMs >= ttlMs) {
            val _ = entries.remove(key)
            return null
        }
        return cached.result
    }

    @Synchronized
    fun put(grid: Grid, result: GridHealthProbeResult) {
        entries[normalizedKey(grid.key)] = CachedEntry(
            configFingerprint = configFingerprint(grid),
            result = result,
        )
    }

    @Synchronized
    fun putAll(grids: Iterable<Grid>, results: Map<String, GridHealthProbeResult>) {
        for (grid in grids) {
            val result = results[grid.key] ?: results[normalizedKey(grid.key)] ?: continue
            put(grid, result)
        }
    }

    @Synchronized
    fun invalidate(gridKey: String) {
        val _ = entries.remove(normalizedKey(gridKey))
    }

    @Synchronized
    fun invalidateAll() {
        entries.clear()
    }

    private fun normalizedKey(key: String): String = key.trim().lowercase()

    private fun configFingerprint(grid: Grid): String = listOf(
        grid.gridInfoUrl.trim(),
        grid.statusApiUrl.trim(),
        grid.loginUrl.trim(),
        grid.allowCleartextCaps.toString(),
        grid.allowInsecureTls.toString(),
        grid.tlsFingerprintSha256.orEmpty().trim(),
    ).joinToString("|")
}

/** Who authored [GridLiveInfo.statusDescription]; viewer-authored text is localized in `:app`. */
enum class GridLiveStatusKind {
    /** Description came from the grid/status server verbatim; display as-is. */
    SERVER,

    /** No live endpoints configured: "Custom / local development grid". */
    CUSTOM_LOCAL,

    /** OpenSim `get_grid_info` answered: "OpenSim Grid Info reachable". */
    OPENSIM_REACHABLE,

    /** Status API answered without a description: "Status received". */
    STATUS_RECEIVED,
}

/** Typed [GridLiveInfo.error] for viewer-authored failures; raw English stays in `error`. */
sealed interface GridLiveErrorKind {
    data class InfoHttp(val statusCode: Int) : GridLiveErrorKind
    data class StatusHttp(val statusCode: Int) : GridLiveErrorKind
    data object InfoUnreachable : GridLiveErrorKind
    data object StatusUnreachable : GridLiveErrorKind
}

/** Live metadata fetched from a grid's OpenSim `get_grid_info` XML or Second Life Status API. */
data class GridLiveInfo(
    val gridName: String,
    val statusIndicator: String = "",
    val statusDescription: String = "",
    val welcomeUrl: String = "",
    val economyUrl: String = "",
    val helpUrl: String = "",
    val registerUrl: String = "",
    val passwordUrl: String = "",
    val activeIncidents: List<String> = emptyList(),
    val error: String? = null,
    val statusKind: GridLiveStatusKind = GridLiveStatusKind.SERVER,
    val errorKind: GridLiveErrorKind? = null,
    val latencyMs: Long? = null,
)

/**
 * Fetches live grid status and OpenSim `get_grid_info` metadata over HTTP without inventing fake values.
 */
object GridInfoClient {
    private const val MAX_GRID_METADATA_BYTES: Int = 1 * 1024 * 1024
    const val DEFAULT_SINGLE_PROBE_TIMEOUT_MS: Int = 12_000
    const val DEFAULT_BATCH_PROBE_TIMEOUT_MS: Int = 6_000
    const val DEFAULT_MAX_CONCURRENT_PROBES: Int = 4
    const val DEFAULT_HEALTH_CACHE_TTL_MS: Long = 60_000L

    /**
     * Returns true for Second Life / Linden Lab grids (`AGNI`, `ADITI`, or any grid whose
     * `loginUrl` targets a trusted Linden Lab host), where cleartext HTTP and unverified TLS
     * are never allowed.
     */
    fun isSecondLifeGrid(grid: Grid): Boolean {
        val key = grid.key.trim().lowercase()
        if (key == Grid.AGNI.key || key == Grid.ADITI.key) return true
        val rawUrl = grid.loginUrl.trim()
        if (rawUrl.isEmpty()) return false
        val host = runCatching { URI(rawUrl).host }.getOrNull()
            ?: if ("://" !in rawUrl) {
                runCatching { URI("https://$rawUrl") }.getOrNull()?.takeIf { it.userInfo == null }?.host
            } else {
                null
            }
        return EndpointPolicy.isTrustedGridHost(host)
    }

    /** Effective cleartext allowance for a grid probe; always `false` for Second Life (`AGNI`/`ADITI`). */
    fun effectiveAllowCleartext(grid: Grid): Boolean = !isSecondLifeGrid(grid) && grid.allowCleartextCaps

    /** Derives a coarse [GridHealthStatus] from a fetched [GridLiveInfo]. */
    fun classifyHealth(info: GridLiveInfo): GridHealthStatus {
        if (!info.error.isNullOrBlank() || info.errorKind != null) {
            return GridHealthStatus.UNREACHABLE
        }
        if (info.statusKind == GridLiveStatusKind.CUSTOM_LOCAL) {
            return GridHealthStatus.LOCAL
        }
        val indicator = info.statusIndicator.trim().lowercase()
        if (indicator in setOf("minor", "major", "critical", "degraded") || info.activeIncidents.isNotEmpty()) {
            return GridHealthStatus.DEGRADED
        }
        return GridHealthStatus.ONLINE
    }

    suspend fun fetchLiveInfo(
        http: Http,
        grid: Grid,
        timeoutMs: Int = DEFAULT_SINGLE_PROBE_TIMEOUT_MS,
        monoNanos: () -> Long = System::nanoTime,
    ): GridLiveInfo {
        val allowCleartext = effectiveAllowCleartext(grid)
        if (grid.gridInfoUrl.isNotBlank()) {
            val startNanos = monoNanos()
            return try {
                val validatedUrl = EndpointPolicy.requireHttpsOrLoopback(
                    grid.gridInfoUrl,
                    allowCleartext = allowCleartext,
                ).toASCIIString()
                val r = withTimeout(timeoutMs.toLong().coerceAtLeast(1L)) {
                    http.get(
                        validatedUrl,
                        mapOf("Accept" to "application/xml, text/xml"),
                        timeoutMs,
                        maxResponseBytes = MAX_GRID_METADATA_BYTES,
                    )
                }
                val elapsedMs = ((monoNanos() - startNanos) / 1_000_000L).coerceAtLeast(0L)
                if (!r.ok) {
                    GridLiveInfo(
                        gridName = grid.label,
                        error = "Grid info returned HTTP ${r.status}",
                        errorKind = GridLiveErrorKind.InfoHttp(r.status),
                    )
                } else {
                    parseOpenSimGridInfo(
                        r.text,
                        grid.label,
                        allowCleartext = allowCleartext,
                    ).copy(latencyMs = elapsedMs)
                }
            } catch (_: TimeoutCancellationException) {
                GridLiveInfo(
                    gridName = grid.label,
                    error = "Grid info timed out after $timeoutMs ms",
                    errorKind = GridLiveErrorKind.InfoUnreachable,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                GridLiveInfo(
                    gridName = grid.label,
                    error = e.message ?: "Unable to reach grid info",
                    errorKind = if (e.message.isNullOrBlank()) GridLiveErrorKind.InfoUnreachable else null,
                )
            }
        }
        if (grid.statusApiUrl.isNotBlank()) {
            val startNanos = monoNanos()
            return try {
                val validatedUrl = EndpointPolicy.requireHttpsOrLoopback(
                    grid.statusApiUrl,
                    allowCleartext = allowCleartext,
                ).toASCIIString()
                val r = withTimeout(timeoutMs.toLong().coerceAtLeast(1L)) {
                    http.get(
                        validatedUrl,
                        mapOf("Accept" to "application/json"),
                        timeoutMs,
                        maxResponseBytes = MAX_GRID_METADATA_BYTES,
                    )
                }
                val elapsedMs = ((monoNanos() - startNanos) / 1_000_000L).coerceAtLeast(0L)
                if (!r.ok) {
                    GridLiveInfo(
                        gridName = grid.label,
                        error = "Grid status returned HTTP ${r.status}",
                        errorKind = GridLiveErrorKind.StatusHttp(r.status),
                    )
                } else {
                    parseStatusPageSummary(r.text, grid.label).copy(latencyMs = elapsedMs)
                }
            } catch (_: TimeoutCancellationException) {
                GridLiveInfo(
                    gridName = grid.label,
                    error = "Grid status timed out after $timeoutMs ms",
                    errorKind = GridLiveErrorKind.StatusUnreachable,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                GridLiveInfo(
                    gridName = grid.label,
                    error = e.message ?: "Unable to reach grid status",
                    errorKind = if (e.message.isNullOrBlank()) GridLiveErrorKind.StatusUnreachable else null,
                )
            }
        }
        return GridLiveInfo(
            gridName = grid.label,
            statusDescription = "Custom / local development grid",
            statusKind = GridLiveStatusKind.CUSTOM_LOCAL,
        )
    }

    /** Probes a single [grid] with a bounded timeout and returns a structured [GridHealthProbeResult]. */
    suspend fun probeGrid(
        http: Http,
        grid: Grid,
        timeoutMs: Int = DEFAULT_BATCH_PROBE_TIMEOUT_MS,
        clockMs: () -> Long = System::currentTimeMillis,
        monoNanos: () -> Long = System::nanoTime,
    ): GridHealthProbeResult {
        val info = fetchLiveInfo(
            http = http,
            grid = grid,
            timeoutMs = timeoutMs,
            monoNanos = monoNanos,
        )
        val status = classifyHealth(info)
        return GridHealthProbeResult(
            gridKey = grid.key,
            gridLabel = grid.label,
            status = status,
            latencyMs = if (status == GridHealthStatus.ONLINE || status == GridHealthStatus.DEGRADED) info.latencyMs else null,
            info = info,
            probedAtMs = clockMs(),
        )
    }

    /**
     * Concurrently probes all online [grids] with a strict concurrency bound ([maxConcurrency],
     * default 4) and per-grid timeout ([timeoutMs], default 6 seconds).
     *
     * Offline [DestinationKind.LINKPOINT_WORLD] entries are skipped. Each grid receives its own
     * [Http] instance via [httpForGrid] so per-grid transport security flags (`allowCleartextCaps`,
     * `allowInsecureTls`, `tlsFingerprintSha256`) stay strictly isolated per grid.
     */
    suspend fun probeBatch(
        grids: List<Grid>,
        httpForGrid: (Grid) -> Http,
        cache: GridHealthProbeCache? = null,
        forceRefresh: Boolean = false,
        maxConcurrency: Int = DEFAULT_MAX_CONCURRENT_PROBES,
        timeoutMs: Int = DEFAULT_BATCH_PROBE_TIMEOUT_MS,
        clockMs: () -> Long = System::currentTimeMillis,
        monoNanos: () -> Long = System::nanoTime,
    ): Map<String, GridHealthProbeResult> {
        val onlineGrids = LinkedHashMap<String, Grid>()
        for (grid in grids) {
            if (grid.kind == DestinationKind.LINKPOINT_WORLD) continue
            val normalizedKey = grid.key.trim().lowercase()
            if (normalizedKey.isNotEmpty() && !onlineGrids.containsKey(normalizedKey)) {
                onlineGrids[normalizedKey] = grid
            }
        }
        if (onlineGrids.isEmpty()) return emptyMap()

        val now = clockMs()
        val semaphore = Semaphore(permits = maxConcurrency.coerceAtLeast(1))
        val results = coroutineScope {
            onlineGrids.values.map { grid ->
                async {
                    if (!forceRefresh && cache != null) {
                        cache.getFresh(grid, nowMs = now)?.let { cached ->
                            return@async grid.key to cached
                        }
                    }
                    val probed = semaphore.withPermit {
                        probeGrid(
                            http = httpForGrid(grid),
                            grid = grid,
                            timeoutMs = timeoutMs,
                            clockMs = clockMs,
                            monoNanos = monoNanos,
                        )
                    }
                    cache?.put(grid, probed)
                    grid.key to probed
                }
            }.awaitAll()
        }
        val ordered = LinkedHashMap<String, GridHealthProbeResult>(results.size)
        for ((key, result) in results) {
            ordered[key] = result
        }
        return ordered
    }

    /** Parse standard OpenSim `get_grid_info` XML response. */
    fun parseOpenSimGridInfo(
        xml: String,
        fallbackName: String,
        allowCleartext: Boolean = false,
    ): GridLiveInfo {
        fun tag(name: String): String {
            val regex = Regex("<$name[^>]*>(.*?)</$name>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            return regex.find(xml)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }
        val gridName = tag("gridname").ifBlank { tag("gridnick").ifBlank { fallbackName } }
        return GridLiveInfo(
            gridName = gridName,
            statusIndicator = "online",
            statusDescription = "OpenSim Grid Info reachable",
            statusKind = GridLiveStatusKind.OPENSIM_REACHABLE,
            welcomeUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(tag("welcome"), allowCleartext = allowCleartext),
            economyUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(tag("economy"), allowCleartext = allowCleartext),
            helpUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(tag("help"), allowCleartext = allowCleartext),
            registerUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(tag("register"), allowCleartext = allowCleartext),
            passwordUrl = LoginClient.sanitizeOptionalHttpsOrLoopbackUrl(tag("password"), allowCleartext = allowCleartext),
        )
    }

    /** Parse Statuspage v2 `/api/v2/summary.json` (used by Second Life Grid Status). */
    fun parseStatusPageSummary(json: String, fallbackName: String): GridLiveInfo {
        val statusBlock = Regex("\"status\"\\s*:\\s*\\{([^}]*)\\}").find(json)?.groupValues?.getOrNull(1).orEmpty()
        val indicator = Regex("\"indicator\"\\s*:\\s*\"([^\"]*)\"").find(statusBlock)?.groupValues?.getOrNull(1).orEmpty()
        val description = Regex("\"description\"\\s*:\\s*\"([^\"]*)\"").find(statusBlock)?.groupValues?.getOrNull(1).orEmpty()
        val incidentsSection = Regex("\"incidents\"\\s*:\\s*\\[(.*?)\\](,\\s*\"scheduled_maintenances\"|\\s*\\})", RegexOption.DOT_MATCHES_ALL)
            .find(json)?.groupValues?.getOrNull(1).orEmpty()
        val incidents = Regex("\"name\"\\s*:\\s*\"([^\"]+)\"")
            .findAll(incidentsSection)
            .map { it.groupValues[1] }
            .distinct()
            .take(5)
            .toList()
        return GridLiveInfo(
            gridName = fallbackName,
            statusIndicator = indicator.ifBlank { "unknown" },
            statusDescription = description.ifBlank { "Status received" },
            statusKind = if (description.isBlank()) {
                GridLiveStatusKind.STATUS_RECEIVED
            } else {
                GridLiveStatusKind.SERVER
            },
            activeIncidents = incidents,
        )
    }
}
