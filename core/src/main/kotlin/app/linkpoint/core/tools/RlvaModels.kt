package app.linkpoint.core.tools

import java.util.UUID

/**
 * Classifies the origin of an attachment, wearable, or `#RLV` shared-folder mutation for RLVa
 * policy evaluation.
 */
enum class RlvaMutationOrigin {
    /** Manual wearer action initiated from UI or direct inventory/outfit controls. */
    USER,

    /** Scripted RLVa force command (`@attach*`, `@detach*`, `@remoutfit=force`, `@remattach=force`, `@detachme=force`). */
    SCRIPT,
}

/** Policy controlling which object owners are allowed to issue RLVa `@commands`. */
enum class RlvaOwnerVerificationMode {
    /** Only execute RLVa commands from objects owned by the local agent (default). */
    OWNER_ONLY,

    /** Allow commands from the local agent or explicitly trusted owner UUIDs. */
    TRUSTED_OWNERS,

    /** Disable the owner check so RLVa commands from any object are accepted. */
    ALLOW_ALL,
    ;

    companion object {
        fun fromKey(raw: String?): RlvaOwnerVerificationMode = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: OWNER_ONLY
    }
}

/** Functional category for an RLVa `@command` used by [RlvaTrustPolicy] and the Safety Hub audit log. */
enum class RlvaCommandCategory {
    MOVEMENT_AND_SIT,
    TELEPORT_AND_MAP,
    OUTFIT_AND_INVENTORY,
    CHAT_AND_IM,
    CAMERA_AND_VISION,
    WORLD_AND_ENVIRONMENT,
    ;

    companion object {
        fun fromKey(raw: String?): RlvaCommandCategory? = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) }
    }
}

/** Named trust policy presets for the RLVa Safety Hub. */
enum class RlvaTrustPreset {
    STRICT_OWNER_ONLY,
    FURNITURE_SAFE,
    ROLEPLAY_RELAY,
    CUSTOM,
    ;

    companion object {
        fun fromKey(raw: String?): RlvaTrustPreset = entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: STRICT_OWNER_ONLY
    }
}

/**
 * Granular RLVa command policy controlling which [RlvaCommandCategory] buckets may execute
 * and whether non-owner objects (such as public furniture) may invoke allowed safe categories.
 */
data class RlvaTrustPolicy(
    val preset: RlvaTrustPreset = RlvaTrustPreset.STRICT_OWNER_ONLY,
    val allowedCategories: Set<RlvaCommandCategory> = RlvaCommandCategory.entries.toSet(),
    val allowNonOwnerSafeCategories: Boolean = false,
) {
    fun isCategoryAllowed(category: RlvaCommandCategory): Boolean = category in allowedCategories

    fun isCategoryAllowed(category: RlvaCommandCategory, ownerAuthorized: Boolean): Boolean = if (ownerAuthorized) {
        category in allowedCategories
    } else {
        allowNonOwnerSafeCategories &&
            category in allowedCategories &&
            category in FURNITURE_SAFE_CATEGORIES
    }

    fun withCategoryAllowed(category: RlvaCommandCategory, allowed: Boolean): RlvaTrustPolicy {
        val next = if (allowed) allowedCategories + category else allowedCategories - category
        return copy(
            preset = RlvaTrustPreset.CUSTOM,
            allowedCategories = next,
            allowNonOwnerSafeCategories = false,
        )
    }

    companion object {
        val FURNITURE_SAFE_CATEGORIES: Set<RlvaCommandCategory> = setOf(
            RlvaCommandCategory.MOVEMENT_AND_SIT,
        )

        val ROLEPLAY_RELAY_CATEGORIES: Set<RlvaCommandCategory> = setOf(
            RlvaCommandCategory.MOVEMENT_AND_SIT,
            RlvaCommandCategory.TELEPORT_AND_MAP,
            RlvaCommandCategory.CHAT_AND_IM,
            RlvaCommandCategory.CAMERA_AND_VISION,
            RlvaCommandCategory.WORLD_AND_ENVIRONMENT,
        )

        fun forPreset(preset: RlvaTrustPreset): RlvaTrustPolicy = when (preset) {
            RlvaTrustPreset.STRICT_OWNER_ONLY -> RlvaTrustPolicy(
                preset = RlvaTrustPreset.STRICT_OWNER_ONLY,
                allowedCategories = RlvaCommandCategory.entries.toSet(),
                allowNonOwnerSafeCategories = false,
            )

            RlvaTrustPreset.FURNITURE_SAFE -> RlvaTrustPolicy(
                preset = RlvaTrustPreset.FURNITURE_SAFE,
                allowedCategories = FURNITURE_SAFE_CATEGORIES,
                allowNonOwnerSafeCategories = true,
            )

            RlvaTrustPreset.ROLEPLAY_RELAY -> RlvaTrustPolicy(
                preset = RlvaTrustPreset.ROLEPLAY_RELAY,
                allowedCategories = ROLEPLAY_RELAY_CATEGORIES,
                allowNonOwnerSafeCategories = false,
            )

            RlvaTrustPreset.CUSTOM -> RlvaTrustPolicy(
                preset = RlvaTrustPreset.CUSTOM,
                allowedCategories = RlvaCommandCategory.entries.toSet(),
                allowNonOwnerSafeCategories = false,
            )
        }

        /** Migrate a legacy [RlvaOwnerVerificationMode] into an initial [RlvaTrustPolicy] with no data loss. */
        fun fromLegacyOwnerMode(mode: RlvaOwnerVerificationMode): RlvaTrustPolicy = when (mode) {
            RlvaOwnerVerificationMode.OWNER_ONLY -> forPreset(RlvaTrustPreset.STRICT_OWNER_ONLY)

            RlvaOwnerVerificationMode.TRUSTED_OWNERS -> RlvaTrustPolicy(
                preset = RlvaTrustPreset.CUSTOM,
                allowedCategories = RlvaCommandCategory.entries.toSet(),
                allowNonOwnerSafeCategories = false,
            )

            RlvaOwnerVerificationMode.ALLOW_ALL -> RlvaTrustPolicy(
                preset = RlvaTrustPreset.CUSTOM,
                allowedCategories = RlvaCommandCategory.entries.toSet(),
                allowNonOwnerSafeCategories = false,
            )
        }
    }
}

