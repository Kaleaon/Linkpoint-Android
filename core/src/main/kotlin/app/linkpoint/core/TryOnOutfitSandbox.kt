package app.linkpoint.core

import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableLayerOrderCodec
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.tools.ActiveGesture
import java.util.UUID
import kotlin.math.roundToInt

/** Snapshot record for a single worn attachment at baseline or current state. */
data class TryOnAttachmentRecord(
    val itemId: UUID,
    val name: String,
    val pointId: Int,
    val pointLabel: String,
    val arcScore: Int? = null,
)

/**
 * In-memory baseline snapshot of the resident's appearance captured before any try-on mutation.
 *
 * Captures COF link targets and BoM layer order from [OutfitLinkPlanner], live attachment points
 * from [WornAttachmentTracker], worn wearable stacks, and baseline ARC scores from
 * [AvatarComplexityReport] without creating any inventory folders or links.
 */
data class TryOnOutfitSnapshot(
    val capturedAtMs: Long,
    val baseOutfitFolderId: UUID?,
    val cofTargetIds: Set<UUID>,
    val wearableOrderDescriptions: Map<UUID, String>,
    val wearablesBySlot: Map<WearableType, List<WornWearable>>,
    val attachmentsByItemId: Map<UUID, TryOnAttachmentRecord>,
    val totalArcScore: Int? = null,
    val arcByItemId: Map<UUID, Int> = emptyMap(),
    val arcByPointId: Map<Int, Int> = emptyMap(),
)

/** Classification of an attachment change between baseline and current appearance. */
enum class TryOnAttachmentDiffKind {
    ADDED,
    DISPLACED,
    REMOVED,
}

/** Slot-level diff entry for an attachment change. */
data class TryOnAttachmentDiffEntry(
    val pointId: Int,
    val pointLabel: String,
    val kind: TryOnAttachmentDiffKind,
    val addedItemId: UUID? = null,
    val addedName: String? = null,
    val displacedItemId: UUID? = null,
    val displacedName: String? = null,
    val arcDelta: Int? = null,
)

/** Classification of a wearable or BoM alpha layer change between baseline and current appearance. */
enum class TryOnWearableDiffKind {
    ADDED,
    REPLACED,
    REMOVED,
    LAYER_REORDERED,
}

/** Slot-level diff entry for a wearable or BoM layer change. */
data class TryOnWearableDiffEntry(
    val slot: WearableType,
    val kind: TryOnWearableDiffKind,
    val itemId: UUID,
    val itemName: String,
    val previousItemId: UUID? = null,
    val previousItemName: String? = null,
    val previousLayerIndex: Int? = null,
    val currentLayerIndex: Int? = null,
)

/** Total Avatar Rendering Cost (ARC) comparison between baseline and current appearance. */
data class TryOnComplexitySummary(
    val baselineArc: Int?,
    val currentArc: Int?,
    val deltaArc: Int?,
    val percentDelta: Int?,
)

/** Reactive slot-level diff between a [TryOnOutfitSnapshot] baseline and live appearance state. */
data class TryOnOutfitDiff(
    val attachmentDiffs: List<TryOnAttachmentDiffEntry>,
    val wearableDiffs: List<TryOnWearableDiffEntry>,
    val complexity: TryOnComplexitySummary,
) {
    val changedSlotCount: Int
        get() = attachmentDiffs.size + wearableDiffs.size

    val hasChanges: Boolean
        get() = changedSlotCount > 0
}

/** Describes a single attachment or wearable slot whose revert was blocked by RLVa. */
data class TryOnBlockedSlot(
    val slotLabel: String,
    val reason: String,
    val pointId: Int? = null,
    val wearableType: WearableType? = null,
    val itemId: UUID? = null,
)

/** Describes a single baseline attachment or wearable item that could not be resolved from inventory during revert. */
data class TryOnUnresolvedItem(
    val itemId: UUID,
    val label: String,
)

/** Typed failure classification for [TryOnRevertResult] so UI layers can render localized notices. */
enum class TryOnRevertFailureReason {
    NOT_CONNECTED,
    COF_SYNC_FAILED,
}

