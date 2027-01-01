package app.linkpoint.core.model

import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.util.UUID

data class AvatarProfile(
    val id: UUID,
    val about: String,
    val bornOn: String,
    val partnerId: UUID?,
    val profileUrl: String,
    val flags: Long,
    val imageId: UUID? = null,
    val flAbout: String = "",
    val flImageId: UUID? = null,
)

/** A public group entry returned on a resident's profile via `AvatarGroupsReply` (Low 173). */
data class AvatarGroupEntry(
    val groupId: UUID,
    val groupName: String,
    val groupTitle: String = "",
    val insigniaId: UUID? = null,
    val groupPowers: Long = 0L,
    val acceptNotices: Boolean = false,
)

data class AvatarPickSummary(
    val pickId: UUID,
    val name: String,
)

data class AvatarPickDetail(
    val pickId: UUID,
    val creatorId: UUID,
    val topPick: Boolean,
    val parcelId: UUID,
    val name: String,
    val description: String,
    val snapshotId: UUID,
    val userName: String,
    val originalName: String,
    val simName: String,
    val posGlobalX: Double,
    val posGlobalY: Double,
    val posGlobalZ: Double,
    val sortOrder: Int,
    val enabled: Boolean,
)

data class AvatarClassifiedSummary(
    val classifiedId: UUID,
    val name: String,
)

data class AvatarClassifiedDetail(
    val classifiedId: UUID,
    val creatorId: UUID,
    val creationDate: Long,
    val expirationDate: Long,
    val category: Int,
    val name: String,
    val description: String,
    val parcelId: UUID,
    val parentEstate: Long,
    val snapshotId: UUID,
    val simName: String,
    val posGlobalX: Double,
    val posGlobalY: Double,
    val posGlobalZ: Double,
    val parcelName: String,
    val flags: Int,
    val priceForListing: Int,
)

/** Response status for a teleport lure card in an IM transcript. */
enum class LureResponseStatus {
    PENDING,
    ACCEPTED,
    DECLINED,
}

/** Session-scoped record of a teleport lure that the resident has accepted or declined. */
data class ResolvedLure(
    val lure: PendingOffer.Lure,
    val status: LureResponseStatus,
    val resolvedAtMs: Long,
) {
    val id: UUID get() = lure.id
}

/** Something another resident or scripted object asked of us that needs an explicit answer. */
sealed class PendingOffer {
    abstract val id: UUID
    abstract val fromName: String
    abstract val text: String
    abstract val fromAgentId: UUID?

    data class Lure(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        override val fromAgentId: UUID? = null,
    ) : PendingOffer()

    data class Friend(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        override val fromAgentId: UUID? = null,
    ) : PendingOffer()

    /**
     * An incoming calling card offer (`OfferCallingCard`, Low 301) from another resident.
     */
    data class CallingCard(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        val fromId: UUID,
    ) : PendingOffer() {
        override val fromAgentId: UUID get() = fromId
    }

    /**
     * An incoming inventory offer from another resident (`dialog = 4`, [isTaskOffer] = false)
     * or a scripted in-world object (`dialog = 9`, [isTaskOffer] = true).
     */
    data class InventoryOffer(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        val fromId: UUID,
        val assetType: Int = -1,
        val objectId: UUID? = null,
        val isTaskOffer: Boolean = false,
        val fromGroup: Boolean = false,
        val isOffline: Boolean = false,
    ) : PendingOffer() {
        override val fromAgentId: UUID get() = fromId
        val assetTypeLabel: String get() = assetTypeLabelFor(assetType)
    }

    /**
     * An incoming group invitation (`dialog = 3`). [membershipFee] is the enrollment fee in `L$`
     * decoded from the binary bucket (`0` when free to join).
     */
    data class GroupInvitation(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        val groupId: UUID,
        val groupName: String,
        val membershipFee: Int = 0,
        val roleId: UUID? = null,
        val useOfflineCap: Boolean = false,
    ) : PendingOffer() {
        override val fromAgentId: UUID get() = groupId
    }

    /**
     * An incoming teleport request (`IM_TELEPORT_REQUEST`, dialog = 26) where another resident
     * asks us to send them a teleport offer (`StartLure`).
     */
    data class TeleportRequest(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        val fromId: UUID,
    ) : PendingOffer() {
        override val fromAgentId: UUID get() = fromId
    }

    /**
     * An incoming ad-hoc conference chat invitation (`IM_SESSION_INVITE`, dialog = 16, or
     * non-group `ChatterBoxInvitation` EventQueue event), kept separate from formal group chat.
     */
    data class ConferenceInvitation(
        override val id: UUID,
        override val fromName: String,
        override val text: String,
        val sessionId: UUID,
        val sessionName: String,
        val fromId: UUID? = null,
        val initialParticipants: List<UUID> = emptyList(),
    ) : PendingOffer() {
        override val fromAgentId: UUID? get() = fromId
    }

    companion object {
        fun assetTypeLabelFor(assetType: Int): String = when (assetType) {
            0 -> "Texture"
            1 -> "Sound"
            2 -> "Calling Card"
            3 -> "Landmark"
            5 -> "Clothing"
            6 -> "Object"
            7 -> "Notecard"
            8 -> "Folder"
            10 -> "Script"
            13 -> "Body Part"
            20 -> "Animation"
            21 -> "Gesture"
            49 -> "Mesh"
            56 -> "Settings"
            57 -> "Material"
            else -> "Item"
        }
    }
}

enum class TeleportPhase {
    INITIATING,
    CONTACTING,
    PREPARING,
    ARRIVING,
    COMPLETED,
    FAILED,
    CANCELLED,
    ;

    val wireName: String get() = name.lowercase()
}

/** How a teleport transition should be presented in the UI (Aurora-Viewer fast-teleport model). */
enum class TeleportPresentationMode {
    /** Same-region jump: zero loading overlay, instant camera/position snap without GPU teardown. */
    SILENT_LOCAL,

    /** Cross-region transfer: lightweight non-blocking top status banner instead of a blocking dialog. */
    BANNER_REMOTE,
}

/** Bounded full-region/parcel-full auto-retry countdown state attached to a failed teleport. */
data class TeleportAutoRetryState(
    val attempt: Int,
    val maxAttempts: Int,
    val remainingSeconds: Int,
    val delaySeconds: Int,
    val reasonCode: String,
    val nextRetryAtMs: Long,
)

