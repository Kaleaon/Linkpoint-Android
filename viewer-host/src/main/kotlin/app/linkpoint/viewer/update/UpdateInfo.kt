package app.linkpoint.viewer.update

import app.linkpoint.core.net.EndpointPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Trusted HTTPS hosts allowed for GitHub release asset downloads. */
val ALLOWED_UPDATE_DOWNLOAD_HOSTS: Set<String> = setOf(
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "uploads.github.com",
)

private val SAFE_ASSET_NAME_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")

/**
 * True when [name] is a plain, single-segment filename with no path separators,
 * traversal segments (`..`), NUL bytes, leading dots, or unexpected characters.
 */
fun isSafeAssetName(name: String): Boolean {
    if (name.isEmpty() || name.length > 128) return false
    if (name.startsWith(".")) return false
    if ('/' in name || '\\' in name || '\u0000' in name) return false
    if (".." in name) return false
    return SAFE_ASSET_NAME_REGEX.matches(name)
}

/** True when [name] passes [isSafeAssetName] and ends with `.apk` (case-insensitive). */
fun isSafeApkAssetName(name: String): Boolean = isSafeAssetName(name) && name.endsWith(".apk", ignoreCase = true)

/**
 * True when [rawUrl] is a well-formed `https` URL (or `http(s)` when [requireHttps] is false)
 * without userinfo whose host is in [allowedHosts].
 */