/** Evaluation outcome recorded for every incoming RLVa command token. */
enum class RlvaAuditOutcome {
    APPLIED,
    BLOCKED_BY_POLICY,
    REJECTED_OWNER,
    UNSUPPORTED,
}

/** One bounded in-memory audit log record for an incoming RLVa `@command` token. */
data class RlvaAuditEntry(
    val timestampMs: Long,
    val objectId: UUID,
    val objectName: String,
    val ownerId: UUID,
    val rawCommand: String,
    val category: RlvaCommandCategory,
    val outcome: RlvaAuditOutcome,
)

/** One active RLVa restriction entry owned by an in-world object. */
data class RlvaRestriction(
    val objectId: UUID,
    val objectName: String,
    val behaviour: String,
    val option: String = "",
    val ownerId: UUID = RlvaEngine.NULL_UUID,
    val isException: Boolean = false,
)

/** Pre-sit world position captured for RLVa `@standtp=n` return teleports. */
data class RlvaStandOrigin(
    val regionHandle: Long,
    val localX: Float,
    val localY: Float,
    val localZ: Float,
)

/** Active RLVa `@setsphere` vision-sphere state (matching Firestorm `RlvSphereEffect`). */
data class RlvaVisionSphereState(
    val active: Boolean = false,
    val distMinMeters: Float = DEFAULT_DIST_MIN,
    val distMaxMeters: Float = DEFAULT_DIST_MAX,
    val valueMin: Float = 0f,
    val valueMax: Float = 1f,
    val tintRed: Float = 0f,
    val tintGreen: Float = 0f,
    val tintBlue: Float = 0f,
    val mode: Int = 0,
    val origin: Int = ORIGIN_AVATAR,
) {
    /**
     * Evaluate per-pixel 3D depth-buffer vision-sphere alpha `[0, 1]` for a surface at
     * [distanceMeters] from the active sphere origin without division-by-zero or NaN artifacts.
     */
    fun evaluateDepthAlpha(distanceMeters: Float): Float {
        if (!active) return 0f
        val dMin = if (distMinMeters.isFinite()) distMinMeters.coerceAtLeast(0f) else 0f
        val dMax = if (distMaxMeters.isFinite()) distMaxMeters.coerceAtLeast(dMin) else dMin
        val vMin = if (valueMin.isFinite()) valueMin.coerceIn(0f, 1f) else 0f
        val vMax = if (valueMax.isFinite()) valueMax.coerceIn(0f, 1f) else 1f
        val safeDist = if (distanceMeters.isFinite()) distanceMeters.coerceAtLeast(0f) else dMax
        val span = dMax - dMin
        val t = if (span <= 1e-4f) {
            if (safeDist >= dMin) 1f else 0f
        } else {
            ((safeDist - dMin) / span).coerceIn(0f, 1f)
        }
        return (vMin + (vMax - vMin) * t).coerceIn(0f, 1f)
    }

    /**
     * Compute 2D fallback overlay alpha `[0, 1]` for the given [cameraDistanceMeters].
     * When [isMouselook] is true, enforces full [valueMax] so Mouselook and `@camdistmax:0=n`
     * cannot bypass active blindfolds on backends without scene-depth sampling.
     */
    fun computeOverlayAlpha(
        cameraDistanceMeters: Float,
        isMouselook: Boolean = false,
    ): Float {
        if (!active) return 0f
        val vMax = if (valueMax.isFinite()) valueMax.coerceIn(0f, 1f) else 1f
        if (isMouselook) return vMax
        return evaluateDepthAlpha(cameraDistanceMeters)
    }

    companion object {
        const val DEFAULT_DIST_MIN = 0f
        const val DEFAULT_DIST_MAX = 10f
        const val ORIGIN_AVATAR = 0
        const val ORIGIN_CAMERA = 1
        val INACTIVE = RlvaVisionSphereState(active = false)
    }
}