/** Active teleport session state for lightweight teleport banner and visual progress indicators. */
data class TeleportSessionState(
    val active: Boolean = true,
    val destination: String,
    val regionName: String? = null,
    val phase: TeleportPhase = TeleportPhase.INITIATING,
    val stepPercent: Int = 10,
    val statusText: String = "",
    val error: String? = null,
    val startedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    /**
     * Monotonic id of the teleport attempt this state belongs to, stamped by
     * [ViewerSession.startTeleportSession] (session 236, all-effects audit).
     * Async failures carry the attempt id they belong to and only mark the
     * session FAILED when it still matches — a stale attempt's failure can
     * no longer clobber a newer retry's session. 0 = unstamped (legacy).
     */
    val attemptId: Long = 0,
    val presentationMode: TeleportPresentationMode = TeleportPresentationMode.BANNER_REMOTE,
    /**
     * Canonical Second Life teleport failure code (for example `"no_host"` or `"region_full"`)
     * when the failure was classified from a simulator reason token, allowing the Android UI
     * layer to display a localized explanation.
     */
    val reasonCode: String? = null,
    /**
     * Active bounded backoff auto-retry countdown when a teleport failed with `region_full` or
     * `parcel_full`, or `null` when no automatic retry is scheduled.
     */
    val autoRetry: TeleportAutoRetryState? = null,
)

/**
 * Classifies and formats Second Life simulator `TeleportFailed` reason tokens and
 * `TeleportProgress` status tokens.
 *
 * Second Life simulators send internal snake_case localization keys (such as `"no_host"`,
 * `"sending_landmark"`, and `"resolving"`) rather than localized prose. Mapping them here
 * ensures users never see raw keys like `"Teleport failed: no_host"` and lets the host
 * suppress spurious auto-bug reports for expected server-side rejections (e.g., an offline
 * landmark destination region).
 */
object TeleportMessages {
    const val CODE_NO_HOST = "no_host"
    const val CODE_INVALID_TELEPORT = "invalid_tport"
    const val CODE_LANDMARK_NOT_FOUND = "landmark_not_found"
    const val CODE_REGION_FULL = "region_full"
    const val CODE_PARCEL_FULL = "parcel_full"
    const val CODE_REGION_RESTARTING = "region_restarting"
    const val CODE_ACCESS_DENIED = "access_denied"
    const val CODE_BLOCKED = "blocked_tport"
    const val CODE_MATURITY_RESTRICTED = "maturity_restricted"
    const val CODE_PAYMENT_INFO_REQUIRED = "payment_info_required"
    const val CODE_IN_PROGRESS = "in_progress"
    const val CODE_CANCELLED = "cancelled"
    const val CODE_NO_RESPONSE = "no_response"
    const val CODE_COULDNT_START = "couldnt_start_teleport"
    const val CODE_TOO_MANY_REQUESTS = "too_many_requests"
    const val CODE_NO_HOME = "no_home"
    const val CODE_CANNOT_TELEPORT_SITTING = "cannot_teleport_while_sitting"

    data class ClassifiedFailure(
        val message: String,
        val reasonCode: String? = null,
        val expectedUserError: Boolean = false,
    )

    private val expectedServerProseFragments = listOf(
        "destination region is full",
        "region is full",
        "target region is full",
        "parcel is full",
        "could not find teleport destination",
        "unable to locate teleport destination",
        "destination is offline",
        "region is offline",
        "region is currently offline",
        "region is restarting",
        "destination is restarting",
        "region is shutting down",
        "teleport refused",
        "teleport is blocked",
        "teleports are blocked",
        "teleporting is blocked",
        "blocked from teleporting",
        "you are banned",
        "not allowed to enter",
        "not allowed to teleport",
        "do not have access",
        "don't have access",
        "no access to",
        "access to this region",
        "access to the parcel",
        "maturity rating",
        "age verification",
        "payment info",
        "too many teleports",
        "cannot teleport",
        "cannot teleport while sitting",
        "teleport cancelled",
        "teleport canceled",
    )

