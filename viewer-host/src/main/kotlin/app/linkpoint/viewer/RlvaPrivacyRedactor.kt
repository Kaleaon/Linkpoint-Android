package app.linkpoint.viewer

import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.ui.NearbyChatNamePolicy
import java.util.UUID

/**
 * Effective RLVa privacy visibility resolved from `rlvaEnabled`, `@showloc=n`, and `@shownames=n`.
 *
 * Raw session state in [app.linkpoint.core.ViewerSession] stays untouched for protocol sync,
 * rendering, and internal lookups; MCP read builders and diagnostics snapshots consult this policy
 * via [RlvaPrivacyRedactor].
 */
data class RlvaPrivacyPolicy(
    val canShowLocation: Boolean = true,
    val canShowNames: Boolean = true,
) {
    val hideLocation: Boolean
        get() = !canShowLocation

    val hideNames: Boolean
        get() = !canShowNames

    val isRedacting: Boolean
        get() = hideLocation || hideNames

    companion object {
        val UNRESTRICTED = RlvaPrivacyPolicy(
            canShowLocation = true,
            canShowNames = true,
        )
    }
}

/** Redacted projection of a [NearbyAvatar] for MCP responses. */
data class RedactedNearbyAvatar(
    val id: String?,
    val name: String,
    val distanceMeters: Double?,
    val x: Double?,
    val y: Double?,
    val z: Double?,
    val altitudeDelta: Double?,
)

/** Redacted projection of a [TeleportHistoryEntry] for MCP responses. */
data class RedactedTeleportHistoryEntry(
    val index: Int,
    val regionName: String,
    val x: Int?,
    val y: Int?,
    val z: Int?,
    val timestampMs: Long,
)

/** Redacted projection of a [ChatEntry] for MCP responses. */
data class RedactedChatEntry(
    val from: String,
    val text: String,
    val kind: ChatKind,
    val timestampMs: Long,
)

/**
 * Pure RLVa privacy redaction policy for MCP read builders, teleport history handlers, and render
 * diagnostics snapshots.
 *
 * Aligns placeholder constants and redaction semantics with [PrivacyShieldPolicy] and
 * [RlvaNearbyFilter].
 */
object RlvaPrivacyRedactor {
    const val REDACTED_LOCATION: String = "Location hidden"
    const val REDACTED_RESIDENT_NAME: String = PrivacyShieldPolicy.DEFAULT_REDACTED_RESIDENT_NAME
    const val UNKNOWN_PLACEHOLDER: String = "—"

    private val CHAT_SLURL_PATTERN =
        Regex("""(?:secondlife://[^\s<>"]+|https?://maps\.secondlife\.com/secondlife/[^\s<>"]+)""", RegexOption.IGNORE_CASE)

    private val CHAT_TELEPORT_OFFER_DETAIL_PATTERN =
        Regex("""^(.+?\b(?:offered you a teleport|requested a teleport)):\s*.+$""", RegexOption.IGNORE_CASE)

    /**
     * Resolves effective location and name visibility from [rlvaEnabled] and [rlva].
     * Mirrors [RlvaNearbyFilter.canShowNearby]: when [rlvaEnabled] is `false`, all fields are
     * visible regardless of stored restrictions.
     */
    fun resolve(
        rlvaEnabled: Boolean,
        rlva: RlvaEngine,
    ): RlvaPrivacyPolicy = resolve(
        rlvaEnabled = rlvaEnabled,
        canShowLocation = rlva.canShowLocation(),
        canShowNames = rlva.canShowNames(),
    )

    fun resolve(
        rlvaEnabled: Boolean,
        canShowLocation: Boolean,
        canShowNames: Boolean,
    ): RlvaPrivacyPolicy = RlvaPrivacyPolicy(
        canShowLocation = !rlvaEnabled || canShowLocation,
        canShowNames = !rlvaEnabled || canShowNames,
    )

    fun redactRegionName(
        rawRegionName: String?,
        policy: RlvaPrivacyPolicy,
        unknownFallback: String = UNKNOWN_PLACEHOLDER,
        redactedFallback: String = REDACTED_LOCATION,
    ): String = if (policy.hideLocation) {
        redactedFallback
    } else {
        PrivacyShieldPolicy.redactLocation(
            rawLocation = rawRegionName,
            hideLocation = false,
            fallback = unknownFallback,
        ) ?: unknownFallback
    }

    fun redactRegionHandle(
        rawHandle: Long?,
        policy: RlvaPrivacyPolicy,
    ): Long = if (policy.hideLocation) 0L else (rawHandle ?: 0L)

    fun redactParcelName(
        rawParcelName: String?,
        policy: RlvaPrivacyPolicy,
        unknownFallback: String = UNKNOWN_PLACEHOLDER,
        redactedFallback: String = REDACTED_LOCATION,
    ): String = if (policy.hideLocation) {
        redactedFallback
    } else {
        PrivacyShieldPolicy.redactLocation(
            rawLocation = rawParcelName,
            hideLocation = false,
            fallback = unknownFallback,
        ) ?: unknownFallback
    }