/** Outcome of reverting appearance back to a [TryOnOutfitSnapshot] baseline. */
data class TryOnRevertResult(
    val restoredAttachmentCount: Int = 0,
    val detachedAttachmentCount: Int = 0,
    val restoredWearableSlotCount: Int = 0,
    val blockedSlots: List<TryOnBlockedSlot> = emptyList(),
    val unresolvedItems: List<TryOnUnresolvedItem> = emptyList(),
    val failureMessage: String? = null,
    val failureReason: TryOnRevertFailureReason? = null,
    val skippedAttachmentIds: Set<UUID> = emptySet(),
    val attachmentLimitMessage: String? = null,
    val skippedWearableIds: Set<UUID> = emptySet(),
    val wearableLimitMessage: String? = null,
) {
    val isFullRevert: Boolean
        get() = failureReason == null &&
            failureMessage == null &&
            blockedSlots.isEmpty() &&
            unresolvedItems.isEmpty() &&
            skippedAttachmentIds.isEmpty() &&
            skippedWearableIds.isEmpty()

    val isPartialRevert: Boolean
        get() = failureReason == null &&
            failureMessage == null &&
            (
                blockedSlots.isNotEmpty() ||
                    unresolvedItems.isNotEmpty() ||
                    skippedAttachmentIds.isNotEmpty() ||
                    skippedWearableIds.isNotEmpty()
                )
}

/**
 * Pure snapshot capture and slot-level diff engine for the in-memory Try-On Sandbox.
 */
object TryOnOutfitSandbox {
    private const val ASSET_TYPE_OBJECT = 6
    private const val ASSET_TYPE_MESH = 49

    internal fun captureSnapshot(
        inventory: InventoryState,
        cofId: UUID?,
        baseOutfitFolderId: UUID?,
        wornWearables: Map<WearableType, List<WornWearable>>,
        attachedItemIds: Set<UUID>,
        wornAttachmentTracker: WornAttachmentTracker,
        scene: SceneStore,
        selfId: UUID?,
        confirmedMissingItemIds: Set<UUID> = emptySet(),
        activeGestures: List<ActiveGesture> = emptyList(),
        complexityReport: AvatarComplexityReport? = null,
        resolveWearableSlot: (InventoryItem, InventoryState) -> WearableType? = { item, inv -> inv.resolveWearableType(item) },
        nowMs: Long = System.currentTimeMillis(),
    ): TryOnOutfitSnapshot {
        val linkPlan = OutfitLinkPlanner.plan(
            inventory = inventory,
            cofId = cofId,
            wornWearables = wornWearables,
            confirmedMissingItemIds = confirmedMissingItemIds,
            activeGestures = activeGestures,
            resolveWearableSlot = resolveWearableSlot,
        )
        val arcByItemId = buildArcByItemId(complexityReport)
        val arcByPointId = buildArcByPointId(complexityReport)
        val attachments = collectCurrentAttachments(
            inventory = inventory,
            cofId = cofId,
            attachedItemIds = attachedItemIds,
            wornAttachmentTracker = wornAttachmentTracker,
            scene = scene,
            selfId = selfId,
            complexityReport = complexityReport,
            resolveWearableSlot = resolveWearableSlot,
        )
        val copiedWearables = LinkedHashMap<WearableType, List<WornWearable>>(wornWearables.size)
        for ((slot, layers) in wornWearables.entries.sortedBy { it.key.code }) {
            if (layers.isNotEmpty()) {
                copiedWearables[slot] = layers.toList()
            }
        }
        return TryOnOutfitSnapshot(
            capturedAtMs = nowMs,
            baseOutfitFolderId = baseOutfitFolderId,
            cofTargetIds = linkPlan.desiredLinksByTarget.keys.toSet(),
            wearableOrderDescriptions = linkPlan.desiredWearableDescriptions.toMap(),
            wearablesBySlot = copiedWearables,
            attachmentsByItemId = attachments,
            totalArcScore = complexityReport?.score,
            arcByItemId = arcByItemId,
            arcByPointId = arcByPointId,
        )
    }