    fun classifyFailure(rawReason: String): ClassifiedFailure {
        val trimmed = rawReason.trim()
        if (trimmed.isEmpty()) {
            return ClassifiedFailure(
                message = "Unable to complete teleport.",
                reasonCode = null,
                expectedUserError = false,
            )
        }
        val normalized = trimmed.lowercase().replace('-', '_').replace(' ', '_')
        return when (normalized) {
            "no_host",
            "nohost_tport",
            "offline_tport",
            "tport_offline",
            "cannot_find_destination",
            "could_not_find_destination",
            "no_destination",
            "region_offline",
            "region_down",
            "region_not_found",
            "destination_not_found",
            "no_region",
            "teleportnohost",
            -> ClassifiedFailure(
                message = "Unable to locate teleport destination. The region may be offline or no longer exists.",
                reasonCode = CODE_NO_HOST,
                expectedUserError = true,
            )

            "invalid_tport",
            "invalid_teleport",
            "teleport_invalid",
            -> ClassifiedFailure(
                message = "Problem encountered processing your teleport request. Please try again, or log out and back in if the issue persists.",
                reasonCode = CODE_INVALID_TELEPORT,
                expectedUserError = true,
            )

            "could_not_find_landmark",
            "no_landmark",
            "no_landmark_tport",
            "landmark_not_found",
            "invalid_landmark",
            "invalid_landmark_tport",
            "bad_landmark",
            -> ClassifiedFailure(
                message = "The landmark destination could not be found.",
                reasonCode = CODE_LANDMARK_NOT_FOUND,
                expectedUserError = true,
            )

            "region_full",
            "region_full_tport",
            "destination_full",
            "full_tport",
            "tport_full",
            -> ClassifiedFailure(
                message = "The destination region is full.",
                reasonCode = CODE_REGION_FULL,
                expectedUserError = true,
            )

            "parcel_full",
            "parcel_full_tport",
            "parcel_at_capacity",
            -> ClassifiedFailure(
                message = "The destination parcel is full.",
                reasonCode = CODE_PARCEL_FULL,
                expectedUserError = true,
            )

            "region_restarting",
            "region_shutting_down",
            "sim_restarting",
            "restarting",
            "restarting_tport",
            "tport_restarting",
            -> ClassifiedFailure(
                message = "The destination region is restarting. Please try again in a few minutes.",
                reasonCode = CODE_REGION_RESTARTING,
                expectedUserError = true,
            )

            "blocked_tport",
            "blocked_teleport",
            "tport_blocked",
            "teleport_blocked",
            -> ClassifiedFailure(
                message = "Teleporting into that region is blocked right now. Try again later or choose another destination.",
                reasonCode = CODE_BLOCKED,
                expectedUserError = true,
            )

            "noaccess_tport",
            "no_access_tport",
            "noaccess_teleport",
            "no_access",
            "banned",
            "banned_tport",
            "tport_banned",
            "teleport_banned",
            "estate_banned",
            "parcel_banned",
            "blocked",
            "telehub_blocked",
            "telehub_only",
            "direct_teleport_blocked",
            "parcel_teleport_blocked",
            "region_teleport_blocked",
            "estate_teleport_blocked",
            "experience_teleport_blocked",
            "access_denied",
            "denied_tport",
            "tport_denied",
            "teleport_denied",
            "refused_tport",
            "tport_refused",
            "teleport_refused",
            "access_list",
            "not_on_access_list",
            "parcel_access_denied",
            "region_access_denied",
            "estate_access_denied",
            "god_only",
            "linden_only",
            -> ClassifiedFailure(
                message = "Access to the teleport destination is restricted.",
                reasonCode = CODE_ACCESS_DENIED,
                expectedUserError = true,
            )

            "maturity",
            "too_young",
            "age_restricted",
            "maturity_restricted",
            "adult_only",
            "moderate_only",
            "age_verified_required",
            "maturity_mismatch",
            "account_maturity",
            -> ClassifiedFailure(
                message = "Your account maturity settings do not allow access to this destination.",
                reasonCode = CODE_MATURITY_RESTRICTED,
                expectedUserError = true,
            )

            "payment_info_required",
            "no_payment_info",
            "payment_required",
            "payment_info_on_file_required",
            "piof_required",
            -> ClassifiedFailure(
                message = "The destination requires payment information on file.",
                reasonCode = CODE_PAYMENT_INFO_REQUIRED,
                expectedUserError = true,
            )

            "busy",
            "busy_tport",
            "in_progress",
            "teleport_in_progress",
            "already_teleporting",
            -> ClassifiedFailure(
                message = "Another teleport is already in progress.",
                reasonCode = CODE_IN_PROGRESS,
                expectedUserError = true,
            )

            "cancelled",
            "canceled",
            "teleport_cancelled",
            "teleport_canceled",
            "user_cancelled",
            "user_canceled",
            -> ClassifiedFailure(
                message = "Teleport was cancelled.",
                reasonCode = CODE_CANCELLED,
                expectedUserError = true,
            )

            "no_response",
            "no_reply",
            "destination_no_response",
            -> ClassifiedFailure(
                message = "The destination region did not respond to the teleport request.",
                reasonCode = CODE_NO_RESPONSE,
                expectedUserError = true,
            )

            "couldnt_start_teleport",
            "could_not_start_teleport",
            "failed_to_start_teleport",
            "cant_tport_initiate",
            "cannot_start_teleport",
            "no_tport",
            -> ClassifiedFailure(
                message = "Unable to start teleport. Please try again in a moment.",
                reasonCode = CODE_COULDNT_START,
                expectedUserError = true,
            )

            "too_many_requests",
            "teleport_throttled",
            "rate_limited",
            "toofast_tport",
            "too_fast_tport",
            "throttle_tport",
            "too_many_teleports",
            -> ClassifiedFailure(
                message = "Too many teleport requests. Please wait a moment and try again.",
                reasonCode = CODE_TOO_MANY_REQUESTS,
                expectedUserError = true,
            )

            "no_home",
            "home_not_set",
            "no_home_location",
            -> ClassifiedFailure(
                message = "You do not have a home location set.",
                reasonCode = CODE_NO_HOME,
                expectedUserError = true,
            )

            "sitting",
            "sitting_tport",
            "tport_sitting",
            "cannot_teleport_while_sitting",
            "avatar_sitting",
            -> ClassifiedFailure(
                message = "You cannot teleport while sitting. Stand up and try again.",
                reasonCode = CODE_CANNOT_TELEPORT_SITTING,
                expectedUserError = true,
            )

            else -> {
                val lower = trimmed.lowercase()
                // Any other simulator *_tport / tport_* token is still a known-shape server
                // refusal: never surface the raw code or auto-file it as a bug.
                val isRawTportToken =
                    trimmed.all { it.isLetterOrDigit() || it == '_' || it == '-' } &&
                        (
                            (normalized.endsWith("_tport") && normalized.removeSuffix("_tport").any { it.isLetterOrDigit() }) ||
                                (normalized.startsWith("tport_") && normalized.removePrefix("tport_").any { it.isLetterOrDigit() })
                            )
                if (isRawTportToken) {
                    ClassifiedFailure(
                        message = "Problem encountered processing your teleport request. Please try again, or log out and back in if the issue persists.",
                        reasonCode = CODE_INVALID_TELEPORT,
                        expectedUserError = true,
                    )
                } else {
                    val isExpectedProse = expectedServerProseFragments.any { lower.contains(it) }
                    ClassifiedFailure(
                        message = trimmed,
                        reasonCode = null,
                        expectedUserError = isExpectedProse,
                    )
                }
            }
        }
    }

    fun formatProgress(rawMessage: String): String {
        val trimmed = rawMessage.trim()
        if (trimmed.isEmpty()) return ""
        return when (trimmed.lowercase()) {
            "sending_landmark" -> "Sending landmark…"
            "sending_home" -> "Sending home…"
            "sending_dest" -> "Sending destination…"
            "resolving" -> "Resolving destination…"
            "requesting" -> "Requesting teleport…"
            "contacting" -> "Contacting destination region…"
            "arriving" -> "Arriving at destination…"
            "redirecting" -> "Redirecting teleport…"
            else -> trimmed
        }
    }
}

/** One departure/arrival snapshot in the session's Teleport Back / Forward navigation stack and recent history. */
data class TeleportHistoryEntry(
    val regionName: String,
    val regionHandle: Long,
    val x: Float,
    val y: Float,
    val z: Float,
    val timestampMs: Long,
) {
    /** Region grid coordinates (region index, not metres) from the region handle. */
    val gridX: Int get() = ((regionHandle ushr 32) / 256).toInt()
    val gridY: Int get() = ((regionHandle and 0xFFFFFFFFL) / 256).toInt()

    val coordinatesLabel: String
        get() = "(${x.toInt()}, ${y.toInt()}, ${z.toInt()})"

    val displayLabel: String
        get() = "$regionName $coordinatesLabel"

    fun matchesQuery(query: String): Boolean {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return true
        val xi = x.toInt()
        val yi = y.toInt()
        val zi = z.toInt()
        val regionLower = regionName.lowercase()
        val coordsSlash = "$xi/$yi/$zi"
        val coordsComma = "$xi, $yi, $zi"
        val slurlLike = "$regionLower/$coordsSlash"
        return needle in regionLower ||
            needle in coordsComma ||
            needle in coordsSlash ||
            needle in slurlLike
    }
}

/** Deduplication and search filtering helpers for [TeleportHistoryEntry] lists. */
object TeleportHistoryFilter {
    const val DEFAULT_MAX_RECENT = 32
    private const val SAME_SPOT_DISTANCE_SQ = 4f // 2m radius