    fun redactParcelDescription(
        rawDescription: String?,
        policy: RlvaPrivacyPolicy,
    ): String = if (policy.hideLocation) "" else rawDescription.orEmpty()

    fun redactPosition(
        position: Vec3?,
        policy: RlvaPrivacyPolicy,
    ): Vec3? = if (policy.hideLocation) null else position

    fun redactDistance(
        distanceMeters: Double?,
        policy: RlvaPrivacyPolicy,
    ): Double? = if (policy.hideLocation) null else distanceMeters

    /**
     * Redacts diagnostic breadcrumb messages that carry region, parcel, or teleport location
     * details while `@showloc=n` is active, leaving non-location breadcrumbs intact.
     */
    fun redactBreadcrumbMessage(
        category: String,
        message: String,
        policy: RlvaPrivacyPolicy,
    ): String {
        if (!policy.hideLocation) return message
        val isLocationCategory = category.equals("region", ignoreCase = true) ||
            category.equals("teleport", ignoreCase = true)
        val isLocationMessage = message.contains("Entered region ", ignoreCase = true) ||
            message.contains("Teleport Landmark", ignoreCase = true) ||
            message.contains("Teleport Location", ignoreCase = true) ||
            message.contains("Parcel URI:", ignoreCase = true)
        return if (isLocationCategory || isLocationMessage) REDACTED_LOCATION else message
    }

    fun redactResidentName(
        rawName: String?,
        policy: RlvaPrivacyPolicy,
        fallback: String = REDACTED_RESIDENT_NAME,
    ): String = PrivacyShieldPolicy.redactName(
        rawName = rawName,
        hideNames = policy.hideNames,
        fallback = fallback,
    ) ?: fallback

    /**
     * Redacts the sender name of a [ChatEntry] under [RlvaPrivacyPolicy.hideNames], matching
     * [NearbyChatNamePolicy.displayChatEntrySender] (preserving self/outgoing, scripted objects,
     * and generic system notices while replacing other residents with [REDACTED_RESIDENT_NAME]).
     */
    fun redactChatSender(
        entry: ChatEntry,
        policy: RlvaPrivacyPolicy,
        selfId: UUID? = null,
    ): String {
        if (!policy.hideNames) return entry.fromName
        return NearbyChatNamePolicy.displayChatEntrySender(
            entry = entry,
            selfId = selfId,
            canShowNames = false,
            localizedFallback = REDACTED_RESIDENT_NAME,
        )
    }

    /**
     * Redacts resident-derived system text under [RlvaPrivacyPolicy.hideNames] and location
     * details (SLURLs, location-bearing system notices, and optional current region/parcel names)
     * under [RlvaPrivacyPolicy.hideLocation].
     */
    fun redactChatText(
        rawText: String,
        kind: ChatKind,
        policy: RlvaPrivacyPolicy,
        regionName: String? = null,
        parcelName: String? = null,
    ): String {
        if (!policy.isRedacting) return rawText
        var text = rawText
        if (policy.hideNames && kind == ChatKind.SYSTEM) {
            text = PrivacyShieldPolicy.redactSystemChatText(
                rawText = text,
                hideNames = true,
                residentFallback = REDACTED_RESIDENT_NAME,
            )
        }
        if (policy.hideLocation) {
            if (kind == ChatKind.SYSTEM) {
                CHAT_TELEPORT_OFFER_DETAIL_PATTERN.matchEntire(text.trim())?.let { match ->
                    text = "${match.groupValues[1]}: $REDACTED_LOCATION"
                }
                val isWholeLineLocationNotice =
                    text.contains("Entered region ", ignoreCase = true) ||
                        text.contains("Teleporting to ", ignoreCase = true) ||
                        text.contains("Teleported to ", ignoreCase = true) ||
                        text.contains("Arrived at ", ignoreCase = true) ||
                        text.contains("Home location set to ", ignoreCase = true) ||
                        text.contains("Teleport Landmark", ignoreCase = true) ||
                        text.contains("Teleport Location", ignoreCase = true) ||
                        text.contains("Parcel URI:", ignoreCase = true) ||
                        text.contains("parcel purchase request for \"", ignoreCase = true) ||
                        text.contains("parcel access pass for \"", ignoreCase = true) ||
                        text.contains("parcel release request for \"", ignoreCase = true) ||
                        text.contains("parcel sale for \"", ignoreCase = true)
                if (isWholeLineLocationNotice) {
                    return REDACTED_LOCATION
                }
            }
            text = CHAT_SLURL_PATTERN.replace(text, REDACTED_LOCATION)
            regionName?.trim()?.takeIf { it.length >= 2 }?.let { region ->
                if (text.contains(region, ignoreCase = true)) {
                    text = text.replace(region, REDACTED_LOCATION, ignoreCase = true)
                }
            }
            parcelName?.trim()?.takeIf { it.length >= 2 }?.let { parcel ->
                if (text.contains(parcel, ignoreCase = true)) {
                    text = text.replace(parcel, REDACTED_LOCATION, ignoreCase = true)
                }
            }
        }
        return text
    }

