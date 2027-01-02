package app.linkpoint.core.model

import app.linkpoint.core.GuestHandoffBlockedAction
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import java.util.UUID
import kotlin.math.floor

/**
 * Second Life / OpenSimulator account maturity preference (`agent_access` / `agent_access_max`
 * and `access_prefs.max` wire codes: `PG`, `M`, `A`).
 */
enum class MaturityRating(
    val code: String,
    val label: String,
    val level: Int,
) {
    GENERAL("PG", "General", 0),
    MODERATE("M", "Moderate", 1),
    ADULT("A", "Adult", 2),
    ;

    fun allows(other: MaturityRating): Boolean = level >= other.level

    companion object {
        fun fromWire(raw: String?): MaturityRating? {
            val normalized = raw?.trim()?.uppercase().orEmpty()
            return when (normalized) {
                "PG", "G", "GENERAL" -> GENERAL
                "M", "MATURE", "MODERATE" -> MODERATE
                "A", "ADULT" -> ADULT
                else -> null
            }
        }
    }
}

/** Typed failure reason for server-synced account maturity updates (pure JVM, localized in `:app`). */
sealed interface AccountMaturityError {
    data object Disconnected : AccountMaturityError
    data object MissingGridLimit : AccountMaturityError
    data class ExceedsEligibility(
        val requested: MaturityRating,
        val maxAllowed: MaturityRating,
    ) : AccountMaturityError
    data object UnsupportedCapabilities : AccountMaturityError
    data class HttpRejected(val statusCode: Int) : AccountMaturityError
    data object Timeout : AccountMaturityError
    data object NetworkUnavailable : AccountMaturityError
    data object UpdateFailed : AccountMaturityError
}

/** Server-synced account maturity state initialized from login and updated via capabilities. */
data class AccountMaturityState(
    val current: MaturityRating? = null,
    val maxAllowed: MaturityRating? = null,
    val serverBacked: Boolean = false,
    val canUpdate: Boolean = false,
    val updating: Boolean = false,
    /** Non-UI diagnostic error message; UI surfaces must localize [lastErrorReason] instead. */
    val lastError: String? = null,
    val lastErrorReason: AccountMaturityError? = null,
    val lastConfirmedAtMs: Long = 0L,
) {
    val canRaise: Boolean
        get() = canUpdate && current != null && maxAllowed != null && maxAllowed.level > current.level
}

/** Typed failure reasons for server-backed account privacy (`UserInfo`) sync. */
sealed interface UserInfoError {
    data object Disconnected : UserInfoError
    data object Timeout : UserInfoError
    data object NetworkUnavailable : UserInfoError
    data object UpdateFailed : UserInfoError
}

/** Server-synced account privacy preferences (`UserInfoRequest` / `UserInfoReply` / `UpdateUserInfo`). */
data class UserInfoState(
    val imViaEmail: Boolean = false,
    val directoryVisibility: String = DIRECTORY_VISIBILITY_ALL,
    val email: String = "",
    val loaded: Boolean = false,
    val updating: Boolean = false,
    /** Non-UI diagnostic error message; UI surfaces must localize [lastErrorReason] instead. */
    val lastError: String? = null,
    val lastErrorReason: UserInfoError? = null,
    val lastConfirmedAtMs: Long = 0L,
) {
    val onlyFriendsOnline: Boolean
        get() = directoryVisibility.equals(DIRECTORY_VISIBILITY_HIDDEN, ignoreCase = true)

    companion object {
        const val DIRECTORY_VISIBILITY_ALL = "all"
        const val DIRECTORY_VISIBILITY_HIDDEN = "hidden"

        fun directoryVisibilityFor(onlyFriendsOnline: Boolean): String = if (onlyFriendsOnline) {
            DIRECTORY_VISIBILITY_HIDDEN
        } else {
            DIRECTORY_VISIBILITY_ALL
        }
    }
}

enum class ChatKind { LOCAL, IM, OBJECT_IM, SYSTEM }