    fun isSameSpot(
        a: TeleportHistoryEntry,
        b: TeleportHistoryEntry,
    ): Boolean {
        val sameRegion =
            if (a.regionHandle != 0L && b.regionHandle != 0L) {
                a.regionHandle == b.regionHandle
            } else {
                a.regionName.equals(b.regionName, ignoreCase = true)
            }
        if (!sameRegion) return false
        val dx = a.x - b.x
        val dy = a.y - b.y
        val dz = a.z - b.z
        return (dx * dx + dy * dy + dz * dz) <= SAME_SPOT_DISTANCE_SQ
    }

    /** Prepend [incoming] to [existing] (newest first), deduplicating nearby spots in the same region. */
    fun mergeRecent(
        incoming: List<TeleportHistoryEntry>,
        existing: List<TeleportHistoryEntry>,
        maxEntries: Int = DEFAULT_MAX_RECENT,
    ): List<TeleportHistoryEntry> {
        val ordered =
            (incoming + existing)
                .filter { it.regionName.isNotBlank() }
                .sortedByDescending { it.timestampMs }
        val result = ArrayList<TeleportHistoryEntry>(minOf(ordered.size, maxEntries))
        for (candidate in ordered) {
            if (result.any { isSameSpot(it, candidate) }) continue
            result += candidate
            if (result.size >= maxEntries) break
        }
        return result
    }

    fun filter(
        entries: List<TeleportHistoryEntry>,
        query: String,
    ): List<TeleportHistoryEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return entries
        val tokens = trimmed.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        return entries.filter { entry -> tokens.all { token -> entry.matchesQuery(token) } }
    }
}

/** Session-scoped Teleport Back / Forward navigation state and recent teleport locations. */
data class TeleportHistoryState(
    val backStack: List<TeleportHistoryEntry> = emptyList(),
    val forwardStack: List<TeleportHistoryEntry> = emptyList(),
    val recentLocations: List<TeleportHistoryEntry> = emptyList(),
) {
    val canGoBack: Boolean get() = backStack.isNotEmpty()
    val canGoForward: Boolean get() = forwardStack.isNotEmpty()
}

/** Session-level Auto-Pilot / Follow-Avatar movement controller state. */
sealed class AutoPilotState {
    data object Idle : AutoPilotState()

    data class WalkingTo(
        val label: String,
        val targetX: Float,
        val targetY: Float,
        val targetZ: Float?,
        val distanceMeters: Float,
    ) : AutoPilotState()

    data class Following(
        val targetId: UUID,
        val targetName: String,
        val distanceMeters: Float,
    ) : AutoPilotState()
}

/** Simulator-supplied sit camera configuration from `AvatarSitResponse` (High 21). */
data class SitCameraConfig(
    val targetId: UUID,
    val sitPosition: Vec3 = Vec3.ZERO,
    val sitRotation: Quat = Quat.IDENTITY,
    val cameraEyeOffset: Vec3 = Vec3.ZERO,
    val cameraAtOffset: Vec3 = Vec3.ZERO,
    val forceMouselook: Boolean = false,
) {
    val hasCameraOffsets: Boolean
        get() = cameraEyeOffset != Vec3.ZERO || cameraAtOffset != Vec3.ZERO
}

/** Category tabs for Grid Directory Search (Dir*Query / Dir*Reply). */
enum class GridSearchTab(
    val label: String,
) {
    PLACES("Places"),
    LAND_SALES("Land Sales"),
    EVENTS("Events"),
    GROUPS("Groups"),
    PEOPLE("People"),
    CLASSIFIEDS("Classifieds"),
}

data class DirPlaceResult(
    val parcelId: UUID,
    val name: String,
    val forSale: Boolean,
    val auction: Boolean,
    val dwell: Float,
)

/** One parcel-for-sale row returned by `DirLandReply` (Low 50). */
data class DirLandResult(
    val parcelId: UUID,
    val name: String,
    val auction: Boolean,
    val forSale: Boolean,
    val salePrice: Int,
    val actualArea: Int,
)

fun decodeEventMaturityLabel(eventFlags: Long): String = when {
    (eventFlags and 0x02L) != 0L -> "Adult"
    (eventFlags and 0x01L) != 0L -> "Moderate"
    else -> "General"
}

data class DirEventResult(
    val ownerId: UUID,
    val name: String,
    val eventId: Long,
    val date: String,
    val unixTime: Long,
    val eventFlags: Long,
) {
    val maturityLabel: String get() = decodeEventMaturityLabel(eventFlags)
}

data class DirGroupResult(
    val groupId: UUID,
    val groupName: String,
    val members: Int,
    val searchOrder: Float,
)

data class DirPeopleResult(
    val agentId: UUID,
    val firstName: String,
    val lastName: String,
    val online: Boolean,
) {
    val fullName: String get() = "$firstName $lastName".trim()
}

data class DirClassifiedResult(
    val classifiedId: UUID,
    val name: String,
    val creationDate: Long,
    val expirationDate: Long,
    val priceForListing: Int,
    val classifiedFlags: Int = 0,
) {
    val isMature: Boolean get() = (classifiedFlags and 0x02) != 0
    val isAutoRenew: Boolean get() = (classifiedFlags and 0x20) != 0
}

/** Land Sales search type (`ST_*` constants from Second Life `llqueryflags.h`). */
enum class GridSearchLandType(
    val label: String,
    val searchType: Long,
) {
    ALL("All", 0xFFFFFFFFL),
    AUCTION("Auction", 0x00000002L),
    MAINLAND("Mainland", 0x00000008L),
    ESTATE("Estate", 0x00000010L),
}

/** Sort orders for directory queries (`DFQ_*_SORT` flags from Second Life `llqueryflags.h`). */
enum class GridSearchSortOrder(
    val label: String,
    val queryFlags: Long,
) {
    DEFAULT("Default", 0L),
    PRICE_ASC("Price ↑", 0x00018000L), // DFQ_PRICE_SORT | DFQ_SORT_ASC
    PRICE_DESC("Price ↓", 0x00010000L), // DFQ_PRICE_SORT
    PER_METER_ASC("L$/m² ↑", 0x00028000L), // DFQ_PER_METER_SORT | DFQ_SORT_ASC
    AREA_DESC("Area ↓", 0x00040000L), // DFQ_AREA_SORT
    NAME_ASC("Name A-Z", 0x00088000L), // DFQ_NAME_SORT | DFQ_SORT_ASC
    DWELL_DESC("Traffic ↓", 0x00000400L), // DFQ_DWELL_SORT
}