    internal fun collectCurrentAttachments(
        inventory: InventoryState,
        cofId: UUID?,
        attachedItemIds: Set<UUID>,
        wornAttachmentTracker: WornAttachmentTracker,
        scene: SceneStore,
        selfId: UUID?,
        complexityReport: AvatarComplexityReport? = null,
        resolveWearableSlot: (InventoryItem, InventoryState) -> WearableType? = { item, inv -> inv.resolveWearableType(item) },
    ): Map<UUID, TryOnAttachmentRecord> {
        val arcByItemId = buildArcByItemId(complexityReport)
        val nameByComplexityItemId = buildComplexityNameByItemId(complexityReport)
        val out = LinkedHashMap<UUID, TryOnAttachmentRecord>()

        // Classify live roots before consulting tracker/COF aliases. A temporary object must
        // not become a durable restore target through stale inventory links, and a world
        // object's full UUID is not an AttachItemID.
        val selfLocalId = selfId?.takeUnless { it == Messages.NULL_UUID }
            ?.let(scene::findByFullId)
            ?.takeIf { it.isAvatar && it.localId > 0L }
            ?.localId
        val liveRoots = if (selfLocalId != null) {
            (scene.bodyAttachmentsOf(selfLocalId) + scene.wornHudCandidates(selfLocalId)).filter {
                it.parentId == selfLocalId && it.attachmentPoint > 0
            }
        } else {
            emptyList()
        }
        val temporaryItemIds = HashSet<UUID>()
        val permanentItemIds = HashSet<UUID>()
        val worldOnlyIds = HashSet<UUID>()
        for (obj in liveRoots) {
            val attachedId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
            if (obj.isTemporaryOnRez || attachedId == null) {
                obj.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { val _ = worldOnlyIds.add(it) }
            }
            if (attachedId != null) {
                val targetId = inventory.findItem(attachedId)?.let(inventory::linkTargetId) ?: attachedId
                val ids = if (obj.isTemporaryOnRez) temporaryItemIds else permanentItemIds
                val _ = ids.add(attachedId)
                val _ = ids.add(targetId)
            }
        }

        fun addAttachment(rawId: UUID, fallbackName: String?, livePointId: Int?) {
            if (rawId == Messages.NULL_UUID) return
            val invItem = inventory.findItem(rawId)
            val resolved = invItem?.let { inventory.resolveItem(it) }
            val targetId = if (invItem != null) inventory.linkTargetId(invItem) else rawId
            if (targetId == Messages.NULL_UUID) return
            val hasPermanentRoot = rawId in permanentItemIds || targetId in permanentItemIds
            if (!hasPermanentRoot && (rawId in temporaryItemIds || targetId in temporaryItemIds)) return
            if (!hasPermanentRoot && (rawId in worldOnlyIds || targetId in worldOnlyIds) &&
                (resolved == null || (resolved.assetType != ASSET_TYPE_OBJECT && resolved.assetType != ASSET_TYPE_MESH))
            ) {
                return
            }
            if (invItem != null && resolveWearableSlot(invItem, inventory) != null) return
            val pointId = livePointId?.takeIf { it > 0 }
                ?: wornAttachmentTracker.resolvePointId(targetId, scene, selfId)
                ?: wornAttachmentTracker.resolvePointId(rawId, scene, selfId)
                ?: 0
            val existing = out[targetId]
            // A real live permanent root outranks later tracker/COF aliases (including
            // a temporary copy of the same item at another point).
            val effectivePointId = livePointId?.takeIf { it > 0 }
                ?: existing?.pointId?.takeIf { it > 0 }
                ?: pointId
            val resolvedName = resolved?.name?.takeIf { it.isNotBlank() }
                ?: invItem?.name?.takeIf { it.isNotBlank() }
                ?: fallbackName?.takeIf { it.isNotBlank() }
                ?: nameByComplexityItemId[targetId]
                ?: nameByComplexityItemId[rawId]
                ?: existing?.name
                ?: "Attachment"
            val arc = arcByItemId[targetId] ?: arcByItemId[rawId] ?: existing?.arcScore
            out[targetId] = TryOnAttachmentRecord(
                itemId = targetId,
                name = resolvedName,
                pointId = effectivePointId,
                pointLabel = formatAttachmentPointLabel(effectivePointId),
                arcScore = arc,
            )
        }

        // 1. Live, non-temporary scene roots with actual AttachItemIDs.
        for (obj in liveRoots) {
            if (obj.isTemporaryOnRez) continue
            val attachId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID } ?: continue
            addAttachment(
                rawId = attachId,
                fallbackName = null,
                livePointId = obj.attachmentPoint,
            )
        }

        // 2. Tracked worn attachment IDs from session reconciler.
        for (itemId in attachedItemIds) {
            addAttachment(rawId = itemId, fallbackName = null, livePointId = null)
        }

        // 3. COF object/mesh attachment links not yet reflected in scene roots.
        if (cofId != null) {
            for (cofEntry in inventory.items[cofId].orEmpty()) {
                val effType = inventory.effectiveAssetType(cofEntry)
                if (effType != ASSET_TYPE_OBJECT && effType != ASSET_TYPE_MESH) continue
                if (resolveWearableSlot(cofEntry, inventory) != null) continue
                val targetId = inventory.validatedLinkTargetId(cofEntry) ?: continue
                addAttachment(
                    rawId = targetId,
                    fallbackName = cofEntry.name,
                    livePointId = null,
                )
            }
        }

