package app.linkpoint.core.parcel

import app.linkpoint.core.SynchronizedLruMap
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.ParcelBudgetFootprint
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Caller intent for an outbound `ParcelPropertiesRequest` (Medium 11) UDP packet.
 */
enum class ParcelPropertiesRequestIntent {
    /** Manual refresh/retry of the parcel currently under the avatar. */
    CURRENT_PARCEL_REFRESH,

    /** Inspection query for an arbitrary region rectangle (grid selection, subdivide, join). */
    INSPECTED_PARCEL_QUERY,
}

/**
 * Target state pipeline for an inbound `ParcelProperties` EventQueue message.
 */
enum class ParcelPropertiesRoute {
    /** Authoritative update for the avatar's current parcel (`_parcel`, flight, media, env, voice). */
    ACTIVE_PARCEL,

    /** Reply to an explicit remote/grid inspection query (`inspectedParcel`). */
    INSPECTED_PARCEL,

    /** Collision or hovered parcel push that only updates restricted parcel ban-line overlays. */
    RESTRICTED_OVERLAY_ONLY,

    /** Non-single result or unknown/stale sequence that must not mutate session state. */
    IGNORE,
}

/**
 * Second Life / OpenSimulator `ParcelProperties` `SequenceID` and `RequestResult` routing rules
 * (`llparcel.h` / `llviewerparcelmgr.h`).
 */
object ParcelPropertiesProtocol {
    const val SEQ_SELECTED_PARCEL: Int = -10_000
    const val SEQ_COLLISION_NOT_IN_GROUP: Int = -20_000
    const val SEQ_COLLISION_BANNED: Int = -30_000
    const val SEQ_COLLISION_NOT_ON_LIST: Int = -40_000
    const val SEQ_HOVERED_PARCEL: Int = -50_000

    const val REQUEST_RESULT_NO_DATA: Int = -1
    const val REQUEST_RESULT_SUCCESS: Int = 0
    const val REQUEST_RESULT_MULTIPLE: Int = 1

    const val MAX_PENDING_REQUESTS: Int = 128

    fun isCollisionSequenceId(sequenceId: Int): Boolean = sequenceId == SEQ_COLLISION_NOT_IN_GROUP ||
        sequenceId == SEQ_COLLISION_BANNED ||
        sequenceId == SEQ_COLLISION_NOT_ON_LIST

    fun isCollisionOrHoveredSequenceId(sequenceId: Int): Boolean = isCollisionSequenceId(sequenceId) || sequenceId == SEQ_HOVERED_PARCEL

    fun extractSequenceId(eventBody: Map<*, *>, parcelData: Map<*, *>): Int? = ((parcelData["SequenceID"] ?: eventBody["SequenceID"]) as? Number)?.toInt()

    fun extractRequestResult(eventBody: Map<*, *>, parcelData: Map<*, *>): Int? = ((parcelData["RequestResult"] ?: eventBody["RequestResult"]) as? Number)?.toInt()

    fun route(
        sequenceId: Int?,
        requestResult: Int?,
        pendingIntent: ParcelPropertiesRequestIntent?,
    ): ParcelPropertiesRoute {
        if (requestResult != null && requestResult != REQUEST_RESULT_SUCCESS) {
            return ParcelPropertiesRoute.IGNORE
        }
        return when {
            sequenceId == null || sequenceId == SEQ_SELECTED_PARCEL -> ParcelPropertiesRoute.ACTIVE_PARCEL

            isCollisionOrHoveredSequenceId(sequenceId) -> ParcelPropertiesRoute.RESTRICTED_OVERLAY_ONLY

            sequenceId > 0 -> when (pendingIntent) {
                ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH -> ParcelPropertiesRoute.ACTIVE_PARCEL
                ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY -> ParcelPropertiesRoute.INSPECTED_PARCEL
                null -> ParcelPropertiesRoute.IGNORE
            }

            else -> ParcelPropertiesRoute.IGNORE
        }
    }