/** Named category choice for Places, Events, or Classifieds directory queries. */
data class GridSearchCategoryOption(
    val id: Int,
    val label: String,
)

/** Official Second Life directory category tables (`llparcel.h`, `llpaneldirevents.cpp`, `llclassifiedflags.h`). */
object GridSearchCategories {
    val PLACES: List<GridSearchCategoryOption> = listOf(
        GridSearchCategoryOption(-1, "All"),
        GridSearchCategoryOption(0, "Linden Location"),
        GridSearchCategoryOption(3, "Arts & Culture"),
        GridSearchCategoryOption(4, "Business"),
        GridSearchCategoryOption(5, "Educational"),
        GridSearchCategoryOption(6, "Gaming"),
        GridSearchCategoryOption(7, "Hangout"),
        GridSearchCategoryOption(8, "Newcomer Friendly"),
        GridSearchCategoryOption(9, "Parks & Nature"),
        GridSearchCategoryOption(10, "Residential"),
        GridSearchCategoryOption(11, "Shopping"),
        GridSearchCategoryOption(13, "Stage"),
        GridSearchCategoryOption(14, "Other"),
    )

    val EVENTS: List<GridSearchCategoryOption> = listOf(
        GridSearchCategoryOption(0, "All"),
        GridSearchCategoryOption(20, "Live Music"),
        GridSearchCategoryOption(23, "Nightlife"),
        GridSearchCategoryOption(27, "Arts & Culture"),
        GridSearchCategoryOption(26, "Education"),
        GridSearchCategoryOption(24, "Games & Contests"),
        GridSearchCategoryOption(19, "Sports"),
        GridSearchCategoryOption(18, "Discussion"),
        GridSearchCategoryOption(22, "Commercial"),
        GridSearchCategoryOption(25, "Pageants"),
        GridSearchCategoryOption(28, "Charity & Support"),
        GridSearchCategoryOption(29, "Miscellaneous"),
    )

    val CLASSIFIEDS: List<GridSearchCategoryOption> = listOf(
        GridSearchCategoryOption(0, "All"),
        GridSearchCategoryOption(1, "Shopping"),
        GridSearchCategoryOption(2, "Land Rental"),
        GridSearchCategoryOption(3, "Property Rental"),
        GridSearchCategoryOption(4, "Special Attraction"),
        GridSearchCategoryOption(5, "New Products"),
        GridSearchCategoryOption(6, "Employment"),
        GridSearchCategoryOption(7, "Wanted"),
        GridSearchCategoryOption(8, "Service"),
        GridSearchCategoryOption(9, "Personal"),
    )
}

/** Date filter mode for Events directory queries (`llpaneldirevents.cpp` / Firestorm `fsfloatersearch.cpp`). */
enum class GridSearchEventDateMode {
    UPCOMING,
    BY_DATE,
}

/**
 * Typed filter configuration for Grid Directory Search (`Dir*Query`), matching Second Life
 * `llqueryflags.h` and `llclassifiedflags.h` bitmasks.
 */