/** One line of conversation. Everything here came from the grid or the resident; nothing is invented. */
data class ChatEntry(
    val id: Long,
    val kind: ChatKind,
    val fromId: UUID?,
    val fromName: String,
    val text: String,
    /** Local chat: 0 whisper, 1 say, 2 shout. */
    val chatType: Int = 1,
    /** IM conversation key (the IM session id); null for local chat. */
    val sessionId: UUID? = null,
    val outgoing: Boolean = false,
    val timestampMs: Long,
    /** Resolved conversation peer name (recipient on outgoing IMs, sender on incoming IMs). */
    val peerName: String? = null,
    /** True when hydrated from persisted local chat logs or server history rather than received live in this session. */
    val isHistorical: Boolean = false,
    /** Server-assigned UUIDv1 message identifier when known (e.g. Second Life 26.5 direct message history). */
    val serverMessageId: String? = null,
    /**
     * Wire OwnerID provenance for live local/object chat (ChatFromSimulator); null when absent
     * (zero UUID), system, IM, history, or outbound. Never substituted from [fromId]: shells use
     * it to purge overhead bubbles by object owner and anchor llSay-object chat.
     */
    val ownerId: UUID? = null,
    /**
     * Optional pure-JVM typed reason for [ChatKind.SYSTEM] entries. UI surfaces localize this
     * reason at render time while [text] keeps the English diagnostic fallback (or raw simulator
     * message when [systemReason] is null or [SystemChatReason.RawServerNotice]).
     */
    val systemReason: SystemChatReason? = null,
)

/** Session-scoped unread chat counts derived from per-channel message ID read cursors. */
data class ChatUnreadState(
    val localCount: Int = 0,
    val imCounts: Map<UUID, Int> = emptyMap(),
    val groupCounts: Map<UUID, Int> = emptyMap(),
    val conferenceCounts: Map<UUID, Int> = emptyMap(),
) {
    val imTotal: Int get() = imCounts.values.sum()
    val conferenceTotal: Int get() = conferenceCounts.values.sum()
    val messagesTotal: Int get() = imTotal + conferenceTotal
    val groupTotal: Int get() = groupCounts.values.sum()
    val totalCount: Int get() = localCount + imTotal + conferenceTotal + groupTotal
}

data class Friend(
    val id: UUID,
    val name: String?,
    val online: Boolean?,
    val rightsGiven: Int,
    val rightsHas: Int,
)

/** Standard Second Life / OpenSimulator friend permission bitmask (`GrantUserRights` / `ChangeUserRights`). */
object FriendRights {
    const val ONLINE = 1
    const val MAP = 2
    const val MODIFY = 4
}

/** Live map tracking state for a friend queried via `FindAgent` (Low 256). */
data class TrackedFriendLocation(
    val friendId: UUID,
    val friendName: String?,
    val status: Status,
    val globalX: Double = 0.0,
    val globalY: Double = 0.0,
    val gridX: Int = 0,
    val gridY: Int = 0,
    val localX: Float = 128f,
    val localY: Float = 128f,
    val regionHandle: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    enum class Status {
        SEARCHING,
        LOCATED,
        UNAVAILABLE,
    }

    companion object {
        /**
         * Translate a `FindAgent` reply's global meters ([globalX], [globalY]) into region grid
         * coordinates, local offsets, and 64-bit region handle. When the simulator returns
         * `(0.0, 0.0)` (friend offline or map rights revoked) or non-finite/negative coordinates,
         * returns [Status.UNAVAILABLE] so callers never center the map on grid origin `(0, 0)`.
         */
        fun fromFindAgentReply(
            friendId: UUID,
            friendName: String?,
            globalX: Double,
            globalY: Double,
            updatedAtMs: Long = System.currentTimeMillis(),
        ): TrackedFriendLocation {
            if (
                !globalX.isFinite() ||
                !globalY.isFinite() ||
                globalX < 0.0 ||
                globalY < 0.0 ||
                (globalX == 0.0 && globalY == 0.0)
            ) {
                return TrackedFriendLocation(
                    friendId = friendId,
                    friendName = friendName,
                    status = Status.UNAVAILABLE,
                    updatedAtMs = updatedAtMs,
                )
            }
            val gridX = floor(globalX / 256.0).toInt().coerceAtLeast(0)
            val gridY = floor(globalY / 256.0).toInt().coerceAtLeast(0)
            val localX = MapTiles.globalToLocal(globalX)
            val localY = MapTiles.globalToLocal(globalY)
            return TrackedFriendLocation(
                friendId = friendId,
                friendName = friendName,
                status = Status.LOCATED,
                globalX = globalX,
                globalY = globalY,
                gridX = gridX,
                gridY = gridY,
                localX = localX,
                localY = localY,
                regionHandle = MapTiles.regionHandle(gridX, gridY),
                updatedAtMs = updatedAtMs,
            )
        }
    }
}