    /**
     * Classify the ban-line overlay kind for a `ParcelProperties` event. For simulator collision
     * pushes (`-20000`, `-30000`, `-40000`), falls back to [BanLineKind.NO_ENTRY_YELLOW] (or
     * [BanLineKind.PAY_TO_ENTER_GREEN] when pass purchase is enabled) if the simulator omitted
     * restriction flags on the collision payload.
     */
    fun classifyOverlayBanKind(
        sequenceId: Int?,
        info: ParcelInfo,
        selfId: UUID?,
    ): BanLineKind {
        val classified = BanLineKind.classify(
            parcelFlags = info.parcelFlags,
            passPrice = info.passPrice,
            ownerId = info.ownerId,
            selfId = selfId,
        )
        if (classified != BanLineKind.NONE) return classified
        if (sequenceId != null && isCollisionSequenceId(sequenceId)) {
            if (info.ownerId != null && selfId != null && info.ownerId == selfId) {
                return BanLineKind.NONE
            }
            val payToEnter = (info.parcelFlags and ParcelFlags.USE_PASS_LIST) != 0L && info.passPrice > 0
            return if (payToEnter) BanLineKind.PAY_TO_ENTER_GREEN else BanLineKind.NO_ENTRY_YELLOW
        }
        return BanLineKind.NONE
    }
}

/**
 * Bounded per-session tracker for outbound `ParcelPropertiesRequest` intents and inspected parcel
 * metadata, kept isolated from the avatar's active parcel state.
 */
internal class ParcelPropertiesSessionState(
    maxPendingRequests: Int = ParcelPropertiesProtocol.MAX_PENDING_REQUESTS,
) {
    private val requestSeq = AtomicInteger(1)
    private val pendingRequests = SynchronizedLruMap<Int, ParcelPropertiesRequestIntent>(maxPendingRequests)

    internal val _inspectedParcel = MutableStateFlow<ParcelInfo?>(null)
    val inspectedParcel: StateFlow<ParcelInfo?> = _inspectedParcel

    internal val _inspectedParcelPropertiesRevision = MutableStateFlow(0L)
    val inspectedParcelPropertiesRevision: StateFlow<Long> = _inspectedParcelPropertiesRevision

    fun allocateSequenceId(intent: ParcelPropertiesRequestIntent): Int {
        val seq = requestSeq.getAndUpdate { cur -> if (cur == Int.MAX_VALUE) 1 else cur + 1 }
        pendingRequests[seq] = intent
        return seq
    }

    fun consumeIntent(sequenceId: Int?): ParcelPropertiesRequestIntent? {
        if (sequenceId == null || sequenceId <= 0) return null
        return pendingRequests.remove(sequenceId)
    }

    fun updateInspectedParcel(info: ParcelInfo) {
        _inspectedParcel.value = info
        _inspectedParcelPropertiesRevision.update { it + 1L }
    }

    fun clearOnRegionChangeOrDisconnect() {
        pendingRequests.clear()
        _inspectedParcel.value = null
    }

    internal fun pendingRequestCount(): Int = pendingRequests.size
}

internal data class ParsedParcelProperties(
    val sequenceId: Int?,
    val requestResult: Int?,
    val envVersion: Int?,
    val info: ParcelInfo,
    val bitmap: ByteArray?,
    val aabbMin: Vec3?,
    val aabbMax: Vec3?,
)

