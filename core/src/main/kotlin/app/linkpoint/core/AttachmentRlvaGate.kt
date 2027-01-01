package app.linkpoint.core

import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaMutationOrigin
import java.util.UUID

/**
 * Unified RLVa attachment policy gate for [ViewerSession].
 *
 * Resolves all object identity aliases (`fullId`, `attachItemId`, inventory `itemId`, COF link
 * targets, and linkset root/child prims via [SceneStore]) and attachment point aliases via
 * [WornAttachmentTracker] without performing any network round-trips.
 *
 * Preserves the opt-in guarantee: when [RlvaEngine.enabled] is `false`, every gate returns
 * [Decision.Allowed] immediately with zero scene or inventory traversal.
 */
internal class AttachmentRlvaGate(
    private val rlva: RlvaEngine,
    private val wornAttachmentTracker: WornAttachmentTracker,
    private val scene: SceneStore,
    private val selfIdProvider: () -> UUID?,
    private val inventoryProvider: () -> InventoryState,
    private val attachedItemIdsProvider: () -> Set<UUID>,
    private val objectNameProvider: (UUID) -> String? = { null },
    private val expandAttachmentItemIds: (Set<UUID>) -> Set<UUID> = { it },
    private val itemIdsAtPointProvider: (Int, SceneStore, UUID?) -> Set<UUID> = { pointId, s, selfId ->
        wornAttachmentTracker.itemIdsAtPoint(pointId, s, selfId)
    },
    private val isRecentlyDetachedSceneObject: (SimObject) -> Boolean = { false },
) {
    sealed class Decision {
        data object Allowed : Decision()
        data class Blocked(
            val reason: String,
            val typedReason: SessionNoticeReason,
        ) : Decision()

        val isAllowed: Boolean get() = this is Allowed
    }

    /**
     * Explicit attachment operation intent evaluated by [AttachmentRlvaGate], separating logical
     * attachment point IDs (`0` = default point, `1..127` = explicit slot) from wire-level
     * `0x80` add flags.
     */
    sealed class AttachIntent {
        /** Logical attachment point ID (`0` for default point, `1..127` for an explicit point). */
        abstract val pointId: Int

        /** Whether this attach stacks additively (`true`) or replaces existing attachments (`false`). */
        abstract val add: Boolean

        /**
         * Non-displacing additive wear at the item's default/last-used point (e.g., outfit wear,
         * folder wear, single-item default add, or try-on restore with `pointId == 0`).
         * Does not move or detach an already-worn item whose current point is temporarily unknown.
         */
        data object AddAtDefaultPoint : AttachIntent() {
            override val pointId: Int = 0
            override val add: Boolean = true
        }

        /**
         * Additive attach to an explicit attachment point (`1..127`). Enforces detach locks when
         * moving an already-worn item to a different point or when its current point is unknown.
         */
        data class AddAtPoint(override val pointId: Int) : AttachIntent() {
            init {
                require(pointId in 1..ATTACHMENT_POINT_MASK) {
                    "pointId must be in 1..$ATTACHMENT_POINT_MASK, got $pointId"
                }
            }

            override val add: Boolean = true
        }

        /**
         * Slot replacement at [pointId] (`0` for default point, `1..127` for an explicit point).
         * Enforces detach locks when moving a worn item or when its current point is unknown.
         */
        data class ReplaceAtPoint(override val pointId: Int = 0) : AttachIntent() {
            init {
                require(pointId in 0..ATTACHMENT_POINT_MASK) {
                    "pointId must be in 0..$ATTACHMENT_POINT_MASK, got $pointId"
                }
            }

            override val add: Boolean = false
        }

        companion object {
            /**
             * Map a logical or wire-masked [attachmentPt] and [add] flag onto an explicit
             * [AttachIntent]. Strips any wire-level add bit (`0x80`) from [attachmentPt].
             */
            fun from(attachmentPt: Int, add: Boolean): AttachIntent {
                val basePt = attachmentPt.coerceAtLeast(0) and ATTACHMENT_POINT_MASK
                return when {
                    !add -> ReplaceAtPoint(basePt)
                    basePt == 0 -> AddAtDefaultPoint
                    else -> AddAtPoint(basePt)
                }
            }
        }
    }

    /**
     * Evaluate whether attaching (or replacing when [add] is `false`) an object at [attachmentPt]
     * is permitted by RLVa (`@addattach`, `@attach:<point>`, `@defaultwear`, `@remattach`,
     * `@detach:<point>`, and per-object `@detach=n` self-locks on displaced attachments).
     *
     * When [origin] is [RlvaMutationOrigin.SCRIPT], manual-only global locks (`@addattach=n`,
     * `@defaultwear=n`, `@remattach=n`, `@unsharedunwear=n`, and `@sharedunwear`) are bypassed
     * while per-point, per-object `@detach=n`, and explicit `#RLV` folder locks remain enforced.
     */
    fun canAttach(
        attachmentPt: Int,
        add: Boolean,
        excludeItemIds: Set<UUID> = emptySet(),
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val enforceManualGlobalLocks = origin == RlvaMutationOrigin.USER
        val basePt = attachmentPt and ATTACHMENT_POINT_MASK
        if (basePt == 0 && enforceManualGlobalLocks && !rlva.canDefaultWear()) {
            return Decision.Blocked(
                reason = "Attaching to default point is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaAttachDefaultPointRestricted,
            )
        }
        val canonicalPoint = if (basePt > 0) WornAttachmentTracker.canonicalNameForPointId(basePt).orEmpty() else ""
        val candidates = if (basePt > 0) {
            WornAttachmentTracker.rlvaCandidateNames(canonicalPoint, basePt)
        } else {
            emptyList()
        }
        if (enforceManualGlobalLocks && !rlva.canAddAttach()) {
            return Decision.Blocked(
                reason = "Attaching objects is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaAttachObjectsRestricted,
            )
        }
        if (candidates.any { !rlva.canAddAttachPoint(it) }) {
            val label = canonicalPoint.ifEmpty { "attachment point #$basePt" }
            return Decision.Blocked(
                reason = "Attaching to $label is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaAttachPointRestricted(label),
            )
        }
        if (!add) {
            if (enforceManualGlobalLocks && !rlva.canRemoveAttach()) {
                return Decision.Blocked(
                    reason = "Replacing attachments is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaReplaceAttachmentsRestricted,
                )
            }
            val expandedExclude = expandAttachmentItemIds(excludeItemIds)
            if (basePt > 0) {
                if (candidates.any { !rlva.canDetachPoint(it) }) {
                    val label = canonicalPoint.ifEmpty { "attachment point #$basePt" }
                    return Decision.Blocked(
                        reason = "Replacing attachment on $label is restricted by RLVa",
                        typedReason = SessionNoticeReason.RlvaReplaceAttachmentOnPointRestricted(label),
                    )
                }
                val displacedIds = itemIdsAtPointProvider(basePt, scene, selfIdProvider())
                for (displacedId in displacedIds) {
                    if (displacedId in expandedExclude) continue
                    val objectIds = collectObjectIdsForItem(displacedId, displacedId, includeNameFallback = false)
                    if (rlva.isAnyObjectDetachLocked(objectIds)) {
                        val label = canonicalPoint.ifEmpty { "attachment point #$basePt" }
                        return Decision.Blocked(
                            reason = "Replacing locked attachment on $label is restricted by RLVa",
                            typedReason = SessionNoticeReason.RlvaReplaceLockedAttachmentOnPointRestricted(label),
                        )
                    }
                    val sharedDetach = canDetachSharedFolderItem(objectIds, origin = origin)
                    if (!sharedDetach.isAllowed) return sharedDetach
                    if (enforceManualGlobalLocks) {
                        val unsharedDetach = canDetachUnsharedItem(objectIds)
                        if (!unsharedDetach.isAllowed) return unsharedDetach
                    }
                }
                val selfLocalId = selfIdProvider()?.let { scene.findByFullId(it)?.localId }
                if (selfLocalId != null) {
                    val allRoots = selfAttachmentRoots(selfLocalId)
                    for (root in allRoots) {
                        if (root.attachmentPoint != basePt) continue
                        if (isRecentlyDetachedSceneObject(root)) continue
                        val rootIds = collectObjectIdsForSceneRoot(root)
                        if (rootIds.any { it in expandedExclude }) continue
                        if (rlva.isAnyObjectDetachLocked(rootIds)) {
                            val label = canonicalPoint.ifEmpty { "attachment point #$basePt" }
                            return Decision.Blocked(
                                reason = "Replacing locked attachment on $label is restricted by RLVa",
                                typedReason = SessionNoticeReason.RlvaReplaceLockedAttachmentOnPointRestricted(label),
                            )
                        }
                        val sharedDetach = canDetachSharedFolderItem(rootIds, origin = origin)
                        if (!sharedDetach.isAllowed) return sharedDetach
                        if (enforceManualGlobalLocks) {
                            val unsharedDetach = canDetachUnsharedItem(rootIds)
                            if (!unsharedDetach.isAllowed) return unsharedDetach
                        }
                    }
                }
            } else {
                // Default-point (0) replace: target point cannot be resolved locally.
                // Block if any worn attachment holds a self-lock or point lock that could be displaced.
                if (hasUnresolvableReplaceLock(expandedExclude, origin = origin)) {
                    return Decision.Blocked(
                        reason = "Replacing at default point is restricted by RLVa",
                        typedReason = SessionNoticeReason.RlvaReplaceDefaultPointRestricted,
                    )
                }
            }
        }
        return Decision.Allowed
    }

    /**
     * Evaluate whether attaching (or replacing) an inventory attachment item identified by
     * [itemId] / [targetId] with explicit [intent] is permitted by RLVa.
     *
     * When the target item (or any of its identity aliases) is already worn, enforces
     * [canDetachInventoryItem] whenever [intent] is an explicit-point move ([AttachIntent.AddAtPoint])
     * or slot replacement ([AttachIntent.ReplaceAtPoint]) whose destination differs from the item's
     * current point (or whose current point is unknown). Non-displacing default-point stacking
     * ([AttachIntent.AddAtDefaultPoint]) skips the current-item detach check even when `currentPt`
     * is temporarily unknown, while still enforcing all attach restrictions (`@defaultwear=n`,
     * `@addattach=n`, `@addattach:<point>=n`, shared/unshared rules).
     *
     * When [intent] targets the default point (`0`), resolves any known attachment point from
     * [WornAttachmentTracker] and live [SceneStore] roots before evaluating `@defaultwear=n`,
     * per-point `@addattach:<point>=n` / `@attach:<point>=n`, per-point `@detach:<point>=n`,
     * and displaced-item locks. Excludes the target item's own identity aliases from displaced-item
     * replace checks.
     */
    fun canAttachInventoryItem(
        itemId: UUID,
        targetId: UUID,
        intent: AttachIntent,
        excludeItemIds: Set<UUID> = emptySet(),
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val seedIds = listOf(targetId, itemId)
        val itemAliases = collectObjectIdsForItems(seedIds, includeNameFallback = false)
        val sharedAttachDecision = canAttachSharedFolderItem(itemAliases, origin = origin)
        if (!sharedAttachDecision.isAllowed) {
            return sharedAttachDecision
        }
        if (origin == RlvaMutationOrigin.USER) {
            val unsharedAttachDecision = canAttachUnsharedItem(itemAliases, isWearable = false)
            if (!unsharedAttachDecision.isAllowed) {
                return unsharedAttachDecision
            }
        }
        val effectiveExclude = if (excludeItemIds.isEmpty()) itemAliases else itemAliases + excludeItemIds
        val currentPt = resolveKnownPointIdForItems(seedIds, itemAliases)
        val resolvedPt = if (intent.pointId > 0) {
            intent.pointId
        } else {
            currentPt ?: 0
        }
        val isWorn = isInventoryItemCurrentlyWorn(itemAliases)
        val movesFromCurrentPoint = when (intent) {
            AttachIntent.AddAtDefaultPoint -> false

            is AttachIntent.AddAtPoint,
            is AttachIntent.ReplaceAtPoint,
            -> currentPt == null || resolvedPt != currentPt
        }
        if (isWorn && movesFromCurrentPoint) {
            val detachDecision = canDetachInventoryItem(
                itemId = itemId,
                targetId = targetId,
                rawPointName = currentPt?.let(WornAttachmentTracker::canonicalNameForPointId).orEmpty(),
                origin = origin,
            )
            if (!detachDecision.isAllowed) {
                return detachDecision
            }
        }
        return canAttach(
            attachmentPt = resolvedPt,
            add = intent.add,
            excludeItemIds = effectiveExclude,
            origin = origin,
        )
    }

    /**
     * Evaluate whether attaching (or replacing) a rezzed world object identified by
     * [localId] / [worldObj] with explicit [intent] is permitted by RLVa.
     *
     * When the target scene object is already worn by the avatar, enforces [canDetachSceneObject]
     * whenever [intent] is an explicit-point move ([AttachIntent.AddAtPoint]) or slot replacement
     * ([AttachIntent.ReplaceAtPoint]) whose destination differs from its current point (or whose
     * current point is unknown). Non-displacing default-point stacking
     * ([AttachIntent.AddAtDefaultPoint]) skips the current-object detach check while still
     * enforcing destination attach rules.
     *
     * When [intent] targets the default point (`0`), resolves any known attachment point from
     * [SimObject.attachmentPoint], [WornAttachmentTracker], and live [SceneStore] roots before
     * evaluating locks. Excludes the object's own identity aliases from displaced-item replace checks.
     */
    fun canAttachWorldObject(
        localId: Long,
        worldObj: SimObject? = null,
        intent: AttachIntent,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val obj = worldObj ?: scene.get(localId)
        val root = obj?.let { scene.attachmentRoot(it) } ?: obj
        val objectIds = collectObjectIdsForSceneObject(obj, root)
        if (origin == RlvaMutationOrigin.USER) {
            val unsharedAttachDecision = canAttachUnsharedItem(objectIds, isWearable = false)
            if (!unsharedAttachDecision.isAllowed) {
                return unsharedAttachDecision
            }
        }
        val selfId = selfIdProvider()
        val currentPt =
            root?.attachmentPoint?.takeIf { it > 0 }
                ?: obj?.attachmentPoint?.takeIf { it > 0 }
                ?: root?.attachItemId?.let { wornAttachmentTracker.resolvePointId(it, scene, selfId) }?.takeIf { it > 0 }
                ?: obj?.attachItemId?.let { wornAttachmentTracker.resolvePointId(it, scene, selfId) }?.takeIf { it > 0 }
                ?: resolveKnownPointIdForItems(emptyList(), objectIds)
        val resolvedPt = if (intent.pointId > 0) {
            intent.pointId
        } else {
            currentPt ?: 0
        }
        val isWornBySelf = isSceneObjectWornBySelf(obj, root, objectIds)
        val movesFromCurrentPoint = when (intent) {
            AttachIntent.AddAtDefaultPoint -> false

            is AttachIntent.AddAtPoint,
            is AttachIntent.ReplaceAtPoint,
            -> currentPt == null || resolvedPt != currentPt
        }
        if (isWornBySelf && movesFromCurrentPoint) {
            val detachDecision = canDetachSceneObject(
                localId = root?.localId ?: localId,
                rawPointName = currentPt?.let(WornAttachmentTracker::canonicalNameForPointId).orEmpty(),
                origin = origin,
                worldObj = root ?: obj,
            )
            if (!detachDecision.isAllowed) {
                return detachDecision
            }
        }
        return canAttach(
            attachmentPt = resolvedPt,
            add = intent.add,
            excludeItemIds = objectIds,
            origin = origin,
        )
    }

    /**
     * Evaluate whether detaching an attachment identified by inventory [itemId] / [targetId] is
     * permitted for [origin] by global `@remattach=n` (manual [RlvaMutationOrigin.USER] only),
     * per-object `@detach=n` self-locks, per-point `@remattach:<point>=n` / `@detach:<point>=n`
     * locks, `#RLV` folder locks, and `@unsharedunwear=n` (manual only).
     */
    fun canDetachInventoryItem(
        itemId: UUID,
        targetId: UUID,
        rawPointName: String = "",
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision = canDetachInventoryItems(
        itemIds = listOf(targetId, itemId),
        rawPointName = rawPointName,
        origin = origin,
    )

    private fun canDetachInventoryItems(
        itemIds: Collection<UUID>,
        rawPointName: String = "",
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val enforceManualGlobalLocks = origin == RlvaMutationOrigin.USER
        if (enforceManualGlobalLocks && !rlva.canRemoveAttach()) {
            return Decision.Blocked(
                reason = "Detaching is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaDetachRestricted,
            )
        }
        val objectIds = collectObjectIdsForItems(itemIds, includeNameFallback = false)
        if (rlva.isAnyObjectDetachLocked(objectIds)) {
            return Decision.Blocked(
                reason = "Detaching this locked attachment is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaDetachLockedAttachmentRestricted,
            )
        }
        val resolvedPointId = resolveKnownPointIdForItems(itemIds, objectIds)
        val effectivePointName = rawPointName.trim().ifEmpty {
            resolvedPointId?.let(WornAttachmentTracker::canonicalNameForPointId).orEmpty()
        }
        val candidates = WornAttachmentTracker.rlvaCandidateNames(effectivePointName, resolvedPointId)
        if (candidates.any { !rlva.canDetachPoint(it) }) {
            val normalizedPoint = WornAttachmentTracker.normalizePointName(effectivePointName)
            return if (normalizedPoint.isNotEmpty()) {
                Decision.Blocked(
                    reason = "Detaching from $normalizedPoint is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaDetachPointRestricted(normalizedPoint),
                )
            } else {
                Decision.Blocked(
                    reason = "Detaching is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaDetachRestricted,
                )
            }
        }
        val sharedDetach = canDetachSharedFolderItem(objectIds, origin = origin)
        if (!sharedDetach.isAllowed) return sharedDetach
        if (enforceManualGlobalLocks) {
            val unsharedDetach = canDetachUnsharedItem(objectIds)
            if (!unsharedDetach.isAllowed) return unsharedDetach
        }
        return Decision.Allowed
    }

    /**
     * Evaluate whether detaching a scene attachment by [localId] (resolving linkset children to
     * their attachment root) is permitted for [origin] by global `@remattach=n` (manual
     * [RlvaMutationOrigin.USER] only), per-object `@detach=n` self-locks, per-point
     * `@remattach:<point>=n` / `@detach:<point>=n` locks, `#RLV` folder locks, and
     * `@unsharedunwear=n` (manual only).
     */
    fun canDetachSceneObject(
        localId: Long,
        rawPointName: String = "",
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
        worldObj: SimObject? = null,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val enforceManualGlobalLocks = origin == RlvaMutationOrigin.USER
        if (enforceManualGlobalLocks && !rlva.canRemoveAttach()) {
            return Decision.Blocked(
                reason = "Detaching is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaDetachRestricted,
            )
        }
        val obj = worldObj ?: scene.get(localId)
        val root = obj?.let { scene.attachmentRoot(it) } ?: obj
        val objectIds = collectObjectIdsForSceneObject(obj, root)
        if (rlva.isAnyObjectDetachLocked(objectIds)) {
            return Decision.Blocked(
                reason = "Detaching this locked attachment is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaDetachLockedAttachmentRestricted,
            )
        }
        val selfId = selfIdProvider()
        val resolvedPointId =
            root?.attachmentPoint?.takeIf { it > 0 }
                ?: obj?.attachmentPoint?.takeIf { it > 0 }
                ?: root?.attachItemId?.let { wornAttachmentTracker.resolvePointId(it, scene, selfId) }
                ?: obj?.attachItemId?.let { wornAttachmentTracker.resolvePointId(it, scene, selfId) }
        val effectivePointName = rawPointName.trim().ifEmpty {
            resolvedPointId?.let(WornAttachmentTracker::canonicalNameForPointId).orEmpty()
        }
        val candidates = WornAttachmentTracker.rlvaCandidateNames(effectivePointName, resolvedPointId)
        if (candidates.any { !rlva.canDetachPoint(it) }) {
            val normalizedPoint = WornAttachmentTracker.normalizePointName(effectivePointName)
            return if (normalizedPoint.isNotEmpty()) {
                Decision.Blocked(
                    reason = "Detaching from $normalizedPoint is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaDetachPointRestricted(normalizedPoint),
                )
            } else {
                Decision.Blocked(
                    reason = "Detaching is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaDetachRestricted,
                )
            }
        }
        val sharedDetach = canDetachSharedFolderItem(objectIds, origin = origin)
        if (!sharedDetach.isAllowed) return sharedDetach
        if (enforceManualGlobalLocks) {
            val unsharedDetach = canDetachUnsharedItem(objectIds)
            if (!unsharedDetach.isAllowed) return unsharedDetach
        }
        return Decision.Allowed
    }

    /**
     * Early-abort check for `detachAllAttachmentsResult`: aborts only on global `@remattach=n`
     * for [RlvaMutationOrigin.USER], never on per-object `@detach=n` self-locks.
     */
    fun canDetachAllGlobal(
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled || origin == RlvaMutationOrigin.SCRIPT) return Decision.Allowed
        return if (rlva.canRemoveAttach()) {
            Decision.Allowed
        } else {
            Decision.Blocked(
                reason = "Detaching is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaDetachRestricted,
            )
        }
    }

    /**
     * Evaluate whether `#RLV` forced attach of an attachment item in [folderPath] identified by
     * [itemIds] is permitted. Resolves the item's current attachment point and worn status before
     * evaluating destination attach rules: when the item is already worn and moves off its current
     * point (or replaces from an unknown current point), enforces [canDetachInventoryItem] for
     * [origin] before checking destination attach locks, while preserving same-point re-attach,
     * additive default-point attach with no point move, and [RlvaMutationOrigin.SCRIPT] bypass of
     * manual-only locks (`@addattach=n`, `@defaultwear=n`, `@remattach=n`, `@sharedwear`,
     * `@sharedunwear`, `@unsharedunwear=n`).
     */
    fun canAttachSharedItem(
        folderPath: String,
        itemIds: Collection<UUID>,
        replaceExisting: Boolean,
        explicitAttachmentPt: Int? = null,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.SCRIPT,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        if (!rlva.canAttachSharedFolder(folderPath, origin = origin)) {
            return Decision.Blocked(
                reason = "Attaching from #RLV/$folderPath is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaAttachSharedFolderRestricted(folderPath),
            )
        }
        val objectIds = collectObjectIdsForItems(itemIds, includeNameFallback = false)
        val currentPt = resolveKnownPointIdForItems(itemIds, objectIds)
        val folderPt = explicitAttachmentPt?.let { it and ATTACHMENT_POINT_MASK }?.takeIf { it > 0 }
            ?: RlvaEngine.parseAttachPointFromFolderPath(folderPath)
        val resolvedPt = folderPt ?: currentPt ?: 0
        val isWorn = isInventoryItemCurrentlyWorn(objectIds)
        val additiveDefaultNoPointMove = !replaceExisting && folderPt == null
        val movesFromCurrentPoint =
            !additiveDefaultNoPointMove && (currentPt == null || resolvedPt != currentPt)
        if (isWorn && movesFromCurrentPoint) {
            val detachDecision = canDetachInventoryItems(
                itemIds = itemIds,
                rawPointName = currentPt?.let(WornAttachmentTracker::canonicalNameForPointId).orEmpty(),
                origin = origin,
            )
            if (!detachDecision.isAllowed) {
                return detachDecision
            }
        }
        return canAttach(
            attachmentPt = resolvedPt,
            add = !replaceExisting,
            excludeItemIds = objectIds,
            origin = origin,
        )
    }

    /**
     * Evaluate whether `#RLV` forced detach of an attachment item in [folderPath] is permitted.
     * Enforces folder locks (`@detach:<folder>`, `@detachall`), per-object `@detach=n`
     * self-locks, and per-point `@remattach:<point>=n` / `@detach:<point>=n` locks while allowing
     * [RlvaMutationOrigin.SCRIPT] `#RLV` detach under manual-only locks (`@remattach=n`,
     * `@sharedunwear`, `@unsharedunwear=n`).
     */
    fun canDetachSharedItem(
        folderPath: String,
        itemId: UUID,
        targetId: UUID,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.SCRIPT,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        if (!rlva.canDetachSharedFolder(folderPath, origin = origin)) {
            return Decision.Blocked(
                reason = "Detaching from #RLV/$folderPath is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaDetachSharedFolderRestricted(folderPath),
            )
        }
        return canDetachInventoryItem(
            itemId = itemId,
            targetId = targetId,
            rawPointName = "",
            origin = origin,
        )
    }

    /**
     * Evaluate whether `#RLV` shared-folder wearing of a wearable in [folderPath] for [slot]
     * (with [incomingItemIds] and optional [replacedItemIds]) is permitted for [origin] by
     * `#RLV` folder attach locks, `@addoutfit` / `@remoutfit` layer locks, and `#RLV` folder
     * detach locks on any replaced wearables.
     */
    fun canAttachSharedWearable(
        folderPath: String,
        slot: WearableType,
        incomingItemIds: Collection<UUID>,
        replacedItemIds: Collection<UUID> = emptySet(),
        origin: RlvaMutationOrigin = RlvaMutationOrigin.SCRIPT,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        if (!rlva.canAttachSharedFolder(folderPath, origin = origin)) {
            return Decision.Blocked(
                reason = "Attaching from #RLV/$folderPath is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaAttachSharedFolderRestricted(folderPath),
            )
        }
        return canWearWearable(
            slot = slot,
            incomingItemIds = incomingItemIds,
            replacedItemIds = replacedItemIds,
            origin = origin,
        )
    }

    /**
     * Evaluate whether `#RLV` shared-folder removal of a wearable in [folderPath] for [slot]
     * identified by [itemIds] is permitted for [origin] by body-part protection, `#RLV` folder
     * detach locks (both [folderPath] and any `#RLV` folder containing [itemIds]), and
     * `@remoutfit` layer locks.
     */
    fun canDetachSharedWearable(
        folderPath: String,
        slot: WearableType,
        itemIds: Collection<UUID>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.SCRIPT,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        if (slot.isBodyPart) {
            return Decision.Blocked(
                reason = "Removing ${slot.label} is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaRemoveWearableRestricted(slot),
            )
        }
        if (!rlva.canDetachSharedFolder(folderPath, origin = origin)) {
            return Decision.Blocked(
                reason = "Detaching from #RLV/$folderPath is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaDetachSharedFolderRestricted(folderPath),
            )
        }
        return canRemoveWearable(
            slot = slot,
            itemIds = itemIds,
            origin = origin,
        )
    }

    /**
     * Evaluate whether attaching/wearing any inventory item in [itemIds] is permitted for [origin]
     * by `#RLV` folder attach locks (bare `@attach=n`, exact `@attach` / `@attachover`, recursive
     * `@attachall` / `@attachallover`, and for [RlvaMutationOrigin.USER] only, `@sharedwear`).
     * Items outside `#RLV` are unaffected.
     */
    fun canAttachSharedFolderItem(
        itemIds: Collection<UUID>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled || itemIds.isEmpty()) return Decision.Allowed
        for (path in resolveSharedFolderPathsForItems(itemIds)) {
            if (!rlva.canAttachSharedFolder(path, origin = origin)) {
                val displayPath = if (path.isEmpty()) RlvaEngine.SHARED_ROOT_NAME else "${RlvaEngine.SHARED_ROOT_NAME}/$path"
                return Decision.Blocked(
                    reason = "Attaching from $displayPath is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaAttachSharedFolderRestricted(path),
                )
            }
        }
        return Decision.Allowed
    }

    /**
     * Evaluate whether detaching/unwearing any inventory item in [itemIds] is permitted for
     * [origin] by `#RLV` folder detach locks (exact `@detach`, recursive `@detachall`, and for
     * [RlvaMutationOrigin.USER] only, `@sharedunwear`). Items outside `#RLV` are unaffected.
     */
    fun canDetachSharedFolderItem(
        itemIds: Collection<UUID>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled || itemIds.isEmpty()) return Decision.Allowed
        for (path in resolveSharedFolderPathsForItems(itemIds)) {
            if (!rlva.canDetachSharedFolder(path, origin = origin)) {
                val displayPath = if (path.isEmpty()) RlvaEngine.SHARED_ROOT_NAME else "${RlvaEngine.SHARED_ROOT_NAME}/$path"
                return Decision.Blocked(
                    reason = "Detaching from $displayPath is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaDetachSharedFolderRestricted(path),
                )
            }
        }
        return Decision.Allowed
    }

    /**
     * Evaluate whether wearing a wearable in [slot] (with [incomingItemIds], optional
     * [incomingFolderId] for brand-new items not yet created in inventory, and optional
     * [replacedItemIds]) is permitted for [origin] by `@addoutfit`, `@remoutfit`, `#RLV`
     * folder locks, and (for [RlvaMutationOrigin.USER] only) `@unsharedwear` / `@unsharedunwear`.
     */
    fun canWearWearable(
        slot: WearableType,
        incomingItemIds: Collection<UUID>,
        replacedItemIds: Collection<UUID> = emptySet(),
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
        incomingFolderId: UUID? = null,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val enforceManualGlobalLocks = origin == RlvaMutationOrigin.USER
        val layerName = slot.rlvaName
        val addAllowed = if (enforceManualGlobalLocks) {
            rlva.canAddOutfit(layerName)
        } else {
            rlva.canAddOutfitLayer(layerName)
        }
        val removeAllowed = if (replacedItemIds.isEmpty()) {
            true
        } else if (enforceManualGlobalLocks) {
            rlva.canRemoveOutfit(layerName)
        } else {
            rlva.canRemoveOutfitLayer(layerName)
        }
        if (!addAllowed || !removeAllowed) {
            return Decision.Blocked(
                reason = "Outfit changes are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaOutfitRestricted,
            )
        }
        if (incomingItemIds.isEmpty() && incomingFolderId != null) {
            val folderAttachDecision = canAttachIncomingFolder(incomingFolderId, origin = origin)
            if (!folderAttachDecision.isAllowed) return folderAttachDecision
        } else {
            val attachDecision = canAttachSharedFolderItem(incomingItemIds, origin = origin)
            if (!attachDecision.isAllowed) return attachDecision
            if (enforceManualGlobalLocks) {
                val unsharedAttachDecision = canAttachUnsharedItem(incomingItemIds, isWearable = true)
                if (!unsharedAttachDecision.isAllowed) return unsharedAttachDecision
            }
        }
        if (replacedItemIds.isNotEmpty()) {
            val detachDecision = canDetachSharedFolderItem(replacedItemIds, origin = origin)
            if (!detachDecision.isAllowed) return detachDecision
            if (enforceManualGlobalLocks) {
                val unsharedDetachDecision = canDetachUnsharedItem(replacedItemIds, slot = slot)
                if (!unsharedDetachDecision.isAllowed) return unsharedDetachDecision
            }
        }
        return Decision.Allowed
    }

    private fun canAttachIncomingFolder(
        folderId: UUID,
        origin: RlvaMutationOrigin,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val paths = inventoryProvider().rlvSharedFolderIndex.pathsForFolderId(folderId)
        if (paths.isNotEmpty()) {
            for (path in paths) {
                if (!rlva.canAttachSharedFolder(path, origin = origin)) {
                    val displayPath = if (path.isEmpty()) RlvaEngine.SHARED_ROOT_NAME else "${RlvaEngine.SHARED_ROOT_NAME}/$path"
                    return Decision.Blocked(
                        reason = "Attaching from $displayPath is restricted by RLVa",
                        typedReason = SessionNoticeReason.RlvaAttachSharedFolderRestricted(path),
                    )
                }
            }
            return Decision.Allowed
        }
        if (origin == RlvaMutationOrigin.USER && !rlva.canAttachUnshared()) {
            return Decision.Blocked(
                reason = "Wearing items outside #RLV is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaOutfitRestricted,
            )
        }
        return Decision.Allowed
    }

    /**
     * Evaluate whether removing a wearable in [slot] identified by [itemIds] is permitted for
     * [origin] by `@remoutfit`, `#RLV` folder detach locks, and (for [RlvaMutationOrigin.USER]
     * only) `@unsharedunwear`.
     */
    fun canRemoveWearable(
        slot: WearableType,
        itemIds: Collection<UUID>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val enforceManualGlobalLocks = origin == RlvaMutationOrigin.USER
        val removeAllowed = if (enforceManualGlobalLocks) {
            rlva.canRemoveOutfit(slot.rlvaName)
        } else {
            rlva.canRemoveOutfitLayer(slot.rlvaName)
        }
        if (!removeAllowed) {
            return Decision.Blocked(
                reason = "Removing ${slot.label} is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaRemoveWearableRestricted(slot),
            )
        }
        val sharedDecision = canDetachSharedFolderItem(itemIds, origin = origin)
        if (!sharedDecision.isAllowed) return sharedDecision
        return if (enforceManualGlobalLocks) {
            canDetachUnsharedItem(itemIds, slot = slot)
        } else {
            Decision.Allowed
        }
    }

    /**
     * Evaluate whether modifying or reordering an already-worn wearable in [slot] identified by
     * [itemIds] is permitted for [origin] by `@addoutfit`, `@remoutfit`, `#RLV` folder detach
     * locks, and (for [RlvaMutationOrigin.USER] only) `@unsharedunwear`.
     */
    fun canModifyWearable(
        slot: WearableType,
        itemIds: Collection<UUID>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val enforceManualGlobalLocks = origin == RlvaMutationOrigin.USER
        val layerName = slot.rlvaName
        val outfitAllowed = if (enforceManualGlobalLocks) {
            rlva.canModifyOutfit() && rlva.canAddOutfit(layerName) && rlva.canRemoveOutfit(layerName)
        } else {
            rlva.canAddOutfitLayer(layerName) && rlva.canRemoveOutfitLayer(layerName)
        }
        if (!outfitAllowed) {
            return Decision.Blocked(
                reason = "Outfit changes are restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaOutfitRestricted,
            )
        }
        val sharedDecision = canDetachSharedFolderItem(itemIds, origin = origin)
        if (!sharedDecision.isAllowed) return sharedDecision
        return if (enforceManualGlobalLocks) {
            canDetachUnsharedItem(itemIds, slot = slot)
        } else {
            Decision.Allowed
        }
    }

    /**
     * Evaluate whether manually wearing/attaching an item outside `#RLV` is permitted by `@unsharedwear=n`.
     * Items inside a visible `#RLV` folder are unaffected and remain governed by shared-folder rules.
     */
    fun canAttachUnsharedItem(
        itemIds: Collection<UUID>,
        isWearable: Boolean = false,
    ): Decision {
        if (!rlva.enabled || rlva.canAttachUnshared() || itemIds.isEmpty()) return Decision.Allowed
        if (resolveSharedFolderPathsForItems(itemIds).isNotEmpty()) return Decision.Allowed
        return if (isWearable) {
            Decision.Blocked(
                reason = "Wearing items outside #RLV is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaOutfitRestricted,
            )
        } else {
            Decision.Blocked(
                reason = "Attaching items outside #RLV is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaAttachObjectsRestricted,
            )
        }
    }

    /**
     * Evaluate whether manually detaching/unwearing an item outside `#RLV` is permitted by `@unsharedunwear=n`.
     * Items inside a visible `#RLV` folder are unaffected and remain governed by shared-folder rules.
     */
    fun canDetachUnsharedItem(
        itemIds: Collection<UUID>,
        slot: WearableType? = null,
    ): Decision {
        if (!rlva.enabled || rlva.canDetachUnshared() || itemIds.isEmpty()) return Decision.Allowed
        if (resolveSharedFolderPathsForItems(itemIds).isNotEmpty()) return Decision.Allowed
        return if (slot != null) {
            Decision.Blocked(
                reason = "Removing ${slot.label} outside #RLV is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaRemoveWearableRestricted(slot),
            )
        } else {
            Decision.Blocked(
                reason = "Detaching items outside #RLV is restricted by RLVa",
                typedReason = SessionNoticeReason.RlvaDetachRestricted,
            )
        }
    }

    data class WearableDetachPartition(
        val locked: List<WornWearable>,
        val removable: List<WornWearable>,
        val firstBlocked: Decision.Blocked?,
    )

    /** Partition [layers] into `#RLV`-locked / `@unsharedunwear`-locked vs detachable wearables in a single pass. */
    fun partitionDetachableWearables(
        layers: List<WornWearable>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): WearableDetachPartition {
        if (!rlva.enabled || layers.isEmpty()) {
            return WearableDetachPartition(emptyList(), layers, null)
        }
        val checkUnshared = origin == RlvaMutationOrigin.USER
        val locked = ArrayList<WornWearable>()
        val removable = ArrayList<WornWearable>(layers.size)
        var firstBlocked: Decision.Blocked? = null
        for (worn in layers) {
            val sharedDecision = canDetachSharedFolderItem(listOf(worn.itemId), origin = origin)
            val decision = if (sharedDecision.isAllowed && checkUnshared) {
                canDetachUnsharedItem(listOf(worn.itemId), slot = worn.wearableType)
            } else {
                sharedDecision
            }
            if (decision is Decision.Blocked) {
                if (firstBlocked == null) firstBlocked = decision
                locked += worn
            } else {
                removable += worn
            }
        }
        return WearableDetachPartition(locked, removable, firstBlocked)
    }

    /**
     * Evaluate whether `@detachme=force` issued by [issuingObjectId] is permitted for [origin].
     * Bypasses only restrictions owned by the issuing object (and its linkset/item aliases) while
     * enforcing attachment point locks (`@detach:<point>=n` / `@remattach:<point>=n`) and `#RLV`
     * folder detach locks held by other objects.
     */
    fun canForceDetachSelf(
        issuingObjectId: UUID,
        sceneObj: SimObject? = null,
        rootObj: SimObject? = null,
        itemId: UUID? = null,
        targetId: UUID? = null,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.SCRIPT,
    ): Decision {
        if (!rlva.enabled) return Decision.Allowed
        val excludedIds = LinkedHashSet<UUID>()
        excludedIds += issuingObjectId
        if (sceneObj != null || rootObj != null) {
            excludedIds.addAll(collectObjectIdsForSceneObject(sceneObj, rootObj))
        }
        val invSeedIds = listOfNotNull(targetId, itemId)
        if (invSeedIds.isNotEmpty()) {
            excludedIds.addAll(collectObjectIdsForItems(invSeedIds, includeNameFallback = false))
        }
        val selfId = selfIdProvider()
        val resolvedPointId =
            rootObj?.attachmentPoint?.takeIf { it > 0 }
                ?: sceneObj?.attachmentPoint?.takeIf { it > 0 }
                ?: rootObj?.attachItemId?.let { wornAttachmentTracker.resolvePointId(it, scene, selfId) }?.takeIf { it > 0 }
                ?: sceneObj?.attachItemId?.let { wornAttachmentTracker.resolvePointId(it, scene, selfId) }?.takeIf { it > 0 }
                ?: resolveKnownPointIdForItems(listOfNotNull(targetId, itemId, issuingObjectId), excludedIds)
        if (resolvedPointId != null && resolvedPointId > 0) {
            val canonicalPoint = WornAttachmentTracker.canonicalNameForPointId(resolvedPointId).orEmpty()
            val candidates = WornAttachmentTracker.rlvaCandidateNames(canonicalPoint, resolvedPointId)
            if (candidates.any { !rlva.canDetachPointExcluding(it, excludedIds) }) {
                val normalizedPoint = WornAttachmentTracker.normalizePointName(canonicalPoint)
                return if (normalizedPoint.isNotEmpty()) {
                    Decision.Blocked(
                        reason = "Detaching from $normalizedPoint is restricted by RLVa",
                        typedReason = SessionNoticeReason.RlvaDetachPointRestricted(normalizedPoint),
                    )
                } else {
                    Decision.Blocked(
                        reason = "Detaching is restricted by RLVa",
                        typedReason = SessionNoticeReason.RlvaDetachRestricted,
                    )
                }
            }
        }
        for (path in resolveSharedFolderPathsForItems(excludedIds)) {
            if (!rlva.canDetachSharedFolderExcluding(path, excludedIds, origin = origin)) {
                val displayPath = if (path.isEmpty()) RlvaEngine.SHARED_ROOT_NAME else "${RlvaEngine.SHARED_ROOT_NAME}/$path"
                return Decision.Blocked(
                    reason = "Detaching from $displayPath is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaDetachSharedFolderRestricted(path),
                )
            }
        }
        return Decision.Allowed
    }

    private fun resolveSharedFolderPathsForItems(itemIds: Collection<UUID>): List<String> {
        if (itemIds.isEmpty()) return emptyList()
        return rlva.findSharedFolderPathsForItemIds(inventoryProvider(), itemIds)
    }

    /**
     * Collect all object identity aliases associated with inventory [itemId] / [targetId]
     * (expanded COF link IDs, live `SimObject` matched by `attachItemId` or `fullId`, linkset
     * root/child prims, and optional object-properties name match fallback).
     */
    fun collectObjectIdsForItem(
        itemId: UUID,
        targetId: UUID,
        includeNameFallback: Boolean = false,
    ): Set<UUID> = collectObjectIdsForItems(listOf(targetId, itemId), includeNameFallback = includeNameFallback)

    private fun collectObjectIdsForItems(
        itemIds: Collection<UUID>,
        includeNameFallback: Boolean = false,
    ): Set<UUID> {
        val seedIds = LinkedHashSet<UUID>()
        seedIds.addAll(itemIds)
        if (seedIds.isEmpty()) return emptySet()
        val out = LinkedHashSet<UUID>()
        out.addAll(seedIds)
        out.addAll(expandAttachmentItemIds(seedIds))

        val selfLocalId = selfIdProvider()?.let { scene.findByFullId(it)?.localId }
        val matchedRoots = LinkedHashSet<Long>()

        fun addSceneObject(obj: SimObject) {
            obj.fullId?.let { out += it }
            obj.attachItemId?.let { out += it }
            val root = scene.attachmentRoot(obj) ?: obj
            root.fullId?.let { out += it }
            root.attachItemId?.let { out += it }
            matchedRoots += root.localId
        }

        for (id in seedIds) {
            scene.findByAttachItemId(id, ownerLocalId = selfLocalId)?.let(::addSceneObject)
            scene.findByFullId(id)?.let(::addSceneObject)
        }

        if (selfLocalId != null) {
            val inv = if (includeNameFallback) inventoryProvider() else null
            val itemName = if (inv != null) {
                seedIds.firstNotNullOfOrNull { id -> inv.findItem(id)?.name?.takeIf { it.isNotBlank() } }
            } else {
                null
            }
            val attachedObjs = scene.bodyAttachmentsOf(selfLocalId) + scene.wornHudCandidates(selfLocalId).flatMap(scene::members)
            for (obj in attachedObjs) {
                val fullId = obj.fullId
                val attachItemId = obj.attachItemId
                val rootLocalId = (scene.attachmentRoot(obj) ?: obj).localId
                val idMatches =
                    (attachItemId != null && attachItemId in out) ||
                        (fullId != null && fullId in out) ||
                        rootLocalId in matchedRoots
                val nameMatches =
                    includeNameFallback &&
                        itemName != null &&
                        fullId != null &&
                        objectNameProvider(fullId)?.equals(itemName, ignoreCase = true) == true
                if (idMatches || nameMatches) {
                    addSceneObject(obj)
                }
            }
            // Second pass to capture any sibling child prims whose root was added in the first pass.
            if (matchedRoots.isNotEmpty()) {
                for (obj in attachedObjs) {
                    val rootLocalId = (scene.attachmentRoot(obj) ?: obj).localId
                    if (rootLocalId in matchedRoots) {
                        obj.fullId?.let { out += it }
                        obj.attachItemId?.let { out += it }
                    }
                }
            }
        }
        return out
    }

    private fun resolveKnownPointIdForItems(
        itemIds: Collection<UUID>,
        objectIds: Set<UUID>,
    ): Int? {
        val selfId = selfIdProvider()
        for (id in itemIds) {
            wornAttachmentTracker.resolvePointId(id, scene, selfId)?.takeIf { it > 0 }?.let { return it }
        }
        for (id in objectIds) {
            if (id in itemIds) continue
            wornAttachmentTracker.resolvePointId(id, scene, selfId)?.takeIf { it > 0 }?.let { return it }
        }
        return findLiveAttachmentPointId(objectIds)
    }

    /** Collect all object identity aliases for a scene object and its attachment linkset. */
    fun collectObjectIdsForSceneObject(
        obj: SimObject?,
        root: SimObject?,
    ): Set<UUID> {
        val out = LinkedHashSet<UUID>()
        obj?.fullId?.let { out += it }
        obj?.attachItemId?.let { out += it }
        root?.fullId?.let { out += it }
        root?.attachItemId?.let { out += it }
        val attachItemId = root?.attachItemId ?: obj?.attachItemId
        if (attachItemId != null) {
            out.addAll(expandAttachmentItemIds(setOf(attachItemId)))
        }
        val targetRoot = root ?: obj
        if (targetRoot != null) {
            out.addAll(collectObjectIdsForSceneRoot(targetRoot))
        }
        return out
    }

    /** Collect all object identity aliases for a detached inventory item and optional scene object. */
    fun collectDetachedItemReleaseIds(
        itemId: UUID,
        targetId: UUID,
        sceneObj: SimObject? = null,
        rootObj: SimObject? = null,
    ): Set<UUID> {
        val ids = LinkedHashSet<UUID>()
        ids.addAll(collectObjectIdsForItem(itemId, targetId, includeNameFallback = true))
        if (sceneObj != null || rootObj != null) {
            ids.addAll(collectObjectIdsForSceneObject(sceneObj, rootObj))
        }
        return ids
    }

    /** Release all RLVa restrictions owned by any identity alias of a detached item and return any `@notify` effects. */
    fun releaseDetachedItem(
        itemId: UUID,
        targetId: UUID,
        sceneObj: SimObject? = null,
        rootObj: SimObject? = null,
    ): List<RlvaEffect> {
        val ids = collectDetachedItemReleaseIds(itemId, targetId, sceneObj, rootObj)
        return rlva.releaseObjectsWithEffects(ids)
    }

    /** Release all RLVa restrictions owned by any identity alias of a detached scene object and return any `@notify` effects. */
    fun releaseDetachedSceneObject(
        obj: SimObject?,
        root: SimObject?,
    ): List<RlvaEffect> {
        val ids = collectObjectIdsForSceneObject(obj, root)
        return rlva.releaseObjectsWithEffects(ids)
    }

    private fun hasUnresolvableReplaceLock(
        excludedIds: Set<UUID>,
        origin: RlvaMutationOrigin = RlvaMutationOrigin.USER,
    ): Boolean {
        val checkUnshared = origin == RlvaMutationOrigin.USER
        val selfLockedIds = rlva.selfDetachLockedObjectIds()
        if (selfLockedIds.any { it !in excludedIds }) {
            return true
        }
        val selfId = selfIdProvider()
        val selfLocalId = selfId?.let { scene.findByFullId(it)?.localId }
        var hasUnknownPointWornAttachment = false
        val seenItemIds = HashSet<UUID>()

        if (selfLocalId != null) {
            for (root in selfAttachmentRoots(selfLocalId)) {
                if (isRecentlyDetachedSceneObject(root)) continue
                val rootIds = collectObjectIdsForSceneRoot(root)
                if (rootIds.any { it in excludedIds }) continue
                root.attachItemId?.let { seenItemIds += it }
                if (rlva.isAnyObjectDetachLocked(rootIds)) return true
                if (!canDetachSharedFolderItem(rootIds, origin = origin).isAllowed) return true
                if (checkUnshared && !canDetachUnsharedItem(rootIds).isAllowed) return true
                val pt = root.attachmentPoint
                if (pt > 0) {
                    val candidates = WornAttachmentTracker.rlvaCandidateNames("", pt)
                    if (candidates.any { !rlva.canDetachPoint(it) }) return true
                } else {
                    hasUnknownPointWornAttachment = true
                }
            }
        }

        for (attachedId in attachedItemIdsProvider()) {
            if (attachedId in excludedIds || attachedId in seenItemIds) continue
            val ids = collectObjectIdsForItem(attachedId, attachedId, includeNameFallback = false)
            if (ids.any { it in excludedIds }) continue
            if (rlva.isAnyObjectDetachLocked(ids)) return true
            if (!canDetachSharedFolderItem(ids, origin = origin).isAllowed) return true
            if (checkUnshared && !canDetachUnsharedItem(ids).isAllowed) return true
            val pt = wornAttachmentTracker.resolvePointId(attachedId, scene, selfId)
            if (pt != null && pt > 0) {
                val candidates = WornAttachmentTracker.rlvaCandidateNames("", pt)
                if (candidates.any { !rlva.canDetachPoint(it) }) return true
            } else {
                hasUnknownPointWornAttachment = true
            }
        }

        if (hasUnknownPointWornAttachment && rlva.hasAnyPointDetachLock(WornAttachmentTracker::isKnownPointName)) {
            return true
        }
        return false
    }

    private fun isInventoryItemCurrentlyWorn(itemAliases: Set<UUID>): Boolean {
        if (itemAliases.isEmpty()) return false
        if (attachedItemIdsProvider().any { it in itemAliases }) return true
        if (itemAliases.any { wornAttachmentTracker.fallbackPointId(it) != null }) return true
        val selfLocalId = selfIdProvider()?.let { scene.findByFullId(it)?.localId }
        if (selfLocalId != null) {
            for (root in selfAttachmentRoots(selfLocalId)) {
                if (isRecentlyDetachedSceneObject(root)) continue
                val rootIds = collectObjectIdsForSceneRoot(root)
                if (rootIds.any { it in itemAliases }) return true
            }
        }
        return false
    }

    private fun isSceneObjectWornBySelf(
        obj: SimObject?,
        root: SimObject?,
        objectIds: Set<UUID>,
    ): Boolean {
        val target = root ?: obj
        if (target?.isAvatar == true) return false
        val selfLocalId = selfIdProvider()?.let { scene.findByFullId(it)?.localId }
        if (selfLocalId != null) {
            if (root?.parentId == selfLocalId || obj?.parentId == selfLocalId) return true
            if (target != null && selfAttachmentRoots(selfLocalId).any { it.localId == target.localId }) return true
        }
        if (objectIds.isNotEmpty() && attachedItemIdsProvider().any { it in objectIds }) return true
        return false
    }

    private fun selfAttachmentRoots(selfLocalId: Long): List<SimObject> {
        val out = ArrayList<SimObject>()
        val seen = HashSet<Long>()
        for (hud in scene.wornHudCandidates(selfLocalId)) {
            if (hud.parentId == selfLocalId && seen.add(hud.localId)) {
                out += hud
            }
        }
        for (obj in scene.bodyAttachmentsOf(selfLocalId)) {
            if (obj.parentId == selfLocalId && obj.attachmentPoint > 0 && seen.add(obj.localId)) {
                out += obj
            }
        }
        return out
    }

    private fun collectObjectIdsForSceneRoot(
        root: SimObject,
    ): Set<UUID> {
        if (root.isAvatar) return emptySet()
        val out = LinkedHashSet<UUID>()
        for (obj in scene.members(root)) {
            obj.fullId?.let { out += it }
            obj.attachItemId?.let {
                out += it
                out.addAll(expandAttachmentItemIds(setOf(it)))
            }
        }
        return out
    }

    private fun findLiveAttachmentPointId(objectIds: Set<UUID>): Int? {
        val selfLocalId = selfIdProvider()?.let { scene.findByFullId(it)?.localId }
        for (id in objectIds) {
            val obj = scene.findByAttachItemId(id, ownerLocalId = selfLocalId) ?: scene.findByFullId(id) ?: continue
            val root = scene.attachmentRoot(obj) ?: obj
            if (root.attachmentPoint > 0) return root.attachmentPoint
            if (obj.attachmentPoint > 0) return obj.attachmentPoint
        }
        return null
    }

    companion object {
        private const val ATTACHMENT_POINT_MASK = 0x7F
    }
}