/** A nearby avatar from the simulator's coarse location list. Positions are region metres relative to the active region; z is quantised to 4 m. */
data class NearbyAvatar(
    val id: UUID,
    val name: String?,
    val x: Int,
    val y: Int,
    val z: Int,
    val distance: Double?,
    val regionHandle: Long = 0L,
    val firstSeenMs: Long? = null,
    val ageDays: Int? = null,
    val isSitting: Boolean = false,
    val isTyping: Boolean = false,
    val isOnSameParcel: Boolean = false,
)

data class RegionInfo(
    val name: String?,
    val access: Int?,
    val handle: Long,
    /** Region water level in metres, from the region handshake. */
    val waterHeight: Float? = null,
    val terrain: TerrainInfo? = null,
    /** Region owner UUID from RegionHandshake `SimOwner`, when provided. */
    val simOwner: UUID? = null,
    /** Whether the local agent is an estate manager in this region (`RegionHandshake.IsEstateManager`). */
    val isEstateManager: Boolean = false,
    /** Region UUID from `RegionHandshake.RegionInfo2.RegionID`, when provided. */
    val regionId: UUID? = null,
    /** 32-bit region flags from `RegionHandshake` or `RegionInfo`. */
    val regionFlags: Long = 0L,
    /** 64-bit extended region flags from `RegionHandshake.RegionInfo4` or `RegionInfo.RegionInfo3`. */
    val regionFlagsExtended: Long = 0L,
    /** Estate ID from `RegionInfo` (Low 142). */
    val estateId: Long = 0L,
    /** Maximum concurrent agents allowed in the region (`MaxAgents` / `MaxAgents32`). */
    val maxAgents: Int = 0,
    /** Region prim/object bonus multiplier (`ObjectBonusFactor`). */
    val objectBonusFactor: Float = 1f,
    /** Parent estate ID from `RegionInfo` (Low 142). */
    val parentEstateId: Long = 0L,
    /** Simulator billable factor from `RegionInfo`. */
    val billableFactor: Float = 1f,
    /** Terrain raise/lower limits in metres from `RegionInfo`. */
    val terrainRaiseLimit: Float = 4f,
    val terrainLowerLimit: Float = -4f,
    /** Price per square metre from `RegionInfo`. */
    val pricePerMeter: Int = 0,
    /** Whether the region uses estate sun settings. */
    val useEstateSun: Boolean = true,
    /** Fixed sun hour when `useEstateSun` is false. */
    val sunHour: Float = 0f,
    /** Simulator product SKU and human-readable product name from `RegionInfo2`. */
    val productSku: String = "",
    val productName: String = "",
    /** Hard simulator limits from `RegionInfo2`. */
    val hardMaxAgents: Int = 0,
    val hardMaxObjects: Int = 0,
    /** Region X dimension in metres (256m on standard regions; up to 8192m on OpenSim VarRegions). */
    val regionSizeX: Float = DEFAULT_REGION_SIZE_METERS,
    /** Region Y dimension in metres (256m on standard regions; up to 8192m on OpenSim VarRegions). */
    val regionSizeY: Float = DEFAULT_REGION_SIZE_METERS,
) {
    /** Region grid coordinates (region index, not metres) from the region handle. */
    val gridX: Int get() = ((handle ushr 32) / 256).toInt()
    val gridY: Int get() = ((handle and 0xFFFFFFFFL) / 256).toInt()

    /** Effective region flags combining 64-bit extended flags with 32-bit base flags. */
    val effectiveRegionFlags: Long
        get() = if (regionFlagsExtended != 0L) regionFlagsExtended else regionFlags

    val blockTerraform: Boolean get() = (effectiveRegionFlags and RegionFlags.BLOCK_TERRAFORM) != 0L
    val blockFly: Boolean get() = (effectiveRegionFlags and RegionFlags.NO_FLY) != 0L
    val allowDamage: Boolean get() = (effectiveRegionFlags and RegionFlags.ALLOW_DAMAGE) != 0L
    val restrictPushObject: Boolean get() = (effectiveRegionFlags and RegionFlags.RESTRICT_PUSHOBJECT) != 0L
    val allowLandResell: Boolean get() = (effectiveRegionFlags and RegionFlags.BLOCK_LAND_RESELL) == 0L
    val allowParcelChanges: Boolean get() = (effectiveRegionFlags and RegionFlags.ALLOW_PARCEL_CHANGES) != 0L
    val blockFlyOver: Boolean get() = (effectiveRegionFlags and RegionFlags.BLOCK_FLYOVER) != 0L
    val disableScripts: Boolean get() = (effectiveRegionFlags and RegionFlags.DISABLE_SCRIPTS) != 0L
    val disableCollisions: Boolean get() = (effectiveRegionFlags and RegionFlags.DISABLE_COLLISIONS) != 0L
    val disablePhysics: Boolean get() = (effectiveRegionFlags and RegionFlags.DISABLE_PHYSICS) != 0L
    val allowEnvironmentOverride: Boolean get() = (effectiveRegionFlags and RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE) != 0L

    companion object {
        /** Standard Second Life / OpenSim region edge length in metres. */
        const val DEFAULT_REGION_SIZE_METERS: Float = 256f
        const val DEFAULT_SIZE_METERS: Float = DEFAULT_REGION_SIZE_METERS
        const val MIN_SIZE_METERS: Float = 256f
        const val MAX_SIZE_METERS: Float = 8192f

        /**
         * Sanitize an optional simulator-reported region dimension (in metres).
         * Returns `null` when absent or non-positive/non-finite so callers fall back to
         * [DEFAULT_REGION_SIZE_METERS] (256m), and clamps positive finite values to
         * [MIN_SIZE_METERS]..[MAX_SIZE_METERS].
         */
        fun sanitizeSizeMeters(raw: Float?): Float? {
            if (raw == null || !raw.isFinite() || raw <= 0f) return null
            return raw.coerceIn(MIN_SIZE_METERS, MAX_SIZE_METERS)
        }
    }
}

