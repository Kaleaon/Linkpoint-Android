package app.linkpoint.core

import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import java.util.UUID

/**
 * A live permanent (non-temporary) attachment observed in the scene or tracked by the
 * session attachment reconciler.
 */
data class LiveWornAttachment(
    val itemId: UUID,
    val name: String = "",
    val pointId: Int = 0,
)

/**
 * Classified snapshot of live permanent attachments gathered from scene roots and
 * tracked session attachment IDs.
 *
 * [isInitialized] is `true` when either the avatar root is present in the scene or
 * tracked attachment IDs are non-empty. When `false`, callers such as [OutfitLinkPlanner]
 * must not treat [attachmentsByTargetId] as authoritative evidence that COF attachments
 * were detached.
 */
internal data class LivePermanentAttachmentSnapshot(
    val attachmentsByTargetId: Map<UUID, LiveWornAttachment>,
    val isInitialized: Boolean,
    val temporaryItemIds: Set<UUID>,
    val permanentItemIds: Set<UUID>,
    val worldOnlyIds: Set<UUID>,
) {
    /**
     * Convert this snapshot into the nullable input expected by [OutfitLinkPlanner.plan].
     * Returns `null` when live attachment state is not yet initialized so valid COF
     * attachment links are preserved.
     */
    fun toPlannerInputOrNull(): List<LiveWornAttachment>? = if (isInitialized) attachmentsByTargetId.values.toList() else null
}

/**
 * Shared collector for live permanent (non-temporary) attachments used by both
 * [ViewerSession] outfit save/update flows and [TryOnOutfitSandbox.collectCurrentAttachments].
 *
 * Inspects live scene attachment roots (body + HUD) and tracked worn attachment IDs while
 * excluding `isTemporaryOnRez` objects, non-inventory world UUIDs, recently detached items,
 * and wearable items.
 */
internal object LivePermanentAttachmentCollector {
    private const val ASSET_TYPE_OBJECT: Int = 6
    private const val ASSET_TYPE_MESH: Int = 49

    fun collect(
        inventory: InventoryState,
        attachedItemIds: Set<UUID>,
        scene: SceneStore,
        selfId: UUID?,
        resolveWearableSlot: (InventoryItem, InventoryState) -> WearableType? = { item, inv -> inv.resolveWearableType(item) },
        isRecentlyDetachedSceneObject: (SimObject) -> Boolean = { false },
        isRecentlyDetachedId: (UUID) -> Boolean = { false },
        fallbackNameByItemId: Map<UUID, String> = emptyMap(),
    ): LivePermanentAttachmentSnapshot {
        val selfLocalId = selfId?.takeUnless { it == Messages.NULL_UUID }
            ?.let(scene::findByFullId)
            ?.takeIf { it.isAvatar && it.localId > 0L }
            ?.localId
        val liveRoots = if (selfLocalId != null) {
            (scene.bodyAttachmentsOf(selfLocalId) + scene.wornHudCandidates(selfLocalId))
                .asSequence()
                .filter {
                    it.parentId == selfLocalId &&
                        it.attachmentPoint > 0 &&
                        !isRecentlyDetachedSceneObject(it)
                }
                .sortedWith(
                    compareBy<SimObject>(
                        { it.attachmentPoint },
                        { it.attachItemId?.toString().orEmpty() },
                        { it.localId },
                    ),
                )
                .toList()
        } else {
            emptyList()
        }

        val temporaryItemIds = HashSet<UUID>()
        val permanentItemIds = HashSet<UUID>()
        val worldOnlyIds = HashSet<UUID>()
        for (obj in liveRoots) {
            val attachedId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
            if (obj.isTemporaryOnRez || attachedId == null) {
                obj.fullId?.takeUnless { it == Messages.NULL_UUID }?.let { worldOnlyIds += it }
            }
            if (attachedId != null) {
                val targetId = inventory.findItem(attachedId)?.let(inventory::linkTargetId) ?: attachedId
                val ids = if (obj.isTemporaryOnRez) temporaryItemIds else permanentItemIds
                ids += attachedId
                ids += targetId
            }
        }

        val out = LinkedHashMap<UUID, LiveWornAttachment>()

        fun addAttachment(rawId: UUID, livePointId: Int?) {
            if (rawId == Messages.NULL_UUID) return
            if (isRecentlyDetachedId(rawId)) return
            val invItem = inventory.findItem(rawId)
            val resolved = invItem?.let { inventory.resolveItem(it) }
            val targetId = if (invItem != null) {
                inventory.validatedLinkTargetId(invItem) ?: return
            } else {
                rawId
            }
            if (targetId == Messages.NULL_UUID) return
            if (isRecentlyDetachedId(targetId)) return
            if (isExcludedAlias(rawId, targetId, resolved, temporaryItemIds, permanentItemIds, worldOnlyIds)) {
                return
            }
            if (invItem != null && resolveWearableSlot(invItem, inventory) != null) return
            val existing = out[targetId]
            val effectivePointId = livePointId?.takeIf { it > 0 }
                ?: existing?.pointId?.takeIf { it > 0 }
                ?: 0
            val resolvedName = resolved?.name?.takeIf { it.isNotBlank() }
                ?: invItem?.name?.takeIf { it.isNotBlank() }
                ?: fallbackNameByItemId[targetId]?.takeIf { it.isNotBlank() }
                ?: fallbackNameByItemId[rawId]?.takeIf { it.isNotBlank() }
                ?: existing?.name?.takeIf { it.isNotBlank() }
                ?: ""
            out[targetId] = LiveWornAttachment(
                itemId = targetId,
                name = resolvedName,
                pointId = effectivePointId,
            )
        }

        // 1. Live, non-temporary scene roots with actual AttachItemIDs.
        for (obj in liveRoots) {
            if (obj.isTemporaryOnRez) continue
            val attachId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID } ?: continue
            addAttachment(
                rawId = attachId,
                livePointId = obj.attachmentPoint,
            )
        }

        // 2. Tracked worn attachment IDs from session reconciler in deterministic order.
        val sortedAttachedIds = attachedItemIds.sortedBy { it.toString() }
        for (itemId in sortedAttachedIds) {
            addAttachment(rawId = itemId, livePointId = null)
        }

        return LivePermanentAttachmentSnapshot(
            attachmentsByTargetId = out,
            isInitialized = selfLocalId != null || attachedItemIds.isNotEmpty(),
            temporaryItemIds = temporaryItemIds,
            permanentItemIds = permanentItemIds,
            worldOnlyIds = worldOnlyIds,
        )
    }

    internal fun isExcludedAlias(
        rawId: UUID,
        targetId: UUID,
        resolved: InventoryItem?,
        temporaryItemIds: Set<UUID>,
        permanentItemIds: Set<UUID>,
        worldOnlyIds: Set<UUID>,
    ): Boolean {
        val hasPermanentRoot = rawId in permanentItemIds || targetId in permanentItemIds
        if (!hasPermanentRoot && (rawId in temporaryItemIds || targetId in temporaryItemIds)) {
            return true
        }
        if (!hasPermanentRoot &&
            (rawId in worldOnlyIds || targetId in worldOnlyIds) &&
            (resolved == null || (resolved.assetType != ASSET_TYPE_OBJECT && resolved.assetType != ASSET_TYPE_MESH))
        ) {
            return true
        }
        return false
    }
}
