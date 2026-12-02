package app.linkpoint.core.login

import app.linkpoint.core.net.Http
import java.net.URLDecoder

/** Parsed destination from a Second Life `secondlife://`, `maps.secondlife.com`, or OpenSim `hop://` SLurl. */
data class SlurlDestination(
    val region: String,
    val x: Int = 128,
    val y: Int = 128,
    val z: Int = 30,
) {
    /** Login `start` parameter format accepted by [LoginClient.normalizeStart]. */
    fun toStartLocationUri(): String = "uri:$region&$x&$y&$z"
    fun toDisplayLabel(): String = "$region ($x, $y, $z)"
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
    val activeIncidents: List<String> = emptyList(),
    val error: String? = null,
)

/**
 * Pure-Kotlin SLurl parser for intercepting destination links on the Grid Splash & Destinations page.
 */
object SlurlParser {
    fun parse(rawUrl: String): SlurlDestination? {
        val url = rawUrl.trim()
        if (url.isEmpty()) return null
        val remainder = when {
            url.startsWith("secondlife:///app/teleport/", ignoreCase = true) ->
                url.substring("secondlife:///app/teleport/".length)
            url.startsWith("secondlife://", ignoreCase = true) -> {
                val body = url.substring("secondlife://".length)
                if (body.startsWith("/app/", ignoreCase = true)) return null
                body
            }
            url.startsWith("hop://", ignoreCase = true) -> {
                val body = url.substring("hop://".length)
                val slash = body.indexOf('/')
                if (slash < 0 || slash + 1 >= body.length) return null
                body.substring(slash + 1)
            }
            url.contains("maps.secondlife.com/secondlife/", ignoreCase = true) -> {
                val marker = "maps.secondlife.com/secondlife/"
                val idx = url.indexOf(marker, ignoreCase = true)
                url.substring(idx + marker.length)
            }
            else -> return null
        }
        val clean = remainder.substringBefore('?').substringBefore('#').trim('/')
        if (clean.isEmpty()) return null
        val parts = clean.split('/')
        val region = runCatching { URLDecoder.decode(parts[0], "UTF-8") }.getOrDefault(parts[0]).trim()
        if (region.isEmpty() || region.length > 64) return null
        val x = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 255) ?: 128
        val y = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 255) ?: 128
        val z = parts.getOrNull(3)?.toIntOrNull()?.coerceIn(0, 4096) ?: 30
        return SlurlDestination(region, x, y, z)
    }
}

/**
 * Fetches live grid status and OpenSim `get_grid_info` metadata over HTTP without inventing fake values.
 */
object GridInfoClient {
    suspend fun fetchLiveInfo(http: Http, grid: Grid): GridLiveInfo {
        if (grid.gridInfoUrl.isNotBlank()) {
            return runCatching {
                val r = http.get(grid.gridInfoUrl, mapOf("Accept" to "application/xml, text/xml"), 12_000)
                if (!r.ok) {
                    GridLiveInfo(gridName = grid.label, error = "Grid info returned HTTP ${r.status}")
                } else {
                    parseOpenSimGridInfo(r.text, grid.label)
                }
            }.getOrElse { e ->
                GridLiveInfo(gridName = grid.label, error = e.message ?: "Unable to reach grid info")
            }
        }
        if (grid.statusApiUrl.isNotBlank()) {
            return runCatching {
                val r = http.get(grid.statusApiUrl, mapOf("Accept" to "application/json"), 12_000)
                if (!r.ok) {
                    GridLiveInfo(gridName = grid.label, error = "Grid status returned HTTP ${r.status}")
                } else {
                    parseStatusPageSummary(r.text, grid.label)
                }
            }.getOrElse { e ->
                GridLiveInfo(gridName = grid.label, error = e.message ?: "Unable to reach grid status")
            }
        }
        return GridLiveInfo(gridName = grid.label, statusDescription = "Custom / local development grid")
    }

    /** Parse standard OpenSim `get_grid_info` XML response. */
    fun parseOpenSimGridInfo(xml: String, fallbackName: String): GridLiveInfo {
        fun tag(name: String): String {
            val regex = Regex("<$name[^>]*>(.*?)</$name>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            return regex.find(xml)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        }
        val gridName = tag("gridname").ifBlank { tag("gridnick").ifBlank { fallbackName } }
        return GridLiveInfo(
            gridName = gridName,
            statusIndicator = "online",
            statusDescription = "OpenSim Grid Info reachable",
            welcomeUrl = tag("welcome"),
            economyUrl = tag("economy"),
            helpUrl = tag("help"),
            registerUrl = tag("register"),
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
            activeIncidents = incidents,
        )
    }
}