fun isAllowedUpdateDownloadUrl(
    rawUrl: String,
    allowedHosts: Set<String> = ALLOWED_UPDATE_DOWNLOAD_HOSTS,
    requireHttps: Boolean = true,
): Boolean {
    val uri = runCatching { EndpointPolicy.parseHttpUri(rawUrl) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    if (requireHttps && scheme != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return allowedHosts.any { it.equals(host, ignoreCase = true) }
}

/** One downloadable asset attached to a GitHub release. */
data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    /** Byte size reported by the API, or -1 when the payload carried none. */
    val sizeBytes: Long,
    /** Lower-case hex SHA-256 from the asset's `digest` field ("sha256:<hex>"), or null when absent. */
    val sha256: String?,
)

/** The subset of a GitHub release the self-updater needs. */
data class ReleaseInfo(
    val tag: String,
    /** Human-readable release name, or null when the release has none. */
    val name: String?,
    /** Publish run parsed from the tag (`v2.0.0.<run>`), or null when the tag carries no run number. */
    val run: Int?,
    /** The installable APK asset, or null when the release carries none. */
    val apk: ReleaseAsset?,
)

/**
 * Extract the publish run from a release tag or a versionName:
 * `"v2.0.0.15"` / `"2.0.0.15"` -> 15. A leading `v` is optional.
 * Returns null when the last dotted component is not a number.
 */
fun runFromVersion(version: String?): Int? {
    val clean = version?.trim()?.removePrefix("v")?.removePrefix("V") ?: return null
    if (clean.isEmpty()) return null
    return clean.substringAfterLast('.').toIntOrNull()
}

/**
 * The installed build's publish run. CI stamps versionName
 * `2.((run-102)/1000).((run-102)%1000)` (2.0.999 rolls to 2.1.0)
 * (pre-roll builds used `2.0.0.<run>`) and versionCode `1000 + <run>`, with
 * release tags staying `v2.0.0.<run>`; when the name carries no run, fall back to the
 * versionCode. Plain local builds (versionName `"2.0.0"`, versionCode 1)
 * yield run 0, so every published release counts as newer.
 */
fun installedRun(versionName: String?, versionCode: Int): Int = runFromVersion(versionName)?.takeIf { versionNameHasRun(versionName) }
    ?: if (versionCode >= 1000) versionCode - 1000 else 0

/**
 * True when [versionName] is a full CI stamp (`2.0.0.<run>`), false for the
 * bare local default `"2.0.0"` whose trailing 0 is the patch number, not a run.
 */
private fun versionNameHasRun(versionName: String?): Boolean {
    val clean = versionName?.trim()?.removePrefix("v")?.removePrefix("V") ?: return false
    return clean.count { it == '.' } >= 3
}

private val WEAR_APK_TOKEN_REGEX = Regex("(^|[-_.])wear($|[-_.])", RegexOption.IGNORE_CASE)

/** True when [name] is a Wear OS companion APK filename (e.g. `Linkpoint-Wear-2.0.1.apk`, `*-wear.apk`). */
fun isWearApkAssetName(name: String): Boolean {
    if (!name.endsWith(".apk", ignoreCase = true)) return false
    val stem = name.dropLast(4)
    return WEAR_APK_TOKEN_REGEX.containsMatchIn(stem)
}

/**
 * First asset whose name is a safe phone `.apk` filename (excluding Wear OS companion APKs)
 * and whose download URL is on an allowed host, or null.
 */
fun selectApkAsset(
    assets: List<ReleaseAsset>,
    allowedDownloadHosts: Set<String> = ALLOWED_UPDATE_DOWNLOAD_HOSTS,
): ReleaseAsset? = assets.firstOrNull { asset ->
    isSafeApkAssetName(asset.name) &&
        !isWearApkAssetName(asset.name) &&
        isAllowedUpdateDownloadUrl(asset.downloadUrl, allowedDownloadHosts)
}

/**
 * An update is offered iff the release run is strictly newer than the
 * installed run, the release actually carries an APK, and the user has not
 * skipped exactly this tag. A newer release has a different tag, so a skip
 * never hides future releases.
 */
fun isUpdateAvailable(release: ReleaseInfo, installedRun: Int, skippedTag: String?): Boolean {
    val run = release.run ?: return false
    if (run <= installedRun) return false
    if (release.apk == null) return false
    if (!skippedTag.isNullOrBlank() && release.tag == skippedTag) return false
    return true
}

/**
 * Parse a GitHub `GET /repos/Kaleaon/Linkpoint-Android/releases/latest`
 * payload. Returns null on any malformed input — a bad payload must read as
 * "no update", never as a crash.
 */
fun parseReleaseJson(
    json: String,
    allowedDownloadHosts: Set<String> = ALLOWED_UPDATE_DOWNLOAD_HOSTS,
): ReleaseInfo? = runCatching {
    val root = Json.parseToJsonElement(json) as? JsonObject ?: return null
    val tag = root.strictStringOrDefault("tag_name", "").takeIf { it.isNotBlank() } ?: return null
    val releaseName = root.strictNullableString("name")
    val assetsArray = when (val rawAssets = root["assets"]) {
        null -> null
        is JsonArray -> rawAssets
        else -> return null
    }
    val assets = ArrayList<ReleaseAsset>()
    if (assetsArray != null) {
        for (assetElem in assetsArray) {
            if (assetElem !is JsonObject) continue
            val parsedAsset = runCatching {
                val name = assetElem.strictStringOrDefault("name", "")
                val url = assetElem.strictStringOrDefault("browser_download_url", "")
                val digest = assetElem.strictNullableString("digest").orEmpty()
                val rawSize = assetElem.strictLongOrDefault("size", -1L)
                if (!isSafeAssetName(name) || !isAllowedUpdateDownloadUrl(url, allowedDownloadHosts)) {
                    return@runCatching null
                }
                val sha = digest
                    .takeIf { it.startsWith("sha256:") }
                    ?.removePrefix("sha256:")
                    ?.lowercase()
                    ?.takeIf { it.isNotBlank() }
                ReleaseAsset(
                    name = name,
                    downloadUrl = url,
                    sizeBytes = if (rawSize >= 0L) rawSize else -1L,
                    sha256 = sha,
                )
            }.getOrNull() ?: continue
            assets += parsedAsset
        }
    }
    ReleaseInfo(
        tag = tag,
        name = releaseName?.takeIf { it.isNotBlank() },
        run = runFromVersion(tag),
        apk = selectApkAsset(assets, allowedDownloadHosts),
    )
}.getOrNull()

private fun JsonObject.strictStringOrDefault(key: String, default: String): String {
    val elem = this[key] ?: return default
    val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected string for $key")
    if (!prim.isString) throw IllegalArgumentException("Expected string for $key")
    return prim.content
}

private fun JsonObject.strictNullableString(key: String): String? {
    val elem = this[key] ?: return null
    if (elem is JsonNull) return null
    val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected nullable string for $key")
    if (!prim.isString) throw IllegalArgumentException("Expected nullable string for $key")
    return prim.content
}

private fun JsonObject.strictLongOrDefault(key: String, default: Long): Long {
    val elem = this[key] ?: return default
    val prim = elem as? JsonPrimitive ?: throw IllegalArgumentException("Expected long for $key")
    if (prim.isString || prim is JsonNull) throw IllegalArgumentException("Expected long for $key")
    return prim.longOrNull ?: throw IllegalArgumentException("Expected long for $key")
}