data class GridSearchFilter(
    val includeGeneral: Boolean = true,
    val includeModerate: Boolean = true,
    val includeAdult: Boolean = false,
    val placeCategory: Int = PLACE_CATEGORY_ANY,
    val eventCategory: Int = EVENT_CATEGORY_ALL,
    val eventDateMode: GridSearchEventDateMode = GridSearchEventDateMode.UPCOMING,
    val eventDayOffset: Int = 0,
    val classifiedCategory: Int = CLASSIFIED_CATEGORY_ALL,
    val landType: GridSearchLandType = GridSearchLandType.ALL,
    val maxPrice: Int? = null,
    val minArea: Int? = null,
    val sortOrder: GridSearchSortOrder = GridSearchSortOrder.DEFAULT,
    val queryStart: Int = 0,
) {
    /** Keeps General maturity enabled if all three maturity toggles are off. */
    fun normalized(): GridSearchFilter {
        val safeStart = queryStart.coerceAtLeast(0)
        val safePrice = maxPrice?.takeIf { it > 0 }
        val safeArea = minArea?.takeIf { it > 0 }
        val safeGeneral = if (!includeGeneral && !includeModerate && !includeAdult) true else includeGeneral
        val safeEventDayOffset = eventDayOffset.coerceIn(EVENT_DAY_OFFSET_MIN, EVENT_DAY_OFFSET_MAX)
        return copy(
            includeGeneral = safeGeneral,
            eventDayOffset = safeEventDayOffset,
            maxPrice = safePrice,
            minArea = safeArea,
            queryStart = safeStart,
        )
    }

    /** Updates maturity toggles while preserving the non-empty maturity mask invariant. */
    fun withMaturity(
        general: Boolean = includeGeneral,
        moderate: Boolean = includeModerate,
        adult: Boolean = includeAdult,
    ): GridSearchFilter = copy(
        includeGeneral = general,
        includeModerate = moderate,
        includeAdult = adult,
    ).normalized()

    /** Standard `DFQ_INC_*` maturity bitmask for Places, Events, Groups, and Land Sales. */
    fun directoryMaturityFlags(): Long {
        val n = normalized()
        var flags = 0L
        if (n.includeGeneral) flags = flags or DFQ_INC_PG
        if (n.includeModerate) flags = flags or DFQ_INC_MATURE
        if (n.includeAdult) flags = flags or DFQ_INC_ADULT
        return flags
    }

    /** Classified maturity bitmask (`llclassifiedflags.cpp` `pack_classified_flags_request`). */
    fun classifiedMaturityFlags(): Long {
        val n = normalized()
        var flags = 0L
        if (n.includeGeneral) flags = flags or CLASSIFIED_QUERY_INC_PG
        if (n.includeModerate) flags = flags or CLASSIFIED_QUERY_INC_MATURE
        if (n.includeAdult) flags = flags or CLASSIFIED_QUERY_INC_ADULT
        return flags
    }

    fun placesQueryFlags(): Long {
        val sort = if (sortOrder == GridSearchSortOrder.DEFAULT) DFQ_DWELL_SORT else sortOrder.queryFlags
        return DFQ_PLACES or sort or directoryMaturityFlags()
    }

    fun eventsQueryFlags(): Long = DFQ_DATE_EVENTS or directoryMaturityFlags()

    fun groupsQueryFlags(): Long = DFQ_GROUPS or DFQ_DWELL_SORT or directoryMaturityFlags()

    fun landQueryFlags(): Long {
        val n = normalized()
        val sort = if (n.sortOrder == GridSearchSortOrder.DEFAULT) {
            GridSearchSortOrder.PRICE_ASC.queryFlags
        } else {
            n.sortOrder.queryFlags
        }
        var flags = sort or n.directoryMaturityFlags()
        if (n.maxPrice != null && n.maxPrice > 0) flags = flags or DFQ_LIMIT_BY_PRICE
        if (n.minArea != null && n.minArea > 0) flags = flags or DFQ_LIMIT_BY_AREA
        return flags
    }

    /**
     * Formats `DirEventsQuery.QueryText` as `"u|<categoryId>|<query>"` for [GridSearchEventDateMode.UPCOMING]
     * or `"<dayOffset>|<categoryId>|<query>"` for [GridSearchEventDateMode.BY_DATE]
     * (`llpaneldirevents.cpp` / Firestorm `fsfloatersearch.cpp`).
     */
    fun formattedEventQueryText(query: String): String {
        val n = normalized()
        val dateToken = when (n.eventDateMode) {
            GridSearchEventDateMode.UPCOMING -> "u"
            GridSearchEventDateMode.BY_DATE -> n.eventDayOffset.toString()
        }
        return "$dateToken|${n.eventCategory}|${query.trim()}"
    }

    /** Counts active non-default filters for the given [tab] (shown in the collapsed filter badge). */
    fun activeFilterCount(tab: GridSearchTab): Int {
        val n = normalized()
        var count = 0
        if (tab != GridSearchTab.PEOPLE) {
            if (!n.includeGeneral) count++
            if (!n.includeModerate) count++
            if (n.includeAdult) count++
        }
        when (tab) {
            GridSearchTab.PLACES -> {
                if (n.placeCategory != PLACE_CATEGORY_ANY) count++
                if (n.sortOrder != GridSearchSortOrder.DEFAULT && n.sortOrder != GridSearchSortOrder.DWELL_DESC) count++
            }

            GridSearchTab.LAND_SALES -> {
                if (n.landType != GridSearchLandType.ALL) count++
                if (n.maxPrice != null && n.maxPrice > 0) count++
                if (n.minArea != null && n.minArea > 0) count++
                if (n.sortOrder != GridSearchSortOrder.DEFAULT && n.sortOrder != GridSearchSortOrder.DWELL_DESC) count++
            }

            GridSearchTab.EVENTS -> {
                if (n.eventCategory != EVENT_CATEGORY_ALL) count++
                if (n.eventDateMode == GridSearchEventDateMode.BY_DATE) count++
            }

            GridSearchTab.CLASSIFIEDS -> {
                if (n.classifiedCategory != CLASSIFIED_CATEGORY_ALL) count++
            }

            GridSearchTab.GROUPS, GridSearchTab.PEOPLE -> Unit
        }
        return count
    }

    companion object {
        const val DEFAULT_PAGE_SIZE: Int = 100
        const val PLACE_CATEGORY_ANY: Int = -1
        const val EVENT_CATEGORY_ALL: Int = 0
        const val EVENT_DAY_OFFSET_MIN: Int = -365
        const val EVENT_DAY_OFFSET_MAX: Int = 365
        const val CLASSIFIED_CATEGORY_ALL: Int = 0

        const val DFQ_PEOPLE: Long = 0x00000001L
        const val DFQ_PLACES: Long = 0x00000004L
        const val DFQ_GROUPS: Long = 0x00000010L
        const val DFQ_DATE_EVENTS: Long = 0x00000020L
        const val DFQ_DWELL_SORT: Long = 0x00000400L
        const val DFQ_SORT_ASC: Long = 0x00008000L
        const val DFQ_PRICE_SORT: Long = 0x00010000L
        const val DFQ_PER_METER_SORT: Long = 0x00020000L
        const val DFQ_AREA_SORT: Long = 0x00040000L
        const val DFQ_NAME_SORT: Long = 0x00080000L
        const val DFQ_LIMIT_BY_PRICE: Long = 0x00100000L
        const val DFQ_LIMIT_BY_AREA: Long = 0x00200000L
        const val DFQ_INC_PG: Long = 0x01000000L
        const val DFQ_INC_MATURE: Long = 0x02000000L
        const val DFQ_INC_ADULT: Long = 0x04000000L

        const val CLASSIFIED_QUERY_INC_PG: Long = 0x00000004L
        const val CLASSIFIED_QUERY_INC_MATURE: Long = 0x00000008L
        const val CLASSIFIED_QUERY_INC_ADULT: Long = 0x00000040L
    }
}

/** Standard Second Life / OpenSim parcel directory categories (`LLParcel::ECategory`). */
enum class GridSearchPlaceCategory(
    val id: Int,
    val label: String,
) {
    ANY(-1, "Any"),
    LINDEN(1, "Linden Location"),
    ADULT(2, "Adult"),
    ARTS(3, "Arts & Culture"),
    BUSINESS(4, "Business"),
    EDUCATIONAL(5, "Educational"),
    GAMING(6, "Gaming"),
    HANGOUT(7, "Hangout"),
    NEWCOMER(8, "Newcomer Friendly"),
    PARK(9, "Parks & Nature"),
    RESIDENTIAL(10, "Residential"),
    SHOPPING(11, "Shopping"),
    STAGE(12, "Stage"),
    OTHER(13, "Other"),
    RENTAL(14, "Rental"),
    ;

    companion object {
        fun fromId(id: Int): GridSearchPlaceCategory = entries.firstOrNull { it.id == id } ?: ANY
    }
}

/** Wire-level constants and pagination helpers for Second Life / OpenSim `Dir*Query` messages. */
object GridSearchDirectory {
    /** Base dwell-sorted query flag used by Places, Events, and Groups directory queries. */
    const val DFQ_BASE: Long = 0x00000401L

    /** Base flag for `DirPeopleQuery` (`DFQ_PEOPLE`). */
    const val DFQ_PEOPLE: Long = 0x00000001L

    /** Include General (PG) maturity results in `DirPlacesQuery`, `DirEventsQuery`, and `DirGroupsQuery`. */
    const val DFQ_INC_PG: Long = 0x01000000L

    /** Include Moderate (Mature) maturity results in `DirPlacesQuery`, `DirEventsQuery`, and `DirGroupsQuery`. */
    const val DFQ_INC_MATURE: Long = 0x02000000L

    /** Include Adult maturity results in `DirPlacesQuery`, `DirEventsQuery`, and `DirGroupsQuery`. */
    const val DFQ_INC_ADULT: Long = 0x04000000L

    /** Include General (PG) maturity results in `DirClassifiedQuery`. */
    const val CLASSIFIED_QUERY_INC_PG: Long = 0x00000004L

    /** Include Moderate (Mature) maturity results in `DirClassifiedQuery`. */
    const val CLASSIFIED_QUERY_INC_MATURE: Long = 0x00000008L

