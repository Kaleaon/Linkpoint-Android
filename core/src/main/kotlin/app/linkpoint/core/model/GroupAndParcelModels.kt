package app.linkpoint.core.model

import app.linkpoint.core.scene.Vec3
import java.util.UUID
import kotlin.math.roundToInt

/** Official Second Life group power bitmasks (`roles_constants.h`). */
object GroupPowers {
    const val NONE: Long = 0L
    const val MEMBER_INVITE: Long = 1L shl 1
    const val MEMBER_EJECT: Long = 1L shl 2
    const val MEMBER_OPTIONS: Long = 1L shl 3
    const val ROLE_CREATE: Long = 1L shl 4
    const val ROLE_DELETE: Long = 1L shl 5
    const val ROLE_PROPERTIES: Long = 1L shl 6
    const val ROLE_ASSIGN_MEMBER_LIMITED: Long = 1L shl 7
    const val ROLE_ASSIGN_MEMBER: Long = 1L shl 8
    const val ROLE_REMOVE_MEMBER: Long = 1L shl 9
    const val ROLE_CHANGE_ACTIONS: Long = 1L shl 10
    const val GROUP_CHANGE_IDENTITY: Long = 1L shl 11

    /** Deed land and buy land for group (`GP_LAND_DEED = 0x1 << 12`). */
    const val GP_LAND_DEED: Long = 1L shl 12

    /** Abandon/release group-owned land (`GP_LAND_RELEASE = 0x1 << 13`). */
    const val GP_LAND_RELEASE: Long = 1L shl 13

    /** Set parcel sale price and authorized buyer for group-owned land (`GP_LAND_SET_SALE_INFO = 0x1 << 14`). */
    const val GP_LAND_SET_SALE_INFO: Long = 1L shl 14

    /** Subdivide and join group-owned land parcels (`GP_LAND_DIVIDE_JOIN = 0x1 << 15`). */
    const val GP_LAND_DIVIDE_JOIN: Long = 1L shl 15

    /** Join group chat sessions (`GP_SESSION_JOIN = 0x1 << 16`). */
    const val GP_SESSION_JOIN: Long = 1L shl 16

    /** Toggle "Show in Find Places" and set search category (`GP_LAND_FIND_PLACES = 0x1 << 17`). */
    const val GP_LAND_FIND_PLACES: Long = 1L shl 17

    /** Change parcel name, description, and publish settings (`GP_LAND_CHANGE_IDENTITY = 0x1 << 18`). */
    const val GP_LAND_CHANGE_IDENTITY: Long = 1L shl 18

    /** Set landing point and routing (`GP_LAND_SET_LANDING_POINT = 0x1 << 19`). */
    const val GP_LAND_SET_LANDING_POINT: Long = 1L shl 19

    /** Change parcel music and media settings (`GP_LAND_CHANGE_MEDIA = 0x1 << 20`). */
    const val GP_LAND_CHANGE_MEDIA: Long = 1L shl 20

    /** Toggle "Edit Terrain" on group land (`GP_LAND_EDIT = 0x1 << 21`). */
    const val GP_LAND_EDIT: Long = 1L shl 21

    /** Toggle About Land > Options settings (`GP_LAND_OPTIONS = 0x1 << 22`). */
    const val GP_LAND_OPTIONS: Long = 1L shl 22

    /** Always allow "Edit Terrain" (`GP_LAND_ALLOW_EDIT_LAND = 0x1 << 23`). */
    const val GP_LAND_ALLOW_EDIT_LAND: Long = 1L shl 23

    /** Always allow "Fly" (`GP_LAND_ALLOW_FLY = 0x1 << 24`). */
    const val GP_LAND_ALLOW_FLY: Long = 1L shl 24

    /** Always allow "Build" (`GP_LAND_ALLOW_CREATE = 0x1 << 25`). */
    const val GP_LAND_ALLOW_CREATE: Long = 1L shl 25

    /** Always allow "Create Landmarks" (`GP_LAND_ALLOW_LANDMARK = 0x1 << 26`). */
    const val GP_LAND_ALLOW_LANDMARK: Long = 1L shl 26

    /** Join group voice chat sessions (`GP_SESSION_VOICE = 0x1 << 27`). */
    const val GP_SESSION_VOICE: Long = 1L shl 27

    /** Allow "Set Home to Here" on group land (`GP_LAND_ALLOW_SET_HOME = 0x1 << 28`). */
    const val GP_LAND_ALLOW_SET_HOME: Long = 1L shl 28

    /** Manage parcel allowed access list (`GP_LAND_MANAGE_ALLOWED = 0x1 << 29`). */
    const val GP_LAND_MANAGE_ALLOWED: Long = 1L shl 29

    /** Manage parcel ban list (`GP_LAND_MANAGE_BANNED = 0x1 << 30`). */
    const val GP_LAND_MANAGE_BANNED: Long = 1L shl 30

    /** Change parcel pass settings (`GP_LAND_MANAGE_PASSES = 0x1 << 31`). */
    const val GP_LAND_MANAGE_PASSES: Long = 1L shl 31

    /** Eject and freeze residents on parcels (`GP_LAND_ADMIN = 0x1 << 32`). */
    const val GP_LAND_ADMIN: Long = 1L shl 32

    /** Return objects set to group (`GP_LAND_RETURN_GROUP_SET = 0x1 << 33`). */
    const val GP_LAND_RETURN_GROUP_SET: Long = 1L shl 33

    /** Return non-group objects (`GP_LAND_RETURN_NON_GROUP = 0x1 << 34`). */
    const val GP_LAND_RETURN_NON_GROUP: Long = 1L shl 34

    /** Landscape using Linden plants (`GP_LAND_GARDENING = 0x1 << 35`). */
    const val GP_LAND_GARDENING: Long = 1L shl 35

    /** Deed objects to group (`GP_OBJECT_DEED = 0x1 << 36`). */
    const val GP_OBJECT_DEED: Long = 1L shl 36

    /** Moderate group chat and voice sessions (`GP_SESSION_MODERATOR = 0x1 << 37`). */
    const val SESSION_MODERATE: Long = 1L shl 37

    /** Manipulate group-owned objects (`GP_OBJECT_MANIPULATE = 0x1 << 38`). */
    const val GP_OBJECT_MANIPULATE: Long = 1L shl 38

    /** Set group-owned objects for sale (`GP_OBJECT_SET_SALE = 0x1 << 39`). */
    const val GP_OBJECT_SET_SALE: Long = 1L shl 39

    /** View group L$ accounting summary, details, and sales/transaction logs (`GP_ACCOUNTING_ACCOUNTABLE = 0x1 << 40`). */
    const val GP_ACCOUNTING_ACCOUNTABLE: Long = 1L shl 40