        return out
    }

    /**
     * Compute a deterministic slot-level diff between [baseline] and current wearables,
     * attachments, and optional [currentComplexity].
     */
    fun computeDiff(
        baseline: TryOnOutfitSnapshot,
        currentWearables: Map<WearableType, List<WornWearable>>,
        currentAttachments: Map<UUID, TryOnAttachmentRecord>,
        currentComplexity: AvatarComplexityReport? = null,
    ): TryOnOutfitDiff {
        val currentArcByItem = buildArcByItemId(currentComplexity)
        val attachmentDiffs = computeAttachmentDiffs(
            baseline = baseline,
            currentAttachments = currentAttachments,
            currentArcByItem = currentArcByItem,
        )
        val wearableDiffs = computeWearableDiffs(
            baselineWearables = baseline.wearablesBySlot,
            currentWearables = currentWearables,
        )
        val baselineArc = baseline.totalArcScore
        val currentArc = currentComplexity?.score
        val deltaArc = if (baselineArc != null && currentArc != null) currentArc - baselineArc else null
        val percentDelta = if (baselineArc != null && baselineArc > 0 && deltaArc != null) {
            ((deltaArc.toDouble() / baselineArc.toDouble()) * 100.0).roundToInt()
        } else {
            null
        }
        return TryOnOutfitDiff(
            attachmentDiffs = attachmentDiffs,
            wearableDiffs = wearableDiffs,
            complexity = TryOnComplexitySummary(
                baselineArc = baselineArc,
                currentArc = currentArc,
                deltaArc = deltaArc,
                percentDelta = percentDelta,
            ),
        )
    }

    internal fun sanitizeAttachmentPointId(pointId: Int): Int = pointId.coerceAtLeast(0) and 0x7F

    internal fun isMovedAttachmentPoint(
        baseRec: TryOnAttachmentRecord,
        curRec: TryOnAttachmentRecord,
    ): Boolean {
        val basePoint = sanitizeAttachmentPointId(baseRec.pointId)
        val curPoint = sanitizeAttachmentPointId(curRec.pointId)
        return basePoint > 0 && curPoint > 0 && curPoint != basePoint
    }

    private fun computeAttachmentDiffs(
        baseline: TryOnOutfitSnapshot,
        currentAttachments: Map<UUID, TryOnAttachmentRecord>,
        currentArcByItem: Map<UUID, Int>,
    ): List<TryOnAttachmentDiffEntry> {
        val removedBaselineByPoint = HashMap<Int, MutableList<TryOnAttachmentRecord>>()
        val removedBaselineAll = ArrayList<TryOnAttachmentRecord>()
        for ((itemId, baseRec) in baseline.attachmentsByItemId) {
            val curRec = currentAttachments[itemId]
            if (curRec == null || isMovedAttachmentPoint(baseRec, curRec)) {
                removedBaselineAll += baseRec
                val basePoint = sanitizeAttachmentPointId(baseRec.pointId)
                if (basePoint > 0) {
                    val _ = removedBaselineByPoint.getOrPut(basePoint) { ArrayList() }.add(baseRec)
                }
            }
        }

        val pairedRemovedIds = HashSet<UUID>()
        val entries = ArrayList<TryOnAttachmentDiffEntry>()

        for ((itemId, curRec) in currentAttachments) {
            val baseRec = baseline.attachmentsByItemId[itemId]
            if (baseRec != null && !isMovedAttachmentPoint(baseRec, curRec)) continue
            val currentArc = curRec.arcScore ?: currentArcByItem[itemId]
            val curPoint = sanitizeAttachmentPointId(curRec.pointId)
            val displaced = if (curPoint > 0) {
                removedBaselineByPoint[curPoint]?.firstOrNull { it.itemId !in pairedRemovedIds }
            } else {
                null
            }
            if (displaced != null) {
                pairedRemovedIds += displaced.itemId
                val baseArc = displaced.arcScore ?: baseline.arcByItemId[displaced.itemId]
                val arcDelta = when {
                    currentArc != null && baseArc != null -> currentArc - baseArc
                    currentArc != null -> currentArc
                    baseArc != null -> -baseArc
                    else -> null
                }
                entries += TryOnAttachmentDiffEntry(
                    pointId = curRec.pointId,
                    pointLabel = curRec.pointLabel,
                    kind = TryOnAttachmentDiffKind.DISPLACED,
                    addedItemId = curRec.itemId,
                    addedName = curRec.name,
                    displacedItemId = displaced.itemId,
                    displacedName = displaced.name,
                    arcDelta = arcDelta,
                )
            } else {
                entries += TryOnAttachmentDiffEntry(
                    pointId = curRec.pointId,
                    pointLabel = curRec.pointLabel,
                    kind = TryOnAttachmentDiffKind.ADDED,
                    addedItemId = curRec.itemId,
                    addedName = curRec.name,
                    arcDelta = currentArc,
                )
            }
        }

        for (removed in removedBaselineAll) {
            if (removed.itemId in pairedRemovedIds) continue
            val baseArc = removed.arcScore ?: baseline.arcByItemId[removed.itemId]
            entries += TryOnAttachmentDiffEntry(
                pointId = removed.pointId,
                pointLabel = removed.pointLabel,
                kind = TryOnAttachmentDiffKind.REMOVED,
                displacedItemId = removed.itemId,
                displacedName = removed.name,
                arcDelta = baseArc?.let { -it },
            )
        }

        entries.sortWith(
            compareBy<TryOnAttachmentDiffEntry> {
                when (it.kind) {
                    TryOnAttachmentDiffKind.DISPLACED -> 0
                    TryOnAttachmentDiffKind.ADDED -> 1
                    TryOnAttachmentDiffKind.REMOVED -> 2
                }
            }.thenByDescending { it.arcDelta ?: Int.MIN_VALUE }
                .thenBy { it.pointLabel },
        )
        return entries
    }

    private fun computeWearableDiffs(
        baselineWearables: Map<WearableType, List<WornWearable>>,
        currentWearables: Map<WearableType, List<WornWearable>>,
    ): List<TryOnWearableDiffEntry> {
        val allSlots = (baselineWearables.keys + currentWearables.keys).sortedBy { it.code }
        val entries = ArrayList<TryOnWearableDiffEntry>()

        for (slot in allSlots) {
            val baseList = baselineWearables[slot].orEmpty().filter { it.itemId != Messages.NULL_UUID }
            val curList = currentWearables[slot].orEmpty().filter { it.itemId != Messages.NULL_UUID }

            if (!slot.allowsMultipleLayers) {
                val baseItem = baseList.firstOrNull()
                val curItem = curList.firstOrNull()
                if (baseItem?.itemId == curItem?.itemId) continue
                when {
                    baseItem != null && curItem != null -> {
                        entries += TryOnWearableDiffEntry(
                            slot = slot,
                            kind = TryOnWearableDiffKind.REPLACED,
                            itemId = curItem.itemId,
                            itemName = curItem.name.ifBlank { slot.label },
                            previousItemId = baseItem.itemId,
                            previousItemName = baseItem.name.ifBlank { slot.label },
                            previousLayerIndex = 0,
                            currentLayerIndex = 0,
                        )
                    }

                    curItem != null -> {
                        entries += TryOnWearableDiffEntry(
                            slot = slot,
                            kind = TryOnWearableDiffKind.ADDED,
                            itemId = curItem.itemId,
                            itemName = curItem.name.ifBlank { slot.label },
                            currentLayerIndex = 0,
                        )
                    }

                    baseItem != null -> {
                        entries += TryOnWearableDiffEntry(
                            slot = slot,
                            kind = TryOnWearableDiffKind.REMOVED,
                            itemId = baseItem.itemId,
                            itemName = baseItem.name.ifBlank { slot.label },
                            previousItemId = baseItem.itemId,
                            previousItemName = baseItem.name.ifBlank { slot.label },
                            previousLayerIndex = 0,
                        )
                    }
                }
                continue
            }

            // Stackable wearable / BoM / Alpha layer slot: detect added, removed, and reordered layers.
            val baseIndexById = HashMap<UUID, Int>(baseList.size)
            for ((idx, item) in baseList.withIndex()) {
                baseIndexById.putIfAbsent(item.itemId, idx)
            }
            val curIds = HashSet<UUID>(curList.size)
            for ((idx, item) in curList.withIndex()) {
                curIds += item.itemId
                val prevIdx = baseIndexById[item.itemId]
                if (prevIdx == null) {
                    entries += TryOnWearableDiffEntry(
                        slot = slot,
                        kind = TryOnWearableDiffKind.ADDED,
                        itemId = item.itemId,
                        itemName = item.name.ifBlank { slot.label },
                        currentLayerIndex = idx,
                    )
                } else if (prevIdx != idx) {
                    entries += TryOnWearableDiffEntry(
                        slot = slot,
                        kind = TryOnWearableDiffKind.LAYER_REORDERED,
                        itemId = item.itemId,
                        itemName = item.name.ifBlank { slot.label },
                        previousItemId = item.itemId,
                        previousItemName = item.name.ifBlank { slot.label },
                        previousLayerIndex = prevIdx,
                        currentLayerIndex = idx,
                    )
                }
            }
            for ((idx, baseItem) in baseList.withIndex()) {
                if (baseItem.itemId !in curIds) {
                    entries += TryOnWearableDiffEntry(
                        slot = slot,
                        kind = TryOnWearableDiffKind.REMOVED,
                        itemId = baseItem.itemId,
                        itemName = baseItem.name.ifBlank { slot.label },
                        previousItemId = baseItem.itemId,
                        previousItemName = baseItem.name.ifBlank { slot.label },
                        previousLayerIndex = idx,
                    )
                }
            }
        }

        // Prioritize Alpha layers first so alpha mask changes stand out, then by wearable type code.
        entries.sortWith(
            compareBy<TryOnWearableDiffEntry> { if (it.slot == WearableType.ALPHA) 0 else 1 }
                .thenBy { it.slot.code }
                .thenBy { it.currentLayerIndex ?: it.previousLayerIndex ?: Int.MAX_VALUE },
        )
        return entries
    }

    internal fun buildArcByItemId(report: AvatarComplexityReport?): Map<UUID, Int> {
        if (report == null || report.attachments.isEmpty()) return emptyMap()
        val map = HashMap<UUID, Int>(report.attachments.size * 2)
        for (att in report.attachments) {
            att.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { id ->
                map[id] = (map[id] ?: 0) + att.score
            }
            att.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { id ->
                if (id !in map) {
                    map[id] = att.score
                }
            }
        }
        return map
    }

    private fun buildArcByPointId(report: AvatarComplexityReport?): Map<Int, Int> {
        if (report == null || report.attachments.isEmpty()) return emptyMap()
        val map = HashMap<Int, Int>()
        for (att in report.attachments) {
            if (att.attachmentPoint > 0) {
                map[att.attachmentPoint] = (map[att.attachmentPoint] ?: 0) + att.score
            }
        }
        return map
    }

    private fun buildComplexityNameByItemId(report: AvatarComplexityReport?): Map<UUID, String> {
        if (report == null || report.attachments.isEmpty()) return emptyMap()
        val map = HashMap<UUID, String>(report.attachments.size * 2)
        for (att in report.attachments) {
            val name = att.displayName?.takeIf { it.isNotBlank() } ?: continue
            att.attachItemId?.takeUnless { it == Messages.NULL_UUID }?.let { map.putIfAbsent(it, name) }
            att.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { map.putIfAbsent(it, name) }
        }
        return map
    }

    /** Human-readable title-case attachment point label (e.g. "Chest", "Right Hand"). */
    fun formatAttachmentPointLabel(pointId: Int): String {
        if (pointId <= 0) return "Attachment"
        val raw = AttachmentPoints.nameOf(pointId).takeIf { it.isNotBlank() && it != "Default" }
            ?: AttachmentPoint.of(pointId)?.name
            ?: WornAttachmentTracker.canonicalNameForPointId(pointId)
            ?: "Point #$pointId"
        return raw.split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                if (word.equals("hud", ignoreCase = true)) {
                    "HUD"
                } else {
                    word.replaceFirstChar { ch -> ch.uppercaseChar() }
                }
            }
    }

    /** Build COF wearable order description map from a [TryOnOutfitSnapshot] for exact BoM restore. */
    internal fun resolveBaselineWearableDescriptions(snapshot: TryOnOutfitSnapshot): Map<UUID, String> {
        val out = LinkedHashMap<UUID, String>(snapshot.wearableOrderDescriptions)
        for ((slot, layers) in snapshot.wearablesBySlot) {
            if (!slot.allowsMultipleLayers) continue
            for ((index, worn) in layers.withIndex()) {
                if (worn.itemId == Messages.NULL_UUID) continue
                WearableLayerOrderCodec.format(slot, index)?.let { formatted ->
                    out[worn.itemId] = formatted
                }
            }
        }
        return out
    }
}