    /** Include Adult maturity results in `DirClassifiedQuery`. */
    const val CLASSIFIED_QUERY_INC_ADULT: Long = 0x00000040L

    const val PLACE_CATEGORY_ANY: Int = -1
    const val CLASSIFIED_CATEGORY_ANY: Long = 0L

    const val DEFAULT_PAGE_SIZE: Int = 100
    const val CLASSIFIED_PAGE_SIZE: Int = 16

    fun pageSize(tab: GridSearchTab): Int = when (tab) {
        GridSearchTab.CLASSIFIEDS -> CLASSIFIED_PAGE_SIZE

        GridSearchTab.PLACES,
        GridSearchTab.LAND_SALES,
        GridSearchTab.EVENTS,
        GridSearchTab.GROUPS,
        GridSearchTab.PEOPLE,
        -> DEFAULT_PAGE_SIZE
    }

    /** Encodes the Second Life `QueryFlags` bitmask for [tab] and active maturity ratings. */
    fun encodeQueryFlags(
        tab: GridSearchTab,
        includeGeneral: Boolean = true,
        includeModerate: Boolean = true,
        includeAdult: Boolean = false,
    ): Long = when (tab) {
        GridSearchTab.PEOPLE -> DFQ_PEOPLE

        GridSearchTab.CLASSIFIEDS -> {
            var flags = 0L
            if (includeGeneral) flags = flags or CLASSIFIED_QUERY_INC_PG
            if (includeModerate) flags = flags or CLASSIFIED_QUERY_INC_MATURE
            if (includeAdult) flags = flags or CLASSIFIED_QUERY_INC_ADULT
            flags
        }

        GridSearchTab.PLACES,
        GridSearchTab.LAND_SALES,
        GridSearchTab.EVENTS,
        GridSearchTab.GROUPS,
        -> {
            var flags = DFQ_BASE
            if (includeGeneral) flags = flags or DFQ_INC_PG
            if (includeModerate) flags = flags or DFQ_INC_MATURE
            if (includeAdult) flags = flags or DFQ_INC_ADULT
            flags
        }
    }

    fun nextQueryStart(currentStart: Int, tab: GridSearchTab): Int = currentStart.coerceAtLeast(0) + pageSize(tab)

    fun previousQueryStart(currentStart: Int, tab: GridSearchTab): Int = (currentStart - pageSize(tab)).coerceAtLeast(0)

    fun pageNumber(queryStart: Int, tab: GridSearchTab): Int = (queryStart.coerceAtLeast(0) / pageSize(tab)) + 1
}

data class GridSearchState(
    val queryId: UUID? = null,
    val tab: GridSearchTab = GridSearchTab.PLACES,
    val query: String = "",
    val filter: GridSearchFilter = GridSearchFilter(),
    val queryStart: Int = 0,
    val hasMorePages: Boolean = false,
    val searching: Boolean = false,
    val hasSearched: Boolean = false,
    val timedOut: Boolean = false,
    val places: List<DirPlaceResult> = emptyList(),
    val landSales: List<DirLandResult> = emptyList(),
    val events: List<DirEventResult> = emptyList(),
    val groups: List<DirGroupResult> = emptyList(),
    val people: List<DirPeopleResult> = emptyList(),
    val classifieds: List<DirClassifiedResult> = emptyList(),
    val includeGeneral: Boolean = true,
    val includeModerate: Boolean = true,
    val includeAdult: Boolean = false,
    val placeCategory: Int = GridSearchDirectory.PLACE_CATEGORY_ANY,
    val classifiedCategory: Long = GridSearchDirectory.CLASSIFIED_CATEGORY_ANY,
    val regionFilter: String = "",
    val hasMore: Boolean = false,
)

/** Official Second Life mute entry types (`LLMute::EType` in `llmutelist.h`). */
enum class MuteType(
    val code: Int,
    val label: String,
) {
    BY_NAME(0, "By name"),
    AGENT(1, "Resident"),
    OBJECT(2, "Object"),
    GROUP(3, "Group"),
    EXTERNAL(4, "External"),
    ;

    companion object {
        fun fromCode(code: Int): MuteType = entries.firstOrNull { it.code == code } ?: BY_NAME
    }
}

/**
 * Official Second Life mute property bitmask (`LLMute::EFlags` in `llmutelist.h`).
 * For backwards compatibility with pre-flags viewers, `0` means *all* properties are muted;
 * setting a flag bit *allows* (does NOT mute) that specific property.
 */
object MuteFlags {
    const val DEFAULT = 0L
    const val TEXT_CHAT = 0x1L
    const val VOICE_CHAT = 0x2L
    const val PARTICLES = 0x4L
    const val OBJECT_SOUNDS = 0x8L
    const val ALL = 0xFL
}

/** One entry in the resident's grid-synchronised mute / block list. */
data class MuteEntry(
    val id: UUID,
    val name: String,
    val type: MuteType = MuteType.AGENT,
    val flags: Long = MuteFlags.DEFAULT,
) {
    /**
     * Returns true when this entry blocks [propertyFlag] (`llmutelist.cpp:L798-L804`).
     * Passing `0L` checks whether the entry is muted as a whole.
     */
    fun blocksProperty(propertyFlag: Long = 0L): Boolean = if (propertyFlag == 0L) true else (flags and propertyFlag) == 0L
}

/** Cached mute list text and its `LLCRC` (CRC-32) for `MuteListRequest` / `UseCachedMuteList`. */
data class CachedMuteList(
    val rawText: String,
    val crc: Long,
    val entries: List<MuteEntry> = MuteListCodec.parse(rawText),
)

/** Persistence hook for per-agent cached mute list files and CRCs. */
interface MuteCacheStore {
    fun load(agentId: UUID): CachedMuteList?

    fun save(
        agentId: UUID,
        rawText: String,
        crc: Long,
    )
}

/** Default in-memory [MuteCacheStore] so standalone [app.linkpoint.core.ViewerSession] instances work without Android Prefs. */
class InMemoryMuteCacheStore : MuteCacheStore {
    private val map = java.util.concurrent.ConcurrentHashMap<UUID, CachedMuteList>()

    override fun load(agentId: UUID): CachedMuteList? = map[agentId]

    override fun save(
        agentId: UUID,
        rawText: String,
        crc: Long,
    ) {
        map[agentId] = CachedMuteList(rawText, crc and 0xFFFFFFFFL)
    }
}

/**
 * Codec for Second Life pipe-delimited mute xfer files and `LLCRC` checksums
 * (`LLMuteList::loadFromFile`, `LLMuteList::saveToFile`, `LLCRC`).
 */
object MuteListCodec {
    val NULL_UUID: UUID = UUID(0L, 0L)

