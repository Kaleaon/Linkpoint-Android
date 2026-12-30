package app.linkpoint.core.tools

import app.linkpoint.core.WornAttachmentTracker
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.RlvSharedFolderIndex
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.isHiddenRlvFolderName
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI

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
    private data class ResolvedThisLockKey(
        val objectId: UUID,
        val behaviour: String,
        val option: String,
    )

    private data class FilteredClearRecord(
        val commandSeq: Long,
        val filter: String,
    )

    /** Thread-safe storage separating active restrictions from per-option exceptions. */
    private val store = RlvaRestrictionStore()
    private val thisLockStateLock = Any()
    private var globalClearEpoch: Long = 0L
    private var nextCommandSeq: Long = 0L
    private val objectClearEpochs = HashMap<UUID, Long>()
    private val pendingThisLockObjects = HashSet<UUID>()
    private val filteredClearsByObject = HashMap<UUID, ArrayDeque<FilteredClearRecord>>()
    private val filteredClearFloorSeqByObject = HashMap<UUID, Long>()
    private val resolvedThisFolderLocks = ConcurrentHashMap<ResolvedThisLockKey, MutableSet<String>>()
    private val notifyStore = RlvaNotifyStore()
    private val objectNames = ConcurrentHashMap<UUID, String>()
    private val objectOwners = ConcurrentHashMap<UUID, UUID>()
    private val sphereParamsByObject = ConcurrentHashMap<UUID, RlvaObjectSphereState>()
    private val debugSettingsByObject = ConcurrentHashMap<UUID, MutableSet<String>>()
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
                        synchronized(thisLockStateLock) {
                            val _ = notifyStore.clearObject(objectId)
                            store.clearObject(objectId)
                            clearResolvedThisLocksForObject(objectId)
                            bumpObjectClearEpochLocked(objectId)
                            val _ = sphereParamsByObject.remove(objectId)
                        }
                        if (debugSettingsByObject.remove(objectId)?.isNotEmpty() == true) {
                            effects += RlvaEffect.ClearDebugSettings(sourceObjectId = objectId)
                        }
                        emitNotifyEffects(effects, "/clear")
                    } else {
                        synchronized(thisLockStateLock) {
                            notifyStore.clearMatching(objectId, filter)
                            recordFilteredClearLocked(objectId, filter)
                            val removedKeys = store.clearMatchingAndCollect(objectId) { it.contains(filter, ignoreCase = true) }
                            clearResolvedThisLocksMatching(objectId, filter, removedKeys)
                            handleFilteredSphereClear(store, sphereParamsByObject, objectId, removedKeys)
                        }
                        var matchedDebugKey = false
                        val _ = debugSettingsByObject.computeIfPresent(objectId) { _, keys ->
                            if (keys.removeIf { canonicalKey -> matchesDebugSettingFilter(canonicalKey, filter) }) {
                                matchedDebugKey = true
                            }
                            if (keys.isEmpty()) null else keys
                        }
                        if (matchedDebugKey) {
                            effects += RlvaEffect.ClearDebugSettings(sourceObjectId = objectId, filter = filter)
                        }
                        val normFilter = filter.lowercase()
                        if (normFilter != "notify" && !normFilter.startsWith("notify:")) {
                            emitNotifyEffects(effects, "/clear=$normFilter")
                        }
                    }
                }

                "notify" -> {
                    if (!notifyStore.applyCommand(objectId, option, param)) {
                        appendAuditEntry(
                            RlvaAuditEntry(
                                timestampMs = timestampMs,
                                objectId = objectId,
                                objectName = resolvedName,
                                ownerId = resolvedOwner,
                                rawCommand = "@$token",
                                category = category,
                                outcome = RlvaAuditOutcome.UNSUPPORTED,
                            ),
                        )
                        continue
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
                        applyRestriction(effects, objectId, behaviour, option, param)
                    }
                }

                "sitground" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.ForceSitGround(sourceObjectId = objectId)
                    } else {
                        applyRestriction(effects, objectId, behaviour, option, param)
                    }
                }

                "unsit" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.ForceUnsit(sourceObjectId = objectId)
                    } else {
                        applyRestriction(effects, objectId, behaviour, option, param)
                    }
                }

                "getsitid" -> {
                    val ch = param.toIntOrNull()?.takeIf { it > 0 }
                    if (ch == null) {
                        appendAuditEntry(
                            RlvaAuditEntry(
                                timestampMs = timestampMs,
                                objectId = objectId,
                                objectName = resolvedName,
                                ownerId = resolvedOwner,
                                rawCommand = "@$token",
                                category = category,
                                outcome = RlvaAuditOutcome.UNSUPPORTED,
                            ),
                        )
                        continue
                    }
                    effects += RlvaEffect.QuerySitId(channel = ch)
                }

                "getgroup" -> {
                    val ch = param.toIntOrNull()?.takeIf { it > 0 }
                    if (ch == null) {
                        appendAuditEntry(
                            RlvaAuditEntry(
                                timestampMs = timestampMs,
                                objectId = objectId,
                                objectName = resolvedName,
                                ownerId = resolvedOwner,
                                rawCommand = "@$token",
                                category = category,
                                outcome = RlvaAuditOutcome.UNSUPPORTED,
                            ),
                        )
                        continue
                    }
                    effects += RlvaEffect.QueryActiveGroup(channel = ch)
                }

                "setgroup" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        val parsed = parseSetGroupOption(option)
                        if (parsed == null) {
                            appendAuditEntry(
                                RlvaAuditEntry(
                                    timestampMs = timestampMs,
                                    objectId = objectId,
                                    objectName = resolvedName,
                                    ownerId = resolvedOwner,
                                    rawCommand = "@$token",
                                    category = category,
                                    outcome = RlvaAuditOutcome.UNSUPPORTED,
                                ),
                            )
                            continue
                        }
                        val (groupSpec, roleTitle) = parsed
                        effects += RlvaEffect.ForceSetGroup(
                            groupSpecifier = groupSpec,
                            roleTitle = roleTitle,
                            sourceObjectId = objectId,
                        )
                    } else if (param.lowercase().let { it == "n" || it == "y" || it == "add" || it == "rem" }) {
                        applyRestriction(effects, objectId, behaviour, option, param)
                    } else {
                        appendAuditEntry(
                            RlvaAuditEntry(
                                timestampMs = timestampMs,
                                objectId = objectId,
                                objectName = resolvedName,
                                ownerId = resolvedOwner,
                                rawCommand = "@$token",
                                category = category,
                                outcome = RlvaAuditOutcome.UNSUPPORTED,
                            ),
                        )
                        continue
                    }
                }

                "tpto" -> {
                    val tpEffect = parseForceTeleportEffect(objectId, option, param)
                    if (tpEffect != null) {
                        effects += tpEffect
                    } else {
                        appendAuditEntry(
                            RlvaAuditEntry(
                                timestampMs = timestampMs,
                                objectId = objectId,
                                objectName = resolvedName,
                                ownerId = resolvedOwner,
                                rawCommand = "@$token",
                                category = category,
                                outcome = RlvaAuditOutcome.UNSUPPORTED,
                            ),
                        )
                        continue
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
                    emitThisFolderLockEffect(effects, objectId, behaviour, "attach", option, param)
                }

                "attachoverthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = false, replaceExisting = false)
                } else {
                    emitThisFolderLockEffect(effects, objectId, behaviour, "attachover", option, param)
                }

                "attachallthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = true, replaceExisting = true)
                } else {
                    emitThisFolderLockEffect(effects, objectId, behaviour, "attachall", option, param)
                }

                "attachalloverthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.AttachThisSharedFolder(objectId, option, recursive = true, replaceExisting = false)
                } else {
                    emitThisFolderLockEffect(effects, objectId, behaviour, "attachallover", option, param)
                }

                "detachthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.DetachThisSharedFolder(objectId, option, recursive = false)
                } else {
                    emitThisFolderLockEffect(effects, objectId, behaviour, "detach", option, param)
                }

                "detachallthis" -> if (param.equals("force", ignoreCase = true)) {
                    effects += RlvaEffect.DetachThisSharedFolder(objectId, option, recursive = true)
                } else {
                    emitThisFolderLockEffect(effects, objectId, behaviour, "detachall", option, param)
                }

                "attach" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = false, replaceExisting = true)
                    } else {
                        applyRestriction(effects, objectId, behaviour, option, param)
                    }
                }

                "attachover" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = false, replaceExisting = false)
                    } else {
                        applyRestriction(effects, objectId, behaviour, option, param)
                    }
                }

                "attachall" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = true, replaceExisting = true)
                    } else {
                        applyRestriction(effects, objectId, behaviour, option, param)
                    }
                }

                "attachallover" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.AttachSharedFolder(subPath = option, recursive = true, replaceExisting = false)
                    } else {
                        applyRestriction(effects, objectId, behaviour, option, param)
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
                        applyRestriction(effects, objectId, behaviour, option, param)
                    }
                }

                "detachall" -> {
                    if (param.equals("force", ignoreCase = true)) {
                        effects += RlvaEffect.DetachSharedFolder(subPath = option, recursive = true)
                    } else {
                        applyRestriction(effects, objectId, behaviour, option, param)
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
                        applyRestriction(effects, objectId, behaviour, option, param)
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
                        applyRestriction(effects, objectId, behaviour, option, param)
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
                    handleSetSphereCommand(effects, objectId, option, param)
                }

                "setsphere_distmin",
                "setsphere_distmax",
                "setsphere_valuemin",
                "setsphere_valuemax",
                "setsphere_tint",
                "setsphere_mode",
                "setsphere_origin",
                "camdrawmin",
                "camdrawmax",
                "camdrawalphamin",
                "camdrawalphamax",
                "camdrawcolor",
                -> {
                    handleSetSphereParam(effects, objectId, behaviour, option, param)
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
                            val _ = debugSettingsByObject.compute(objectId) { _, existing ->
                                val keys = existing ?: ConcurrentHashMap.newKeySet()
                                val _ = keys.add(canonicalKey)
                                keys
                            }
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
                    } else if (behaviour in SUPPORTED_RESTRICTION_BEHAVIOURS &&
                        param.lowercase().let { it == "n" || it == "y" || it == "add" || it == "rem" }
                    ) {
                        applyRestriction(effects, objectId, behaviour, option, param)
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

    private fun handleSetSphereCommand(
        effects: MutableList<RlvaEffect>,
        objectId: UUID,
        option: String,
        param: String,
    ) {
        applySetSphereCommand(store, sphereParamsByObject, objectId, option, param)
        emitNotifyForMutationParam(effects, "setsphere", option, param)
    }

    private fun handleSetSphereParam(
        effects: MutableList<RlvaEffect>,
        objectId: UUID,
        behaviour: String,
        option: String,
        param: String,
    ) {
        applySetSphereParam(store, sphereParamsByObject, objectId, behaviour, option, param)
        emitNotifyForMutationParam(effects, behaviour, option, param)
    }

    private fun emitNotifyForMutationParam(
        effects: MutableList<RlvaEffect>,
        behaviour: String,
        option: String,
        param: String,
    ) {
        val normParam = param.lowercase()
        if (normParam == "n" || normParam == "add" || normParam == "y" || normParam == "rem") {
            val normOption = normalizeOption(option)
            val msg = if (normOption.isEmpty()) "/$behaviour=$normParam" else "/$behaviour:$normOption=$normParam"
            emitNotifyEffects(effects, msg)
        }
    }

    private fun bumpObjectClearEpochLocked(objectId: UUID) {
        val next = (objectClearEpochs[objectId] ?: 0L) + 1L
        objectClearEpochs[objectId] = next
        val _ = pendingThisLockObjects.remove(objectId)
        val _ = filteredClearsByObject.remove(objectId)
        val _ = filteredClearFloorSeqByObject.remove(objectId)
    }

    private fun recordFilteredClearLocked(objectId: UUID, filter: String) {
        val seq = ++nextCommandSeq
        val history = filteredClearsByObject.getOrPut(objectId) { ArrayDeque() }
        if (history.size >= MAX_FILTERED_CLEARS_PER_OBJECT) {
            val evicted = history.removeFirst()
            val prevFloor = filteredClearFloorSeqByObject[objectId] ?: 0L
            if (evicted.commandSeq > prevFloor) {
                filteredClearFloorSeqByObject[objectId] = evicted.commandSeq
            }
        }
        history.addLast(FilteredClearRecord(commandSeq = seq, filter = filter))
    }

    private fun emitThisFolderLockEffect(
        effects: MutableList<RlvaEffect>,
        objectId: UUID,
        behaviour: String,
        canonicalBehaviour: String,
        option: String,
        param: String,
    ) {
        val normParam = param.trim().lowercase()
        if (normParam == "n" || normParam == "add" || normParam == "y" || normParam == "rem") {
            val effect = synchronized(thisLockStateLock) {
                val gEpoch = globalClearEpoch
                val oEpoch = objectClearEpochs.getOrPut(objectId) { 0L }
                val seq = ++nextCommandSeq
                val _ = pendingThisLockObjects.add(objectId)
                RlvaEffect.SharedFolderThisLock(
                    sourceObjectId = objectId,
                    behaviour = behaviour,
                    canonicalBehaviour = canonicalBehaviour,
                    option = option,
                    param = normParam,
                    globalEpoch = gEpoch,
                    objectEpoch = oEpoch,
                    commandSeq = seq,
                )
            }
            effects += effect
        }
    }

    /**
     * Register or release canonical `#RLV` folder locks (`attach`, `attachover`, `attachall`,
     * `attachallover`, `detach`, `detachall`) resolved from a non-force `@*this` command owned by
     * [objectId], recording the `(objectId, sourceBehaviour, sourceOption)` mapping so `=y`, `=rem`,
     * and `@clear` release those resolved locks accurately.
     *
     * When [globalEpoch], [objectEpoch], or [commandSeq] are supplied, validates them atomically
     * against synchronous clear/release epochs and filtered clear history to reject stale writes.
     *
     * @return `true` if restriction state changed.
     */
    fun applyResolvedThisFolderLock(
        objectId: UUID,
        sourceBehaviour: String,
        sourceOption: String,
        canonicalBehaviour: String,
        resolvedPaths: Collection<String>,
        param: String,
        globalEpoch: Long? = null,
        objectEpoch: Long? = null,
        commandSeq: Long? = null,
    ): Boolean {
        val normParam = param.trim().lowercase()
        val normSourceBehaviour = sourceBehaviour.trim().lowercase()
        val normSourceOption = normalizeOption(sourceOption)
        val normCanonical = canonicalBehaviour.trim().lowercase()
        val key = ResolvedThisLockKey(objectId, normSourceBehaviour, normSourceOption)
        val normalizedPaths = resolvedPaths
            .map { normalizeOption(it) }
            .filter { it.isNotEmpty() }
            .distinct()

        return synchronized(thisLockStateLock) {
            if (globalEpoch != null && globalEpoch != globalClearEpoch) return@synchronized false
            if (objectEpoch != null && objectEpoch != (objectClearEpochs[objectId] ?: 0L)) return@synchronized false

            when (normParam) {
                "n", "add" -> {
                    if (!enabled || normalizedPaths.isEmpty()) return@synchronized false
                    val eligiblePaths = if (commandSeq != null) {
                        val floorSeq = filteredClearFloorSeqByObject[objectId] ?: 0L
                        if (commandSeq <= floorSeq) return@synchronized false
                        val laterClears = filteredClearsByObject[objectId]
                            ?.filter { it.commandSeq > commandSeq }
                            .orEmpty()
                        if (laterClears.isNotEmpty()) {
                            val sourceSpec = if (normSourceOption.isEmpty()) {
                                normSourceBehaviour
                            } else {
                                "$normSourceBehaviour:$normSourceOption"
                            }
                            if (laterClears.any { sourceSpec.contains(it.filter, ignoreCase = true) }) {
                                return@synchronized false
                            }
                            normalizedPaths.filter { path ->
                                val canonicalKey = "$normCanonical:$path"
                                laterClears.none { canonicalKey.contains(it.filter, ignoreCase = true) }
                            }
                        } else {
                            normalizedPaths
                        }
                    } else {
                        normalizedPaths
                    }
                    if (eligiblePaths.isEmpty()) return@synchronized false
                    var changed = false
                    val _ = resolvedThisFolderLocks.compute(key) { _, existing ->
                        val set = existing ?: ConcurrentHashMap.newKeySet()
                        for (path in eligiblePaths) {
                            if (store.applyAndReportChange(objectId, normCanonical, path, "n")) {
                                changed = true
                            }
                            val _ = set.add("$normCanonical:$path")
                        }
                        set
                    }
                    changed
                }

                "y", "rem" -> {
                    var changed = false
                    val recorded = resolvedThisFolderLocks.remove(key).orEmpty()
                    for (canonicalKey in recorded) {
                        val sepIdx = canonicalKey.indexOf(':')
                        if (sepIdx > 0) {
                            val beh = canonicalKey.substring(0, sepIdx)
                            val opt = canonicalKey.substring(sepIdx + 1)
                            if (store.applyAndReportChange(objectId, beh, opt, "y")) {
                                changed = true
                            }
                        }
                    }
                    for (path in normalizedPaths) {
                        if (store.applyAndReportChange(objectId, normCanonical, path, "y")) {
                            changed = true
                        }
                    }
                    changed
                }

                else -> false
            }
        }
    }

    private fun clearResolvedThisLocksForObject(objectId: UUID) {
        val _ = resolvedThisFolderLocks.keys.removeIf { it.objectId == objectId }
    }

    private fun clearResolvedThisLocksMatching(
        objectId: UUID,
        filter: String,
        alreadyRemovedCanonicalKeys: List<String>,
    ) {
        val removedSet = if (alreadyRemovedCanonicalKeys.isEmpty()) emptySet() else alreadyRemovedCanonicalKeys.toSet()
        val keysToClearFromStore = HashSet<String>()
        val iter = resolvedThisFolderLocks.entries.iterator()
        while (iter.hasNext()) {
            val (lockKey, canonicalKeys) = iter.next()
            if (lockKey.objectId != objectId) continue
            val sourceSpec = if (lockKey.option.isEmpty()) lockKey.behaviour else "${lockKey.behaviour}:${lockKey.option}"
            if (sourceSpec.contains(filter, ignoreCase = true)) {
                val _ = keysToClearFromStore.addAll(canonicalKeys)
                iter.remove()
            } else if (removedSet.isNotEmpty()) {
                val _ = canonicalKeys.removeAll(removedSet)
                if (canonicalKeys.isEmpty()) {
                    iter.remove()
                }
            }
        }
        if (keysToClearFromStore.isNotEmpty()) {
            store.clearRestrictionsMatching(objectId) { it in keysToClearFromStore }
        }
    }

    private fun emitNotifyEffects(effects: MutableList<RlvaEffect>, notificationMessage: String) {
        if (!enabled) return
        notifyStore.emitEffects(effects, notificationMessage)
    }

    private fun applyRestriction(
        effects: MutableList<RlvaEffect>,
        objectId: UUID,
        behaviour: String,
        option: String,
        param: String,
    ) {
        val normOption = normalizeOption(option)
        val changed = store.applyAndReportChange(objectId, behaviour, normOption, param)
        if (changed) {
            val normParam = param.lowercase()
            val msg = if (normOption.isEmpty()) "/$behaviour=$normParam" else "/$behaviour:$normOption=$normParam"
            emitNotifyEffects(effects, msg)
        }
    }

    private fun matchesDebugSettingFilter(canonicalKey: String, filter: String): Boolean = "setdebug".contains(filter, ignoreCase = true) ||
        "setdebug_$canonicalKey".contains(filter, ignoreCase = true)

    private fun normalizeOption(option: String): String = option.trim().trim('/').lowercase()

    /** Remove all restrictions, exceptions, and `@notify` subscriptions owned by a detached/deleted object. */
    fun releaseObject(objectId: UUID) {
        val _ = releaseObjectInternal(objectId, collectEffects = false)
    }

    /**
     * Remove all restrictions, exceptions, and `@notify` subscriptions owned by a detached/deleted object,
     * returning any `@notify` `/clear` effects for remaining subscribers when the released object held
     * active restrictions or locks.
     */
    fun releaseObjectWithEffects(objectId: UUID): List<RlvaEffect> = releaseObjectInternal(objectId, collectEffects = true)

    private fun releaseObjectInternal(objectId: UUID, collectEffects: Boolean): List<RlvaEffect> {
        val hadActiveLocks = synchronized(thisLockStateLock) {
            val _ = notifyStore.clearObject(objectId)
            val removedFromStore = store.clearObjectAndReport(objectId)
            val removedThisLocks = resolvedThisFolderLocks.keys.removeIf { it.objectId == objectId }
            bumpObjectClearEpochLocked(objectId)
            val _ = objectNames.remove(objectId)
            val _ = objectOwners.remove(objectId)
            val removedSphere = sphereParamsByObject.remove(objectId) != null
            val removedDebug = debugSettingsByObject.remove(objectId)?.isNotEmpty() == true
            removedFromStore || removedThisLocks || removedSphere || removedDebug
        }
        debugSettingBridge?.restoreForObject(objectId)
        if (!collectEffects || !enabled || !hadActiveLocks || notifyStore.isEmpty()) {
            return emptyList()
        }
        val effects = ArrayList<RlvaEffect>()
        emitNotifyEffects(effects, "/clear")
        return effects
    }

    /** Return all object UUIDs currently holding restrictions, exceptions, `@notify` subscriptions, metadata, or vision spheres. */
    fun trackedObjectIds(): Set<UUID> = synchronized(thisLockStateLock) {
        trackedObjectIdsLocked()
    }

    private fun trackedObjectIdsLocked(): Set<UUID> {
        val out = LinkedHashSet<UUID>()
        val _ = out.addAll(store.trackedObjectIds())
        val _ = out.addAll(notifyStore.trackedObjectIds())
        val _ = out.addAll(objectNames.keys)
        val _ = out.addAll(objectOwners.keys)
        val _ = out.addAll(sphereParamsByObject.keys)
        val _ = out.addAll(debugSettingsByObject.keys)
        val _ = out.addAll(pendingThisLockObjects)
        return out
    }

    /**
     * Remove restrictions, exceptions, `@notify` subscriptions, object names, owners, and vision spheres owned by
     * any object in [objectIds], leaving [standOrigin] and all other tracked objects untouched.
     *
     * @return `true` if at least one entry was removed.
     */
    fun releaseObjects(objectIds: Collection<UUID>): Boolean {
        if (objectIds.isEmpty()) return false
        val idSet = objectIds.toSet()
        val removed = synchronized(thisLockStateLock) {
            var anyRemoved = store.clearObjects(idSet)
            if (resolvedThisFolderLocks.keys.removeIf { it.objectId in idSet }) anyRemoved = true
            for (objectId in idSet) {
                if (objectId in pendingThisLockObjects) anyRemoved = true
                bumpObjectClearEpochLocked(objectId)
                if (notifyStore.clearObject(objectId)) anyRemoved = true
                if (objectNames.remove(objectId) != null) anyRemoved = true
                if (objectOwners.remove(objectId) != null) anyRemoved = true
                if (sphereParamsByObject.remove(objectId) != null) anyRemoved = true
                if (debugSettingsByObject.remove(objectId) != null) anyRemoved = true
            }
            anyRemoved
        }
        for (objectId in idSet) {
            debugSettingBridge?.restoreForObject(objectId)
        }
        return removed
    }

    /**
     * Retain restrictions, exceptions, `@notify` subscriptions, object names, and vision spheres only for issuing objects in [keepIds],
     * removing all other tracked objects while leaving [standOrigin] untouched.
     *
     * @return `true` if at least one entry was removed.
     */
    fun retainObjects(keepIds: Set<UUID>): Boolean {
        val dropped: List<UUID>
        val removed = synchronized(thisLockStateLock) {
            dropped = trackedObjectIdsLocked().filter { it !in keepIds }
            val removedFromStore = store.retainObjects(keepIds)
            val removedThisLocks = resolvedThisFolderLocks.keys.removeIf { it.objectId !in keepIds }
            val removedNotify = notifyStore.retainObjects(keepIds)
            val removedObjectNames = objectNames.keys.removeIf { it !in keepIds }
            val removedObjectOwners = objectOwners.keys.removeIf { it !in keepIds }
            val removedSpheres = sphereParamsByObject.keys.removeIf { it !in keepIds }
            val removedDebug = debugSettingsByObject.keys.removeIf { it !in keepIds }
            val removedPending = pendingThisLockObjects.any { it !in keepIds }
            for (id in dropped) {
                bumpObjectClearEpochLocked(id)
            }
            removedFromStore || removedThisLocks || removedNotify || removedObjectNames ||
                removedObjectOwners || removedSpheres || removedDebug || removedPending
        }
        for (id in dropped) {
            debugSettingBridge?.restoreForObject(id)
        }
        return removed
    }

    /** Clear every restriction, exception, and `@notify` subscription (e.g. on logout or when user disables RLVa). */
    fun clearAll() {
        synchronized(thisLockStateLock) {
            globalClearEpoch += 1L
            objectClearEpochs.clear()
            pendingThisLockObjects.clear()
            filteredClearsByObject.clear()
            filteredClearFloorSeqByObject.clear()
            store.clearAll()
            resolvedThisFolderLocks.clear()
            notifyStore.clearAll()
            objectNames.clear()
            objectOwners.clear()
            sphereParamsByObject.clear()
            debugSettingsByObject.clear()
            standOrigin.set(null)
        }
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

    private fun canPerformExceptable(
        behaviour: String,
        targetId: UUID?,
        directionalDenyBehaviour: String? = null,
        compositeRestrictBehaviours: List<String> = emptyList(),
        additionalExceptionBehaviours: List<String> = emptyList(),
    ): Boolean {
        if (!enabled) return true
        val targets = targetId?.let { listOf(it.toString()) } ?: emptyList()
        return store.canPerformExceptable(
            behaviour = behaviour,
            targetKeys = targets,
            directionalDenyBehaviour = directionalDenyBehaviour,
            compositeRestrictBehaviours = compositeRestrictBehaviours,
            additionalExceptionBehaviours = additionalExceptionBehaviours,
        )
    }

    // ---- High-level enforcement gates ----

    /** True if manual sitting is permitted (`@sit=n` and `@interact=n` inactive). */
    fun canSit(): Boolean {
        if (!enabled) return true
        return canInteract() && !isRestricted("sit")
    }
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

    /** True if incoming teleport lures from [senderId] should be auto-accepted via `@accepttp` / `@accepttp_sec`. */
    fun shouldAutoAcceptTeleportLure(senderId: UUID): Boolean = enabled && store.shouldAutoAccept("accepttp", "tplure", senderId.toString())

    fun canAcceptTeleportLure(senderId: UUID? = null): Boolean = canPerformExceptable("tplure", senderId) ||
        (senderId != null && shouldAutoAcceptTeleportLure(senderId))

    /** True if incoming teleport requests from [senderId] should be auto-accepted via `@accepttprequest` / `@accepttprequest_sec`. */
    fun shouldAutoAcceptTeleportRequest(senderId: UUID): Boolean = enabled && store.shouldAutoAccept("accepttprequest", "tprequest", senderId.toString())

    fun canAcceptTeleportRequest(senderId: UUID? = null): Boolean = canPerformExceptable("tprequest", senderId) ||
        (senderId != null && shouldAutoAcceptTeleportRequest(senderId))

    fun canSendChat(channel: Int = 0): Boolean = if (channel == 0) !isRestricted("sendchat") else canSendChannel(channel)
    fun canSendChannel(channel: Int): Boolean = !enabled || channel == 0 || store.canSendChannel(channel)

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

    fun canReceiveChat(senderId: UUID? = null): Boolean = canPerformExceptable("recvchat", senderId, directionalDenyBehaviour = "recvchatfrom")
    fun canReceiveEmote(senderId: UUID? = null): Boolean = canPerformExceptable("recvemote", senderId, directionalDenyBehaviour = "recvemotefrom")
    fun canSendIm(targetId: UUID? = null): Boolean = canPerformExceptable("sendim", targetId, directionalDenyBehaviour = "sendimto")
    fun canReceiveIm(senderId: UUID? = null): Boolean = canPerformExceptable("recvim", senderId, directionalDenyBehaviour = "recvimfrom")
    fun canStartIm(targetId: UUID? = null): Boolean = canPerformExceptable("startim", targetId, directionalDenyBehaviour = "startimto")
    fun canFly(): Boolean = !isRestricted("fly")
    fun canOpenInventory(): Boolean = !isRestricted("showinv")
    fun canViewTexture(): Boolean = !isRestricted("viewtexture")
    fun canOpenWorldMap(): Boolean = !isRestricted("showworldmap")
    fun canShowMinimap(): Boolean = !isRestricted("showminimap")
    fun canShowNames(): Boolean = !isRestricted("shownames")
    fun canShowNametags(): Boolean = !isRestricted("shownames") && !isRestricted("shownametags")
    fun canShowLocation(): Boolean = !isRestricted("showloc")
    fun canShowNearby(): Boolean = !isRestricted("shownearby")
    fun canSetGroup(): Boolean = !isRestricted("setgroup")

    /**
     * True if a `@setgroup:...=force` command issued by [issuerObjectId] is allowed under active
     * `@setgroup=n` locks (returns true when RLVa is disabled or when no object other than
     * [issuerObjectId] holds `"setgroup"`).
     */
    fun canForceSetGroupBy(issuerObjectId: UUID?): Boolean {
        if (!enabled) return true
        return store.objectIdsHoldingRestrictionKey("setgroup").none { it != issuerObjectId }
    }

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

    /**
     * True if `llSetText` hovertext for [objectId] may be displayed.
     * Checks the global world or HUD gate first, then rejects per-object
     * `@showhovertext:<uuid>=n` locks.
     */
    fun canShowHoverTextForObject(objectId: UUID?, isHud: Boolean = false): Boolean {
        if (!enabled || store.isRestrictionsEmpty()) return true
        val globalAllowed = if (isHud) canShowHoverTextHud() else canShowHoverTextWorld()
        if (!globalAllowed) return false
        if (objectId == null) return true
        return !isRestricted("showhovertext", objectId.toString())
    }
    fun canSetEnvironment(): Boolean = !isRestricted("setenv")
    fun canUnlockCamera(): Boolean = !isRestricted("camunlock") && !isRestricted("setcam_unlock") && !isRestricted("setcam")
    fun isSetCamRestricted(): Boolean = isRestricted("setcam")

    /** True if rezzing or dropping objects is permitted (`@rez=n` and `@interact=n` inactive). */
    fun canRez(): Boolean {
        if (!enabled) return true
        return canInteract() && !isRestricted("rez")
    }
    fun canShare(recipientId: UUID? = null): Boolean = canPerformExceptable("share", recipientId)
    fun canViewNote(): Boolean = !isRestricted("viewnote")
    fun canViewScript(): Boolean = !isRestricted("viewscript")

    /** True if general world interaction is permitted (`@interact=n` inactive). */
    fun canInteract(): Boolean {
        if (!enabled) return true
        return !isRestricted("interact")
    }

    /** True if paying objects or residents is permitted (`@pay=n` and `@interact=n` inactive). */
    fun canPay(): Boolean {
        if (!enabled) return true
        return canInteract() && !isRestricted("pay")
    }

    /** True if buying in-world objects is permitted (`@buy=n` and `@interact=n` inactive). */
    fun canBuy(): Boolean {
        if (!enabled) return true
        return canInteract() && !isRestricted("buy")
    }

    /**
     * True if inventory sharing is unrestricted (`@share=n` inactive) or if at least one
     * per-resident `@share:<uuid>=add` exception is active so the user can still choose an
     * exempted recipient.
     */
    fun canShareWithAnyResident(): Boolean {
        if (!enabled) return true
        if (canShare(null)) return true
        return store.uuidExceptionTargets("share").any { canShare(it) }
    }

    /**
     * True if worn HUDs may be displayed (`@showhud=n` hides all worn HUDs).
     * Allocation-free fast path for per-frame render checks.
     */
    fun canShowHud(): Boolean {
        if (!enabled || store.isRestrictionsEmpty()) return true
        return !store.hasRestrictionKey("showhud")
    }

    /** Target classification for scoped RLVa touch evaluation (`@touchhud`, `@touchworld`, `@touchattachself`, `@touchattachother`). */
    enum class TouchScope(
        internal val behaviour: String,
        internal val requiresShowHud: Boolean,
        internal val compositeRestrictBehaviours: List<String>,
        internal val additionalExceptionBehaviours: List<String>,
    ) {
        HUD(
            behaviour = "touchhud",
            requiresShowHud = true,
            compositeRestrictBehaviours = listOf("touchall"),
            additionalExceptionBehaviours = emptyList(),
        ),
        WORLD(
            behaviour = "touchworld",
            requiresShowHud = false,
            compositeRestrictBehaviours = listOf("touchall"),
            additionalExceptionBehaviours = emptyList(),
        ),
        SELF_ATTACHMENT(
            behaviour = "touchattachself",
            requiresShowHud = false,
            compositeRestrictBehaviours = listOf("touchattach", "touchall"),
            additionalExceptionBehaviours = listOf("touchattach"),
        ),
        OTHER_ATTACHMENT(
            behaviour = "touchattachother",
            requiresShowHud = false,
            compositeRestrictBehaviours = listOf("touchattach", "touchall"),
            additionalExceptionBehaviours = listOf("touchattach"),
        ),
    }

    /**
     * True if the user may touch a target identified by one or more candidate UUIDs in [targetIds]
     * (such as a child prim UUID and its linkset/attachment root UUID) under the given [scope].
     *
     * Enforces `@interact=n`, `@showhud=n` for [TouchScope.HUD], and per-prim `@touchme=n` plus
     * `@touchthis:<uuid>=n` across every candidate UUID before evaluating the scoped behaviour,
     * composite restrictions (`@touchall`, plus `@touchattach` for attachments), and `*_sec` /
     * `@permissive=n` per-object exception ownership across all candidate UUIDs in one pass.
     */
    fun canTouchTarget(
        scope: TouchScope,
        targetIds: Collection<UUID>,
    ): Boolean {
        if (!enabled) return true
        if (!canInteract()) return false
        if (scope.requiresShowHud && !canShowHud()) return false
        val targetKeys = if (targetIds.isEmpty()) {
            emptyList()
        } else {
            buildList(targetIds.size) {
                for (id in targetIds) {
                    val key = id.toString()
                    if (key !in this) {
                        if (!canTouchMe(id) || !canTouchThis(id)) return false
                        val _ = add(key)
                    }
                }
            }
        }
        return store.canPerformExceptable(
            behaviour = scope.behaviour,
            targetKeys = targetKeys,
            compositeRestrictBehaviours = scope.compositeRestrictBehaviours,
            additionalExceptionBehaviours = scope.additionalExceptionBehaviours,
        )
    }

    /**
     * True if the user may touch/interact with the worn HUD identified by [hudObjectId].
     * Blocked while `@showhud=n` is active, while `@touchthis:<uuid>=n` or
     * `@touchhud:<uuid>=n` targets [hudObjectId], or while `@touchhud=n` / `@touchall=n`
     * is active without a matching `@touchhud:<uuid>=add` exception.
     */
    fun canTouchHud(hudObjectId: UUID? = null): Boolean = !enabled || canTouchTarget(
        scope = TouchScope.HUD,
        targetIds = hudObjectId?.let(::listOf) ?: emptyList(),
    )

    /**
     * True if the user may touch a worn HUD prim identified by [childId] whose attachment root is
     * [rootId]. Rejects exact per-HUD `@touchhud:<uuid>=n`, `@touchthis:<uuid>=n`, and
     * `@touchme=n` restrictions targeting either prim before evaluating `@interact=n`,
     * `@touchhud` / `@touchall` (and `*_sec`) locks, and `@touchhud:<uuid>=add` exceptions.
     */
    fun canTouchHud(childId: UUID?, rootId: UUID?): Boolean {
        if (!enabled) return true
        val targets = when {
            childId == null && rootId == null -> emptyList()
            childId == null -> listOf(rootId!!)
            rootId == null || rootId == childId -> listOf(childId)
            else -> listOf(childId, rootId)
        }
        return canTouchTarget(TouchScope.HUD, targets)
    }

    /** True if [objectId] is not self-locked against touch via `@touchme=n`. */
    fun canTouchMe(objectId: UUID?): Boolean {
        if (!enabled || objectId == null) return true
        return !store.hasRestrictionKeyForObject(objectId, "touchme")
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
     * Enforces `@interact=n`, `@touchme=n`, `@touchthis:<uuid>=n`, `@touchall=n`, and `@touchworld=n`
     * (and `*_sec`), honoring explicit `@touchworld:<uuid>=add` exceptions.
     */
    fun canTouchWorld(objectId: UUID? = null): Boolean = !enabled || canTouchTarget(
        scope = TouchScope.WORLD,
        targetIds = objectId?.let(::listOf) ?: emptyList(),
    )

    /**
     * True if touching attachments is globally permitted (`@interact`, `@touchattach`, and `@touchall` inactive).
     */
    fun canTouchAttach(): Boolean = !enabled || (
        canInteract() &&
            canPerformExceptable("touchattach", null, compositeRestrictBehaviours = listOf("touchall"))
        )

    /**
     * True if the user may touch a self-worn (non-HUD) attachment identified by [objectId].
     * Enforces `@interact=n`, `@touchme=n`, `@touchthis:<uuid>=n`, `@touchall=n`, `@touchattach=n`,
     * and `@touchattachself=n` (and `*_sec`), honoring `@touchattachself:<uuid>=add` and
     * `@touchattach:<uuid>=add` exceptions.
     */
    fun canTouchAttachSelf(objectId: UUID? = null): Boolean = !enabled || canTouchTarget(
        scope = TouchScope.SELF_ATTACHMENT,
        targetIds = objectId?.let(::listOf) ?: emptyList(),
    )

    /**
     * True if the user may touch an attachment worn by another avatar identified by [objectId].
     * Enforces `@interact=n`, `@touchme=n`, `@touchthis:<uuid>=n`, `@touchall=n`, `@touchattach=n`,
     * and `@touchattachother=n` (and `*_sec`), honoring `@touchattachother:<uuid>=add` and
     * `@touchattach:<uuid>=add` exceptions.
     */
    fun canTouchAttachOther(objectId: UUID? = null): Boolean = !enabled || canTouchTarget(
        scope = TouchScope.OTHER_ATTACHMENT,
        targetIds = objectId?.let(::listOf) ?: emptyList(),
    )

    /** Target classification for scoped RLVa edit evaluation (`@editworld` vs `@editattach`). */
    enum class EditScope(internal val behaviour: String) {
        WORLD("editworld"),
        ATTACHMENT("editattach"),
    }

    /** True if global object editing is permitted (`@edit=n`, `@edit_sec=n`, and `@interact=n` inactive). */
    fun canEdit(): Boolean = canEditScoped(scopeBehaviour = null, targetIds = emptyList())

    /**
     * True if the user may edit an in-world (non-attachment) object identified by [objectId].
     * Enforces `@interact=n`, `@editobj:<uuid>=n`, `@edit` / `@edit_sec`, and `@editworld`,
     * honoring explicit `@edit:<uuid>=add` and `@editworld:<uuid>=add` exceptions.
     */
    fun canEditWorld(objectId: UUID? = null): Boolean = canEditTarget(
        scope = EditScope.WORLD,
        targetIds = objectId?.let(::listOf) ?: emptyList(),
    )

    /**
     * True if the user may edit a worn attachment identified by [objectId].
     * Enforces `@interact=n`, `@editobj:<uuid>=n`, `@edit` / `@edit_sec`, and `@editattach`,
     * honoring explicit `@edit:<uuid>=add` and `@editattach:<uuid>=add` exceptions.
     */
    fun canEditAttach(objectId: UUID? = null): Boolean = canEditTarget(
        scope = EditScope.ATTACHMENT,
        targetIds = objectId?.let(::listOf) ?: emptyList(),
    )

    /**
     * True if the user may edit a target identified by one or more candidate UUIDs in [targetIds]
     * (such as an explicit object UUID, child prim UUID, and linkset/attachment root UUID) under
     * the given [scope].
     *
     * Enforces `@interact=n`, per-object `@editobj:<uuid>=n` across every candidate UUID,
     * `@edit` / `@edit_sec`, and the scoped behaviour (`@editworld` or `@editattach`), honoring
     * `@permissive=n` per-object exception ownership across all candidate UUIDs in one pass.
     */
    fun canEditTarget(
        scope: EditScope,
        targetIds: Collection<UUID>,
    ): Boolean = canEditScoped(scopeBehaviour = scope.behaviour, targetIds = targetIds)

    /**
     * True if the user may edit the object identified by [objectId].
     * Enforces `@interact=n`, per-object `@editobj:<uuid>=n`, and `@edit` / `@edit_sec`, honoring
     * explicit `@edit:<uuid>=add` exceptions.
     */
    fun canEditObject(objectId: UUID? = null): Boolean = canEditScoped(
        scopeBehaviour = null,
        targetIds = objectId?.let(::listOf) ?: emptyList(),
    )

    private fun canEditScoped(
        scopeBehaviour: String?,
        targetIds: Collection<UUID>,
    ): Boolean {
        if (!enabled) return true
        if (!canInteract()) return false
        val targetKeys = if (targetIds.isEmpty()) {
            emptyList()
        } else {
            buildList(targetIds.size) {
                for (id in targetIds) {
                    val key = id.toString()
                    if (key !in this) {
                        val _ = add(key)
                    }
                }
            }
        }
        for (key in targetKeys) {
            if (isRestricted("editobj", key)) return false
        }
        if (!store.canPerformExceptable("edit", targetKeys)) return false
        if (scopeBehaviour != null && !store.canPerformExceptable(scopeBehaviour, targetKeys)) return false
        return true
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
     * True if attaching items from `#RLV/<folderPath>` is permitted for [origin].
     *
     * Always evaluates bare `@attach=n` / `@attachover=n` / `@attachall=n` / `@attachallover=n`,
     * exact-folder `@attach` and `@attachover`, and recursive `@attachall` / `@attachallover`
     * ancestor locks. Global and per-prefix `@sharedwear` locks apply only to
     * [RlvaMutationOrigin.USER] so scripted `#RLV` commands can still attach unlocked folders.
     */
    fun canAttachSharedFolder(
        folderPath: String,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Boolean {
        if (!enabled) return true
        val enforceManualSharedLocks = origin == RlvaMutationOrigin.USER
        if (
            (enforceManualSharedLocks && isRestricted("sharedwear")) ||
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
                    (enforceManualSharedLocks && isRestrictedExact("sharedwear", prefix))
                ) {
                    return false
                }
            }
        }
        return true
    }

    /**
     * True if detaching items from `#RLV/<folderPath>` is permitted for [origin], evaluating
     * bare `@detachall=n`, exact-folder `@detach`, recursive `@detachall` ancestor locks, and
     * (for [RlvaMutationOrigin.USER] only) global and per-prefix `@sharedunwear` locks.
     */
    fun canDetachSharedFolder(
        folderPath: String,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Boolean = canDetachSharedFolderExcluding(folderPath, emptySet(), origin = origin)

    /**
     * True if detaching items from `#RLV/<folderPath>` is permitted for [origin] when ignoring
     * restrictions owned by [excludedObjectIds]. Used by `@detachme=force` so an object bypasses
     * only its own locks while still respecting `#RLV` folder locks held by other objects.
     */
    fun canDetachSharedFolderExcluding(
        folderPath: String,
        excludedObjectIds: Set<UUID>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Boolean {
        if (!enabled) return true
        val enforceManualSharedLocks = origin == RlvaMutationOrigin.USER
        if (
            (enforceManualSharedLocks && isRestrictedKeyExcluding("sharedunwear", excludedObjectIds)) ||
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
                    (enforceManualSharedLocks && isRestrictedKeyExcluding("sharedunwear:$prefix", excludedObjectIds))
                ) {
                    return false
                }
            }
        }
        return true
    }

    /** True if `#RLV/<folderPath>` has any active attach or detach folder lock for manual wearer actions. */
    fun isFolderLocked(folderPath: String): Boolean = !canAttachSharedFolder(folderPath, RlvaMutationOrigin.USER) ||
        !canDetachSharedFolder(folderPath, RlvaMutationOrigin.USER)

    /** True if any global or folder-targeted `#RLV` shared-folder lock is currently active. */
    fun hasAnySharedFolderLock(): Boolean {
        if (!enabled || store.isRestrictionsEmpty()) return false
        if (isFolderLocked("")) return true
        var found = false
        store.forEachRestrictionKey { key ->
            if (found) return@forEachRestrictionKey
            val sepIdx = key.indexOf(':')
            if (sepIdx <= 0) return@forEachRestrictionKey
            val beh = key.substring(0, sepIdx)
            val opt = key.substring(sepIdx + 1)
            if (opt.isEmpty()) return@forEachRestrictionKey
            when (beh) {
                "attachover", "attachall", "attachallover", "detachall", "sharedwear", "sharedunwear" -> {
                    found = true
                }

                "attach", "detach" -> {
                    if (!WornAttachmentTracker.isKnownPointName(opt)) {
                        found = true
                    }
                }
            }
        }
        return found
    }

    private fun isRestrictedKeyExcluding(key: String, excludedObjectIds: Set<UUID>): Boolean = store.hasRestrictionKeyExcluding(key, excludedObjectIds)

    private fun isRestrictedExact(behaviour: String, option: String): Boolean = store.hasRestrictionExact(behaviour, normalizeOption(option))

    private fun folderPathPrefixes(folderPath: String): List<String> = rlvaFolderPathPrefixes(folderPath)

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
    fun visionSphereState(): RlvaVisionSphereState = if (!enabled) RlvaVisionSphereState.INACTIVE else mergeVisionSphereStates(store, sphereParamsByObject)

    /** Maximum touch distance in meters (`@fartouch` / `@fartouch:<dist>`), or null if unrestricted. */
    fun maxTouchDistanceMeters(): Float? = minDistanceLimitMeters("fartouch", 1.5f)

    /** Maximum sit-teleport distance in meters (`@sittp` / `@sittp:<dist>`), or null if unrestricted. */
    fun maxSitDistanceMeters(): Float? = minDistanceLimitMeters("sittp", 1.5f)

    private fun minDistanceLimitMeters(behaviour: String, defaultMeters: Float): Float? {
        if (!enabled) return null
        var limit: Float? = null
        val prefix = "$behaviour:"
        store.forEachRestrictionKey { k ->
            if (k == behaviour) {
                limit = minOf(limit ?: defaultMeters, defaultMeters)
            } else if (k.startsWith(prefix)) {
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
    fun findSharedRootFolder(inv: InventoryState): InventoryFolder? = RlvSharedFolderIndex.findSharedRootFolder(inv)

    /**
     * Resolve `#RLV/<subPath>` inside [inv], following both direct child folders and
     * `AT_LINK_FOLDER` symlinks via [InventoryState.rlvSharedFolderIndex].
     * Strictly ignores any folder segment starting with `.` or `~`, matching Firestorm RLVa.
     */
    fun resolveSharedFolder(inv: InventoryState, subPath: String): InventoryFolder? = inv.rlvSharedFolderIndex.resolveFolder(subPath)

    /**
     * Resolve the relative path under `#RLV` for [folderId], or `null` if [folderId] is outside
     * `#RLV`, resides inside any `.`-prefixed or `~`-prefixed folder, or encounters a cycle.
     * Returns `""` when [folderId] is the `#RLV` root folder itself.
     */
    fun resolveSharedFolderPathForFolder(inv: InventoryState, folderId: UUID): String? = inv.rlvSharedFolderIndex.pathsForFolderId(folderId).firstOrNull()

    /**
     * Resolve the relative path under `#RLV` for inventory [itemId], or `null` if neither the item
     * nor its link target resides inside a visible (non-dot, non-tilde) `#RLV` folder.
     */
    fun resolveSharedFolderPathForItem(inv: InventoryState, itemId: UUID): String? = inv.rlvSharedFolderIndex.pathsForItemId(inv, itemId).firstOrNull()

    /**
     * Visible (non-dot, non-tilde) direct child folders and `AT_LINK_FOLDER` symlink targets of
     * [folderId], with symlinks exposing their link name, sorted alphabetically.
     */
    fun visibleSharedSubfolders(inv: InventoryState, folderId: UUID): List<InventoryFolder> = rlvaVisibleSharedSubfolders(inv, folderId)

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
    ): String = rlvaQuerySharedFolderReply(inv, subPath, includeWornState, wornItemIds)

    /** Compute the 2-digit RLVa `@getinvworn` worn-state mask (`00`..`33`) for [folderId]. */
    fun computeFolderWornMask(
        inv: InventoryState,
        folderId: UUID,
        wornItemIds: Set<UUID>,
    ): String = rlvaComputeFolderWornMask(inv, folderId, wornItemIds)

    /**
     * Resolve `@findfolder:<criteria>=<channel>` where [criteria] is `&&`-separated keywords.
     * Excludes dot-folders and all folders beneath dot-folders. Returns relative path under `#RLV` or `""`.
     */
    fun findSharedFolderPath(inv: InventoryState, criteria: String): String = findSharedFolderPaths(inv, criteria).firstOrNull().orEmpty()

    /**
     * Resolve `@findfolders:<criteria>=<channel>` where [criteria] is `&&`-separated keywords.
     * Excludes `.`-prefixed and `~`-prefixed folders and follows `AT_LINK_FOLDER` symlinks safely.
     * Returns all matching relative paths under `#RLV`.
     */
    fun findSharedFolderPaths(inv: InventoryState, criteria: String): List<String> = inv.rlvSharedFolderIndex.findFolderPaths(criteria)

    /**
     * Find all visible (non-dot, non-tilde) `#RLV` relative folder paths containing any item or
     * `AT_LINK` whose ID or link target matches [itemIds], including `AT_LINK_FOLDER` targets.
     */
    fun findSharedFolderPathsForItemIds(inv: InventoryState, itemIds: Collection<UUID>): List<String> = inv.rlvSharedFolderIndex.pathsForItemIds(inv, itemIds)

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
    ): List<Pair<String, InventoryItem>> = rlvaCollectSharedFolderItems(inv, subPath, recursive, skipNostripDescendants)

    /** Format `#RLV` folder responses for `@getinv` and `@getinvworn`. */
    fun formatSharedFolderReply(
        subFolderNames: List<String>,
        includeWornState: Boolean,
        selfWornMask: String = "00",
        childWornMasks: Map<String, String> = emptyMap(),
    ): String = formatRlvaSharedFolderReply(subFolderNames, includeWornState, selfWornMask, childWornMasks)

    /** Snapshot of all active restrictions and exceptions for the Settings / HUD RLVa audit sheet. */
    fun activeRestrictions(): List<RlvaRestriction> {
        if (!enabled) return emptyList()
        return store.activeEntries(objectNames, objectOwners, NULL_UUID)
    }

    val activeCount: Int get() = if (!enabled) 0 else store.totalEntryCount

    companion object {
        val NULL_UUID: UUID = UUID(0L, 0L)
        const val MAX_AUDIT_LOG_ENTRIES = 100
        const val MAX_NOTIFY_SUBSCRIPTIONS_PER_OBJECT = 32
        const val MAX_FILTERED_CLEARS_PER_OBJECT = 64
        const val SHARED_ROOT_NAME = "#RLV"
        const val RLV_VERSION_STRING = "RestrainedLove viewer v2.9.28 (Linkpoint RLVa 2.4.2)"
        const val RLVA_VERSION_NEW_STRING = "RestrainedLove viewer v2.9.28 (Linkpoint RLVa 2.4.2.0)"
        const val RLVA_VERSION_NUM = "2092800"
        const val MAX_ATTACHMENT_POINT_ID = 55

        /** True if a `#RLV` folder segment is hidden (blank, `.`-prefixed, or `~`-prefixed). */
        fun isHiddenSharedFolderName(name: String): Boolean = isHiddenRlvFolderName(name)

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
        ): Boolean = isRlvaPolicyExemptCommand(behaviour, param, ownerAuthorized)

        /** Parse an RLVa `(attachpt)` folder-name suffix into its numeric attachment point ID, or null. */
        fun parseAttachPointFromFolderPath(folderPath: String): Int? = parseAttachPointSuffixFromFolderPath(folderPath)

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

        /** Format an RLVa `@getattach[:<point>]` reply from the set of occupied attachment point IDs (`1..55`). */
        fun formatGetAttachReply(
            wornPointIds: Set<Int>,
            pointName: String = "",
        ): String = formatRlvaGetAttachReply(wornPointIds, pointName, MAX_ATTACHMENT_POINT_ID)

        /** Format an RLVa `@getoutfit[:<layer>]` reply from the set of currently worn [WearableType] slots. */
        fun formatGetOutfitReply(
            wornTypes: Set<WearableType>,
            layerName: String = "",
        ): String = formatRlvaGetOutfitReply(wornTypes, layerName, RLVA_OUTFIT_ORDER)

        /** Wrap an angle in radians into `[-PI, PI]`. */
        internal fun wrapAngle(angle: Float): Float = wrapRlvaAngle(angle)
    }
}