    /** Host events on group land (`GP_LAND_ALLOW_HOLD_EVENT = 0x1 << 41`). */
    const val GP_LAND_ALLOW_HOLD_EVENT: Long = 1L shl 41
    const val NOTICES_SEND: Long = 1L shl 42
    const val NOTICES_RECEIVE: Long = 1L shl 43

    /** Change parcel environment settings (`GP_LAND_ALLOW_ENVIRONMENT = 0x1 << 46`). */
    const val GP_LAND_ALLOW_ENVIRONMENT: Long = 1L shl 46

    /**
     * Member is visible in the public group directory (`GP_MEMBER_VISIBLE_IN_DIR = 0x1LL << 47`).
     * Internal visibility flag; kept distinct from [GROUP_BAN_ACCESS] (bit 51) and excluded from
     * the 49 editable role abilities.
     */
    const val GP_MEMBER_VISIBLE_IN_DIR: Long = 1L shl 47

    /** Return objects owned by group (`GP_LAND_RETURN_GROUP_OWNED = 0x1 << 48`). */
    const val GP_LAND_RETURN_GROUP_OWNED: Long = 1L shl 48

    /** Experience Admin (`GP_EXPERIENCE_ADMIN = 0x1 << 49`). */
    const val GP_EXPERIENCE_ADMIN: Long = 1L shl 49

    /** Experience Creator (`GP_EXPERIENCE_CREATOR = 0x1 << 50`). */
    const val GP_EXPERIENCE_CREATOR: Long = 1L shl 50

    /**
     * Manage the group ban list (`GP_GROUP_BAN_ACCESS = 0x1LL << 51` in
     * official `roles_constants.h`; bit 47 is `GP_MEMBER_VISIBLE_IN_DIR`,
     * which must not read as ban access).
     */
    const val GROUP_BAN_ACCESS: Long = 1L shl 51

    /** Post links in group chat (`GP_SESSION_POST_LINKS = 0x1 << 52`). */
    const val GP_SESSION_POST_LINKS: Long = 1L shl 52

    /** Bitwise OR of all 49 standard editable role abilities from `role_actions.xml`. */
    const val ALL_EDITABLE_POWERS_MASK: Long =
        MEMBER_INVITE or
            MEMBER_EJECT or
            MEMBER_OPTIONS or
            ROLE_CREATE or
            ROLE_DELETE or
            ROLE_PROPERTIES or
            ROLE_ASSIGN_MEMBER_LIMITED or
            ROLE_ASSIGN_MEMBER or
            ROLE_REMOVE_MEMBER or
            ROLE_CHANGE_ACTIONS or
            GROUP_CHANGE_IDENTITY or
            GP_LAND_DEED or
            GP_LAND_RELEASE or
            GP_LAND_SET_SALE_INFO or
            GP_LAND_DIVIDE_JOIN or
            GP_SESSION_JOIN or
            GP_LAND_FIND_PLACES or
            GP_LAND_CHANGE_IDENTITY or
            GP_LAND_SET_LANDING_POINT or
            GP_LAND_CHANGE_MEDIA or
            GP_LAND_EDIT or
            GP_LAND_OPTIONS or
            GP_LAND_ALLOW_EDIT_LAND or
            GP_LAND_ALLOW_FLY or
            GP_LAND_ALLOW_CREATE or
            GP_LAND_ALLOW_LANDMARK or
            GP_SESSION_VOICE or
            GP_LAND_ALLOW_SET_HOME or
            GP_LAND_MANAGE_ALLOWED or
            GP_LAND_MANAGE_BANNED or
            GP_LAND_MANAGE_PASSES or
            GP_LAND_ADMIN or
            GP_LAND_RETURN_GROUP_SET or
            GP_LAND_RETURN_NON_GROUP or
            GP_LAND_GARDENING or
            GP_OBJECT_DEED or
            SESSION_MODERATE or
            GP_OBJECT_MANIPULATE or
            GP_OBJECT_SET_SALE or
            GP_ACCOUNTING_ACCOUNTABLE or
            GP_LAND_ALLOW_HOLD_EVENT or
            NOTICES_SEND or
            NOTICES_RECEIVE or
            GP_LAND_ALLOW_ENVIRONMENT or
            GP_LAND_RETURN_GROUP_OWNED or
            GP_EXPERIENCE_ADMIN or
            GP_EXPERIENCE_CREATOR or
            GROUP_BAN_ACCESS or
            GP_SESSION_POST_LINKS

    const val ALL_POWERS: Long = -1L

    fun hasPower(
        mask: Long,
        power: Long,
    ): Boolean = power != 0L && (mask and power) == power
}

data class GroupInfo(
    val id: UUID,
    val name: String,
    val acceptNotices: Boolean,
    /** Group ability bitmask (`GroupPowers` U64 from `AgentGroupDataUpdate`). */
    val powers: Long = 0L,
    val contribution: Int = 0,
    val listInProfile: Boolean = true,
) {
    /** Alias for [powers] used by group management callers. */
    val groupPowers: Long get() = powers

    fun hasPower(power: Long): Boolean = GroupPowers.hasPower(powers, power)

    /** True when the resident holds the `GP_LAND_DEED` ability to buy or deed land for this group. */
    val canBuyLandForGroup: Boolean get() = (powers and GroupPowers.GP_LAND_DEED) != 0L

    /** True when the resident holds the `GP_OBJECT_DEED` ability to deed objects to this group. */
    val canDeedObjectsToGroup: Boolean get() = (powers and GroupPowers.GP_OBJECT_DEED) != 0L
}

/**
 * Second Life group power bitmasks (`llgroupmgr.h`) that authorize land/parcel management
 * on group-owned parcels.
 */
object ParcelGroupPowers {
    // Bit positions are official roles_constants.h GP_LAND_* values
    // (secondlife/viewer); the land block is not sequential from 15.
    const val LAND_CHANGE_IDENTITY = 1L shl 18
    const val LAND_SET_LANDING_POINT = 1L shl 19
    const val LAND_CHANGE_MEDIA = 1L shl 20
    const val LAND_EDIT = 1L shl 21
    const val LAND_OPTIONS = 1L shl 22
    const val LAND_ALLOW_EDIT_LAND = 1L shl 23
    const val LAND_ALLOW_FLY = 1L shl 24
    const val LAND_ALLOW_CREATE = 1L shl 25
    const val LAND_ALLOW_LANDMARK = 1L shl 26
    const val LAND_ALLOW_SET_HOME = 1L shl 28
    const val LAND_MANAGE_ALLOWED = 1L shl 29
    const val LAND_MANAGE_BANNED = 1L shl 30
    const val LAND_MANAGE_PASSES = 1L shl 31
    const val LAND_ADMIN = 1L shl 32
    const val LAND_RETURN_GROUP_SET = 1L shl 33
    const val LAND_RETURN_NON_GROUP = 1L shl 34
    const val SESSION_MODERATOR = 1L shl 37
    const val LAND_RETURN_GROUP_OWNED = 1L shl 48