    /**
     * Parse a pipe-delimited mute file (`"%d %s %s|%u\n"`, or legacy `"0 <null-uuid> Name|\n"`).
     * Malformed lines are skipped rather than failing the whole list.
     */
    fun parse(text: String): List<MuteEntry> {
        if (text.isBlank()) return emptyList()
        val ordered = LinkedHashMap<String, MuteEntry>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trimEnd('\r').trimStart()
            if (line.isEmpty()) continue
            val sp1 = line.indexOfFirst { it == ' ' || it == '\t' }
            if (sp1 <= 0) continue
            val typeCode = line.substring(0, sp1).toIntOrNull() ?: continue
            val afterType = line.substring(sp1 + 1).trimStart(' ', '\t')
            val sp2 = afterType.indexOfFirst { it == ' ' || it == '\t' }
            if (sp2 <= 0) continue
            val uuid = runCatching { UUID.fromString(afterType.substring(0, sp2)) }.getOrNull() ?: continue
            val afterId = afterType.substring(sp2 + 1).trimStart(' ', '\t')
            val pipeIdx = afterId.indexOf('|')
            if (pipeIdx < 0) continue
            val name = afterId.substring(0, pipeIdx)
            val flagsToken = afterId.substring(pipeIdx + 1).trim()
            val flags = if (flagsToken.isEmpty()) 0L else (flagsToken.toLongOrNull()?.and(0xFFFFFFFFL) ?: 0L)
            if (uuid == NULL_UUID || typeCode == MuteType.BY_NAME.code) {
                if (name.isNotEmpty()) {
                    val key = "name:${name.lowercase()}"
                    ordered.remove(key)
                    ordered[key] = MuteEntry(NULL_UUID, name, MuteType.BY_NAME, 0L)
                }
            } else {
                val key = "id:$uuid"
                ordered.remove(key)
                ordered[key] = MuteEntry(uuid, name, MuteType.fromCode(typeCode), flags)
            }
        }
        return ArrayList(ordered.values)
    }

    /** Format mute entries in canonical `LLMuteList::saveToFile` pipe-delimited syntax. */
    fun format(entries: List<MuteEntry>): String {
        if (entries.isEmpty()) return ""
        val sb = StringBuilder()
        for (e in entries) {
            when {
                e.type == MuteType.EXTERNAL -> {}

                e.type == MuteType.BY_NAME || e.id == NULL_UUID -> {
                    if (e.name.isNotEmpty()) {
                        sb
                            .append(
                                MuteType.BY_NAME.code,
                            ).append(' ')
                            .append(NULL_UUID)
                            .append(' ')
                            .append(e.name)
                            .append("|\n")
                    }
                }

                else -> {
                    sb
                        .append(e.type.code)
                        .append(' ')
                        .append(e.id)
                        .append(' ')
                        .append(e.name)
                        .append('|')
                        .append(e.flags and 0xFFFFFFFFL)
                        .append('\n')
                }
            }
        }
        return sb.toString()
    }

    /** Compute `LLCRC` (standard IEEE 802.3 CRC-32, unsigned 32-bit `0..0xFFFFFFFF`). Empty input yields `0L`. */
    fun crc32(bytes: ByteArray): Long {
        if (bytes.isEmpty()) return 0L
        return java.util.zip
            .CRC32()
            .apply { update(bytes) }
            .value and 0xFFFFFFFFL
    }

    fun crc32(text: String): Long = crc32(text.toByteArray(Charsets.UTF_8))

    /** Official Viewer `LLMuteList::isLinden` check: residents with last name `"Linden"` cannot be text-muted. */
    fun isLinden(name: String): Boolean {
        val tokens =
            name
                .replace('.', ' ')
                .trim()
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() }
        return tokens.size >= 2 && tokens[1].equals("linden", ignoreCase = true)
    }
}

/** Detailed parcel metadata returned by `ParcelInfoReply` (Low 55) for directory search results. */
data class ParcelDirectoryInfo(
    val parcelId: UUID,
    val ownerId: UUID,
    val name: String,
    val description: String,
    val actualArea: Int,
    val billableArea: Int,
    val flags: Int,
    val globalX: Float,
    val globalY: Float,
    val globalZ: Float,
    val simName: String,
    val snapshotId: UUID,
    val dwell: Float,
    val salePrice: Int,
    val auctionId: Int,
) {
    val gridX: Int get() = (globalX / 256f).toInt().coerceAtLeast(0)
    val gridY: Int get() = (globalY / 256f).toInt().coerceAtLeast(0)
    val localX: Float get() = (((globalX % 256f) + 256f) % 256f).coerceIn(1f, 254f)
    val localY: Float get() = (((globalY % 256f) + 256f) % 256f).coerceIn(1f, 254f)
    val localZ: Float get() = globalZ.coerceIn(0f, 4096f)
    val regionHandle: Long
        get() =
            if (globalX > 0f || globalY > 0f) {
                ((gridX.toLong() * 256L) shl 32) or ((gridY.toLong() * 256L) and 0xFFFFFFFFL)
            } else {
                0L
            }
    val maturityLabel: String
        get() =
            when {
                (flags and 0x02) != 0 -> "Adult"
                (flags and 0x01) != 0 -> "Moderate"
                else -> "General"
            }
}

/** Detailed event metadata returned by `EventInfoReply` (Low 180) for directory search results. */
data class EventDirectoryInfo(
    val eventId: Long,
    val creator: String,
    val name: String,
    val category: String,
    val description: String,
    val date: String,
    val dateUtc: Long,
    val durationMinutes: Long,
    val cover: Long,
    val amount: Long,
    val simName: String,
    val globalX: Double,
    val globalY: Double,
    val globalZ: Double,
    val eventFlags: Long,
) {
    val gridX: Int get() = (globalX / 256.0).toInt().coerceAtLeast(0)
    val gridY: Int get() = (globalY / 256.0).toInt().coerceAtLeast(0)
    val localX: Float get() = ((((globalX % 256.0) + 256.0) % 256.0).toFloat()).coerceIn(1f, 254f)
    val localY: Float get() = ((((globalY % 256.0) + 256.0) % 256.0).toFloat()).coerceIn(1f, 254f)
    val localZ: Float get() = globalZ.toFloat().coerceIn(0f, 4096f)
    val regionHandle: Long
        get() =
            if (globalX > 0.0 || globalY > 0.0) {
                ((gridX.toLong() * 256L) shl 32) or ((gridY.toLong() * 256L) and 0xFFFFFFFFL)
            } else {
                0L
            }
    val maturityLabel: String
        get() = decodeEventMaturityLabel(eventFlags)
}