/** Reactive estate access lists populated from incoming `EstateOwnerMessage` replies. */
data class EstateAccessState(
    val estateId: Long = 0L,
    val allowedAgents: List<UUID> = emptyList(),
    val allowedGroups: List<UUID> = emptyList(),
    val bannedAgents: List<UUID> = emptyList(),
    val managers: List<UUID> = emptyList(),
    val loaded: Boolean = false,
)

/** Reactive estate-level settings populated from incoming `estateupdateinfo` replies. */
data class EstateSettingsState(
    val estateId: Long = 0L,
    val parentEstateId: Long = 0L,
    val estateName: String = "",
    val estateOwnerId: UUID? = null,
    val estateFlags: Long = 0L,
    val sunHour: Float = 0f,
    val covenantId: UUID? = null,
    val covenantTimestamp: Long = 0L,
    val abuseEmail: String = "",
    val loaded: Boolean = false,
) {
    val publicAccess: Boolean get() = (estateFlags and RegionFlags.EXTERNALLY_VISIBLE) != 0L
    val allowDirectTeleport: Boolean get() = (estateFlags and RegionFlags.ALLOW_DIRECT_TELEPORT) != 0L
    val denyAnonymous: Boolean get() = (estateFlags and RegionFlags.DENY_ANONYMOUS) != 0L
    val denyAgeUnverified: Boolean get() = (estateFlags and RegionFlags.DENY_AGEUNVERIFIED) != 0L
    val allowVoiceChat: Boolean get() = (estateFlags and RegionFlags.ALLOW_VOICE) != 0L
    val blockFlyOver: Boolean get() = (estateFlags and RegionFlags.BLOCK_FLYOVER) != 0L
    val sunFixed: Boolean get() = (estateFlags and RegionFlags.SUN_FIXED) != 0L
    val allowAccessOverride: Boolean get() = (estateFlags and RegionFlags.ALLOW_ACCESS_OVERRIDE) != 0L
    val denyBots: Boolean get() = (estateFlags and RegionFlags.DENY_BOTS) != 0L
}

/** Reactive region Telehub state populated from incoming `TelehubInfo` (`Low 10`) replies. */
data class TelehubState(
    val objectId: UUID = UUID(0L, 0L),
    val objectName: String = "",
    val position: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
    val spawnPoints: List<Vec3> = emptyList(),
    val loaded: Boolean = false,
) {
    /** True when the region currently has a connected Telehub object. */
    val isConnected: Boolean get() = objectId.mostSignificantBits != 0L || objectId.leastSignificantBits != 0L

    companion object {
        /** Simulator limit on spawnpoints per Telehub (`MAX_SPAWNPOINTS_PER_TELEHUB`). */
        const val MAX_SPAWNPOINTS = 16
    }
}

/** Typed decoded payload for incoming `EstateOwnerMessage` (Low 260) replies. */
sealed class EstateOwnerReply {
    data class EstateUpdateInfo(
        val estateName: String,
        val estateOwnerId: UUID?,
        val estateId: Long,
        val estateFlags: Long,
        val sunHour: Float = 0f,
        val parentEstateId: Long = 0L,
        val covenantId: UUID? = null,
        val covenantTimestamp: Long = 0L,
        val abuseEmail: String = "",
    ) : EstateOwnerReply()