    const val MANAGE_PARCEL_MASK: Long =
        LAND_CHANGE_IDENTITY or
            LAND_SET_LANDING_POINT or
            LAND_CHANGE_MEDIA or
            LAND_EDIT or
            LAND_OPTIONS or
            LAND_ALLOW_EDIT_LAND or
            LAND_ALLOW_FLY or
            LAND_ALLOW_CREATE or
            LAND_ALLOW_LANDMARK or
            LAND_ALLOW_SET_HOME or
            LAND_MANAGE_ALLOWED or
            LAND_MANAGE_BANNED or
            LAND_MANAGE_PASSES or
            LAND_ADMIN or
            LAND_RETURN_GROUP_SET or
            LAND_RETURN_NON_GROUP or
            LAND_RETURN_GROUP_OWNED
}

/**
 * Returns true when the resident identified by [selfId] is authorized to modify [parcel]
 * properties, access/ban lists, or return objects:
 * - Godlike agents
 * - Estate owners of the current region
 * - Direct parcel owners (`parcel.ownerId == selfId`)
 * - Members of the owning group who hold at least one parcel-management group power
 *
 * Public/unowned parcels (`ownerId == null` or nil UUID) and parcels owned by another
 * resident return `false` for non-god, non-estate-owner visitors.
 */
fun canManageParcel(
    parcel: ParcelInfo?,
    selfId: UUID?,
    groups: List<GroupInfo>,
    estateOwnerId: UUID? = null,
    isGodlike: Boolean = false,
): Boolean {
    if (parcel == null || parcel.localId < 0) return false
    if (isGodlike) return true
    if (selfId == null || (selfId.mostSignificantBits == 0L && selfId.leastSignificantBits == 0L)) return false
    if (estateOwnerId != null && estateOwnerId == selfId) return true
    val owner = parcel.ownerId ?: return false
    if (owner.mostSignificantBits == 0L && owner.leastSignificantBits == 0L) return false
    if (owner == selfId) return true
    val owningGroup = groups.firstOrNull { it.id == owner } ?: return false
    return (owningGroup.powers and ParcelGroupPowers.MANAGE_PARCEL_MASK) != 0L
}

/**
 * Returns true when the resident identified by [selfId] is allowed to terraform [parcel] in [region].
 *
 * - Blocks edits whenever [RegionInfo.blockTerraform] is true.
 * - Permits edits when [canManageParcel] is true or the parcel sets [ParcelFlags.ALLOW_TERRAFORM].
 */
fun canTerraformParcel(
    region: RegionInfo?,
    parcel: ParcelInfo?,
    selfId: UUID?,
    groups: List<GroupInfo>,
    estateOwnerId: UUID? = null,
    isGodlike: Boolean = false,
): Boolean {
    if (region?.blockTerraform == true) return false
    if (parcel == null || parcel.localId < 0) return false
    if ((parcel.parcelFlags and ParcelFlags.ALLOW_TERRAFORM) != 0L) return true
    return canManageParcel(
        parcel = parcel,
        selfId = selfId,
        groups = groups,
        estateOwnerId = estateOwnerId,
        isGodlike = isGodlike,
    )
}

/**
 * Returns true when the resident identified by [selfId] is authorized to freeze, unfreeze,
 * eject, or eject-and-ban avatars on [parcel]:
 * - Godlike agents
 * - Estate owners of the current region
 * - Estate managers of the current region
 * - Direct parcel owners (`parcel.ownerId == selfId`)
 * - Members of the owning group who hold `ParcelGroupPowers.LAND_ADMIN` (`GP_LAND_ADMIN = 1L shl 32`)
 */
fun canModerateParcelAvatars(
    parcel: ParcelInfo?,
    selfId: UUID?,
    groups: List<GroupInfo>,
    estateOwnerId: UUID? = null,
    isEstateManager: Boolean = false,
    isGodlike: Boolean = false,
): Boolean {
    if (parcel == null || parcel.localId < 0) return false
    if (isGodlike) return true
    if (selfId == null || (selfId.mostSignificantBits == 0L && selfId.leastSignificantBits == 0L)) return false
    if (isEstateManager) return true
    if (estateOwnerId != null && estateOwnerId == selfId) return true
    val owner = parcel.ownerId ?: return false
    if (owner.mostSignificantBits == 0L && owner.leastSignificantBits == 0L) return false
    if (owner == selfId) return true
    val owningGroup = groups.firstOrNull { it.id == owner } ?: return false
    return (owningGroup.powers and ParcelGroupPowers.LAND_ADMIN) != 0L
}

/**
 * Returns true when [selfId] is authorized to list, edit, or cancel a parcel sale on [parcel]:
 * - Godlike agents
 * - Direct individual parcel owners (`!parcel.isGroupOwned && parcel.ownerId == selfId`)
 * - Members of the owning group who hold `GroupPowers.GP_LAND_SET_SALE_INFO`
 */
fun canSetParcelSale(
    parcel: ParcelInfo?,
    selfId: UUID?,
    groups: List<GroupInfo>,
    isGodlike: Boolean = false,
): Boolean {
    if (parcel == null || parcel.localId < 0) return false
    if (isGodlike) return true
    if (selfId == null || (selfId.mostSignificantBits == 0L && selfId.leastSignificantBits == 0L)) return false
    val owner = parcel.ownerId ?: return false
    if (owner.mostSignificantBits == 0L && owner.leastSignificantBits == 0L) return false
    if (!parcel.isGroupOwned && owner == selfId) return true
    val owningGroup = groups.firstOrNull { it.id == owner } ?: return false
    return GroupPowers.hasPower(owningGroup.powers, GroupPowers.GP_LAND_SET_SALE_INFO)
}

/**
 * Returns true when [selfId] is authorized to permanently abandon/release [parcel]:
 * - Godlike agents
 * - Direct individual parcel owners (`!parcel.isGroupOwned && parcel.ownerId == selfId`)
 * - Members of the owning group who hold `GroupPowers.GP_LAND_RELEASE`
 */
fun canReleaseParcel(
    parcel: ParcelInfo?,
    selfId: UUID?,
    groups: List<GroupInfo>,
    isGodlike: Boolean = false,
): Boolean {
    if (parcel == null || parcel.localId < 0) return false
    if (isGodlike) return true
    if (selfId == null || (selfId.mostSignificantBits == 0L && selfId.leastSignificantBits == 0L)) return false
    val owner = parcel.ownerId ?: return false
    if (owner.mostSignificantBits == 0L && owner.leastSignificantBits == 0L) return false
    if (!parcel.isGroupOwned && owner == selfId) return true
    val owningGroup = groups.firstOrNull { it.id == owner } ?: return false
    return GroupPowers.hasPower(owningGroup.powers, GroupPowers.GP_LAND_RELEASE)
}