    /**
     * Returns a redacted MCP projection of [entry] without mutating raw session chat history.
     */
    fun redactChatEntry(
        entry: ChatEntry,
        policy: RlvaPrivacyPolicy,
        selfId: UUID? = null,
        regionName: String? = null,
        parcelName: String? = null,
    ): RedactedChatEntry = RedactedChatEntry(
        from = redactChatSender(entry = entry, policy = policy, selfId = selfId),
        text = redactChatText(
            rawText = entry.text,
            kind = entry.kind,
            policy = policy,
            regionName = regionName,
            parcelName = parcelName,
        ),
        kind = entry.kind,
        timestampMs = entry.timestampMs,
    )

    fun redactNearbyAvatar(
        avatar: NearbyAvatar,
        selfZ: Float,
        policy: RlvaPrivacyPolicy,
    ): RedactedNearbyAvatar = RedactedNearbyAvatar(
        id = if (policy.hideNames) null else avatar.id.toString(),
        name = redactResidentName(avatar.name, policy),
        distanceMeters = if (policy.hideLocation) null else (avatar.distance ?: 0.0),
        x = if (policy.hideLocation) null else avatar.x.toDouble(),
        y = if (policy.hideLocation) null else avatar.y.toDouble(),
        z = if (policy.hideLocation) null else avatar.z.toDouble(),
        altitudeDelta = if (policy.hideLocation) null else (avatar.z.toFloat() - selfZ).toDouble(),
    )

    /**
     * Filters and redacts recent teleport history entries.
     *
     * When [RlvaPrivacyPolicy.hideLocation] is `true`, location-based [query] matching is disabled
     * to prevent region/coordinate oracle inference, `regionName` is replaced with
     * [REDACTED_LOCATION], and `x`/`y`/`z` coordinates are omitted (`null`).
     */
    fun redactTeleportHistory(
        entries: List<TeleportHistoryEntry>,
        query: String,
        policy: RlvaPrivacyPolicy,
    ): List<RedactedTeleportHistoryEntry> {
        val visibleEntries = if (policy.hideLocation) {
            entries
        } else {
            TeleportHistoryFilter.filter(entries, query)
        }
        return visibleEntries.mapIndexed { idx, entry ->
            RedactedTeleportHistoryEntry(
                index = idx,
                regionName = redactRegionName(entry.regionName, policy),
                x = if (policy.hideLocation) null else entry.x.toInt(),
                y = if (policy.hideLocation) null else entry.y.toInt(),
                z = if (policy.hideLocation) null else entry.z.toInt(),
                timestampMs = entry.timestampMs,
            )
        }
    }

    /**
     * Redacts location and nearby-avatar identity fields from a [SceneDiagnosticsSnapshot] without
     * mutating live renderer or session state.
     */
    fun redactDiagnosticsSnapshot(
        snapshot: SceneDiagnosticsSnapshot,
        policy: RlvaPrivacyPolicy,
    ): SceneDiagnosticsSnapshot {
        if (!policy.isRedacting) return snapshot
        val redactedRegionName = if (policy.hideLocation) {
            REDACTED_LOCATION
        } else {
            snapshot.regionName
        }
        val redactedCameraEye = if (policy.hideLocation) Vec3.ZERO else snapshot.cameraEye
        val redactedCameraLookAt = if (policy.hideLocation) Vec3.ZERO else snapshot.cameraLookAt
        val redactedAvatarComplexity = if (policy.hideNames) {
            snapshot.avatarComplexity?.let { complexity ->
                complexity.copy(
                    topHeaviestAvatars = complexity.topHeaviestAvatars.filter { it.isSelf },
                )
            }
        } else {
            snapshot.avatarComplexity
        }
        val redactedObjects = if (snapshot.objects.isEmpty()) {
            snapshot.objects
        } else {
            snapshot.objects.map { obj ->
                var next = obj
                if (policy.hideLocation) {
                    next = next.copy(
                        worldPos = Vec3.ZERO,
                        distanceMeters = 0f,
                    )
                }
                if (policy.hideNames) {
                    val isOtherAvatar = next.category == SceneObjectCategory.OTHER_AVATAR
                    val isSelfObject = next.category == SceneObjectCategory.SELF_AVATAR ||
                        next.category == SceneObjectCategory.SELF_ATTACHMENT
                    next = next.copy(
                        fullId = if (isOtherAvatar) null else next.fullId,
                        displayName = if (isOtherAvatar) REDACTED_RESIDENT_NAME else next.displayName,
                        rawSimName = if (isOtherAvatar) null else next.rawSimName,
                        ownerName = if (isSelfObject) next.ownerName else next.ownerName?.let { REDACTED_RESIDENT_NAME },
                    )
                }
                next
            }
        }
        return snapshot.copy(
            regionName = redactedRegionName,
            cameraEye = redactedCameraEye,
            cameraLookAt = redactedCameraLookAt,
            avatarComplexity = redactedAvatarComplexity,
            objects = redactedObjects,
        )
    }
}
