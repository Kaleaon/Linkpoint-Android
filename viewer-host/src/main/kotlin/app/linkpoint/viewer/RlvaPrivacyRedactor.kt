package app.linkpoint.viewer

import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.diagnostics.SceneDiagnosticsAnalyzer
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.diagnostics.SceneObjectCategory
import app.linkpoint.core.diagnostics.SceneObjectDiagnostics
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportHistoryFilter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.ui.NearbyChatNamePolicy
import app.linkpoint.viewer.world.WorldStats
import java.util.UUID

/**
 * Effective RLVa privacy visibility resolved from `rlvaEnabled`, `@showloc=n`, `@shownames=n`,
 * `@shownearby=n`, and `@showhovertext*`.
 *
 * Raw session state in [app.linkpoint.core.ViewerSession] stays untouched for protocol sync,
 * rendering, and internal lookups; MCP read builders and diagnostics snapshots consult this policy
 * via [RlvaPrivacyRedactor].
 */
data class RlvaPrivacyPolicy(
    val canShowLocation: Boolean = true,
    val canShowNames: Boolean = true,
    val canShowNearby: Boolean = true,
    val canShowHoverTextWorld: Boolean = true,
    val canShowHoverTextHud: Boolean = true,
    val canShowNameForAvatar: ((UUID?) -> Boolean)? = null,
) {
    val hideLocation: Boolean
        get() = !canShowLocation

    val hideNames: Boolean
        get() = !canShowNames

    val hideNearby: Boolean
        get() = !canShowNearby

    val hideHoverTextWorld: Boolean
        get() = !canShowHoverTextWorld

    val hideHoverTextHud: Boolean
        get() = !canShowHoverTextHud

    val isRedacting: Boolean
        get() = hideLocation || hideNames || hideNearby || hideHoverTextWorld || hideHoverTextHud

    /**
     * Returns `true` when [avatarId]'s name may be shown under this policy.
     * Always returns `true` when [canShowNames] is `true`; otherwise delegates to
     * [canShowNameForAvatar] for non-null resident UUIDs.
     */
    fun canShowNameFor(avatarId: UUID?): Boolean {
        if (canShowNames) return true
        if (avatarId == null) return false
        return canShowNameForAvatar?.invoke(avatarId) == true
    }

    /** Returns `true` when [avatarId]'s name must be redacted under this policy. */
    fun hideNameFor(avatarId: UUID?): Boolean = !canShowNameFor(avatarId)

    companion object {
        val UNRESTRICTED = RlvaPrivacyPolicy(
            canShowLocation = true,
            canShowNames = true,
            canShowNearby = true,
            canShowHoverTextWorld = true,
            canShowHoverTextHud = true,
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

/** Redacted projection of [WorldStats] presence-sensitive scene counters for MCP responses. */
data class RedactedWorldStats(
    val objectsInRegion: Int,
    val drawn: Int,
    val culled: Int,
    val avatars: Int,
    val jellyDolls: Int,
    val attachments: Int,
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

    private val HUD_ATTACHMENT_POINT_NAMES: Set<String> =
        AttachmentPoint.ALL.filter { it.isHud }.mapTo(HashSet()) { it.name }

    /**
     * Resolves effective location, name, nearby, and hovertext visibility from [rlvaEnabled] and
     * [rlva]. Mirrors [RlvaNearbyFilter.canShowNearby]: when [rlvaEnabled] is `false`, all fields
     * are visible regardless of stored restrictions.
     */
    fun resolve(
        rlvaEnabled: Boolean,
        rlva: RlvaEngine,
    ): RlvaPrivacyPolicy {
        val globalCanShowNames = !rlvaEnabled || rlva.canShowNames()
        val perAvatarNameCheck: ((UUID?) -> Boolean)? = if (globalCanShowNames) {
            null
        } else {
            { avatarId -> avatarId != null && rlva.canShowNames(avatarId) }
        }
        return resolve(
            rlvaEnabled = rlvaEnabled,
            canShowLocation = rlva.canShowLocation(),
            canShowNames = rlva.canShowNames(),
            canShowNearby = rlva.canShowNearby(),
            canShowHoverTextWorld = rlva.canShowHoverTextWorld(),
            canShowHoverTextHud = rlva.canShowHoverTextHud(),
            canShowNameForAvatar = perAvatarNameCheck,
        )
    }

    fun resolve(
        rlvaEnabled: Boolean,
        canShowLocation: Boolean,
        canShowNames: Boolean,
        canShowNearby: Boolean = true,
        canShowHoverTextWorld: Boolean = true,
        canShowHoverTextHud: Boolean = true,
        canShowNameForAvatar: ((UUID?) -> Boolean)? = null,
    ): RlvaPrivacyPolicy {
        val effectiveCanShowNames = !rlvaEnabled || canShowNames
        return RlvaPrivacyPolicy(
            canShowLocation = !rlvaEnabled || canShowLocation,
            canShowNames = effectiveCanShowNames,
            canShowNearby = !rlvaEnabled || canShowNearby,
            canShowHoverTextWorld = !rlvaEnabled || canShowHoverTextWorld,
            canShowHoverTextHud = !rlvaEnabled || canShowHoverTextHud,
            canShowNameForAvatar = if (effectiveCanShowNames) null else canShowNameForAvatar,
        )
    }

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
        avatarId: UUID? = null,
    ): String = PrivacyShieldPolicy.redactName(
        rawName = rawName,
        hideNames = if (avatarId != null) policy.hideNameFor(avatarId) else policy.hideNames,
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
        val senderId = if (entry.kind == ChatKind.SYSTEM) {
            null
        } else {
            entry.fromId?.takeUnless { it == app.linkpoint.core.net.Messages.NULL_UUID }
        }
        val canShowSender = if (entry.kind == ChatKind.SYSTEM) {
            policy.canShowNames
        } else {
            policy.canShowNameFor(senderId)
        }
        if (canShowSender) return entry.fromName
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
    ): RedactedNearbyAvatar {
        val hideAvatarName = policy.hideNameFor(avatar.id)
        return RedactedNearbyAvatar(
            id = if (hideAvatarName) null else avatar.id.toString(),
            name = redactResidentName(avatar.name, policy, avatarId = avatar.id),
            distanceMeters = if (policy.hideLocation) null else (avatar.distance ?: 0.0),
            x = if (policy.hideLocation) null else avatar.x.toDouble(),
            y = if (policy.hideLocation) null else avatar.y.toDouble(),
            z = if (policy.hideLocation) null else avatar.z.toDouble(),
            altitudeDelta = if (policy.hideLocation) null else (avatar.z.toFloat() - selfZ).toDouble(),
        )
    }

    /**
     * Filters and redacts [RecentPerson] entries according to RLVa [policy] and
     * [privacyShieldActive] without mutating raw session history.
     *
     * - Drops [RecentInteractionSource.NEARBY] and [RecentInteractionSource.LEFT_REGION] entries
     *   when [RlvaPrivacyPolicy.hideNearby] is `true`.
     * - Anonymizes resident names (other than [selfId]) when [RlvaPrivacyPolicy.hideNames] or
     *   [privacyShieldActive] is `true`.
     * - Strips [RecentPerson.lastRegionName] and [RecentPerson.lastParcelName] when
     *   [RlvaPrivacyPolicy.hideLocation] or [privacyShieldActive] is `true`.
     */
    fun redactRecentPeople(
        people: List<RecentPerson>,
        policy: RlvaPrivacyPolicy,
        privacyShieldActive: Boolean = false,
        selfId: UUID? = null,
    ): List<RecentPerson> {
        val hideNearby = policy.hideNearby
        val hideNames = policy.hideNames || privacyShieldActive
        val hideLocation = policy.hideLocation || privacyShieldActive
        if (!hideNearby && !hideNames && !hideLocation) return people
        val effectivePolicy = policy.copy(
            canShowNames = !hideNames,
            canShowLocation = !hideLocation,
        )
        return people.mapNotNull { person ->
            if (hideNearby &&
                (
                    person.source == RecentInteractionSource.NEARBY ||
                        person.source == RecentInteractionSource.LEFT_REGION
                    )
            ) {
                return@mapNotNull null
            }
            val isSelf = selfId != null && person.id == selfId
            val nextName = if (hideNames && !isSelf) {
                redactResidentName(person.name, effectivePolicy)
            } else {
                person.name
            }
            val nextRegion = if (hideLocation) null else person.lastRegionName
            val nextParcel = if (hideLocation) null else person.lastParcelName
            if (nextName == person.name &&
                nextRegion == person.lastRegionName &&
                nextParcel == person.lastParcelName
            ) {
                person
            } else {
                person.copy(
                    name = nextName,
                    lastRegionName = nextRegion,
                    lastParcelName = nextParcel,
                )
            }
        }
    }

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
     * Filters [SceneDiagnosticsSnapshot.missingNameRequests] so `OTHER_AVATAR` entries are never
     * looked up when `@shownames=n` or `@shownearby=n` is active.
     */
    fun filterMissingNameRequests(
        snapshot: SceneDiagnosticsSnapshot,
        policy: RlvaPrivacyPolicy,
    ): List<Pair<Long, UUID?>> {
        if (!policy.hideNames && !policy.hideNearby) return snapshot.missingNameRequests
        if (snapshot.missingNameRequests.isEmpty()) return emptyList()
        val otherAvatarLocalIds = snapshot.objects
            .asSequence()
            .filter { it.category == SceneObjectCategory.OTHER_AVATAR }
            .map { it.localId }
            .toHashSet()
        if (otherAvatarLocalIds.isEmpty()) return snapshot.missingNameRequests
        return snapshot.missingNameRequests.filterNot { (localId, _) -> localId in otherAvatarLocalIds }
    }

    private fun isHudObject(obj: SceneObjectDiagnostics): Boolean = obj.renderState == "HUD_ATTACHMENT" ||
        (obj.attachmentPointName != null && obj.attachmentPointName in HUD_ATTACHMENT_POINT_NAMES)

    private fun canShowHoverText(
        obj: SceneObjectDiagnostics,
        policy: RlvaPrivacyPolicy,
        canShowHoverTextForObject: ((objectId: UUID?, isHud: Boolean) -> Boolean)?,
    ): Boolean {
        val isHud = isHudObject(obj)
        val policyAllows = if (isHud) policy.canShowHoverTextHud else policy.canShowHoverTextWorld
        if (!policyAllows) return false
        if (canShowHoverTextForObject == null) return true
        val uuid = obj.fullId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        return canShowHoverTextForObject(uuid, isHud)
    }

    /**
     * Redacts location, nearby-avatar identity/presence, and restricted hovertext fields from a
     * [SceneDiagnosticsSnapshot] without mutating live renderer or session state.
     */
    fun redactDiagnosticsSnapshot(
        snapshot: SceneDiagnosticsSnapshot,
        policy: RlvaPrivacyPolicy,
        canShowHoverTextForObject: ((objectId: UUID?, isHud: Boolean) -> Boolean)? = null,
    ): SceneDiagnosticsSnapshot {
        if (!policy.isRedacting && canShowHoverTextForObject == null) return snapshot
        val redactedRegionName = if (policy.hideLocation) {
            REDACTED_LOCATION
        } else {
            snapshot.regionName
        }
        val redactedCameraEye = if (policy.hideLocation) Vec3.ZERO else snapshot.cameraEye
        val redactedCameraLookAt = if (policy.hideLocation) Vec3.ZERO else snapshot.cameraLookAt
        val redactedAvatarComplexity = when {
            policy.hideNearby -> snapshot.avatarComplexity?.let { complexity ->
                complexity.copy(
                    nearbyAvatarCount = 0,
                    totalNearbyArc = 0L,
                    jellyDollCount = 0,
                    overLimitCount = 0,
                    topHeaviestAvatars = complexity.topHeaviestAvatars.filter { it.isSelf },
                )
            }

            policy.hideNames -> snapshot.avatarComplexity?.let { complexity ->
                complexity.copy(
                    topHeaviestAvatars = complexity.topHeaviestAvatars.filter { it.isSelf },
                )
            }

            else -> snapshot.avatarComplexity
        }

        var removedOtherAvatars = 0
        var removedOtherAttachments = 0
        var removedDrawn = 0
        val redactedObjects = if (snapshot.objects.isEmpty()) {
            snapshot.objects
        } else {
            snapshot.objects.mapNotNull { obj ->
                if (policy.hideNearby &&
                    (
                        obj.category == SceneObjectCategory.OTHER_AVATAR ||
                            obj.category == SceneObjectCategory.OTHER_ATTACHMENT
                        )
                ) {
                    if (obj.category == SceneObjectCategory.OTHER_AVATAR) {
                        removedOtherAvatars++
                    } else {
                        removedOtherAttachments++
                    }
                    if (obj.renderState == "DRAWN") {
                        removedDrawn++
                    }
                    return@mapNotNull null
                }

                var next = obj
                var recomputeDisplayName = false
                val stripHoverText = next.hoverText != null &&
                    !canShowHoverText(obj, policy, canShowHoverTextForObject)
                if (stripHoverText) {
                    next = next.copy(hoverText = null)
                    recomputeDisplayName = true
                }
                if (policy.hideLocation) {
                    next = next.copy(
                        worldPos = Vec3.ZERO,
                        distanceMeters = 0f,
                    )
                }
                if (policy.hideNames) {
                    val isOtherAvatar = next.category == SceneObjectCategory.OTHER_AVATAR
                    val isOtherAttachment = next.category == SceneObjectCategory.OTHER_ATTACHMENT
                    val isSelfObject = next.category == SceneObjectCategory.SELF_AVATAR ||
                        next.category == SceneObjectCategory.SELF_ATTACHMENT
                    val otherAvatarUuid = if (isOtherAvatar) {
                        next.fullId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    } else {
                        null
                    }
                    val hideOtherAvatar = isOtherAvatar && policy.hideNameFor(otherAvatarUuid)
                    next = next.copy(
                        fullId = if (hideOtherAvatar) null else next.fullId,
                        displayName = if (hideOtherAvatar) REDACTED_RESIDENT_NAME else next.displayName,
                        rawSimName = if (hideOtherAvatar) null else next.rawSimName,
                        ownerName = if (isSelfObject || (isOtherAvatar && !hideOtherAvatar)) {
                            next.ownerName
                        } else {
                            next.ownerName?.let { REDACTED_RESIDENT_NAME }
                        },
                    )
                    if (hideOtherAvatar) {
                        recomputeDisplayName = false
                    } else if (isOtherAttachment && obj.ownerName != null) {
                        recomputeDisplayName = true
                    }
                }
                if (recomputeDisplayName) {
                    next = next.copy(
                        displayName = SceneDiagnosticsAnalyzer.buildAutoDisplayName(
                            localId = next.localId,
                            rawSimName = next.rawSimName,
                            hoverText = next.hoverText,
                            category = next.category,
                            attachmentPointName = next.attachmentPointName,
                            ownerName = next.ownerName,
                            geometryKind = next.geometryKind,
                            params = null,
                        ),
                    )
                }
                next
            }
        }

        val removedTotal = removedOtherAvatars + removedOtherAttachments
        val redactedAvatarsCount = if (policy.hideNearby) {
            (snapshot.avatarsCount - removedOtherAvatars).coerceAtLeast(0)
        } else {
            snapshot.avatarsCount
        }
        val redactedAttachmentsCount = if (policy.hideNearby) {
            (snapshot.attachmentsCount - removedOtherAttachments).coerceAtLeast(0)
        } else {
            snapshot.attachmentsCount
        }
        val redactedInSightTotalCount = if (policy.hideNearby) {
            (snapshot.inSightTotalCount - removedTotal).coerceAtLeast(0)
        } else {
            snapshot.inSightTotalCount
        }
        val redactedRegionObjectCount = if (policy.hideNearby) {
            (snapshot.regionObjectCount - removedTotal).coerceAtLeast(0)
        } else {
            snapshot.regionObjectCount
        }
        val redactedDrawnCount = if (policy.hideNearby) {
            (snapshot.drawnCount - removedDrawn).coerceAtLeast(0)
        } else {
            snapshot.drawnCount
        }

        return snapshot.copy(
            regionName = redactedRegionName,
            cameraEye = redactedCameraEye,
            cameraLookAt = redactedCameraLookAt,
            drawnCount = redactedDrawnCount,
            inSightTotalCount = redactedInSightTotalCount,
            regionObjectCount = redactedRegionObjectCount,
            avatarsCount = redactedAvatarsCount,
            attachmentsCount = redactedAttachmentsCount,
            avatarComplexity = redactedAvatarComplexity,
            objects = redactedObjects,
            missingNameRequests = filterMissingNameRequests(snapshot, policy),
        )
    }

    /**
     * Projects [WorldStats] scene counters for MCP consumers without mutating live render stats.
     *
     * - When [RlvaPrivacyPolicy.hideNearby] is `false`, all counters pass through unchanged.
     * - When [RlvaPrivacyPolicy.hideNearby] is `true` and [redactedSnapshot] is available, derives
     *   `objectsInRegion`, `drawn`, `avatars`, and `attachments` from the already-redacted
     *   diagnostics snapshot and zeroes `culled` and `jellyDolls`.
     * - When [RlvaPrivacyPolicy.hideNearby] is `true` and no live renderer snapshot is available,
     *   conservatively zeroes `avatars`, `attachments`, `jellyDolls`, and `culled`, and subtracts
     *   raw avatar and attachment totals from `objectsInRegion` and `drawn` so nearby presence
     *   counts never leak.
     */
    fun redactWorldStats(
        stats: WorldStats,
        policy: RlvaPrivacyPolicy,
        redactedSnapshot: SceneDiagnosticsSnapshot? = null,
    ): RedactedWorldStats {
        if (!policy.hideNearby) {
            return RedactedWorldStats(
                objectsInRegion = stats.objectsInRegion,
                drawn = stats.drawn,
                culled = stats.culled,
                avatars = stats.avatars,
                jellyDolls = stats.jellyDolls,
                attachments = stats.attachments,
            )
        }
        if (redactedSnapshot != null) {
            return RedactedWorldStats(
                objectsInRegion = redactedSnapshot.regionObjectCount.coerceAtLeast(0),
                drawn = redactedSnapshot.drawnCount.coerceAtLeast(0),
                culled = 0,
                avatars = redactedSnapshot.avatarsCount.coerceAtLeast(0),
                jellyDolls = 0,
                attachments = redactedSnapshot.attachmentsCount.coerceAtLeast(0),
            )
        }
        val avatarAndAttachmentCount = stats.avatars.coerceAtLeast(0) + stats.attachments.coerceAtLeast(0)
        return RedactedWorldStats(
            objectsInRegion = (stats.objectsInRegion - avatarAndAttachmentCount).coerceAtLeast(0),
            drawn = (stats.drawn - avatarAndAttachmentCount).coerceAtLeast(0),
            culled = 0,
            avatars = 0,
            jellyDolls = 0,
            attachments = 0,
        )
    }
}