/**
 * Returns true when [selfId] is authorized to subdivide or join [parcel]:
 * - Godlike agents
 * - Estate owners of the current region
 * - Direct individual parcel owners (`!parcel.isGroupOwned && parcel.ownerId == selfId`)
 * - Members of the owning group who hold `GroupPowers.GP_LAND_DIVIDE_JOIN`
 */
fun canDivideOrJoinParcel(
    parcel: ParcelInfo?,
    selfId: UUID?,
    groups: List<GroupInfo>,
    estateOwnerId: UUID? = null,
    isGodlike: Boolean = false,
): Boolean {
    if (parcel == null || parcel.localId < 0) return false
    if (isGodlike) return true
    if (selfId == null || (selfId.mostSignificantBits == 0L && selfId.leastSignificantBits == 0L)) return false
    if (estateOwnerId != null && estateOwnerId == selfId) return true
    val owner = parcel.ownerId ?: return false
    if (owner.mostSignificantBits == 0L && owner.leastSignificantBits == 0L) return false
    if (!parcel.isGroupOwned && owner == selfId) return true
    val owningGroup = groups.firstOrNull { it.id == owner } ?: return false
    return GroupPowers.hasPower(owningGroup.powers, GroupPowers.GP_LAND_DIVIDE_JOIN)
}

data class ParcelInfo(
    val localId: Int,
    val name: String,
    val description: String,
    val areaSqm: Int,
    val ownerId: UUID?,
    val maxPrims: Int?,
    val totalPrims: Int?,
    val ownerPrims: Int? = null,
    val groupPrims: Int? = null,
    val otherPrims: Int? = null,
    val tempPrims: Int? = null,
    val musicUrl: String,
    val mediaUrl: String,
    /** The parcel's media settings, or null when it has no media. */
    val media: ParcelMedia? = null,
    /** Standard SL ParcelFlags bitmask (fly, scripts, build, push, voice, access/ban lists). */
    val parcelFlags: Long = 0L,
    val groupId: UUID? = null,
    val salePrice: Int = 0,
    val passPrice: Int = 0,
    val passHours: Float = 0f,
    val landingType: Int = 0,
    /** Authorized buyer UUID when a parcel sale is restricted to a specific resident, or null when open to anyone. */
    val authBuyerId: UUID? = null,
    /** True when the parcel is currently owned by a group rather than an individual resident. */
    val ownerIsGroup: Boolean = false,
    /** Whether this parcel is deeded to a group (`ParcelProperties.IsGroupOwned` / `OwnerIsGroup`). */
    val isGroupOwned: Boolean = ownerIsGroup,
    /** Parcel landing point coordinates in region-local space (`ParcelProperties.UserLocation`). */
    val userLocation: Vec3 = Vec3.ZERO,
    /** Parcel landing point look direction (`ParcelProperties.UserLookAt`). */
    val userLookAt: Vec3 = Vec3(1f, 0f, 0f),
    /** Auto-return timer in minutes for non-group objects (`ParcelProperties.OtherCleanTime`; 0 = disabled). */
    val otherCleanTime: Int = 0,
    /** Global parcel UUID when provided by the simulator (`ParcelProperties.ParcelID` or `RemoteParcelRequest`). */
    val parcelId: UUID? = null,
    /** When true, visitors cannot see the parcel's music stream URL (`MediaData.ObscureMusic`). */
    val obscureMusic: Boolean = false,
    /** When true, visitors cannot see the parcel's media URL (`MediaData.ObscureMedia`). */
    val obscureMedia: Boolean = false,
    /** Second Life parcel search directory category byte code (`ParcelProperties.Category` / `LLParcel::ECategory`). */
    val category: Int = 0,
    /** Place snapshot texture UUID shown in search and About Land (`ParcelProperties.SnapshotID`). */
    val snapshotId: UUID? = null,
    /** When true, avatars on other parcels can see and chat with avatars on this parcel (`ParcelData.SeeAVs`). */
    val seeAvatars: Boolean = true,
    /** When true, any avatar on the parcel can play gesture and attachment sounds (`ParcelData.AnyAVSounds`). */
    val anyAvSounds: Boolean = true,
    /** When true, group members on the parcel can play gesture and attachment sounds (`ParcelData.GroupAVSounds`). */
    val groupAvSounds: Boolean = true,
    /** True when the simulator provided modern parcel limit data (`SeeAVs`, `AnyAVSounds`, or `GroupAVSounds`). */
    val haveNewParcelLimitData: Boolean = false,
    /** Live parcel dwell / traffic score from `ParcelDwellReply`, or null while loading or unavailable. */
    val dwell: Float? = null,
    /** Exact parcel cells from the simulator; absent when membership cannot be established. */
    val budgetFootprint: ParcelBudgetFootprint? = null,
    /** Sim-wide shared maximum prim capacity for the parcel owner (`ParcelData.SimWideMaxPrims`). */
    val simWideMaxPrims: Int? = null,
    /** Sim-wide shared prim count currently used by the parcel owner (`ParcelData.SimWideTotalPrims`). */
    val simWideTotalPrims: Int? = null,
    /** Region parcel prim bonus multiplier (`ParcelData.ParcelPrimBonus`, e.g., `1.0f` or `2.0f`). */
    val parcelPrimBonus: Float? = null,
    /**
     * Parcel EEP environment version from `ParcelEnvironmentBlock.ParcelEnvironmentVersion`:
     * `>= 0` indicates a custom parcel override, `-1` indicates inheritance from region environment,
     * and `null` indicates the simulator did not report a version.
     */
    val parcelEnvironmentVersion: Int? = null,
) {
    /**
     * Effective remaining prim capacity for this parcel:
     * 1. Sim-wide shared pool (`simWideMaxPrims - simWideTotalPrims`) when reported by the simulator.
     * 2. Bonus-adjusted per-parcel capacity (`round(maxPrims * parcelPrimBonus) - totalPrims`) when a positive finite bonus is present.
     * 3. Raw per-parcel capacity (`maxPrims - totalPrims`) as fallback for legacy/OpenSim simulators.
     */
    fun effectiveRemainingPrims(): Int? {
        val simMax = simWideMaxPrims
        val simTotal = simWideTotalPrims
        if (simMax != null && simTotal != null && (simMax > 0 || (simMax >= 0 && (maxPrims ?: 0) <= 0))) {
            return (simMax - simTotal).coerceAtLeast(0)
        }
        val baseMax = maxPrims ?: return null
        val used = totalPrims ?: return null
        val bonus = parcelPrimBonus
        val effectiveMax = if (bonus != null && bonus.isFinite() && bonus > 0f) {
            (baseMax.toDouble() * bonus.toDouble())
                .coerceIn(0.0, Int.MAX_VALUE.toDouble())
                .roundToInt()
        } else {
            baseMax
        }
        return (effectiveMax - used).coerceAtLeast(0)
    }
}