internal fun parseParcelPropertiesEvent(
    eventBody: Map<*, *>,
    parseVec3: (Any?) -> FloatArray?,
    mediaParser: (Map<*, *>, Map<*, *>?) -> ParcelMedia?,
): ParsedParcelProperties? {
    val d = eventBody["ParcelData"].asLlsdList()?.firstOrNull().asLlsdMap() ?: return null
    val mediaData = eventBody["MediaData"].asLlsdList()?.firstOrNull().asLlsdMap()
    val envVersion = (
        eventBody["ParcelEnvironmentBlock"]
            .asLlsdList()
            ?.firstOrNull()
            .asLlsdMap()
            ?.get("ParcelEnvironmentVersion") as? Number
        )?.toInt()

    fun intVal(k: String): Int? = (d[k] as? Number)?.toInt()
    fun u32Val(k: String): Long = when (val raw = d[k]) {
        is Number -> raw.toLong() and 0xFFFFFFFFL

        is ByteArray -> if (raw.size >= 4) {
            ((raw[0].toLong() and 0xFFL) shl 24) or
                ((raw[1].toLong() and 0xFFL) shl 16) or
                ((raw[2].toLong() and 0xFFL) shl 8) or
                (raw[3].toLong() and 0xFFL)
        } else {
            0L
        }

        else -> 0L
    }
    fun floatVal(k: String): Float = (d[k] as? Number)?.toFloat() ?: 0f
    fun floatValOrNull(k: String): Float? = (d[k] as? Number)?.toFloat()?.takeIf { it.isFinite() }
    fun mediaBool(k: String): Boolean = when (val raw = mediaData?.get(k) ?: d[k]) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        else -> false
    }

    val ownerIsGroup = when (val raw = d["OwnerIsGroup"]) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        else -> false
    }
    fun parcelLimitBool(raw: Any?): Boolean = when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        else -> true
    }
    val rawSeeAvs = d["SeeAVs"]
    val rawAnyAvSounds = d["AnyAVSounds"]
    val rawGroupAvSounds = d["GroupAVSounds"]
    val haveNewParcelLimitData = rawSeeAvs != null || rawAnyAvSounds != null || rawGroupAvSounds != null
    val seeAvatars = parcelLimitBool(rawSeeAvs)
    val anyAvSounds = parcelLimitBool(rawAnyAvSounds)
    val groupAvSounds = parcelLimitBool(rawGroupAvSounds)
    val authBuyerId = (d["AuthBuyerID"] as? UUID)
        ?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L }
    val userLocation = parseVec3(d["UserLocation"])?.let { Vec3(it[0], it[1], it[2]) } ?: Vec3.ZERO
    val userLookAt = parseVec3(d["UserLookAt"])?.let { Vec3(it[0], it[1], it[2]) } ?: Vec3(1f, 0f, 0f)
    val info = ParcelInfo(
        localId = intVal("LocalID") ?: -1,
        name = d["Name"]?.toString() ?: "",
        description = d["Desc"]?.toString() ?: "",
        areaSqm = intVal("Area") ?: 0,
        ownerId = (d["OwnerID"] as? UUID)?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
        maxPrims = intVal("MaxPrims"),
        totalPrims = intVal("TotalPrims"),
        ownerPrims = intVal("OwnerPrims"),
        groupPrims = intVal("GroupPrims"),
        otherPrims = intVal("OtherPrims"),
        tempPrims = intVal("TempPrims"),
        musicUrl = d["MusicURL"]?.toString() ?: "",
        mediaUrl = d["MediaURL"]?.toString() ?: "",
        media = mediaParser(d, mediaData),
        parcelFlags = u32Val("ParcelFlags"),
        groupId = (d["GroupID"] as? UUID)?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
        salePrice = intVal("SalePrice") ?: 0,
        passPrice = intVal("PassPrice") ?: 0,
        passHours = floatVal("PassHours"),
        landingType = intVal("LandingType") ?: 0,
        authBuyerId = authBuyerId,
        ownerIsGroup = ownerIsGroup,
        isGroupOwned = ownerIsGroup || d["IsGroupOwned"] == true || (d["IsGroupOwned"] as? Number)?.toInt() == 1,
        userLocation = userLocation,
        userLookAt = userLookAt,
        otherCleanTime = intVal("OtherCleanTime") ?: 0,
        parcelId = (d["ParcelID"] as? UUID)
            ?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
        obscureMusic = mediaBool("ObscureMusic"),
        obscureMedia = mediaBool("ObscureMedia"),
        category = intVal("Category") ?: 0,
        snapshotId = (d["SnapshotID"] as? UUID)
            ?.takeIf { it.mostSignificantBits != 0L || it.leastSignificantBits != 0L },
        seeAvatars = seeAvatars,
        anyAvSounds = anyAvSounds,
        groupAvSounds = groupAvSounds,
        haveNewParcelLimitData = haveNewParcelLimitData,
        budgetFootprint = ParcelBudgetFootprint.fromBitmap(d["Bitmap"] as? ByteArray),
        simWideMaxPrims = intVal("SimWideMaxPrims"),
        simWideTotalPrims = intVal("SimWideTotalPrims"),
        parcelPrimBonus = floatValOrNull("ParcelPrimBonus"),
        parcelEnvironmentVersion = envVersion,
    )
    return ParsedParcelProperties(
        sequenceId = ParcelPropertiesProtocol.extractSequenceId(eventBody, d),
        requestResult = ParcelPropertiesProtocol.extractRequestResult(eventBody, d),
        envVersion = envVersion,
        info = info,
        bitmap = d["Bitmap"] as? ByteArray,
        aabbMin = parseVec3(d["AABBMin"])?.let { Vec3(it[0], it[1], it[2]) },
        aabbMax = parseVec3(d["AABBMax"])?.let { Vec3(it[0], it[1], it[2]) },
    )
}