/** Action produced by the RLVa engine when an incoming `@command` requires a viewer response. */
sealed class RlvaEffect {
    data class ReplyOnChannel(val channel: Int, val message: String) : RlvaEffect()
    data class ForceSit(val targetId: UUID, val sourceObjectId: UUID? = null) : RlvaEffect()
    data class ForceSitGround(val sourceObjectId: UUID? = null) : RlvaEffect()
    data class ForceUnsit(val sourceObjectId: UUID? = null) : RlvaEffect()
    data class ForceTeleport(
        val regionHandle: Long,
        val localX: Float,
        val localY: Float,
        val localZ: Float,
        val sourceObjectId: UUID? = null,
    ) : RlvaEffect()
    data class ForceTeleportByName(
        val regionName: String,
        val localX: Float,
        val localY: Float,
        val localZ: Float,
        val sourceObjectId: UUID? = null,
    ) : RlvaEffect()
    data class ForceYaw(val yawRadians: Float) : RlvaEffect()
    data class QuerySharedFolder(val channel: Int, val subPath: String, val includeWornState: Boolean) : RlvaEffect()
    data class FindSharedFolder(val channel: Int, val criteria: String) : RlvaEffect()
    data class FindSharedFolders(val channel: Int, val criteria: String) : RlvaEffect()
    data class QuerySharedPath(
        val channel: Int,
        val sourceObjectId: UUID,
        val option: String = "",
        val returnAll: Boolean = false,
    ) : RlvaEffect()
    data class AttachSharedFolder(
        val subPath: String,
        val recursive: Boolean,
        val replaceExisting: Boolean,
    ) : RlvaEffect()
    data class DetachSharedFolder(
        val subPath: String,
        val recursive: Boolean,
    ) : RlvaEffect()
    data class AttachThisSharedFolder(
        val sourceObjectId: UUID,
        val option: String = "",
        val recursive: Boolean,
        val replaceExisting: Boolean,
    ) : RlvaEffect()
    data class DetachThisSharedFolder(
        val sourceObjectId: UUID,
        val option: String = "",
        val recursive: Boolean,
    ) : RlvaEffect()
    data class SharedFolderThisLock(
        val sourceObjectId: UUID,
        val behaviour: String,
        val canonicalBehaviour: String,
        val option: String = "",
        val param: String,
        val globalEpoch: Long = 0L,
        val objectEpoch: Long = 0L,
        val commandSeq: Long = 0L,
    ) : RlvaEffect()
    data class ForceDetachAttachments(val pointName: String = "") : RlvaEffect()
    data class ForceRemoveOutfit(val layerName: String = "") : RlvaEffect()
    data class ForceDetachSelf(val objectId: UUID) : RlvaEffect()
    data class QueryAttachments(val channel: Int, val pointName: String = "") : RlvaEffect()
    data class QueryOutfit(val channel: Int, val layerName: String = "") : RlvaEffect()
    data class SetDebugSetting(val sourceObjectId: UUID, val settingName: String, val rawValue: String) : RlvaEffect()
    data class GetDebugSetting(val channel: Int, val settingName: String) : RlvaEffect()
    data class ClearDebugSettings(val sourceObjectId: UUID, val filter: String = "") : RlvaEffect()
    data class AdjustHoverHeight(val hoverHeightMeters: Float, val sourceObjectId: UUID? = null) : RlvaEffect()
    data class QuerySitId(val channel: Int) : RlvaEffect()
    data class QueryActiveGroup(val channel: Int) : RlvaEffect()
    data class ForceSetGroup(
        val groupSpecifier: String,
        val roleTitle: String? = null,
        val sourceObjectId: UUID? = null,
    ) : RlvaEffect()
}

/**
 * Result of applying an asynchronous resolved `@*this` shared-folder lock mutation, reporting
 * whether restriction state changed along with any resulting `@notify` effects to dispatch.
 */
data class RlvaResolvedThisFolderLockResult(
    val changed: Boolean,
    val effects: List<RlvaEffect> = emptyList(),
)