/** Official Second Life parcel search directory categories (`LLParcel::ECategory`). */
enum class ParcelCategory(
    val code: Int,
    val label: String,
) {
    NONE(0, "None"),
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
        fun fromCode(code: Int): ParcelCategory = entries.firstOrNull { it.code == code } ?: NONE
    }
}

/** Per-owner prim count entry returned by `ParcelObjectOwnersReply` (Low 57). */
data class ParcelObjectOwner(
    val ownerId: UUID,
    val isGroupOwned: Boolean,
    val count: Int,
    val onlineStatus: Boolean = false,
    val timestamp: Long = 0L,
    val name: String = "",
)

/** Official Second Life parcel object return/select mode flags (`RT_OWNER`, `RT_GROUP`, `RT_OTHER`, `RT_LIST`). */
object ParcelReturnType {
    const val OWNER: Long = 2L
    const val GROUP: Long = 4L
    const val OTHER: Long = 8L
    const val LIST: Long = 16L
}

/** Active 3D parcel object highlight metadata for About Land Objects inspection. */
data class ParcelObjectHighlightState(
    val parcelLocalId: Int,
    val returnType: Long,
    val ownerIds: Set<UUID> = emptySet(),
    val label: String = "",
    val primCount: Int? = null,
    val objectCount: Int = 0,
)

/** Official Second Life parcel teleport routing modes (`LLParcel::ELandingType`). */
enum class ParcelLandingType(
    val code: Int,
) {
    NONE(0),
    LANDING_POINT(1),
    DIRECT(2),
    ;

    companion object {
        fun fromCode(code: Int): ParcelLandingType = entries.firstOrNull { it.code == code } ?: NONE
    }
}

/**
 * Scoped field bitmask for `ParcelPropertiesUpdate.ParcelData.Flags` so each admin section
 * updates only its own fields without clobbering unrelated simulator parcel state.
 */
object ParcelUpdateFlags {
    const val PARCEL_FLAGS = 0x00000001L
    const val SALE_PRICE = 0x00000002L
    const val NAME = 0x00000004L
    const val DESC = 0x00000008L
    const val MUSIC_URL = 0x00000010L
    const val MEDIA_URL = 0x00000020L
    const val MEDIA_ID = 0x00000040L
    const val MEDIA_AUTO_SCALE = 0x00000080L
    const val GROUP_ID = 0x00000100L
    const val PASS_PRICE = 0x00000200L
    const val PASS_HOURS = 0x00000400L
    const val CATEGORY = 0x00000800L
    const val AUTH_BUYER_ID = 0x00001000L
    const val SNAPSHOT_ID = 0x00002000L
    const val USER_LOCATION = 0x00004000L
    const val USER_LOOK_AT = 0x00008000L
    const val LANDING_TYPE = 0x00010000L

    /** General tab fields: name, description, music stream URL, and media URL. */
    const val GENERAL: Long = NAME or DESC or MUSIC_URL or MEDIA_URL

    /** Options tab permission flags only. */
    const val OPTIONS_FLAGS: Long = PARCEL_FLAGS

    /** Landing point coordinates, look direction, and teleport routing mode. */
    const val LANDING: Long = USER_LOCATION or USER_LOOK_AT or LANDING_TYPE

    /** Combined Options tab flags and landing routing settings. */
    const val OPTIONS: Long = OPTIONS_FLAGS or LANDING

    /** Sale listing fields only: `FOR_SALE` parcel flag, sale price, and authorized buyer UUID. */
    const val SALE: Long = PARCEL_FLAGS or SALE_PRICE or AUTH_BUYER_ID

    /** Access and pass fields only: parcel flags, pass price (L$), and pass duration (hours). */
    const val ACCESS: Long = PARCEL_FLAGS or PASS_PRICE or PASS_HOURS

    /** Entry pass selling fields only: `USE_PASS_LIST` parcel flag, pass price, and pass duration in hours. */
    const val PASS: Long = PARCEL_FLAGS or PASS_PRICE or PASS_HOURS

    /** All 17 defined `ParcelPropertiesUpdate` fields. */
    const val ALL: Long =
        PARCEL_FLAGS or
            SALE_PRICE or
            NAME or
            DESC or
            MUSIC_URL or
            MEDIA_URL or
            MEDIA_ID or
            MEDIA_AUTO_SCALE or
            GROUP_ID or
            PASS_PRICE or
            PASS_HOURS or
            CATEGORY or
            AUTH_BUYER_ID or
            SNAPSHOT_ID or
            USER_LOCATION or
            USER_LOOK_AT or
            LANDING_TYPE
}

/** Official Second Life ParcelFlags bits (`indra/llinventory/llparcelflags.h`). */
object ParcelFlags {
    const val ALLOW_FLY = 0x00000001L
    const val ALLOW_OTHER_SCRIPTS = 0x00000002L
    const val FOR_SALE = 0x00000008L
    const val ALLOW_LANDMARK = 0x00000010L
    const val ALLOW_TERRAFORM = 0x00000020L
    const val ALLOW_DAMAGE = 0x00000040L
    const val CREATE_OBJECTS = 0x00000080L
    const val USE_ACCESS_GROUP = 0x00000100L
    const val USE_ACCESS_LIST = 0x00000200L
    const val USE_BAN_LIST = 0x00000400L
    const val USE_PASS_LIST = 0x00000800L
    const val SHOW_DIRECTORY = 0x00001000L
    const val ALLOW_DEED_TO_GROUP = 0x00002000L
    const val SOUND_LOCAL = 0x00008000L
    const val RESTRICT_PUSHOBJECT = 0x00200000L
    const val DENY_ANONYMOUS = 0x00400000L
    const val ALLOW_GROUP_SCRIPTS = 0x02000000L
    const val CREATE_GROUP_OBJECTS = 0x04000000L
    const val ALLOW_ALL_OBJECT_ENTRY = 0x08000000L
    const val ALLOW_GROUP_OBJECT_ENTRY = 0x10000000L
    const val ALLOW_VOICE_CHAT = 0x20000000L
    const val USE_ESTATE_VOICE_CHAN = 0x40000000L
    const val DENY_AGEUNVERIFIED = 0x80000000L
}

/** One entry in a parcel's Allowed Residents (flags=1) or Banned Residents (flags=2) list. */
data class ParcelAccessEntry(
    val agentId: UUID,
    val time: Int = 0,
    val flags: Long = 0L,
    val name: String = "",
)