    data class SetAccess(
        val estateId: Long,
        val flags: Int,
        val allowedAgents: List<UUID>? = null,
        val allowedGroups: List<UUID>? = null,
        val bannedAgents: List<UUID>? = null,
        val managers: List<UUID>? = null,
    ) : EstateOwnerReply()

    data class SetManagers(
        val estateId: Long?,
        val managers: List<UUID>,
    ) : EstateOwnerReply()

    data class SetAllowedGroups(
        val estateId: Long?,
        val allowedGroups: List<UUID>,
    ) : EstateOwnerReply()

    data class SetBanned(
        val estateId: Long?,
        val bannedAgents: List<UUID>,
    ) : EstateOwnerReply()

    data class Unknown(
        val method: String,
        val params: List<String>,
    ) : EstateOwnerReply()
}

/** Terrain texturing parameters from the region handshake. */
class TerrainInfo(
    val detailTextureIds: List<UUID>,
    val startHeights: FloatArray,
    val heightRanges: FloatArray,
    /** Optional four glTF 2.0 PBR terrain material UUIDs (null where a layer uses legacy diffuse). */
    val materialIds: List<UUID?> = List(4) { null },
    /** Optional per-layer UV transforms for PBR terrain layers (identity when absent). */
    val materialTransforms: List<TextureTransform> = List(4) { TextureTransform() },
) {
    /** True when at least one terrain layer specifies a non-null PBR material UUID. */
    val hasPbrMaterials: Boolean
        get() = materialIds.any { it != null && (it.mostSignificantBits != 0L || it.leastSignificantBits != 0L) }
}

enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, LOGGING_OUT }

/**
 * Pure-JVM typed reason for [ViewerNotice.Disconnected], mapped exhaustively to localized Android
 * string resources in `:app` while [ViewerNotice.Disconnected.debugMessage] retains raw English.
 */
sealed interface DisconnectReason {
    data object SimulatorUnresponsive : DisconnectReason
    data object EventQueueExpired : DisconnectReason
    data object CapabilitiesExpired : DisconnectReason
    data class CapabilitiesUnreachable(val detail: String? = null) : DisconnectReason
    data object EventQueueUnresponsive : DisconnectReason
    data class KickedByGrid(val gridMessage: String) : DisconnectReason
    data class Other(val detail: String) : DisconnectReason

    companion object {
        fun fromLegacyReason(reason: String, kicked: Boolean = false): DisconnectReason {
            if (kicked) return KickedByGrid(reason)
            val trimmed = reason.trim()
            return when {
                trimmed.isEmpty() || trimmed.equals("The simulator stopped responding", ignoreCase = true) ->
                    SimulatorUnresponsive

                trimmed.equals("The region's event queue expired (HTTP 404)", ignoreCase = true) ->
                    EventQueueExpired

                trimmed.equals("The region's capabilities expired and could not be restored", ignoreCase = true) ->
                    CapabilitiesExpired

                trimmed.startsWith("Could not reach the region's capabilities:", ignoreCase = true) ->
                    CapabilitiesUnreachable(trimmed.substringAfter(':').trim().takeIf { it.isNotEmpty() })

                trimmed.equals("The region's event queue stopped responding and could not be restored", ignoreCase = true) ->
                    EventQueueUnresponsive

                else -> Other(trimmed)
            }
        }
    }
}

/** Pure-JVM action kind for world object target validation errors. */
enum class WorldObjectAction {
    DELETE,
    TAKE,
    TAKE_COPY,
    RETURN,
    TRASH,
    ATTACH,
}

/**
 * Pure-JVM typed reason for [ViewerNotice.Error] and [ViewerNotice.Info], mapped exhaustively
 * to localized Android string resources in `:app` while `debugMessage` retains raw English.
 */
