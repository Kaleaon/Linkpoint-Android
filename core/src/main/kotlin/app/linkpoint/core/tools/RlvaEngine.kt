package app.linkpoint.core.tools

import app.linkpoint.core.WornAttachmentTracker
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.floor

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

/** Active RLVa `@setsphere` vision-sphere vignette state (matching Firestorm `RlvSphereEffect`). */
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
) {
    /**
     * Compute translucent vignette alpha `[0, 0.94]` for the given [cameraDistanceMeters].
     * Returns `0f` when inactive so the 3D viewport is completely unobstructed.
     */
    fun computeOverlayAlpha(cameraDistanceMeters: Float): Float {
        if (!active) return 0f
        val dMin = distMinMeters.coerceAtLeast(0f)
        val dMax = distMaxMeters.coerceAtLeast(dMin + 0.01f)
        val t = ((cameraDistanceMeters - dMin) / (dMax - dMin)).coerceIn(0f, 1f)
        val vMin = valueMin.coerceIn(0f, 1f)
        val vMax = valueMax.coerceIn(0f, 1f)
        return (vMin + (vMax - vMin) * t).coerceIn(0f, 0.94f)
    }

    companion object {
        const val DEFAULT_DIST_MIN = 0f
        const val DEFAULT_DIST_MAX = 10f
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
    data class ForceDetachAttachments(val pointName: String = "") : RlvaEffect()
    data class ForceRemoveOutfit(val layerName: String = "") : RlvaEffect()
    data class ForceDetachSelf(val objectId: UUID) : RlvaEffect()
    data class QueryAttachments(val channel: Int, val pointName: String = "") : RlvaEffect()
    data class QueryOutfit(val channel: Int, val layerName: String = "") : RlvaEffect()
    data class SetDebugSetting(val sourceObjectId: UUID, val settingName: String, val rawValue: String) : RlvaEffect()
    data class GetDebugSetting(val channel: Int, val settingName: String) : RlvaEffect()
    data class ClearDebugSettings(val sourceObjectId: UUID, val filter: String = "") : RlvaEffect()
    data class AdjustHoverHeight(val hoverHeightMeters: Float, val sourceObjectId: UUID? = null) : RlvaEffect()
}

/**
 * Firestorm-compatible **RLVa (RestrainedLove Viewer API)** command parser and restriction
 * state tracker.
 *
 * **Disabled by default** (`enabled = false`): when disabled, [processCommand] is a strict
 * no-op and every permission check returns `true` (unrestricted).
 */
class RlvaEngine(
    @Volatile var enabled: Boolean = false,
    @Volatile var ownerVerificationMode: RlvaOwnerVerificationMode = RlvaOwnerVerificationMode.OWNER_ONLY,
    @Volatile var trustPolicy: RlvaTrustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.STRICT_OWNER_ONLY),
) {
    /** Thread-safe storage separating active restrictions from per-option exceptions. */
    private val store = RlvaRestrictionStore()
    private val objectNames = ConcurrentHashMap<UUID, String>()
    private val objectOwners = ConcurrentHashMap<UUID, UUID>()
    private val sphereParamsByObject = ConcurrentHashMap<UUID, RlvaVisionSphereState>()
    private val debugSettingObjects: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    private val standOrigin = AtomicReference<RlvaStandOrigin?>(null)
    private val auditLogLock = Any()
    private val auditLogBuffer = ArrayDeque<RlvaAuditEntry>(MAX_AUDIT_LOG_ENTRIES)

    @Volatile private var trustedOwnerIds: Set<UUID> = emptySet()

    /** Host-registered bridge for allowlisted `@setdebug_*` / `@getdebug_*` reads, writes, and rollback. */
    @Volatile var debugSettingBridge: RlvaDebugSettingBridge? = null

    /** Snapshot of explicitly trusted foreign owner UUIDs (used when [ownerVerificationMode] is [RlvaOwnerVerificationMode.TRUSTED_OWNERS]). */
    fun trustedOwners(): Set<UUID> = trustedOwnerIds

    /** Replace the allowlist of trusted foreign owner UUIDs, discarding the null UUID. */
    fun setTrustedOwners(owners: Set<UUID>) {
        trustedOwnerIds = owners.filterTo(LinkedHashSet()) { it != NULL_UUID }
    }

    /** Newest-first immutable snapshot of the bounded in-memory command audit log (max [MAX_AUDIT_LOG_ENTRIES] entries). */
    fun auditLog(): List<RlvaAuditEntry> = synchronized(auditLogLock) {
        if (auditLogBuffer.isEmpty()) return emptyList()
        auditLogBuffer.toList().asReversed()
    }

    /** Clear all entries from the in-memory command audit log. */
    fun clearAuditLog() {
        synchronized(auditLogLock) {
            auditLogBuffer.clear()
        }
    }

    private fun appendAuditEntry(entry: RlvaAuditEntry) {
        synchronized(auditLogLock) {
            while (auditLogBuffer.size >= MAX_AUDIT_LOG_ENTRIES) {
                val _ = auditLogBuffer.removeFirst()
            }
            auditLogBuffer.addLast(entry)
        }
    }

    /**
     * Record an unauthorized owner-say RLVa `@command` as [RlvaAuditOutcome.REJECTED_OWNER]
     * in the bounded audit log without applying any restrictions or effects.
     */
    fun recordRejectedOwnerCommand(
        objectId: UUID,
        objectName: String,
        ownerId: UUID,
        rawMessage: String,
        timestampMs: Long = System.currentTimeMillis(),
    ) {
        if (!enabled || !isRlvaCommand(rawMessage)) return
        val resolvedName = objectName.ifBlank { objectNames[objectId] ?: objectId.toString().take(8) }
        val tokens = rawMessage.substring(1).split(',')
        for (rawToken in tokens) {
            val token = rawToken.trim()
            if (token.isEmpty()) continue
            val eqIdx = token.indexOf('=')
            val lhs = if (eqIdx >= 0) token.substring(0, eqIdx).trim() else token
            val colonIdx = lhs.indexOf(':')
            val behaviour = (if (colonIdx >= 0) lhs.substring(0, colonIdx) else lhs).lowercase()
            appendAuditEntry(
                RlvaAuditEntry(
                    timestampMs = timestampMs,
                    objectId = objectId,
                    objectName = resolvedName,
                    ownerId = ownerId,
                    rawCommand = "@$token",
                    category = classifyCommand(behaviour),
                    outcome = RlvaAuditOutcome.REJECTED_OWNER,
                ),
            )
        }
    }

    /**
     * Return true if an incoming RLVa command from an object owned by [ownerId] is authorized
     * for the local [agentId] under the current [ownerVerificationMode].
     */
    fun isAuthorizedOwner(ownerId: UUID, agentId: UUID): Boolean = when (ownerVerificationMode) {
        RlvaOwnerVerificationMode.ALLOW_ALL -> true

        RlvaOwnerVerificationMode.OWNER_ONLY ->
            ownerId != NULL_UUID && ownerId == agentId

        RlvaOwnerVerificationMode.TRUSTED_OWNERS ->
            ownerId != NULL_UUID && (ownerId == agentId || ownerId in trustedOwnerIds)
    }

    /** True if [rawMessage] looks like an RLVa owner-say command (`@cmd=param,...`). */
    fun isRlvaCommand(rawMessage: String): Boolean = rawMessage.length >= 2 && rawMessage[0] == '@'

    /**
     * Parse and apply one incoming RLVa command string (e.g. `@sit=n,tplm=n` or `@version=2222`).
     * Evaluates [trustPolicy] per command token, records each token in the bounded audit log,
     * and returns any side effects the session should dispatch (such as channel replies or force-sit).
     */
    fun processCommand(
        objectId: UUID,
        objectName: String,
        rawMessage: String,
        ownerId: UUID = NULL_UUID,
        timestampMs: Long = System.currentTimeMillis(),
        ownerAuthorized: Boolean = true,
    ): List<RlvaEffect> {
        if (!enabled || !isRlvaCommand(rawMessage)) return emptyList()
        if (objectName.isNotBlank()) objectNames[objectId] = objectName
        if (ownerId != NULL_UUID) objectOwners[objectId] = ownerId
        val resolvedName = objectName.ifBlank { objectNames[objectId] ?: objectId.toString().take(8) }
        val resolvedOwner = if (ownerId != NULL_UUID) ownerId else (objectOwners[objectId] ?: NULL_UUID)
        val policy = trustPolicy

        val effects = ArrayList<RlvaEffect>()
        val tokens = rawMessage.substring(1).split(',')
        for (rawToken in tokens) {
            val token = rawToken.trim()
            if (token.isEmpty()) continue
            val eqIdx = token.indexOf('=')
            val lhs = if (eqIdx >= 0) token.substring(0, eqIdx).trim() else token
            val param = if (eqIdx >= 0) token.substring(eqIdx + 1).trim() else ""

            val colonIdx = lhs.indexOf(':')
            val behaviour = (if (colonIdx >= 0) lhs.substring(0, colonIdx) else lhs).lowercase()
            val option = if (colonIdx >= 0) lhs.substring(colonIdx + 1).trim() else ""
            val category = classifyCommand(behaviour)
            val exempt = isPolicyExemptCommand(behaviour, param, ownerAuthorized = ownerAuthorized)

            if (!exempt && !policy.isCategoryAllowed(category, ownerAuthorized = ownerAuthorized)) {
                appendAuditEntry(
                    RlvaAuditEntry(
                        timestampMs = timestampMs,
                        objectId = objectId,
                        objectName = resolvedName,
                        ownerId = resolvedOwner,
                        rawCommand = "@$token",
                        category = category,
                        outcome = RlvaAuditOutcome.BLOCKED_BY_POLICY,
                    ),
                )
                continue
            }

            when (behaviour) {
                "clear" -> {
                    val filter = param.ifEmpty { option }
                    if (filter.isEmpty()) {
                        store.clearObject(objectId)
                        val _ = sphereParamsByObject.remove(objectId)
                        if (debugSettingObjects.remove(objectId)) {
                            effects += RlvaEffect.ClearDebugSettings(sourceObjectId = objectId)
                        }
                    } else {
                        val removedKeys = store.clearMatchingAndCollect(objectId) { it.contains(filter, ignoreCase = true) }
                        if ("setsphere".contains(filter, ignoreCase = true)) {
                            val _ = sphereParamsByObject.remove(objectId)
                        } else if (removedKeys.isNotEmpty()) {
                            for (key in removedKeys) {
                                val removedBehaviour = key.substringBefore(':')
                                if (isSphereParamBehaviour(removedBehaviour)) {
                                    resetSphereParam(objectId, removedBehaviour)
                                }
                            }
                        }
                        if (objectId in debugSettingObjects && (
                                "setdebug".contains(filter, ignoreCase = true) ||
                                    RlvaDebugSettingAllowlist.ALLOWED_KEYS.any { "setdebug_$it".contains(filter, ignoreCase = true) }
                                )
                        ) {
                            effects += RlvaEffect.ClearDebugSettings(sourceObjectId = objectId, filter = filter)
                        }
                    }
                }

                "version" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.ReplyOnChannel(ch, RLV_VERSION_STRING)
                }

                "versionnew" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.ReplyOnChannel(ch, RLVA_VERSION_NEW_STRING)
                }

                "versionnum" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.ReplyOnChannel(ch, RLVA_VERSION_NUM)
                }

                "getstatus" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    val (filter, sep) = parseGetStatusOption(option)
                    val list = store.statusKeysForObject(objectId, filter)
                    effects += RlvaEffect.ReplyOnChannel(ch, formatGetStatusReply(list, sep))
                }

                "getstatusall" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    val (filter, sep) = parseGetStatusOption(option)
                    val list = store.allStatusKeys(filter)
                    effects += RlvaEffect.ReplyOnChannel(ch, formatGetStatusReply(list, sep))
                }

                "sit" -> {
                    if (param.equals("force", ignoreCase = true) && option.isNotEmpty()) {
                        runCatching { UUID.fromString(option) }.getOrNull()?.let { target ->
                            effects += RlvaEffect.ForceSit(target, sourceObjectId = objectId)
                        }
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "sitground" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.ForceSitGround(sourceObjectId = objectId)
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "unsit" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.ForceUnsit(sourceObjectId = objectId)
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "tpto" -> {
                    if (param.equals("force", ignoreCase = true) && option.isNotEmpty()) {
                        val coordPart = option.substringBefore(';').trim()
                        val rawParts = coordPart.split('/')
                        if (rawParts.size == 3) {
                            val globalX = rawParts[0].trim().toDoubleOrNull()
                            val globalY = rawParts[1].trim().toDoubleOrNull()
                            val globalZ = rawParts[2].trim().toDoubleOrNull()
                            if (
                                globalX != null && globalY != null && globalZ != null &&
                                globalX.isFinite() && globalY.isFinite() && globalZ.isFinite() &&
                                globalX >= 0.0 && globalY >= 0.0 && globalZ >= 0.0
                            ) {
                                val regionX = floor(globalX / 256.0).toLong() * 256L
                                val regionY = floor(globalY / 256.0).toLong() * 256L
                                val regionHandle = (regionX shl 32) or (regionY and 0xFFFFFFFFL)
                                val localX = (globalX % 256.0).toFloat().coerceIn(0f, 256f)
                                val localY = (globalY % 256.0).toFloat().coerceIn(0f, 256f)
                                val localZ = globalZ.toFloat().coerceIn(0f, 4096f)
                                effects += RlvaEffect.ForceTeleport(regionHandle, localX, localY, localZ, sourceObjectId = objectId)
                            }
                        }
                    }
                }

                "setrot" -> {
                    if (param.equals("force", ignoreCase = true) && option.isNotEmpty()) {
                        option.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { rlvaRad ->
                            val slYaw = wrapAngle((PI / 2.0 - rlvaRad).toFloat())
                            effects += RlvaEffect.ForceYaw(slYaw)
                        }
                    }
                }

                "getinv" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.QuerySharedFolder(channel = ch, subPath = option, includeWornState = false)
                }

                "getinvworn" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.QuerySharedFolder(channel = ch, subPath = option, includeWornState = true)
                }

                "findfolder" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.FindSharedFolder(channel = ch, criteria = option)
                }

                "findfolders" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.FindSharedFolders(channel = ch, criteria = option)
                }

                "getpath" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.QuerySharedPath(channel = ch, sourceObjectId = objectId, option = option, returnAll = false)
                }

                "getpathnew" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.QuerySharedPath(channel = ch, sourceObjectId = objectId, option = option, returnAll = true)
                }

                "attachthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = false, replaceExisting = true)
                } else {
                    applyRestriction(objectId, behaviour, option, param)
                }

                "attachoverthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = false, replaceExisting = false)
                } else {
                    applyRestriction(objectId, behaviour, option, param)
                }

                "attachallthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = true, replaceExisting = true)
                } else {
                    applyRestriction(objectId, behaviour, option, param)
                }

                "attachalloverthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = true, replaceExisting = false)
                } else {
                    applyRestriction(objectId, behaviour, option, param)
                }

                "detachthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.DetachThisSharedFolder(objectId, option, recursive = false)
                } else {
                    applyRestriction(objectId, behaviour, option, param)
                }

                "detachallthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.DetachThisSharedFolder(objectId, option, recursive = true)
                } else {
                    applyRestriction(objectId, behaviour, option, param)
                }

                "attach" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = false, replaceExisting = true)
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "attachover" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = false, replaceExisting = false)
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "attachall" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = true, replaceExisting = true)
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "attachallover" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = true, replaceExisting = false)
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "detach" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        when {
                            option.isEmpty() -> effects += RlvaEffect.ForceDetachAttachments()

                            WornAttachmentTracker.isKnownPointName(option) -> {
                                effects += RlvaEffect.ForceDetachAttachments(
                                    pointName = WornAttachmentTracker.normalizePointName(option),
                                )
                            }

                            else -> effects += RlvaEffect.DetachSharedFolder(subPath = option, recursive = false)
                        }
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "detachall" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.DetachSharedFolder(subPath = option, recursive = true)
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "remattach" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        when {
                            option.isEmpty() -> effects += RlvaEffect.ForceDetachAttachments()

                            WornAttachmentTracker.isKnownPointName(option) -> {
                                effects += RlvaEffect.ForceDetachAttachments(
                                    pointName = WornAttachmentTracker.normalizePointName(option),
                                )
                            }
                        }
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "remoutfit" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        if (option.isEmpty()) {
                            effects += RlvaEffect.ForceRemoveOutfit()
                        } else {
                            val normLayer = option.trim().lowercase()
                            if (WearableType.entries.any { it.rlvaName == normLayer }) {
                                effects += RlvaEffect.ForceRemoveOutfit(layerName = normLayer)
                            }
                        }
                    } else {
                        applyRestriction(objectId, behaviour, option, param)
                    }
                }

                "detachme" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.ForceDetachSelf(objectId = objectId)
                    }
                }

                "getattach" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    val normPoint = if (option.isEmpty()) "" else WornAttachmentTracker.normalizePointName(option)
                    effects += RlvaEffect.QueryAttachments(channel = ch, pointName = normPoint)
                }

                "getoutfit" -> param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                    effects += RlvaEffect.QueryOutfit(channel = ch, layerName = option.trim().lowercase())
                }

                "setsphere" -> {
                    handleSetSphereCommand(objectId, option, param)
                }

                "setsphere_distmin",
                "setsphere_distmax",
                "setsphere_valuemin",
                "setsphere_valuemax",
                "setsphere_tint",
                "setsphere_mode",
                "camdrawmin",
                "camdrawmax",
                "camdrawalphamin",
                "camdrawalphamax",
                "camdrawcolor",
                -> {
                    handleSetSphereParam(objectId, behaviour, option, param)
                }

                "adjustheight" -> {
                    val meters = if (param.equals("force", ignoreCase = true)) parseRlvaAdjustHeightMeters(option) else null
                    if (meters == null) {
                        appendAuditEntry(
                            RlvaAuditEntry(timestampMs, objectId, resolvedName, resolvedOwner, "@$token", category, RlvaAuditOutcome.UNSUPPORTED),
                        )
                        continue
                    }
                    effects += RlvaEffect.AdjustHoverHeight(hoverHeightMeters = meters, sourceObjectId = objectId)
                }

                else -> {
                    if (behaviour.startsWith("setdebug_")) {
                        val canonicalKey = RlvaDebugSettingAllowlist.canonicalKey(behaviour.removePrefix("setdebug_"))
                        if (canonicalKey == null) {
                            appendAuditEntry(
                                RlvaAuditEntry(timestampMs, objectId, resolvedName, resolvedOwner, "@$token", category, RlvaAuditOutcome.UNSUPPORTED),
                            )
                            continue
                        }
                        if (param.equals("force", ignoreCase = true) && option.isNotEmpty()) {
                            val _ = debugSettingObjects.add(objectId)
                            effects += RlvaEffect.SetDebugSetting(sourceObjectId = objectId, settingName = canonicalKey, rawValue = option)
                        }
                    } else if (behaviour.startsWith("getdebug_")) {
                        val canonicalKey = RlvaDebugSettingAllowlist.canonicalKey(behaviour.removePrefix("getdebug_"))
                        if (canonicalKey == null) {
                            appendAuditEntry(
                                RlvaAuditEntry(timestampMs, objectId, resolvedName, resolvedOwner, "@$token", category, RlvaAuditOutcome.UNSUPPORTED),
                            )
                            continue
                        }
                        param.toIntOrNull()?.takeIf { it > 0 }?.let { ch ->
                            effects += RlvaEffect.GetDebugSetting(channel = ch, settingName = canonicalKey)
                        }
                    } else if (behaviour in SUPPORTED_RESTRICTION_BEHAVIOURS) {
                        applyRestriction(objectId, behaviour, option, param)
                    } else {
                        appendAuditEntry(
                            RlvaAuditEntry(timestampMs, objectId, resolvedName, resolvedOwner, "@$token", category, RlvaAuditOutcome.UNSUPPORTED),
                        )
                        continue
                    }
                }
            }

            appendAuditEntry(
                RlvaAuditEntry(
                    timestampMs = timestampMs,
                    objectId = objectId,
                    objectName = resolvedName,
                    ownerId = resolvedOwner,
                    rawCommand = "@$token",
                    category = category,
                    outcome = RlvaAuditOutcome.APPLIED,
                ),
            )
        }
        return effects
    }

    private fun handleSetSphereCommand(objectId: UUID, option: String, param: String) {
        when (param.lowercase()) {
            "n", "add" -> {
                applyRestriction(objectId, "setsphere", "", "n")
                val cur = sphereParamsByObject[objectId] ?: RlvaVisionSphereState(active = true)
                var updated = cur.copy(active = true)
                if (option.isNotEmpty()) {
                    val rawParts = option.split('/')
                    when {
                        rawParts.size >= 2 -> {
                            val dMin = rawParts[0].trim().toFloatOrNull()?.takeIf { it.isFinite() }
                            val dMax = rawParts[1].trim().toFloatOrNull()?.takeIf { it.isFinite() }
                            if (dMin != null && dMax != null) {
                                val minVal = dMin.coerceAtLeast(0f)
                                updated = updated.copy(distMinMeters = minVal, distMaxMeters = dMax.coerceAtLeast(minVal))
                            } else if (dMin != null) {
                                val minVal = dMin.coerceAtLeast(0f)
                                updated = updated.copy(distMinMeters = minVal, distMaxMeters = updated.distMaxMeters.coerceAtLeast(minVal))
                            } else if (dMax != null) {
                                updated = updated.copy(distMaxMeters = dMax.coerceAtLeast(updated.distMinMeters))
                            }
                        }

                        rawParts.size == 1 -> {
                            val dMax = rawParts[0].trim().toFloatOrNull()?.takeIf { it.isFinite() }
                            if (dMax != null) {
                                updated = updated.copy(distMaxMeters = dMax.coerceAtLeast(0.1f))
                            }
                        }
                    }
                }
                sphereParamsByObject[objectId] = updated
            }

            "y", "rem" -> {
                store.clearRestrictionsMatching(objectId) { it == "setsphere" || it.startsWith("setsphere:") }
                val _ = sphereParamsByObject.remove(objectId)
            }
        }
    }

    private fun handleSetSphereParam(objectId: UUID, behaviour: String, option: String, param: String) {
        when (param.lowercase()) {
            "y", "rem" -> {
                val normOption = normalizeOption(option)
                if (normOption.isEmpty()) {
                    store.clearMatching(objectId) { it == behaviour || it.startsWith("$behaviour:") }
                } else {
                    store.clearMatching(objectId) { it == "$behaviour:$normOption" }
                }
                resetSphereParam(objectId, behaviour)
                return
            }

            "n", "add" -> {
                applyRestriction(objectId, behaviour, option, "n")
            }

            "force" -> Unit

            else -> return
        }
        val cur = sphereParamsByObject[objectId] ?: RlvaVisionSphereState(active = true)
        val updated = when (behaviour) {
            "setsphere_distmin", "camdrawmin" ->
                option.toFloatOrNull()?.takeIf { it.isFinite() }?.let { cur.copy(distMinMeters = it.coerceAtLeast(0f)) } ?: cur

            "setsphere_distmax", "camdrawmax" ->
                option.toFloatOrNull()?.takeIf { it.isFinite() }?.let { cur.copy(distMaxMeters = it.coerceAtLeast(0f)) } ?: cur

            "setsphere_valuemin", "camdrawalphamin" ->
                option.toFloatOrNull()?.takeIf { it.isFinite() }?.let { cur.copy(valueMin = it.coerceIn(0f, 1f)) } ?: cur

            "setsphere_valuemax", "camdrawalphamax" ->
                option.toFloatOrNull()?.takeIf { it.isFinite() }?.let { cur.copy(valueMax = it.coerceIn(0f, 1f)) } ?: cur

            "setsphere_mode" -> option.toIntOrNull()?.let { cur.copy(mode = it.coerceIn(0, 2)) } ?: cur

            "setsphere_tint", "camdrawcolor" -> {
                val rgb = option.split('/', ';').mapNotNull { it.trim().toFloatOrNull()?.takeIf { v -> v.isFinite() } }
                if (rgb.size >= 3) {
                    cur.copy(
                        tintRed = rgb[0].coerceIn(0f, 1f),
                        tintGreen = rgb[1].coerceIn(0f, 1f),
                        tintBlue = rgb[2].coerceIn(0f, 1f),
                    )
                } else {
                    cur
                }
            }

            else -> cur
        }
        sphereParamsByObject[objectId] = updated
    }

    private fun resetSphereParam(objectId: UUID, behaviour: String) {
        val cur = sphereParamsByObject[objectId] ?: return
        val defaults = RlvaVisionSphereState(active = cur.active)
        sphereParamsByObject[objectId] = when (behaviour) {
            "setsphere_distmin", "camdrawmin" -> cur.copy(distMinMeters = defaults.distMinMeters)

            "setsphere_distmax", "camdrawmax" -> cur.copy(distMaxMeters = defaults.distMaxMeters)

            "setsphere_valuemin", "camdrawalphamin" -> cur.copy(valueMin = defaults.valueMin)

            "setsphere_valuemax", "camdrawalphamax" -> cur.copy(valueMax = defaults.valueMax)

            "setsphere_mode" -> cur.copy(mode = defaults.mode)

            "setsphere_tint", "camdrawcolor" -> cur.copy(
                tintRed = defaults.tintRed,
                tintGreen = defaults.tintGreen,
                tintBlue = defaults.tintBlue,
            )

            else -> cur
        }
    }

    private fun isSphereParamBehaviour(behaviour: String): Boolean = behaviour in SPHERE_PARAM_BEHAVIOURS

    private fun isVisionSphereActivationKey(key: String): Boolean = key == "setsphere" ||
        key.startsWith("camdrawmin:") ||
        key.startsWith("camdrawmax:") ||
        key.startsWith("camdrawalphamin:") ||
        key.startsWith("camdrawalphamax:") ||
        key.startsWith("camdrawcolor:")

    private fun applyRestriction(objectId: UUID, behaviour: String, option: String, param: String) {
        store.apply(objectId, behaviour, normalizeOption(option), param)
    }

    private fun normalizeOption(option: String): String = option.trim().trim('/').lowercase()

    /** Remove all restrictions and exceptions owned by a detached/deleted object. */
    fun releaseObject(objectId: UUID) {
        store.clearObject(objectId)
        val _ = objectNames.remove(objectId)
        val _ = objectOwners.remove(objectId)
        val _ = sphereParamsByObject.remove(objectId)
        debugSettingBridge?.restoreForObject(objectId)
    }

    /** Return all object UUIDs currently holding restrictions, exceptions, metadata, or vision spheres. */
    fun trackedObjectIds(): Set<UUID> {
        val out = LinkedHashSet<UUID>()
        val _ = out.addAll(store.trackedObjectIds())
        val _ = out.addAll(objectNames.keys)
        val _ = out.addAll(objectOwners.keys)
        val _ = out.addAll(sphereParamsByObject.keys)
        val _ = out.addAll(debugSettingObjects)
        return out
    }

    /**
     * Remove restrictions, exceptions, object names, owners, and vision spheres owned by
     * any object in [objectIds], leaving [standOrigin] and all other tracked objects untouched.
     *
     * @return `true` if at least one entry was removed.
     */
    fun releaseObjects(objectIds: Collection<UUID>): Boolean {
        if (objectIds.isEmpty()) return false
        var removed = store.clearObjects(objectIds)
        for (objectId in objectIds) {
            if (objectNames.remove(objectId) != null) removed = true
            if (objectOwners.remove(objectId) != null) removed = true
            if (sphereParamsByObject.remove(objectId) != null) removed = true
            if (debugSettingObjects.remove(objectId)) removed = true
            debugSettingBridge?.restoreForObject(objectId)
        }
        return removed
    }

    /**
     * Retain restrictions, exceptions, object names, and vision spheres only for issuing objects in [keepIds],
     * removing all other tracked objects while leaving [standOrigin] untouched.
     *
     * @return `true` if at least one entry was removed.
     */
    fun retainObjects(keepIds: Set<UUID>): Boolean {
        val dropped = trackedObjectIds().filter { it !in keepIds }
        val removedFromStore = store.retainObjects(keepIds)
        val removedObjectNames = objectNames.keys.removeIf { it !in keepIds }
        val removedObjectOwners = objectOwners.keys.removeIf { it !in keepIds }
        val removedSpheres = sphereParamsByObject.keys.removeIf { it !in keepIds }
        val removedDebug = debugSettingObjects.removeIf { it !in keepIds }
        for (id in dropped) {
            debugSettingBridge?.restoreForObject(id)
        }
        return removedFromStore || removedObjectNames || removedObjectOwners || removedSpheres || removedDebug
    }

    /** Clear every restriction and exception (e.g. on logout or when user disables RLVa). */
    fun clearAll() {
        store.clearAll()
        objectNames.clear()
        objectOwners.clear()
        sphereParamsByObject.clear()
        debugSettingObjects.clear()
        standOrigin.set(null)
        debugSettingBridge?.restoreAll()
    }

    /**
     * Record the avatar's pre-sit world position for `@standtp=n`.
     * Preserves any already-stored origin so seat-to-seat switches keep the initial standing spot.
     */
    fun recordStandOrigin(
        regionHandle: Long,
        localX: Float,
        localY: Float,
        localZ: Float,
    ) {
        if (regionHandle == 0L) return
        if (!localX.isFinite() || !localY.isFinite() || !localZ.isFinite()) return
        val _ = standOrigin.compareAndSet(
            null,
            RlvaStandOrigin(
                regionHandle = regionHandle,
                localX = localX,
                localY = localY,
                localZ = localZ,
            ),
        )
    }

    /** Return the currently stored pre-sit origin, if any. */
    fun currentStandOrigin(): RlvaStandOrigin? = standOrigin.get()

    /** Clear any stored pre-sit origin without triggering a teleport. */
    fun clearStandOrigin() {
        standOrigin.set(null)
    }

    /**
     * Atomically consume the stored pre-sit origin and return a [RlvaEffect.ForceTeleport]
     * if and only if `@standtp=n` is currently active.
     */
    fun consumeStandTeleportEffect(): RlvaEffect.ForceTeleport? {
        val origin = standOrigin.getAndSet(null) ?: return null
        if (!requiresStandTeleport()) return null
        return RlvaEffect.ForceTeleport(
            regionHandle = origin.regionHandle,
            localX = origin.localX,
            localY = origin.localY,
            localZ = origin.localZ,
        )
    }

    /** True if [behaviour] is actively restricted by any object while RLVa is enabled. */
    fun isRestricted(behaviour: String, option: String = ""): Boolean {
        if (!enabled) return false
        return store.hasRestriction(behaviour, normalizeOption(option))
    }

    /** True if an explicit per-option exception (`@behaviour:option=add`) is registered. */
    fun hasException(behaviour: String, option: String): Boolean {
        if (!enabled) return false
        return store.hasException(behaviour, normalizeOption(option))
    }

    private fun canPerformExceptable(behaviour: String, targetId: UUID?): Boolean {
        if (!enabled) return true
        val targetKey = targetId?.toString()
        if (targetKey != null && isRestrictedExact(behaviour, targetKey)) return false
        return !isRestricted(behaviour) || (targetKey != null && hasException(behaviour, targetKey))
    }

    // ---- High-level enforcement gates ----
    fun canSit(): Boolean = !isRestricted("sit")
    fun canSitGround(): Boolean = !isRestricted("sitground")
    fun canUnsit(): Boolean = !isRestricted("unsit")

    /**
     * True if a force-unsit / force-sit / force-teleport command issued by [issuerObjectId]
     * is allowed under active `@unsit=n` locks (returns true when RLVa is disabled or when
     * no object other than [issuerObjectId] holds `"unsit"`).
     */
    fun canForceUnsitBy(issuerObjectId: UUID?): Boolean {
        if (!enabled) return true
        return store.objectIdsHoldingRestrictionKey("unsit").none { it != issuerObjectId }
    }

    fun requiresStandTeleport(): Boolean = isRestricted("standtp")
    fun canAlwaysRun(): Boolean = !isRestricted("alwaysrun")
    fun canTempRun(): Boolean = !isRestricted("temprun")
    fun canTeleportLandmark(): Boolean = !isRestricted("tplm")
    fun canTeleportLocation(): Boolean = !isRestricted("tploc")

    /** True if incoming teleport lures from [senderId] should be auto-accepted via `@accepttp`. */
    fun shouldAutoAcceptTeleportLure(senderId: UUID): Boolean = enabled && (isRestricted("accepttp") || hasException("accepttp", senderId.toString()))

    fun canAcceptTeleportLure(senderId: UUID? = null): Boolean = canPerformExceptable("tplure", senderId) ||
        (senderId != null && shouldAutoAcceptTeleportLure(senderId))
    fun canSendChat(channel: Int = 0): Boolean = if (channel == 0) !isRestricted("sendchat") else canSendChannel(channel)
    fun canSendChannel(channel: Int): Boolean {
        if (!enabled || channel == 0) return true
        if (!isRestricted("sendchannel")) return true
        val ch = channel.toString()
        return hasException("sendchannel", ch) ||
            hasException("sendchannel_except", ch) ||
            isRestrictedExact("sendchannel_except", ch)
    }

    fun canShout(): Boolean = !isRestricted("chatshout")
    fun canNormalChat(): Boolean = !isRestricted("chatnormal")
    fun canWhisper(): Boolean = !isRestricted("chatwhisper")
    fun canEmote(): Boolean = !isRestricted("emote")
    fun canSendGesture(): Boolean = !isRestricted("sendgesture")

    fun redirectChatChannels(): Set<Int> = collectPositiveOptionChannels("redirchat")

    fun redirectEmoteChannels(): Set<Int> = collectPositiveOptionChannels("rediremote")

    private fun collectPositiveOptionChannels(behaviour: String): Set<Int> {
        if (!enabled || store.isRestrictionsEmpty()) return emptySet()
        val prefix = "$behaviour:"
        val result = sortedSetOf<Int>()
        store.forEachRestrictionKey { key ->
            if (key.startsWith(prefix)) {
                val ch = key.substring(prefix.length).toIntOrNull()
                if (ch != null && ch > 0) result += ch
            }
        }
        return result
    }

    fun canReceiveChat(senderId: UUID? = null): Boolean = canPerformExceptable("recvchat", senderId)

    fun canReceiveEmote(senderId: UUID? = null): Boolean = canPerformExceptable("recvemote", senderId)
    fun canSendIm(targetId: UUID? = null): Boolean = canPerformExceptable("sendim", targetId)
    fun canReceiveIm(senderId: UUID? = null): Boolean = canPerformExceptable("recvim", senderId)
    fun canFly(): Boolean = !isRestricted("fly")
    fun canOpenInventory(): Boolean = !isRestricted("showinv")
    fun canOpenWorldMap(): Boolean = !isRestricted("showworldmap")
    fun canShowMinimap(): Boolean = !isRestricted("showminimap")
    fun canShowNames(): Boolean = !isRestricted("shownames")
    fun canShowNametags(): Boolean = !isRestricted("shownames") && !isRestricted("shownametags")
    fun canShowLocation(): Boolean = !isRestricted("showloc")

    /**
     * True if in-world object `llSetText` hovertext may be displayed.
     * Blocked while `@showhovertext=n`, `@showhovertextall=n`, or `@showhovertextworld=n` is active.
     * Allocation-free fast path for per-frame render checks.
     */
    fun canShowHoverTextWorld(): Boolean {
        if (!enabled || store.isRestrictionsEmpty()) return true
        return !store.hasRestrictionKey("showhovertextworld") &&
            !store.hasRestrictionKey("showhovertextall") &&
            !store.hasRestrictionKey("showhovertext")
    }

    /**
     * True if worn HUD `llSetText` hovertext may be displayed.
     * Blocked while `@showhovertext=n`, `@showhovertextall=n`, or `@showhovertexthud=n` is active.
     * Allocation-free fast path for per-frame render checks.
     */
    fun canShowHoverTextHud(): Boolean {
        if (!enabled || store.isRestrictionsEmpty()) return true
        return !store.hasRestrictionKey("showhovertexthud") &&
            !store.hasRestrictionKey("showhovertextall") &&
            !store.hasRestrictionKey("showhovertext")
    }
    fun canSetEnvironment(): Boolean = !isRestricted("setenv")
    fun canUnlockCamera(): Boolean = !isRestricted("camunlock") && !isRestricted("setcam_unlock") && !isRestricted("setcam")
    fun isSetCamRestricted(): Boolean = isRestricted("setcam")
    fun canRez(): Boolean = !isRestricted("rez")
    fun canShare(recipientId: UUID? = null): Boolean = canPerformExceptable("share", recipientId)
    fun canViewNote(): Boolean = !isRestricted("viewnote")
    fun canViewScript(): Boolean = !isRestricted("viewscript")

    /**
     * True if inventory sharing is unrestricted (`@share=n` inactive) or if at least one
     * per-resident `@share:<uuid>=add` exception is active so the user can still choose an
     * exempted recipient.
     */
    fun canShareWithAnyResident(): Boolean {
        if (!isRestricted("share")) return true
        return store.hasUuidException("share")
    }

    /**
     * True if worn HUDs may be displayed (`@showhud=n` hides all worn HUDs).
     * Allocation-free fast path for per-frame render checks.
     */
    fun canShowHud(): Boolean {
        if (!enabled || store.isRestrictionsEmpty()) return true
        return !store.hasRestrictionKey("showhud")
    }

    /**
     * True if the user may touch/interact with the worn HUD identified by [hudObjectId].
     * Blocked while `@showhud=n` is active, while `@touchthis:<uuid>=n` or
     * `@touchhud:<uuid>=n` targets [hudObjectId], or while `@touchhud=n` / `@touchall=n`
     * is active without a matching `@touchhud:<uuid>=add` exception.
     */
    fun canTouchHud(hudObjectId: UUID? = null): Boolean {
        if (!enabled) return true
        if (!canShowHud()) return false
        if (!canTouchThis(hudObjectId)) return false
        val hudKey = hudObjectId?.toString()
        if (hudKey != null && isRestrictedExact("touchhud", hudKey)) return false
        if (!isRestricted("touchhud") && !isRestricted("touchall")) return true
        return hudKey != null && hasException("touchhud", hudKey)
    }

    /**
     * True if the user may touch a worn HUD prim identified by [childId] whose attachment root is
     * [rootId]. Rejects exact per-HUD `@touchhud:<uuid>=n` and `@touchthis:<uuid>=n` restrictions
     * targeting either prim before evaluating global `@touchhud=n` / `@touchall=n` locks and
     * `@touchhud:<uuid>=add` exceptions.
     */
    fun canTouchHud(childId: UUID?, rootId: UUID?): Boolean {
        if (!enabled) return true
        if (!canShowHud()) return false
        val hasDistinctRoot = rootId != null && rootId != childId
        if (!canTouchThis(childId)) return false
        if (hasDistinctRoot && !canTouchThis(rootId)) return false
        val childKey = childId?.toString()
        val rootKey = if (hasDistinctRoot) rootId.toString() else null
        if (childKey != null && isRestrictedExact("touchhud", childKey)) return false
        if (rootKey != null && isRestrictedExact("touchhud", rootKey)) return false
        if (!isRestricted("touchhud") && !isRestricted("touchall")) return true
        return (childKey != null && hasException("touchhud", childKey)) ||
            (rootKey != null && hasException("touchhud", rootKey))
    }

    /**
     * True if [objectId] is not blocked by a per-object `@touchthis:<uuid>=n` restriction.
     */
    fun canTouchThis(objectId: UUID?): Boolean {
        if (!enabled || objectId == null) return true
        return !isRestricted("touchthis", objectId.toString())
    }

    /**
     * True if the user may touch an in-world (non-attachment) object identified by [objectId].
     * Enforces `@touchthis:<uuid>=n`, `@touchall=n`, and `@touchworld=n`, honoring explicit
     * `@touchworld:<uuid>=add` exceptions.
     */
    fun canTouchWorld(objectId: UUID? = null): Boolean {
        if (!enabled) return true
        if (!canTouchThis(objectId)) return false
        if (!isRestricted("touchworld") && !isRestricted("touchall")) return true
        return objectId != null && hasException("touchworld", objectId.toString())
    }

    /**
     * True if touching attachments is globally permitted (`@touchattach=n` and `@touchall=n` inactive).
     */
    fun canTouchAttach(): Boolean {
        if (!enabled) return true
        return !isRestricted("touchattach") && !isRestricted("touchall")
    }

    /**
     * True if the user may touch a self-worn (non-HUD) attachment identified by [objectId].
     * Enforces `@touchthis:<uuid>=n`, `@touchall=n`, `@touchattach=n`, and `@touchattachself=n`,
     * honoring `@touchattachself:<uuid>=add` and `@touchattach:<uuid>=add` exceptions.
     */
    fun canTouchAttachSelf(objectId: UUID? = null): Boolean {
        if (!enabled) return true
        if (!canTouchThis(objectId)) return false
        if (!isRestricted("touchattachself") && !isRestricted("touchattach") && !isRestricted("touchall")) return true
        return objectId != null && (
            hasException("touchattachself", objectId.toString()) ||
                hasException("touchattach", objectId.toString())
            )
    }

    /**
     * True if the user may touch an attachment worn by another avatar identified by [objectId].
     * Enforces `@touchthis:<uuid>=n`, `@touchall=n`, `@touchattach=n`, and `@touchattachother=n`,
     * honoring `@touchattachother:<uuid>=add` and `@touchattach:<uuid>=add` exceptions.
     */
    fun canTouchAttachOther(objectId: UUID? = null): Boolean {
        if (!enabled) return true
        if (!canTouchThis(objectId)) return false
        if (!isRestricted("touchattachother") && !isRestricted("touchattach") && !isRestricted("touchall")) return true
        return objectId != null && (
            hasException("touchattachother", objectId.toString()) ||
                hasException("touchattach", objectId.toString())
            )
    }

    /** True if global object editing is permitted (`@edit=n` inactive). */
    fun canEdit(): Boolean {
        if (!enabled) return true
        return !isRestricted("edit")
    }

    /**
     * True if the user may edit the object identified by [objectId].
     * Enforces per-object `@editobj:<uuid>=n` and global `@edit=n`, honoring explicit
     * `@edit:<uuid>=add` exceptions.
     */
    fun canEditObject(objectId: UUID? = null): Boolean {
        if (!enabled) return true
        if (objectId != null && isRestricted("editobj", objectId.toString())) return false
        if (!isRestricted("edit")) return true
        return objectId != null && hasException("edit", objectId.toString())
    }

    /** True if [objectId] holds a bare `@detach=n` self-lock while RLVa is enabled. */
    fun isObjectDetachLocked(objectId: UUID): Boolean = enabled && store.hasRestrictionKeyForObject(objectId, "detach")

    /** True if any UUID in [objectIds] holds a bare `@detach=n` self-lock while RLVa is enabled. */
    fun isAnyObjectDetachLocked(objectIds: Collection<UUID>): Boolean {
        if (!enabled || objectIds.isEmpty()) return false
        for (id in objectIds) {
            if (store.hasRestrictionKeyForObject(id, "detach")) return true
        }
        return false
    }

    /** True if any object currently holds a bare `@detach=n` self-lock while RLVa is enabled. */
    fun hasAnySelfDetachLock(): Boolean {
        if (!enabled) return false
        return store.hasRestrictionKey("detach")
    }

    /** Snapshot of object UUIDs currently holding a bare `@detach=n` self-lock. */
    fun selfDetachLockedObjectIds(): Set<UUID> {
        if (!enabled) return emptySet()
        return store.objectIdsHoldingRestrictionKey("detach")
    }

    /**
     * True if any active `@remattach:<point>=n` or `@detach:<point>=n` restriction targets a
     * recognized attachment point (distinguishing point locks from `#RLV` folder locks).
     */
    fun hasAnyPointDetachLock(isKnownPointName: (String) -> Boolean): Boolean {
        if (!enabled) return false
        var found = false
        store.forEachRestrictionKey { key ->
            if (found) return@forEachRestrictionKey
            val option = when {
                key.startsWith("remattach:") -> key.substringAfter(':')
                key.startsWith("detach:") -> key.substringAfter(':')
                else -> return@forEachRestrictionKey
            }
            if (option.isNotEmpty() && isKnownPointName(option)) found = true
        }
        return found
    }

    /**
     * True if detaching is permitted by global `@remattach=n`, per-object `@detach=n` self-locks
     * matching [objectIds], and per-point `@remattach:<point>=n` / `@detach:<point>=n` locks.
     */
    fun canDetach(
        attachPointName: String = "",
        objectIds: Collection<UUID> = emptyList(),
    ): Boolean {
        if (!enabled) return true
        if (isRestricted("remattach")) return false
        if (isAnyObjectDetachLocked(objectIds)) return false
        if (attachPointName.isNotBlank() && !canDetachPoint(attachPointName)) return false
        return true
    }

    /** True if global `@remattach=n` and optional per-point `@remattach:<point>=n` / `@detach:<point>=n` allow detaching. */
    fun canRemoveAttach(attachPointName: String = ""): Boolean {
        if (!enabled) return true
        if (isRestricted("remattach")) return false
        if (attachPointName.isNotBlank() && !canDetachPoint(attachPointName)) return false
        return true
    }

    /** True if [attachPointName] has no per-point `@remattach:<point>=n` or `@detach:<point>=n` lock. */
    fun canDetachPoint(attachPointName: String): Boolean = canDetachPointExcluding(attachPointName, emptySet())

    /**
     * True if [attachPointName] has no per-point `@remattach:<point>=n` or `@detach:<point>=n` lock
     * owned by an object outside [excludedObjectIds]. Used by `@detachme=force` so an issuing object
     * bypasses only its own restrictions while still respecting locks held by other objects.
     */
    fun canDetachPointExcluding(
        attachPointName: String,
        excludedObjectIds: Set<UUID>,
    ): Boolean {
        if (!enabled) return true
        val normOpt = normalizeOption(attachPointName)
        if (normOpt.isEmpty()) return true
        return !isRestrictedKeyExcluding("remattach:$normOpt", excludedObjectIds) &&
            !isRestrictedKeyExcluding("detach:$normOpt", excludedObjectIds)
    }

    /** True if [attachPointName] has no per-point `@addattach:<point>=n` or `@attach:<point>=n` lock. */
    fun canAddAttachPoint(attachPointName: String): Boolean {
        if (!enabled) return true
        if (attachPointName.isBlank()) return true
        return !isRestrictedExact("addattach", attachPointName) && !isRestrictedExact("attach", attachPointName)
    }

    /** True if attaching/adding attachments is permitted by `@addattach=n`, `@addattach:<point>=n`, and `@attach:<point>=n`. */
    fun canAddAttach(attachPointName: String = ""): Boolean {
        if (!enabled) return true
        if (isRestricted("addattach")) return false
        if (attachPointName.isNotBlank()) {
            if (isRestrictedExact("addattach", attachPointName) || isRestrictedExact("attach", attachPointName)) {
                return false
            }
        }
        return true
    }

    /** True if wearing/attaching to default attachment point `0` is permitted (`@defaultwear=n`). */
    fun canDefaultWear(): Boolean = !isRestricted("defaultwear")

    /** True if manually wearing/attaching inventory items outside `#RLV` is permitted (`@unsharedwear=n`). */
    fun canAttachUnshared(): Boolean = !isRestricted("unsharedwear")

    /** True if manually detaching/unwearing inventory items outside `#RLV` is permitted (`@unsharedunwear=n`). */
    fun canDetachUnshared(): Boolean = !isRestricted("unsharedunwear")

    /** True if [layerName] has no per-layer `@addoutfit:<layer>=n` lock. */
    fun canAddOutfitLayer(layerName: String): Boolean {
        if (!enabled) return true
        if (layerName.isBlank()) return true
        return !isRestrictedExact("addoutfit", layerName)
    }

    /** True if [layerName] has no per-layer `@remoutfit:<layer>=n` lock. */
    fun canRemoveOutfitLayer(layerName: String): Boolean {
        if (!enabled) return true
        if (layerName.isBlank()) return true
        return !isRestrictedExact("remoutfit", layerName)
    }

    fun canAddOutfit(layerName: String = ""): Boolean = !isRestricted("addoutfit") && (layerName.isEmpty() || !isRestricted("addoutfit", layerName))
    fun canRemoveOutfit(layerName: String = ""): Boolean = !isRestricted("remoutfit") && (layerName.isEmpty() || !isRestricted("remoutfit", layerName))
    fun canModifyOutfit(): Boolean = canAddOutfit() && canRemoveOutfit()

    /**
     * True if attaching items from `#RLV/<folderPath>` is permitted, evaluating bare `@attach=n` /
     * `@sharedwear=n`, exact-folder `@attach` and `@attachover`, and recursive `@attachall`,
     * `@attachallover`, and `@sharedwear` ancestor locks.
     */
    fun canAttachSharedFolder(folderPath: String): Boolean {
        if (!enabled) return true
        if (
            isRestricted("sharedwear") ||
            isRestricted("attach") ||
            isRestricted("attachover") ||
            isRestricted("attachall") ||
            isRestricted("attachallover")
        ) {
            return false
        }
        val prefixes = folderPathPrefixes(folderPath)
        if (prefixes.isNotEmpty()) {
            val exact = prefixes.last()
            if (isRestrictedExact("attach", exact) || isRestrictedExact("attachover", exact)) {
                return false
            }
            for (prefix in prefixes) {
                if (
                    isRestrictedExact("attachall", prefix) ||
                    isRestrictedExact("attachallover", prefix) ||
                    isRestrictedExact("sharedwear", prefix)
                ) {
                    return false
                }
            }
        }
        return true
    }

    /**
     * True if detaching items from `#RLV/<folderPath>` is permitted, evaluating global
     * `@sharedunwear=n`, bare `@detachall=n`, exact-folder `@detach`, and recursive `@detachall`
     * and `@sharedunwear` ancestor locks.
     */
    fun canDetachSharedFolder(folderPath: String): Boolean = canDetachSharedFolderExcluding(folderPath, emptySet())

    /**
     * True if detaching items from `#RLV/<folderPath>` is permitted when ignoring restrictions
     * owned by [excludedObjectIds]. Used by `@detachme=force` so an object bypasses only its own
     * locks while still respecting `#RLV` folder locks held by other objects.
     */
    fun canDetachSharedFolderExcluding(
        folderPath: String,
        excludedObjectIds: Set<UUID>,
    ): Boolean {
        if (!enabled) return true
        if (
            isRestrictedKeyExcluding("sharedunwear", excludedObjectIds) ||
            isRestrictedKeyExcluding("detachall", excludedObjectIds)
        ) {
            return false
        }
        val prefixes = folderPathPrefixes(folderPath)
        if (prefixes.isNotEmpty()) {
            val exact = prefixes.last()
            if (isRestrictedKeyExcluding("detach:$exact", excludedObjectIds)) {
                return false
            }
            for (prefix in prefixes) {
                if (
                    isRestrictedKeyExcluding("detachall:$prefix", excludedObjectIds) ||
                    isRestrictedKeyExcluding("sharedunwear:$prefix", excludedObjectIds)
                ) {
                    return false
                }
            }
        }
        return true
    }

    /** True if `#RLV/<folderPath>` has any active attach or detach folder lock. */
    fun isFolderLocked(folderPath: String): Boolean = !canAttachSharedFolder(folderPath) || !canDetachSharedFolder(folderPath)

    private fun isRestrictedKeyExcluding(key: String, excludedObjectIds: Set<UUID>): Boolean = store.hasRestrictionKeyExcluding(key, excludedObjectIds)

    private fun isRestrictedExact(behaviour: String, option: String): Boolean = store.hasRestrictionExact(behaviour, normalizeOption(option))

    private fun folderPathPrefixes(folderPath: String): List<String> {
        val segments = normalizeOption(folderPath).split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty()) return emptyList()
        val out = ArrayList<String>(segments.size)
        var acc = ""
        for (seg in segments) {
            acc = if (acc.isEmpty()) seg else "$acc/$seg"
            out += acc
        }
        return out
    }

    /** Maximum allowed camera distance in meters (`@camdistmax` / `@setcam_distmax`), or null if unrestricted. */
    fun maxCameraDistanceMeters(): Float? = if (!enabled) null else resolveRlvaMaxCameraDistanceMeters(store)

    /** Minimum allowed camera distance in meters (`@camdistmin` / `@setcam_distmin`), or null if unrestricted. */
    fun minCameraDistanceMeters(): Float? = if (!enabled) null else resolveRlvaMinCameraDistanceMeters(store)

    /** Minimum allowed camera FOV zoom factor (`@camzoommin:<factor>`), or null if unrestricted. */
    fun minCameraZoomFactor(): Float? = if (!enabled) null else resolveRlvaMinCameraZoomFactor(store)

    /** Maximum allowed camera FOV zoom factor (`@camzoommax:<factor>`), or null if unrestricted. */
    fun maxCameraZoomFactor(): Float? = if (!enabled) null else resolveRlvaMaxCameraZoomFactor(store)

    /** Minimum allowed camera vertical FOV in radians (`@setcam_fovmin:<rad>`), or null if unrestricted. */
    fun minCameraFovRadians(): Float? = if (!enabled) null else resolveRlvaMinCameraFovRadians(store)

    /** Maximum allowed camera vertical FOV in radians (`@setcam_fovmax:<rad>`), or null if unrestricted. */
    fun maxCameraFovRadians(): Float? = if (!enabled) null else resolveRlvaMaxCameraFovRadians(store)

    /** Maximum allowed distance in meters at which other avatars remain visible (`@camavdist`), or null if unrestricted. */
    fun maxAvatarVisibleDistanceMeters(): Float? = if (!enabled) null else resolveRlvaMaxAvatarVisibleDistanceMeters(store)

    /** Active `@camtextures` / `@camtextures:<uuid>` texture override, or null if unrestricted. */
    fun cameraTextureOverride(): RlvaCameraTextureOverride? = if (!enabled) null else resolveRlvaCameraTextureOverride(store)

    /** Current aggregated `@setsphere` / `@camdraw*` vision-sphere state, or [RlvaVisionSphereState.INACTIVE] when disabled/clear. */
    fun visionSphereState(): RlvaVisionSphereState {
        if (!enabled) return RlvaVisionSphereState.INACTIVE
        val activeConfigs = store.objectIdsHoldingRestrictionMatching { isVisionSphereActivationKey(it) }
            .sortedBy { it.toString() }
            .map { objId -> sphereParamsByObject[objId] ?: RlvaVisionSphereState(active = true) }
        return resolveRlvaVisionSphereState(activeConfigs)
    }

    /** Maximum touch distance in meters (`@fartouch` / `@fartouch:<dist>`), or null if unrestricted. */
    fun maxTouchDistanceMeters(): Float? {
        if (!enabled) return null
        var limit: Float? = null
        store.forEachRestrictionKey { k ->
            if (k == "fartouch") {
                limit = minOf(limit ?: 1.5f, 1.5f)
            } else if (k.startsWith("fartouch:")) {
                val d = k.substringAfter(':').toFloatOrNull()
                if (d != null && d.isFinite() && d >= 0f) {
                    limit = minOf(limit ?: d, d)
                }
            }
        }
        return limit
    }

    /** Maximum sit-teleport distance in meters (`@sittp` / `@sittp:<dist>`), or null if unrestricted. */
    fun maxSitDistanceMeters(): Float? {
        if (!enabled) return null
        var limit: Float? = null
        store.forEachRestrictionKey { k ->
            if (k == "sittp") {
                limit = minOf(limit ?: 1.5f, 1.5f)
            } else if (k.startsWith("sittp:")) {
                val d = k.substringAfter(':').toFloatOrNull()
                if (d != null && d.isFinite() && d >= 0f) {
                    limit = minOf(limit ?: d, d)
                }
            }
        }
        return limit
    }

    // ---- #RLV shared folder tree resolution, worn-state bitmasks, and queries ----

    /** Locate the `#RLV` root folder directly under `inv.rootId`, or null if absent. */
    fun findSharedRootFolder(inv: InventoryState): InventoryFolder? {
        val rootId = inv.rootId ?: return null
        return inv.children(rootId).firstOrNull {
            it.name.equals(SHARED_ROOT_NAME, ignoreCase = true)
        }
    }

    /**
     * Resolve `#RLV/<subPath>` inside [inv].
     * Strictly ignores any folder segment starting with `.` (dot-folders), matching Firestorm RLVa.
     */
    fun resolveSharedFolder(inv: InventoryState, subPath: String): InventoryFolder? {
        val rlvRoot = findSharedRootFolder(inv) ?: return null
        val segments = subPath.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return rlvRoot
        var current = rlvRoot
        for (seg in segments) {
            if (seg.startsWith(".")) return null
            val next = inv.children(current.id).firstOrNull {
                !it.name.startsWith(".") && it.name.equals(seg, ignoreCase = true)
            } ?: return null
            current = next
        }
        return current
    }

    /**
     * Resolve the relative path under `#RLV` for [folderId], or `null` if [folderId] is outside
     * `#RLV`, resides inside any dot-folder (segment starting with `.`), or encounters a cycle.
     * Returns `""` when [folderId] is the `#RLV` root folder itself.
     */
    fun resolveSharedFolderPathForFolder(inv: InventoryState, folderId: UUID): String? {
        val rlvRoot = findSharedRootFolder(inv) ?: return null
        if (folderId == rlvRoot.id) return ""
        val segments = ArrayList<String>()
        val visited = HashSet<UUID>()
        var currentId: UUID? = folderId
        while (currentId != null) {
            if (currentId == rlvRoot.id) {
                segments.reverse()
                return segments.joinToString("/")
            }
            if (!visited.add(currentId)) return null
            val folder = inv.folders[currentId] ?: return null
            val name = folder.name.trim()
            if (name.isEmpty() || name.startsWith(".")) return null
            segments += name
            currentId = folder.parentId
        }
        return null
    }

    /**
     * Resolve the relative path under `#RLV` for inventory [itemId], or `null` if neither the item
     * nor its link target resides inside a visible (non-dot) `#RLV` folder.
     */
    fun resolveSharedFolderPathForItem(inv: InventoryState, itemId: UUID): String? {
        val item = inv.findItem(itemId) ?: return null
        resolveSharedFolderPathForFolder(inv, item.parentId)?.let { return it }
        val targetId = inv.linkTargetId(item)
        if (targetId != item.id) {
            val targetItem = inv.findItem(targetId) ?: return null
            return resolveSharedFolderPathForFolder(inv, targetItem.parentId)
        }
        return null
    }

    /** Visible (non-dot) direct child folders of [folderId], sorted alphabetically. */
    fun visibleSharedSubfolders(inv: InventoryState, folderId: UUID): List<InventoryFolder> = inv.children(folderId).filter { it.name.isNotBlank() && !it.name.startsWith(".") }

    /**
     * Format `#RLV` reply for `@getinv` or `@getinvworn` against [inv] and [wornItemIds].
     * For `@getinvworn`, emits `|<self_digits>,<child>|<child_digits>,...` where each 2-digit mask is:
     * - first digit: direct wearable/attachable items (`0`=none, `1`=none worn, `2`=some worn, `3`=all worn)
     * - second digit: descendant visible subfolder items (`0`=none, `1`=none worn, `2`=some worn, `3`=all worn)
     */
    fun querySharedFolderReply(
        inv: InventoryState,
        subPath: String,
        includeWornState: Boolean,
        wornItemIds: Set<UUID>,
    ): String {
        val target = resolveSharedFolder(inv, subPath) ?: return ""
        val children = visibleSharedSubfolders(inv, target.id)
        if (!includeWornState) {
            return children.joinToString(",") { it.name }
        }
        val selfMask = computeFolderWornMask(inv, target.id, wornItemIds)
        val childMasks = children.associate { it.name to computeFolderWornMask(inv, it.id, wornItemIds) }
        return formatSharedFolderReply(
            subFolderNames = children.map { it.name },
            includeWornState = true,
            selfWornMask = selfMask,
            childWornMasks = childMasks,
        )
    }

    /** Compute the 2-digit RLVa `@getinvworn` worn-state mask (`00`..`33`) for [folderId]. */
    fun computeFolderWornMask(
        inv: InventoryState,
        folderId: UUID,
        wornItemIds: Set<UUID>,
    ): String {
        val directItems = wearableOrAttachableItems(inv, folderId)
        val directDigit = wornStateDigit(inv, directItems, wornItemIds)
        val descendantItems = collectDescendantWearableItems(inv, folderId)
        val descendantDigit = wornStateDigit(inv, descendantItems, wornItemIds)
        return "$directDigit$descendantDigit"
    }

    /**
     * Resolve `@findfolder:<criteria>=<channel>` where [criteria] is `&&`-separated keywords.
     * Excludes dot-folders and all folders beneath dot-folders. Returns relative path under `#RLV` or `""`.
     */
    fun findSharedFolderPath(inv: InventoryState, criteria: String): String = findSharedFolderPaths(inv, criteria).firstOrNull().orEmpty()

    /**
     * Resolve `@findfolders:<criteria>=<channel>` where [criteria] is `&&`-separated keywords.
     * Excludes dot-folders and all folders beneath dot-folders. Returns all matching relative paths under `#RLV`.
     */
    fun findSharedFolderPaths(inv: InventoryState, criteria: String): List<String> {
        val rlvRoot = findSharedRootFolder(inv) ?: return emptyList()
        val keywords = criteria.split("&&").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (keywords.isEmpty()) return emptyList()

        val matches = ArrayList<String>()
        val queue = ArrayDeque<Pair<InventoryFolder, String>>()
        for (child in visibleSharedSubfolders(inv, rlvRoot.id)) {
            queue.addLast(child to child.name)
        }
        val visited = HashSet<UUID>()
        while (queue.isNotEmpty()) {
            val (folder, relPath) = queue.removeFirst()
            if (!visited.add(folder.id)) continue
            val lowerPath = relPath.lowercase()
            if (keywords.all { lowerPath.contains(it) }) {
                matches += relPath
            }
            for (child in visibleSharedSubfolders(inv, folder.id)) {
                queue.addLast(child to "$relPath/${child.name}")
            }
        }
        return matches
    }

    /**
     * Find all visible (non-dot) `#RLV` relative folder paths containing any item or link
     * whose ID or link target matches [itemIds].
     */
    fun findSharedFolderPathsForItemIds(inv: InventoryState, itemIds: Set<UUID>): List<String> {
        if (itemIds.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        for (id in itemIds) {
            resolveSharedFolderPathForItem(inv, id)?.let { val _ = out.add(it) }
        }
        val rlvRoot = findSharedRootFolder(inv) ?: return out.toList()
        val queue = ArrayDeque<Pair<InventoryFolder, String>>()
        queue.addLast(rlvRoot to "")
        val visited = HashSet<UUID>()
        while (queue.isNotEmpty()) {
            val (folder, relPath) = queue.removeFirst()
            if (!visited.add(folder.id)) continue
            val folderItems = inv.items[folder.id].orEmpty()
            if (folderItems.any { it.id in itemIds || inv.linkTargetId(it) in itemIds }) {
                val _ = out.add(relPath)
            }
            for (child in visibleSharedSubfolders(inv, folder.id)) {
                val nextPath = if (relPath.isEmpty()) child.name else "$relPath/${child.name}"
                queue.addLast(child to nextPath)
            }
        }
        return out.toList()
    }

    /**
     * Collect wearable/attachable items from `#RLV/<subPath>` (and visible non-dot descendants when [recursive] is true),
     * paired with their relative `#RLV` folder path so per-folder lock rules can be evaluated.
     * When [skipNostripDescendants] is true, `+`-prefixed descendant folders are preserved during recursive detach.
     */
    fun collectSharedFolderItems(
        inv: InventoryState,
        subPath: String,
        recursive: Boolean,
        skipNostripDescendants: Boolean = false,
    ): List<Pair<String, InventoryItem>> {
        val target = resolveSharedFolder(inv, subPath) ?: return emptyList()
        val basePath = normalizeOption(subPath)
        val out = ArrayList<Pair<String, InventoryItem>>()
        val visited = HashSet<UUID>()
        val queue = ArrayDeque<Pair<InventoryFolder, String>>()
        queue.addLast(target to basePath)
        while (queue.isNotEmpty()) {
            val (folder, relPath) = queue.removeFirst()
            if (!visited.add(folder.id)) continue
            for (item in wearableOrAttachableItems(inv, folder.id)) {
                out += relPath to item
            }
            if (recursive) {
                for (child in visibleSharedSubfolders(inv, folder.id)) {
                    if (skipNostripDescendants && child.name.trimStart().startsWith("+")) continue
                    val nextPath = if (relPath.isEmpty()) child.name.lowercase() else "$relPath/${child.name.lowercase()}"
                    queue.addLast(child to nextPath)
                }
            }
        }
        return out
    }

    private fun wearableOrAttachableItems(inv: InventoryState, folderId: UUID): List<InventoryItem> = inv.items[folderId].orEmpty().filter { item ->
        val eff = inv.effectiveAssetType(item)
        eff == 5 || eff == 13 || eff == 6 || eff == 49
    }

    private fun collectDescendantWearableItems(inv: InventoryState, folderId: UUID): List<InventoryItem> {
        val out = ArrayList<InventoryItem>()
        val visited = HashSet<UUID>()
        val queue = ArrayDeque<InventoryFolder>()
        for (child in visibleSharedSubfolders(inv, folderId)) {
            queue.addLast(child)
        }
        while (queue.isNotEmpty()) {
            val folder = queue.removeFirst()
            if (!visited.add(folder.id)) continue
            out += wearableOrAttachableItems(inv, folder.id)
            for (child in visibleSharedSubfolders(inv, folder.id)) {
                queue.addLast(child)
            }
        }
        return out
    }

    private fun wornStateDigit(
        inv: InventoryState,
        items: List<InventoryItem>,
        wornItemIds: Set<UUID>,
    ): Int {
        if (items.isEmpty()) return 0
        var wornCount = 0
        for (item in items) {
            val targetId = inv.linkTargetId(item)
            if (item.id in wornItemIds || targetId in wornItemIds) {
                wornCount++
            }
        }
        return when {
            wornCount == 0 -> 1
            wornCount == items.size -> 3
            else -> 2
        }
    }

    /** Format `#RLV` folder responses for `@getinv` and `@getinvworn`. */
    fun formatSharedFolderReply(
        subFolderNames: List<String>,
        includeWornState: Boolean,
        selfWornMask: String = "00",
        childWornMasks: Map<String, String> = emptyMap(),
    ): String {
        val clean = subFolderNames.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith(".") }.sorted()
        return if (!includeWornState) {
            clean.joinToString(",")
        } else {
            (listOf("|$selfWornMask") + clean.map { "$it|${childWornMasks[it] ?: "00"}" }).joinToString(",")
        }
    }

    /** Snapshot of all active restrictions and exceptions for the Settings / HUD RLVa audit sheet. */
    fun activeRestrictions(): List<RlvaRestriction> {
        if (!enabled) return emptyList()
        return store.activeEntries(objectNames, objectOwners, NULL_UUID)
    }

    val activeCount: Int get() = if (!enabled) 0 else store.totalEntryCount

    companion object {
        val NULL_UUID: UUID = UUID(0L, 0L)
        const val MAX_AUDIT_LOG_ENTRIES = 100
        const val SHARED_ROOT_NAME = "#RLV"
        const val RLV_VERSION_STRING = "RestrainedLove viewer v2.9.28 (Linkpoint RLVa 2.4.2)"
        const val RLVA_VERSION_NEW_STRING = "RestrainedLove viewer v2.9.28 (Linkpoint RLVa 2.4.2.0)"
        const val RLVA_VERSION_NUM = "2092800"
        const val MAX_ATTACHMENT_POINT_ID = 55

        /** Classify an RLVa behaviour token into its [RlvaCommandCategory]. */
        fun classifyCommand(behaviour: String): RlvaCommandCategory = classifyRlvaCommandBehaviour(behaviour)

        /**
         * True if a command token is always allowed regardless of category policy:
         * - `@clear` (releases locks)
         * - `@version`, `@versionnew`, `@versionnum`, `@getstatus`, `@getstatusall` (only for authorized owners)
         * - `=y` / `=rem` (releases an active restriction so disabling a category cannot trap locks)
         */
        internal fun isPolicyExemptCommand(
            behaviour: String,
            param: String,
            ownerAuthorized: Boolean = true,
        ): Boolean {
            val b = behaviour.trim().lowercase()
            if (b == "clear") {
                return true
            }
            if (b == "version" || b == "versionnew" || b == "versionnum" || b == "getstatus" || b == "getstatusall") {
                return ownerAuthorized
            }
            val p = param.trim().lowercase()
            return p == "y" || p == "rem"
        }

        /** Parse an RLVa `(attachpt)` folder-name suffix into its numeric attachment point ID, or null. */
        fun parseAttachPointFromFolderPath(folderPath: String): Int? = parseAttachPointSuffixFromFolderPath(folderPath)

        private val SPHERE_PARAM_BEHAVIOURS = setOf(
            "setsphere_distmin",
            "setsphere_distmax",
            "setsphere_valuemin",
            "setsphere_valuemax",
            "setsphere_tint",
            "setsphere_mode",
            "camdrawmin",
            "camdrawmax",
            "camdrawalphamin",
            "camdrawalphamax",
            "camdrawcolor",
        )

        /**
         * Canonical RLVa `@getoutfit` wearable order (RLV 2.9.28 / RLVa 2.4.2):
         * 9 alphabetical clothing layers, 4 mandatory body parts, and 4 BoM / physics layers.
         */
        val RLVA_OUTFIT_ORDER: List<WearableType> = listOf(
            WearableType.GLOVES,
            WearableType.JACKET,
            WearableType.PANTS,
            WearableType.SHIRT,
            WearableType.SHOES,
            WearableType.SKIRT,
            WearableType.SOCKS,
            WearableType.UNDERPANTS,
            WearableType.UNDERSHIRT,
            WearableType.SKIN,
            WearableType.EYES,
            WearableType.HAIR,
            WearableType.SHAPE,
            WearableType.ALPHA,
            WearableType.TATTOO,
            WearableType.PHYSICS,
            WearableType.UNIVERSAL,
        )

        /**
         * Format an RLVa `@getattach[:<point>]` reply from the set of occupied attachment point IDs (`1..55`).
         * When [pointName] is empty, returns a 56-character binary mask across point IDs `0..55` (index 0 is always `'0'`).
         * When [pointName] is non-empty, returns `"1"` if the named point is occupied or `"0"` otherwise.
         */
        fun formatGetAttachReply(
            wornPointIds: Set<Int>,
            pointName: String = "",
        ): String {
            if (pointName.isNotEmpty()) {
                val pt = WornAttachmentTracker.pointIdForName(pointName) ?: return "0"
                return if (pt in wornPointIds) "1" else "0"
            }
            val sb = StringBuilder(MAX_ATTACHMENT_POINT_ID + 1)
            for (pt in 0..MAX_ATTACHMENT_POINT_ID) {
                sb.append(if (pt > 0 && pt in wornPointIds) '1' else '0')
            }
            return sb.toString()
        }

        /**
         * Format an RLVa `@getoutfit[:<layer>]` reply from the set of currently worn [WearableType] slots.
         * When [layerName] is empty, returns a binary mask in [RLVA_OUTFIT_ORDER].
         * When [layerName] is non-empty, returns `"1"` if that layer is worn or `"0"` otherwise.
         */
        fun formatGetOutfitReply(
            wornTypes: Set<WearableType>,
            layerName: String = "",
        ): String {
            if (layerName.isNotEmpty()) {
                val target = WearableType.entries.firstOrNull { it.rlvaName == layerName.trim().lowercase() } ?: return "0"
                return if (target in wornTypes) "1" else "0"
            }
            val sb = StringBuilder(RLVA_OUTFIT_ORDER.size)
            for (type in RLVA_OUTFIT_ORDER) {
                sb.append(if (type in wornTypes) '1' else '0')
            }
            return sb.toString()
        }

        /** Wrap an angle in radians into `[-PI, PI]`. */
        internal fun wrapAngle(angle: Float): Float {
            val twoPi = (2.0 * PI).toFloat()
            var wrapped = angle % twoPi
            if (wrapped > PI) {
                wrapped -= twoPi
            } else if (wrapped < -PI) {
                wrapped += twoPi
            }
            return wrapped
        }
    }
}
