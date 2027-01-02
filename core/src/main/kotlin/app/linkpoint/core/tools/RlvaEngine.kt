package app.linkpoint.core.tools

import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.isHiddenRlvFolderName
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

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
    internal val store = RlvaRestrictionStore()
    internal val thisLockStateLock = Any()
    internal var globalClearEpoch: Long = 0L
    internal var nextCommandSeq: Long = 0L
    internal val objectClearEpochs = HashMap<UUID, Long>()
    internal val pendingThisLockObjects = HashSet<UUID>()
    internal val filteredClearsByObject = HashMap<UUID, ArrayDeque<RlvaFilteredClearRecord>>()
    internal val filteredClearFloorSeqByObject = HashMap<UUID, Long>()
    internal val resolvedThisFolderLocks = ConcurrentHashMap<RlvaResolvedThisLockKey, MutableSet<String>>()
    internal val notifyStore = RlvaNotifyStore()
    internal val objectNames = ConcurrentHashMap<UUID, String>()
    internal val objectOwners = ConcurrentHashMap<UUID, UUID>()
    internal val sphereParamsByObject = ConcurrentHashMap<UUID, RlvaObjectSphereState>()
    internal val debugSettingsByObject = ConcurrentHashMap<UUID, MutableSet<String>>()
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

    internal fun appendAuditEntry(entry: RlvaAuditEntry) {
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

    fun processCommand(
        objectId: UUID,
        objectName: String,
        rawMessage: String,
        ownerId: UUID = NULL_UUID,
        timestampMs: Long = System.currentTimeMillis(),
        ownerAuthorized: Boolean = true,
    ): List<RlvaEffect> = processCommandHelper(
        objectId = objectId,
        objectName = objectName,
        rawMessage = rawMessage,
        ownerId = ownerId,
        timestampMs = timestampMs,
        ownerAuthorized = ownerAuthorized,
    )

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
    ): Boolean = applyResolvedThisFolderLockInternal(
        objectId = objectId,
        sourceBehaviour = sourceBehaviour,
        sourceOption = sourceOption,
        canonicalBehaviour = canonicalBehaviour,
        resolvedPaths = resolvedPaths,
        param = param,
        globalEpoch = globalEpoch,
        objectEpoch = objectEpoch,
        commandSeq = commandSeq,
        collectEffects = false,
    ).changed

    /**
     * Same as [applyResolvedThisFolderLock], additionally collecting any `@notify` effects for
     * locks whose restriction state actually changed.
     */
    fun applyResolvedThisFolderLockWithEffects(
        objectId: UUID,
        sourceBehaviour: String,
        sourceOption: String,
        canonicalBehaviour: String,
        resolvedPaths: Collection<String>,
        param: String,
        globalEpoch: Long? = null,
        objectEpoch: Long? = null,
        commandSeq: Long? = null,
    ): RlvaResolvedThisFolderLockResult = applyResolvedThisFolderLockInternal(
        objectId = objectId,
        sourceBehaviour = sourceBehaviour,
        sourceOption = sourceOption,
        canonicalBehaviour = canonicalBehaviour,
        resolvedPaths = resolvedPaths,
        param = param,
        globalEpoch = globalEpoch,
        objectEpoch = objectEpoch,
        commandSeq = commandSeq,
        collectEffects = true,
    )

    internal fun normalizeOption(option: String): String = option.trim().trim('/').lowercase()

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

    /** Return all object UUIDs currently holding restrictions, exceptions, `@notify` subscriptions, metadata, or vision spheres. */
    fun trackedObjectIds(): Set<UUID> = synchronized(thisLockStateLock) {
        trackedObjectIdsLocked()
    }

    /**
     * Remove restrictions, exceptions, `@notify` subscriptions, object names, owners, and vision spheres owned by
     * any object in [objectIds], leaving [standOrigin] and all other tracked objects untouched.
     *
     * @return `true` if at least one entry was removed.
     */
    fun releaseObjects(objectIds: Collection<UUID>): Boolean = releaseObjectsInternal(objectIds, collectEffects = false).first

    /**
     * Remove restrictions, exceptions, `@notify` subscriptions, object names, owners, and vision spheres owned by
     * any object in [objectIds], returning a single `/clear` `@notify` batch for surviving subscribers if any
     * released object held active locks, vision spheres, or debug settings.
     */
    fun releaseObjectsWithEffects(objectIds: Collection<UUID>): List<RlvaEffect> = releaseObjectsInternal(objectIds, collectEffects = true).second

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

    /**
     * Clear every restriction, exception, and `@notify` subscription (e.g. on logout or when user
     * disables RLVa). When [clearAuditLog] is `true`, also clears the bounded command audit log.
     */
    fun clearAll(clearAuditLog: Boolean = false) {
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
        if (clearAuditLog) {
            clearAuditLog()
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

    fun canReceiveChat(senderId: UUID? = null): Boolean = canPerformExceptable("recvchat", senderId, directionalDenyBehaviour = "recvchatfrom")
    fun canReceiveEmote(senderId: UUID? = null): Boolean = canPerformExceptable("recvemote", senderId, directionalDenyBehaviour = "recvemotefrom")
    fun canSendIm(
        targetId: UUID? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean = canPerformExceptable(
        behaviour = "sendim",
        targetKeys = imTargetKeys(targetId = targetId, isGroup = isGroup, groupName = groupName),
        directionalDenyBehaviour = "sendimto",
    )

    fun canReceiveIm(
        senderId: UUID? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean = canPerformExceptable(
        behaviour = "recvim",
        targetKeys = imTargetKeys(targetId = senderId, isGroup = isGroup, groupName = groupName),
        directionalDenyBehaviour = "recvimfrom",
    )

    fun canStartIm(
        targetId: UUID? = null,
        isGroup: Boolean = false,
        groupName: String? = null,
    ): Boolean = canPerformExceptable(
        behaviour = "startim",
        targetKeys = imTargetKeys(targetId = targetId, isGroup = isGroup, groupName = groupName),
        directionalDenyBehaviour = "startimto",
    )
    fun canFly(): Boolean = !isRestricted("fly")
    fun canOpenInventory(): Boolean = !isRestricted("showinv")
    fun canViewTexture(): Boolean = !isRestricted("viewtexture")
    fun canOpenWorldMap(): Boolean = !isRestricted("showworldmap")
    fun canShowMinimap(): Boolean = !isRestricted("showminimap")
    fun canShowNames(targetId: UUID? = null): Boolean = canPerformExceptable("shownames", targetId)
    fun canShowNametags(targetId: UUID? = null): Boolean = canShowNames(targetId) &&
        canPerformExceptable(
            behaviour = "shownametags",
            targetId = targetId,
            additionalExceptionBehaviours = listOf("shownames"),
        )
    fun hasNametagExceptions(): Boolean = enabled &&
        (store.hasUuidException("shownames") || store.hasUuidException("shownametags"))
    fun canShowLocation(): Boolean = !isRestricted("showloc")
    fun canShowNearby(): Boolean = !isRestricted("shownearby")
    fun canSetGroup(): Boolean = !isRestricted("setgroup")

    fun canForceSetGroupBy(issuerObjectId: UUID?): Boolean = canForceSetGroupByHelper(issuerObjectId)

    fun canShowHoverTextWorld(): Boolean = canShowHoverTextWorldHelper()

    fun canShowHoverTextHud(): Boolean = canShowHoverTextHudHelper()

    fun canShowHoverTextForObject(objectId: UUID?, isHud: Boolean = false): Boolean = canShowHoverTextForObjectHelper(objectId, isHud)

    fun canSetEnvironment(): Boolean = !isRestricted("setenv")
    fun canUnlockCamera(): Boolean = !isRestricted("camunlock") && !isRestricted("setcam_unlock") && !isRestricted("setcam")
    fun isSetCamRestricted(): Boolean = isRestricted("setcam")

    fun canRez(): Boolean = canRezHelper()

    fun canShare(recipientId: UUID? = null): Boolean = canPerformExceptable("share", recipientId)
    fun canViewNote(): Boolean = !isRestricted("viewnote")
    fun canViewScript(): Boolean = !isRestricted("viewscript")

    fun canInteract(): Boolean = canInteractHelper()

    fun canPay(): Boolean = canPayHelper()

    fun canBuy(): Boolean = canBuyHelper()

    fun canShareWithAnyResident(): Boolean = canShareWithAnyResidentHelper()

    fun canShowHud(): Boolean = canShowHudHelper()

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

    fun canTouchTarget(
        scope: TouchScope,
        targetIds: Collection<UUID>,
    ): Boolean = canTouchTargetHelper(scope = scope, targetIds = targetIds)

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

    fun canTouchHud(childId: UUID?, rootId: UUID?): Boolean = canTouchHudHelper(childId, rootId)

    fun canTouchMe(objectId: UUID?): Boolean = canTouchMeHelper(objectId)

    fun canTouchThis(objectId: UUID?): Boolean = canTouchThisHelper(objectId)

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
    enum class EditScope(
        internal val behaviour: String,
        internal val compositeRestrictBehaviours: List<String>,
        internal val additionalExceptionBehaviours: List<String>,
    ) {
        WORLD(
            behaviour = "editworld",
            compositeRestrictBehaviours = listOf("edit"),
            additionalExceptionBehaviours = listOf("edit"),
        ),
        ATTACHMENT(
            behaviour = "editattach",
            compositeRestrictBehaviours = listOf("edit"),
            additionalExceptionBehaviours = listOf("edit"),
        ),
    }

    /** True if global object editing is permitted (`@edit=n`, `@edit_sec=n`, and `@interact=n` inactive). */
    fun canEdit(): Boolean = canEditScoped(scope = null, targetIds = emptyList())

    /**
     * True if the user may edit an in-world (non-attachment) object identified by [objectId].
     * Enforces `@interact=n`, `@editobj:<uuid>=n`, `@edit` / `@edit_sec`, and `@editworld` /
     * `@editworld_sec`, honoring explicit `@edit:<uuid>=add` and `@editworld:<uuid>=add` exceptions.
     */
    fun canEditWorld(objectId: UUID? = null): Boolean = canEditTarget(
        scope = EditScope.WORLD,
        targetIds = objectId?.let(::listOf) ?: emptyList(),
    )

    /**
     * True if the user may edit a worn attachment identified by [objectId].
     * Enforces `@interact=n`, `@editobj:<uuid>=n`, `@edit` / `@edit_sec`, and `@editattach` /
     * `@editattach_sec`, honoring explicit `@edit:<uuid>=add` and `@editattach:<uuid>=add` exceptions.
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
     * `@edit` / `@edit_sec`, and the scoped behaviour (`@editworld` / `@editworld_sec` or
     * `@editattach` / `@editattach_sec`), honoring `@permissive=n` per-object exception ownership
     * across all candidate UUIDs in one pass.
     */
    fun canEditTarget(
        scope: EditScope,
        targetIds: Collection<UUID>,
    ): Boolean = canEditScoped(scope = scope, targetIds = targetIds)

    /**
     * True if the user may edit the object identified by [objectId].
     * Enforces `@interact=n`, per-object `@editobj:<uuid>=n`, and `@edit` / `@edit_sec`, honoring
     * explicit `@edit:<uuid>=add` exceptions.
     */
    fun canEditObject(objectId: UUID? = null): Boolean = canEditScoped(
        scope = null,
        targetIds = objectId?.let(::listOf) ?: emptyList(),
    )

    fun isObjectDetachLocked(objectId: UUID): Boolean = enabled && store.hasRestrictionKeyForObject(objectId, "detach")

    fun isAnyObjectDetachLocked(objectIds: Collection<UUID>): Boolean = isAnyObjectDetachLockedHelper(objectIds)

    fun hasAnySelfDetachLock(): Boolean = hasAnySelfDetachLockHelper()

    fun selfDetachLockedObjectIds(): Set<UUID> = selfDetachLockedObjectIdsHelper()

    fun hasAnyPointDetachLock(isKnownPointName: (String) -> Boolean): Boolean = hasAnyPointDetachLockHelper(isKnownPointName)

    fun canDetach(
        attachPointName: String = "",
        objectIds: Collection<UUID> = emptyList(),
    ): Boolean = canDetachHelper(attachPointName = attachPointName, objectIds = objectIds)

    fun canRemoveAttach(attachPointName: String = ""): Boolean = canRemoveAttachHelper(attachPointName)

    fun canDetachPoint(attachPointName: String): Boolean = canDetachPointExcluding(attachPointName, emptySet())

    fun canDetachPointExcluding(
        attachPointName: String,
        excludedObjectIds: Set<UUID>,
    ): Boolean = canDetachPointExcludingHelper(attachPointName = attachPointName, excludedObjectIds = excludedObjectIds)

    fun canAddAttachPoint(attachPointName: String): Boolean = canAddAttachPointHelper(attachPointName)

    fun canAddAttach(attachPointName: String = ""): Boolean = canAddAttachHelper(attachPointName)

    fun canDefaultWear(): Boolean = !isRestricted("defaultwear")

    fun canAttachUnshared(): Boolean = !isRestricted("unsharedwear")

    fun canDetachUnshared(): Boolean = !isRestricted("unsharedunwear")

    fun canAddOutfitLayer(layerName: String): Boolean = canAddOutfitLayerHelper(layerName)

    fun canRemoveOutfitLayer(layerName: String): Boolean = canRemoveOutfitLayerHelper(layerName)

    fun canAddOutfit(layerName: String = ""): Boolean = !isRestricted("addoutfit") && (layerName.isEmpty() || !isRestricted("addoutfit", layerName))

    fun canRemoveOutfit(layerName: String = ""): Boolean = !isRestricted("remoutfit") && (layerName.isEmpty() || !isRestricted("remoutfit", layerName))

    fun canModifyOutfit(): Boolean = canAddOutfit() && canRemoveOutfit()

    fun canAttachSharedFolder(
        folderPath: String,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Boolean = canAttachSharedFolderHelper(folderPath = folderPath, origin = origin)

    fun canDetachSharedFolder(
        folderPath: String,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Boolean = canDetachSharedFolderHelper(folderPath = folderPath, origin = origin)

    fun canDetachSharedFolderExcluding(
        folderPath: String,
        excludedObjectIds: Set<UUID>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Boolean = canDetachSharedFolderExcludingHelper(
        folderPath = folderPath,
        excludedObjectIds = excludedObjectIds,
        origin = origin,
    )

    fun isFolderLocked(folderPath: String): Boolean = !canAttachSharedFolder(folderPath, RlvaMutationOrigin.USER) ||
        !canDetachSharedFolder(folderPath, RlvaMutationOrigin.USER)

    fun hasAnySharedFolderLock(): Boolean = hasAnySharedFolderLockHelper()

    internal fun isRestrictedKeyExcluding(key: String, excludedObjectIds: Set<UUID>): Boolean = store.hasRestrictionKeyExcluding(key, excludedObjectIds)

    internal fun isRestrictedExact(behaviour: String, option: String): Boolean = store.hasRestrictionExact(behaviour, normalizeOption(option))

    internal fun folderPathPrefixes(folderPath: String): List<String> = rlvaFolderPathPrefixes(folderPath)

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

    /** Maximum allowed distance in meters at which other avatars remain visible (`@camavdist` / `@setcam_avdist`), or null if unrestricted. */
    fun maxAvatarVisibleDistanceMeters(): Float? = if (!enabled) null else resolveRlvaMaxAvatarVisibleDistanceMeters(store)

    /** Active `@camtextures` / `@setcam_textures` texture override, or null if unrestricted. */
    fun cameraTextureOverride(): RlvaCameraTextureOverride? = if (!enabled) null else resolveRlvaCameraTextureOverride(store)

    /** Current aggregated `@setsphere` / `@camdraw*` vision-sphere state, or [RlvaVisionSphereState.INACTIVE] when disabled/clear. */
    fun visionSphereState(): RlvaVisionSphereState = if (!enabled) RlvaVisionSphereState.INACTIVE else mergeVisionSphereStates(store, sphereParamsByObject)

    /** Maximum touch distance in meters (`@fartouch` / `@fartouch:<dist>`), or null if unrestricted. */
    fun maxTouchDistanceMeters(): Float? = minDistanceLimitMeters("fartouch", 1.5f)

    /** Maximum sit-teleport distance in meters (`@sittp` / `@sittp:<dist>`), or null if unrestricted. */
    fun maxSitDistanceMeters(): Float? = minDistanceLimitMeters("sittp", 1.5f)

    // ---- #RLV shared folder tree resolution, worn-state bitmasks, and queries ----

    /** Locate the `#RLV` root folder directly under `inv.rootId`, or null if absent. */
    fun findSharedRootFolder(inv: InventoryState): InventoryFolder? = rlvaFindSharedRootFolder(inv)

    /** Resolve `#RLV/<subPath>` inside [inv], following `AT_LINK_FOLDER` symlinks and ignoring `.`/`~` folders. */
    fun resolveSharedFolder(inv: InventoryState, subPath: String): InventoryFolder? = rlvaResolveSharedFolder(inv, subPath)

    /** Resolve the relative path under `#RLV` for [folderId], or `null` if outside or hidden. */
    fun resolveSharedFolderPathForFolder(inv: InventoryState, folderId: UUID): String? = rlvaResolveSharedFolderPathForFolder(inv, folderId)

    /** Resolve the relative path under `#RLV` for inventory [itemId], or `null` if outside or hidden. */
    fun resolveSharedFolderPathForItem(inv: InventoryState, itemId: UUID): String? = rlvaResolveSharedFolderPathForItem(inv, itemId)

    /**
     * Visible (non-dot, non-tilde) direct child folders and `AT_LINK_FOLDER` symlink targets of
     * [folderId], with symlinks exposing their link name, sorted alphabetically.
     */
    fun visibleSharedSubfolders(inv: InventoryState, folderId: UUID): List<InventoryFolder> = rlvaVisibleSharedSubfolders(inv, folderId)

    /** Format `#RLV` reply for `@getinv` or `@getinvworn` against [inv] and [wornItemIds]. */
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

    /** Resolve `@findfolder:<criteria>=<channel>` (`&&`-separated keywords) to the first matching `#RLV` relative path or `""`. */
    fun findSharedFolderPath(inv: InventoryState, criteria: String): String = rlvaFindSharedFolderPath(inv, criteria)

    /** Resolve `@findfolders:<criteria>=<channel>` (`&&`-separated keywords) to all matching `#RLV` relative paths. */
    fun findSharedFolderPaths(inv: InventoryState, criteria: String): List<String> = rlvaFindSharedFolderPaths(inv, criteria)

    /** Find all visible `#RLV` relative folder paths containing any item or `AT_LINK` matching [itemIds]. */
    fun findSharedFolderPathsForItemIds(inv: InventoryState, itemIds: Collection<UUID>): List<String> = rlvaFindSharedFolderPathsForItemIds(inv, itemIds)

    /** Collect wearable/attachable items from `#RLV/<subPath>` paired with their relative `#RLV` folder path. */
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
        val RLVA_OUTFIT_ORDER: List<WearableType> = RLVA_DEFAULT_OUTFIT_ORDER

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