sealed interface SessionNoticeReason {
    data object NotConnected : SessionNoticeReason
    data object RlvaEnvironmentRestricted : SessionNoticeReason
    data object RlvaPublicChatRestricted : SessionNoticeReason
    data object RlvaImRestricted : SessionNoticeReason
    data object RlvaGestureRestricted : SessionNoticeReason
    data object RlvaTeleportLocationRestricted : SessionNoticeReason
    data object RlvaTeleportHomeRestricted : SessionNoticeReason
    data object RlvaTeleportLandmarkRestricted : SessionNoticeReason
    data object RlvaTeleportSeatedRestricted : SessionNoticeReason
    data object RlvaTeleportLureRestricted : SessionNoticeReason
    data object RlvaTeleportRequestRestricted : SessionNoticeReason
    data object RlvaLocationRestricted : SessionNoticeReason
    data object RlvaFlyingRestricted : SessionNoticeReason
    data object RlvaSittingRestricted : SessionNoticeReason
    data object RlvaGroundSittingRestricted : SessionNoticeReason
    data object RlvaStandingUpRestricted : SessionNoticeReason
    data object RlvaAlwaysRunRestricted : SessionNoticeReason
    data object RlvaOutfitRestricted : SessionNoticeReason
    data object RlvaShapeRestricted : SessionNoticeReason
    data class RlvaTouchDistanceExceeded(val maxMeters: Float) : SessionNoticeReason
    data object RlvaTouchRestricted : SessionNoticeReason
    data object RlvaEditRestricted : SessionNoticeReason
    data object RlvaInventoryRestricted : SessionNoticeReason
    data class RlvaSitDistanceExceeded(val maxMeters: Float) : SessionNoticeReason
    data class RlvaRemoveWearableRestricted(val wearableType: WearableType) : SessionNoticeReason
    data class RlvaReorderWearableRestricted(val wearableType: WearableType) : SessionNoticeReason
    data class RlvaAllClothingRestricted(val lockedCount: Int) : SessionNoticeReason
    data class RlvaAllOutfitItemsRestricted(val folderName: String, val lockedCount: Int) : SessionNoticeReason
    data class RlvaAllAttachmentsRestricted(val lockedCount: Int) : SessionNoticeReason
    data object RlvaAttachDefaultPointRestricted : SessionNoticeReason
    data object RlvaAttachObjectsRestricted : SessionNoticeReason
    data class RlvaAttachPointRestricted(val pointLabel: String) : SessionNoticeReason
    data object RlvaReplaceAttachmentsRestricted : SessionNoticeReason
    data class RlvaReplaceAttachmentOnPointRestricted(val pointLabel: String) : SessionNoticeReason
    data class RlvaReplaceLockedAttachmentOnPointRestricted(val pointLabel: String) : SessionNoticeReason
    data object RlvaReplaceDefaultPointRestricted : SessionNoticeReason
    data object RlvaDetachRestricted : SessionNoticeReason
    data object RlvaDetachLockedAttachmentRestricted : SessionNoticeReason
    data class RlvaDetachPointRestricted(val pointLabel: String) : SessionNoticeReason
    data class RlvaAttachSharedFolderRestricted(val folderPath: String) : SessionNoticeReason
    data class RlvaDetachSharedFolderRestricted(val folderPath: String) : SessionNoticeReason
    data object RlvaRezRestricted : SessionNoticeReason
    data object RlvaShareRestricted : SessionNoticeReason
    data object RlvaPayRestricted : SessionNoticeReason
    data object RlvaBuyRestricted : SessionNoticeReason
    data object RlvaInteractRestricted : SessionNoticeReason
    data object RlvaViewNoteRestricted : SessionNoticeReason
    data object RlvaViewScriptRestricted : SessionNoticeReason
    data object RlvaViewTextureRestricted : SessionNoticeReason
    data object RlvaSetGroupRestricted : SessionNoticeReason
    data object TemporaryAttachmentCannotBeDropped : SessionNoticeReason
    data class AttachmentLimitReached(val currentCount: Int, val maxCount: Int) : SessionNoticeReason
    data object TeleportTimedOut : SessionNoticeReason
    data class TeleportFailed(val detail: String? = null) : SessionNoticeReason
    data object CircuitRequestUnanswered : SessionNoticeReason
    data object EventQueueGone : SessionNoticeReason
    data class EventQueueError(val detail: String) : SessionNoticeReason
    data object CapabilitiesExpiredRestoring : SessionNoticeReason
    data class CapabilitiesUnreachable(val detail: String? = null) : SessionNoticeReason
    data class RegionCrossingFailed(val detail: String? = null) : SessionNoticeReason
    data class RegionRestartCancelled(val regionName: String? = null, val serverDetail: String? = null) : SessionNoticeReason
    data object StandUpBeforeFlying : SessionNoticeReason
    data object StandUpBeforeMoving : SessionNoticeReason
    data object UnableToSitOnObject : SessionNoticeReason
    data object ResidentNotInRegion : SessionNoticeReason
    data object ResidentNotNearbyToFollow : SessionNoticeReason
    data object ParcelDetailsUnavailableForTeleport : SessionNoticeReason
    data class DestinationCoordinatesUnavailable(val destinationName: String) : SessionNoticeReason
    data object GroupEjectFailed : SessionNoticeReason
    data object GroupJoinFailed : SessionNoticeReason
    data object GroupLeaveFailed : SessionNoticeReason
    data class GroupBanRequestHttpFailed(val statusCode: Int) : SessionNoticeReason
    data class GroupBanRequestFailed(val detail: String? = null) : SessionNoticeReason
    data class GroupServerMessage(val message: String) : SessionNoticeReason
    data object GroupLandContributionNegative : SessionNoticeReason
    data class PaymentFailed(val serverDetail: String? = null) : SessionNoticeReason
    data class InsufficientLindenBalance(val requiredAmount: Int, val currentBalance: Int) : SessionNoticeReason
    data class CannotTargetAvatar(val action: WorldObjectAction) : SessionNoticeReason
    data class CannotTargetWornAttachment(val action: WorldObjectAction) : SessionNoticeReason
    data object NoModifyPermissionForObject : SessionNoticeReason
    data object NoModifyPermissionForScript : SessionNoticeReason
    data class LibraryFolderReadOnly(val folderName: String? = null) : SessionNoticeReason
    data class LibraryFolderCannotEmpty(val folderName: String) : SessionNoticeReason
    data class SystemFolderProtected(val folderName: String) : SessionNoticeReason
    data class SystemFolderCannotEmpty(val folderName: String) : SessionNoticeReason
    data class UserFolderProtected(val folderName: String) : SessionNoticeReason
    data class FolderInsideProtectedAncestor(
        val folderName: String,
        val protectedAncestorName: String,
    ) : SessionNoticeReason
    data class ItemInsideProtectedFolder(
        val itemName: String,
        val protectedFolderName: String,
    ) : SessionNoticeReason
    data class AncestorContainsProtectedFolder(
        val folderName: String,
        val protectedChildName: String,
    ) : SessionNoticeReason
    data class WornItemCannotTrash(val itemName: String? = null) : SessionNoticeReason
    data class WornItemCannotDelete(val itemName: String? = null) : SessionNoticeReason
    data class WornItemCannotShare(val itemName: String? = null) : SessionNoticeReason
    data class WornItemCannotAddToObject(val itemName: String? = null) : SessionNoticeReason
    data class WornItemCannotRez(val itemName: String? = null) : SessionNoticeReason
    data class AncestorContainsWornItem(
        val folderName: String,
        val wornItemName: String,
        val action: WornItemBlockedAction = WornItemBlockedAction.TRASH,
    ) : SessionNoticeReason
    data class UserFolderCannotEmpty(val folderName: String) : SessionNoticeReason
    data object CurrentOutfitFoldersProtected : SessionNoticeReason
    data class CannotCreateInLibrary(val kind: InventoryCreationKind) : SessionNoticeReason
    data object CannotCreateInCurrentOutfit : SessionNoticeReason
    data class CannotCreateInTrash(val kind: InventoryCreationKind) : SessionNoticeReason
    data class LibraryItemReadOnly(val action: LibraryItemAction) : SessionNoticeReason
    data class CurrentOutfitItemProtected(val action: CurrentOutfitItemAction) : SessionNoticeReason
    data class EditableInventoryItemError(
        val itemKind: EditableInventoryItemKind,
        val issue: EditableInventoryItemIssue,
    ) : SessionNoticeReason
    data object DestinationFolderNotFound : SessionNoticeReason
    data object CannotPlaceInLibrary : SessionNoticeReason
    data object CannotPlaceInCurrentOutfit : SessionNoticeReason
    data object UseMoveToTrashForTrash : SessionNoticeReason
    data class CannotMoveFolderIntoSelf(val folderName: String? = null) : SessionNoticeReason
    data class ItemInTrashBeforeAction(val itemName: String, val action: TrashBlockedAction) : SessionNoticeReason
    data class CannotCopyInventoryLink(val itemName: String) : SessionNoticeReason
    data class NoCopyPermission(val itemName: String) : SessionNoticeReason
    data class NoTransferPermissionForObjectDrop(val itemName: String) : SessionNoticeReason
    data class InventoryMutationFailed(val operation: InventoryMutationOp, val detail: String? = null) : SessionNoticeReason
    data object PersonalInventoryNotReady : SessionNoticeReason
    data object InventoryRootUnavailable : SessionNoticeReason
    data class CopyToMyInventoryFailed(val itemName: String, val detail: String? = null) : SessionNoticeReason
    data class CopySkippedItems(val count: Int, val sourceName: String) : SessionNoticeReason
    data class CreatePersonalFolderFailed(val folderName: String, val detail: String? = null) : SessionNoticeReason
    data class ItemCannotBeRezzed(val itemName: String) : SessionNoticeReason
    data class RezLinkOpenOriginalFolderFirst(val itemName: String) : SessionNoticeReason
    data class ItemAlreadyBeingRezzed(val itemName: String) : SessionNoticeReason
    data class RestoreToWorldNoCopyBlocked(val itemName: String) : SessionNoticeReason
    data object OutfitOperationInProgress : SessionNoticeReason
    data class BrokenOutfitLinksSkipped(val count: Int) : SessionNoticeReason
    data class LibraryOutfitItemsSkipped(val count: Int) : SessionNoticeReason
    data class LinkedItemLoadFailed(val itemName: String, val detail: String? = null) : SessionNoticeReason
    data object WearablesSyncingFromServer : SessionNoticeReason
    data class MaxWornWearablesExceeded(val maxWearables: Int) : SessionNoticeReason
    data class CannotRemoveRequiredBodyPart(val wearableType: WearableType? = null) : SessionNoticeReason
    data class CurrentOutfitFolderActionDisallowed(val action: OutfitFolderAction) : SessionNoticeReason
    data class FolderInTrashBeforeOutfitAction(val action: OutfitFolderAction) : SessionNoticeReason
    data class OutfitFolderLoadFailed(val detail: String? = null) : SessionNoticeReason
    data object CofLoadFailedBeforeSave : SessionNoticeReason
    data object CofLoadFailedBeforeUpdate : SessionNoticeReason
    data class CreateOutfitFolderFailed(val outfitName: String, val detail: String? = null) : SessionNoticeReason
    data class SaveOutfitAllLinksFailed(val outfitName: String, val linkCount: Int, val detail: String? = null) : SessionNoticeReason
    data class SaveOutfitPartiallySaved(val outfitName: String, val savedCount: Int, val failedCount: Int) : SessionNoticeReason
    data class UpdateOutfitPartiallyUpdated(val savedCount: Int, val failedCount: Int, val detail: String? = null) : SessionNoticeReason
    data class UpdateOutfitLinksFailed(val detail: String? = null) : SessionNoticeReason
    data class UpdateOutfitLayerOrderFailed(val detail: String? = null) : SessionNoticeReason
    data class RemoveStaleOutfitLinksFailed(val detail: String? = null) : SessionNoticeReason
    data object SomeStaleOutfitLinksNotRemoved : SessionNoticeReason
    data class OutfitUpdatedRefreshFailed(val folderName: String, val detail: String? = null) : SessionNoticeReason
    data class SaveShapeFailed(val isNewShape: Boolean, val detail: String? = null) : SessionNoticeReason
    data class CofSyncFailed(val kind: CofSyncFailureKind) : SessionNoticeReason
    data object GesturesDisabled : SessionNoticeReason
    data class GuestHandoffBlocked(val action: GuestHandoffBlockedAction) : SessionNoticeReason
    data class Generic(val detail: String) : SessionNoticeReason
}

sealed class ViewerNotice {
    data class Teleport(
        val text: String,
    ) : ViewerNotice()

    data class Info(
        val text: String,
        val typedReason: SessionNoticeReason,
    ) : ViewerNotice() {
        /** Raw English diagnostic message preserved for telemetry logs and bug reports. */
        val debugMessage: String get() = text
    }

    data class Disconnected(
        val reason: String,
        val kicked: Boolean = false,
        val typedReason: DisconnectReason = DisconnectReason.fromLegacyReason(reason, kicked),
    ) : ViewerNotice() {
        /** Raw English diagnostic reason preserved for telemetry logs and bug reports. */
        val debugMessage: String get() = reason
    }

    data class Error(
        val text: String,
        val typedReason: SessionNoticeReason,
        val expectedUserError: Boolean = false,
        val reasonCode: String? = null,
        val transientRecovery: Boolean = false,
    ) : ViewerNotice() {
        /** Raw English diagnostic message preserved for telemetry logs and bug reports. */
        val debugMessage: String get() = text
    }

    companion object {
        const val REASON_BROKEN_OUTFIT_LINKS: String = "BROKEN_OUTFIT_LINKS"
    }
}