/** Official Second Life `ModifyLand` (Low 124) terrain brush operations. */
enum class TerraformAction(
    val code: Int,
    val label: String,
) {
    FLATTEN(0, "Flatten"),
    RAISE(1, "Raise"),
    LOWER(2, "Lower"),
    SMOOTH(3, "Smooth"),
    NOISE(4, "Roughen"),
    REVERT(5, "Revert"),
}

/** A parcel's media: [url] is a stream or page, [mediaId] is the texture the media replaces on objects that use it. */
data class ParcelMedia(
    val url: String,
    val mediaId: UUID?,
    val autoScale: Boolean,
    val type: String,
    val description: String,
    val width: Int,
    val height: Int,
    val loop: Boolean,
) {
    /** True when the type or address says this is sound only (an Internet radio stream) rather than video or a page. */
    val isAudioOnly: Boolean get() =
        type.startsWith("audio/", true) ||
            url.substringBefore('?').lowercase().let { u ->
                listOf(".mp3", ".ogg", ".aac", ".m3u", ".pls").any { u.endsWith(it) }
            }
}

enum class MediaState { STOPPED, PLAYING, PAUSED }

/** What the simulator has told us about playback of the parcel media (ParcelMediaCommandMessage). */
data class MediaPlayback(
    val state: MediaState = MediaState.STOPPED,
    val timeSeconds: Float = 0f,
    val loop: Boolean = false,
)

data class EstateCovenantInfo(
    val covenantId: UUID,
    val timestamp: Long,
    val estateName: String,
    val estateOwnerId: UUID,
)

/** Report type for Second Life `LandStatRequest` / `LandStatReply` (`Low 421` / `Low 422`). */
enum class LandStatReportType(val code: Long) {
    TOP_SCRIPTS(0L),
    TOP_COLLIDERS(1L),
    ;

    companion object {
        fun fromCode(code: Long): LandStatReportType = entries.firstOrNull { it.code == code } ?: TOP_SCRIPTS
    }
}

/** Request flag bitmask constants for `LandStatRequest` (`Low 421`). */
object LandStatRequestFlags {
    const val NONE: Long = 0L
    const val FILTER_BY_PARCEL: Long = 1L
    const val FILTER_BY_OWNER: Long = 2L
    const val FILTER_BY_OBJECT: Long = 4L
    const val FILTER_BY_PARCEL_NAME: Long = 8L
}

/** One scripted or colliding object row returned by `LandStatReply` (`Low 422`). */
data class LandStatEntry(
    val taskLocalId: Long,
    val taskId: UUID,
    val locationX: Float,
    val locationY: Float,
    val locationZ: Float,
    val score: Float,
    val taskName: String,
    val ownerName: String,
    val timeStamp: Float? = null,
    val monoScore: Float? = null,
    val publicUrls: Int? = null,
)

/** Reactive state for the active estate Top Scripts / Top Colliders inspection in [ViewerSession]. */
data class LandStatReportState(
    val reportType: LandStatReportType = LandStatReportType.TOP_SCRIPTS,
    val requestFlags: Long = LandStatRequestFlags.NONE,
    val entries: List<LandStatEntry> = emptyList(),
    val totalObjectCount: Int = 0,
    val isLoading: Boolean = false,
    val hasReceivedReply: Boolean = false,
)

/** One line in a group chat session (`IM_SESSION_SEND` / `ChatterBox`), kept separate from 1-to-1 resident IMs. */
data class GroupChatEntry(
    val id: Long,
    val groupId: UUID,
    val fromId: UUID?,
    val fromName: String,
    val text: String,
    val outgoing: Boolean = false,
    val timestampMs: Long,
    /** True when hydrated from persisted local chat logs rather than received live in this session. */
    val isHistorical: Boolean = false,
)

/** One line in an ad-hoc conference session (`IM_SESSION_SEND`), kept separate from formal group chat and 1-to-1 IMs. */
data class ConferenceChatEntry(
    val id: Long,
    val sessionId: UUID,
    val fromId: UUID?,
    val fromName: String,
    val text: String,
    val outgoing: Boolean = false,
    val timestampMs: Long,
)

/** Active ad-hoc multi-resident conference session state, kept separate from formal [GroupInfo] records. */
data class ConferenceSession(
    val sessionId: UUID,
    val title: String,
    val participantIds: Set<UUID> = emptySet(),
    val participantNames: Map<UUID, String> = emptyMap(),
    val startedAtMs: Long = 0L,
    val hostInitiated: Boolean = false,
)

/** Live participant state reported by `ChatterBoxSessionAgentListUpdates` for a group chat session. */
data class GroupSessionParticipant(
    val agentId: UUID,
    val name: String = "—",
    val isModerator: Boolean = false,
    val isTextMuted: Boolean = false,
    val isVoiceMuted: Boolean = false,
)

/** Typed failure reasons for group chat moderation (`ChatSessionRequest` `"mute update"`). */
enum class GroupModerationFailureReason {
    NOT_CONNECTED,
    INVALID_TARGET,
    SELF_MUTE_NOT_ALLOWED,
    CAPABILITY_UNAVAILABLE,
    SIMULATOR_REJECTED,
}

/** Result of a group chat moderation `ChatSessionRequest` (`"mute update"`). */
data class GroupModerationResult(
    val ok: Boolean,
    val failureReason: GroupModerationFailureReason? = null,
    val diagnosticDetail: String? = null,
)

/**
 * Evaluates whether the local resident has moderation authority for [groupId], either via the
 * simulator's live `is_moderator` flag in [liveRoster] or via [GroupPowers.SESSION_MODERATE] on
 * the resident's [GroupInfo].
 */
fun isLocalGroupModerator(
    groupId: UUID,
    selfId: UUID?,
    groups: List<GroupInfo>,
    liveRoster: Map<UUID, GroupSessionParticipant>,
): Boolean {
    if (selfId != null && liveRoster[selfId]?.isModerator == true) return true
    val group = groups.firstOrNull { it.id == groupId }
    return group?.hasPower(GroupPowers.SESSION_MODERATE) == true
}

enum class NoticeAttachmentState { AVAILABLE, ACCEPTED, DECLINED }

/** A received group notice (`IM_GROUP_NOTICE`, dialog = 32) with optional inventory attachment metadata. */
data class GroupNotice(
    val id: UUID,
    val groupId: UUID,
    val groupName: String,
    val senderName: String,
    val subject: String,
    val body: String,
    val timestampMs: Long,
    val hasAttachment: Boolean = false,
    val attachmentAssetType: Int? = null,
    val attachmentName: String? = null,
    val attachmentState: NoticeAttachmentState = NoticeAttachmentState.AVAILABLE,
) {
    val attachmentTypeLabel: String?
        get() = if (hasAttachment) PendingOffer.assetTypeLabelFor(attachmentAssetType ?: -1) else null
}

/** Detailed group metadata returned by `GroupProfileReply` (Low 352). */
data class GroupProfile(
    val groupId: UUID,
    val name: String,
    val charter: String,
    val memberTitle: String,
    val founderId: UUID,
    val insigniaId: UUID,
    val membershipFee: Int,
    val openEnrollment: Boolean,
    val memberCount: Int,
    val roleCount: Int,
    val showInList: Boolean = true,
    val powersMask: Long = 0L,
    val ownerRole: UUID = UUID(0L, 0L),
    val allowPublish: Boolean = true,
    val maturePublish: Boolean = false,
    val money: Int = 0,
)

/** Parcel entry returned by `PlacesReply` (Low 30) for both agent-owned and group-owned land queries. */
data class GroupParcelInfo(
    val ownerId: UUID,
    val name: String,
    val description: String = "",
    val actualArea: Int = 0,
    val billableArea: Int = 0,
    val flags: Int = 0,
    val globalX: Float = 0f,
    val globalY: Float = 0f,
    val globalZ: Float = 0f,
    val simName: String = "",
    val snapshotId: UUID = UUID(0L, 0L),
    val dwell: Float = 0f,
    val price: Int = 0,
    val parcelId: UUID = UUID(0L, 0L),
    val productSku: String = "",
) {
    /** 64-bit simulator region handle derived from [globalX] and [globalY], or `0L` when unknown. */
    val regionHandle: Long
        get() {
            if (globalX <= 0f && globalY <= 0f) return 0L
            val gx = (globalX.toLong() / 256L) * 256L
            val gy = (globalY.toLong() / 256L) * 256L
            return (gx shl 32) or (gy and 0xFFFFFFFFL)
        }

    val localX: Float get() = if (globalX > 0f) globalX % 256f else 128f
    val localY: Float get() = if (globalY > 0f) globalY % 256f else 128f
    val localZ: Float get() = globalZ

    /** Human-readable land type decoded from [productSku], or `"—"` when unavailable. */
    val landTypeLabel: String get() = resolveLandTypeFromProductSku(productSku)
}

/**
 * Resolve a Second Life `PlacesReply` `ProductSKU` value into a human-readable land type label.
 * Returns `"—"` when [productSku] is blank (never invents unknown land types).
 */
fun resolveLandTypeFromProductSku(productSku: String): String {
    val trimmed = productSku.trim()
    if (trimmed.isEmpty()) return "—"
    return when (trimmed.lowercase()) {
        "056", "066", "mainland" -> "Mainland"
        "023", "estate", "full region", "full" -> "Estate"
        "127", "homestead" -> "Homestead"
        "129", "openspace", "open space" -> "OpenSpace"
        else -> trimmed
    }
}

/**
 * Resident land tier allowance totals parsed from `MoneyBalanceReply` (Low 314):
 * - [allowedSqm]: `SquareMetersCredit` (allowed land holdings at current payment plan)
 * - [committedSqm]: `SquareMetersCommitted` (current holdings + group contributions)
 */
data class LandTierSummary(
    val allowedSqm: Int = 0,
    val committedSqm: Int = 0,
    val hasReceivedTier: Boolean = false,
) {
    /** Remaining square meters available for land purchases. */
    val availableSqm: Int get() = (allowedSqm - committedSqm).coerceAtLeast(0)

    /** Fraction of allowed tier currently used in `[0f, 1f]`, or `0f` when [allowedSqm] <= 0. */
    val usageFraction: Float
        get() = if (allowedSqm > 0) (committedSqm.toFloat() / allowedSqm.toFloat()).coerceIn(0f, 1f) else 0f
}

/** Typed error state for personal land holdings and group land/accounting requests. */
sealed interface LandRequestError {
    /** The simulator did not reply before the request timeout expired. */
    data object TimedOut : LandRequestError

    /** Caller-supplied localized or custom error message (for example offline dispatch failures). */
    data class Custom(
        val message: String,
    ) : LandRequestError
}

/**
 * Aggregated My Land overview state combining:
 * - personal owned parcels (`PlacesQuery` / `PlacesReply` with `DFQ_AGENT_OWNED = 0x08`)
 * - tier allowance totals (`MoneyBalanceReply` `SquareMetersCredit` / `SquareMetersCommitted`)
 * - active group tier contributions (`GroupInfo.contribution > 0`)
 */
data class LandHoldingsState(
    val parcels: List<GroupParcelInfo> = emptyList(),
    val totalParcelArea: Int = 0,
    val totalBillableArea: Int = 0,
    val tier: LandTierSummary = LandTierSummary(),
    val groupContributions: List<GroupInfo> = emptyList(),
    val totalGroupContribution: Int = 0,
    val loading: Boolean = false,
    val complete: Boolean = false,
    val hasReceivedReply: Boolean = false,
    val error: LandRequestError? = null,
)

/** Per-group parcel listing state assembled from `PlacesQuery` / `PlacesReply` (Low 29/30). */
data class GroupParcelsState(
    val groupId: UUID,
    val parcels: List<GroupParcelInfo> = emptyList(),
    val totalLandInUse: Int = 0,
    val loading: Boolean = false,
    val complete: Boolean = false,
    val hasReceivedReply: Boolean = false,
    val error: LandRequestError? = null,
)

/** Sub-views inside the Group L$ Accounting section. */
enum class GroupAccountingSubView {
    PLANNING,
    DETAILS,
    SALES,
}

/** Weekly planning summary returned by `GroupAccountSummaryReply` (Low 354). */
data class GroupAccountSummary(
    val groupId: UUID,
    val requestId: UUID,
    val intervalDays: Int,
    val currentInterval: Int,
    val startDate: String,
    val balance: Int,
    val totalCredits: Int,
    val totalDebits: Int,
    val objectTaxCurrent: Int = 0,
    val lightTaxCurrent: Int = 0,
    val landTaxCurrent: Int = 0,
    val groupTaxCurrent: Int = 0,
    val parcelDirFeeCurrent: Int = 0,
    val objectTaxEstimate: Int = 0,
    val lightTaxEstimate: Int = 0,
    val landTaxEstimate: Int = 0,
    val groupTaxEstimate: Int = 0,
    val parcelDirFeeEstimate: Int = 0,
    val nonExemptMembers: Int = 0,
    val lastTaxDate: String = "",
    val taxDate: String = "",
) {
    /** Combined land tax and parcel directory listing fees for the current interval. */
    val landAndDirectoryFeesCurrent: Int get() = landTaxCurrent + parcelDirFeeCurrent

    /** Total estimated liabilities for the upcoming tax date. */
    val totalEstimatedLiabilities: Int
        get() = objectTaxEstimate + lightTaxEstimate + landTaxEstimate + groupTaxEstimate + parcelDirFeeEstimate

    /** Projected L$ stipend per non-exempt member, or `null` when [nonExemptMembers] is not positive. */
    val projectedStipendPerMember: Int?
        get() = if (nonExemptMembers > 0) (balance - totalEstimatedLiabilities) / nonExemptMembers else null
}

/** Single line item in `GroupAccountDetailsReply` (Low 356). */
data class GroupAccountDetailEntry(
    val description: String,
    val amount: Int,
)

/** Itemized accounting breakdown returned by `GroupAccountDetailsReply` (Low 356). */
data class GroupAccountDetails(
    val groupId: UUID,
    val requestId: UUID,
    val intervalDays: Int,
    val currentInterval: Int,
    val startDate: String,
    val items: List<GroupAccountDetailEntry> = emptyList(),
)

/** Single transaction entry in `GroupAccountTransactionsReply` (Low 358). */
data class GroupAccountTransaction(
    val time: String,
    val user: String,
    val type: Int,
    val item: String,
    val amount: Int,
)

/** Group sales/payout transaction log returned by `GroupAccountTransactionsReply` (Low 358). */
data class GroupAccountTransactions(
    val groupId: UUID,
    val requestId: UUID,
    val intervalDays: Int,
    val currentInterval: Int,
    val startDate: String,
    val items: List<GroupAccountTransaction> = emptyList(),
)

/** Typed outcome of a `SetGroupContribution` (Low 369) submission attempt. */
sealed interface GroupContributionResult {
    /** The `SetGroupContribution` packet was sent to the simulator. */
    data object Submitted : GroupContributionResult

    /** The requested contribution was negative and rejected locally without sending a packet. */
    data object InvalidAmount : GroupContributionResult

    /** The session was disconnected or reconnecting so the packet could not be sent. */
    data object NotConnected : GroupContributionResult
}

/** Per-group L$ accounting state managed by `GroupLandAccountingController`. */
data class GroupAccountingState(
    val groupId: UUID,
    val intervalDays: Int = 7,
    val currentInterval: Int = 0,
    val summary: GroupAccountSummary? = null,
    val details: GroupAccountDetails? = null,
    val transactions: GroupAccountTransactions? = null,
    val loadingSummary: Boolean = false,
    val loadingDetails: Boolean = false,
    val loadingTransactions: Boolean = false,
    val summaryError: LandRequestError? = null,
    val detailsError: LandRequestError? = null,
    val transactionsError: LandRequestError? = null,
)

/** Role title available to the current resident in a group (`GroupTitlesReply`, Low 376). */
data class GroupTitle(
    val roleId: UUID,
    val title: String,
    val selected: Boolean,
)

/** Role metadata returned by `GroupRoleDataReply` (Low 372). */
data class GroupRoleData(
    val roleId: UUID,
    val name: String,
    val title: String,
    val description: String,
    val powers: Long,
    val memberCount: Int,
)

/** Member entry returned by `GroupMembersReply` (Low 367). */
data class GroupMember(
    val agentId: UUID,
    val contribution: Int,
    val onlineStatus: String,
    val agentPowers: Long,
    val title: String,
    val isOwner: Boolean,
)

/** Incremental roster assembly state for a group (`GroupMembersRequest` -> `GroupMembersReply`). */
data class GroupMembersState(
    val groupId: UUID,
    val totalCount: Int = 0,
    val members: List<GroupMember> = emptyList(),
    val loading: Boolean = false,
    val complete: Boolean = false,
    val truncated: Boolean = false,
    val totalContribution: Int? = null,
)

/** Banned resident entry returned by the `GroupBanList` capability. */
data class GroupBanEntry(
    val agentId: UUID,
    val banDateIso: String = "",
)

/** Per-group ban list state fetched from the `GroupBanList` capability. */
data class GroupBanListState(
    val groupId: UUID,
    val entries: List<GroupBanEntry> = emptyList(),
    val loading: Boolean = false,
    val capAvailable: Boolean = true,
    val error: String? = null,
)

/** Role-to-member association returned by `GroupRoleMembersReply` (Low 374). */
data class GroupRoleMemberPair(
    val roleId: UUID,
    val memberId: UUID,
)

/** Single role assignment mutation sent in `GroupRoleChanges` (Low 342). */
data class GroupRoleChange(
    val roleId: UUID,
    val memberId: UUID,
    /** `true` adds the member to [roleId] (`0`), `false` removes them (`1`). */
    val add: Boolean,
)

/** Action code for `GroupRoleUpdate` (Low 378). */
enum class GroupRoleUpdateType(val code: Int) {
    NO_CHANGE(0),
    UPDATE_POWERS(1),
    UPDATE_PROPERTIES(2),
    UPDATE_ALL(3),
    CREATE(4),
    DELETE(5),
}

/** Single role mutation entry sent in `GroupRoleUpdate` (Low 378). */
data class GroupRoleUpdateAction(
    val roleId: UUID,
    val name: String,
    val description: String,
    val title: String,
    val powers: Long,
    val updateType: GroupRoleUpdateType,
)

/** Mutable group profile properties sent in `UpdateGroupInfo` (Low 341). */
data class GroupInfoUpdate(
    val groupId: UUID,
    val charter: String,
    val showInList: Boolean,
    val insigniaId: UUID = UUID(0L, 0L),
    val membershipFee: Int = 0,
    val openEnrollment: Boolean = false,
    val allowPublish: Boolean = true,
    val maturePublish: Boolean = false,
)

/** Result of `CreateGroupRequest` -> `CreateGroupReply` (Low 339 / 340). */
data class CreateGroupResult(
    val groupId: UUID,
    val success: Boolean,
    val message: String,
)

/** One summary row returned by `GroupNoticesListReply` (Low 59). */
data class GroupNoticeSummary(
    val groupId: UUID,
    val noticeId: UUID,
    val timestamp: Long,
    val fromName: String,
    val subject: String,
    val hasAttachment: Boolean,
    val assetType: Int,
) {
    val attachmentTypeLabel: String?
        get() = if (hasAttachment) PendingOffer.assetTypeLabelFor(assetType) else null
}

/** Progress and completion state for a paced cross-group notice digest refresh. */
data class GroupNoticeDigestRefreshState(
    val isRefreshing: Boolean = false,
    val completedGroups: Int = 0,
    val totalGroups: Int = 0,
    val lastRefreshedAtMs: Long? = null,
)

/** Full notice body received via `ImprovedInstantMessage` dialog 37/38 after `GroupNoticeRequest`. */
data class GroupNoticeMessage(
    val groupId: UUID,
    val subject: String,
    val message: String,
    val fromName: String,
    val receivedAt: Long,
)
