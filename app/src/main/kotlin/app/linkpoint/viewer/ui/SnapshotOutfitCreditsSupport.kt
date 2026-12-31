package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.DisplayNameFormat
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.world.SnapshotOutfitCredit
import java.util.UUID

/**
 * Captures the avatar's currently worn wearables and attachments from [session] without performing
 * any blocking network calls. HUD attachments are marked `isHud = true` and `included = false`
 * by default so private HUDs never leak into public credits unless explicitly opted in.
 */
internal fun captureSnapshotOutfitCredits(session: ViewerSession): List<SnapshotOutfitCredit> {
    val selfObj = session.selfId?.let { session.scene.findByFullId(it) }
    val liveAttachments = if (selfObj != null) {
        val bodyRoots = session.scene.bodyAttachmentsOf(selfObj.localId)
            .filter { it.parentId == selfObj.localId && it.attachmentPoint > 0 }
        val hudRoots = session.scene.wornHudCandidates(selfObj.localId)
            .filter { it.parentId == selfObj.localId && it.attachmentPoint > 0 }
        bodyRoots + hudRoots
    } else {
        emptyList()
    }
    return collectSnapshotOutfitCredits(
        wornWearables = session.wornWearables.value,
        wornAttachmentIds = session.wornAttachmentIds.value,
        inventory = session.inventory.value,
        avatarNames = session.avatarNames.value,
        knownNames = session.knownNames.value,
        resolveAttachmentPointId = session::resolveAttachmentPointId,
        liveSceneAttachments = liveAttachments,
    )
}

/**
 * Pure, non-blocking collector for worn wearables and attachments using cached resident names.
 */
internal fun collectSnapshotOutfitCredits(
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    inventory: InventoryState,
    avatarNames: Map<UUID, AvatarName>,
    knownNames: Map<UUID, String>,
    resolveAttachmentPointId: (UUID) -> Int? = { null },
    liveSceneAttachments: List<SimObject> = emptyList(),
): List<SnapshotOutfitCredit> {
    val out = ArrayList<SnapshotOutfitCredit>()
    val seenWearableIds = HashSet<UUID>()

    // 1. Worn wearables in deterministic WearableType order.
    for (wearableType in WearableType.entries) {
        val layers = wornWearables[wearableType].orEmpty()
        for (wearable in layers) {
            if (wearable.itemId != Messages.NULL_UUID && !seenWearableIds.add(wearable.itemId)) {
                continue
            }
            val rawItem = wearable.itemId.takeUnless { it == Messages.NULL_UUID }?.let { inventory.findItem(it) }
                ?: wearable.assetId.takeUnless { it == Messages.NULL_UUID }?.let { inventory.findItemByAssetId(it) }
            val resolvedItem = unwrapInventoryLink(rawItem, inventory)
            val itemName = wearable.name.trim()
                .ifEmpty { resolvedItem?.name?.trim().orEmpty() }
                .ifEmpty { wearableType.label }
            val creatorUuid = resolvedItem?.creatorId?.takeUnless { it == Messages.NULL_UUID }
            val creatorName = resolveCachedCreatorName(creatorUuid, avatarNames, knownNames)
            out += SnapshotOutfitCredit(
                itemName = itemName,
                slot = wearableType.label,
                creatorName = creatorName,
                creatorId = creatorUuid?.toString(),
                isHud = false,
                included = true,
            )
        }
    }

    // 2. Live scene attachment roots attached to self (non-HUD body attachments + HUDs).
    val seenAttachmentItemIds = HashSet<UUID>()
    val seenSceneLocalIds = HashSet<Long>()
    for (obj in liveSceneAttachments) {
        if (obj.attachmentPoint <= 0 || !seenSceneLocalIds.add(obj.localId)) continue
        val pointId = obj.attachmentPoint
        val isHud = AttachmentPoint.isHud(pointId)
        val pointName = AttachmentPoint.of(pointId)?.name ?: if (isHud) "HUD" else "Attachment"
        val attachItemId = obj.attachItemId?.takeUnless { it == Messages.NULL_UUID }
        val rawItem = attachItemId?.let { inventory.findItem(it) }
        val resolvedItem = unwrapInventoryLink(rawItem, inventory)
        if (attachItemId != null) {
            seenAttachmentItemIds += attachItemId
        }
        resolvedItem?.id?.let { seenAttachmentItemIds += it }

        val itemName = resolvedItem?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: rawItem?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: continue
        val creatorUuid = resolvedItem?.creatorId?.takeUnless { it == Messages.NULL_UUID }
        val creatorName = resolveCachedCreatorName(creatorUuid, avatarNames, knownNames)
        out += SnapshotOutfitCredit(
            itemName = itemName,
            slot = if (isHud) "HUD · $pointName" else pointName,
            creatorName = creatorName,
            creatorId = creatorUuid?.toString(),
            isHud = isHud,
            included = !isHud,
        )
    }

    // 3. Session-tracked worn attachment item IDs not already represented by live scene roots.
    for (itemId in wornAttachmentIds) {
        if (itemId == Messages.NULL_UUID || itemId in seenAttachmentItemIds) continue
        val rawItem = inventory.findItem(itemId)
        val resolvedItem = unwrapInventoryLink(rawItem, inventory)
        val targetId = resolvedItem?.id ?: itemId
        if (targetId in seenAttachmentItemIds) continue
        seenAttachmentItemIds += itemId
        seenAttachmentItemIds += targetId

        val itemName = resolvedItem?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: rawItem?.name?.trim()?.takeIf { it.isNotEmpty() }
            ?: continue
        val pointId = resolveAttachmentPointId(itemId) ?: resolveAttachmentPointId(targetId) ?: 0
        val isHud = AttachmentPoint.isHud(pointId)
        val pointName = AttachmentPoint.of(pointId)?.name ?: if (isHud) "HUD" else "Attachment"
        val creatorUuid = resolvedItem?.creatorId?.takeUnless { it == Messages.NULL_UUID }
        val creatorName = resolveCachedCreatorName(creatorUuid, avatarNames, knownNames)
        out += SnapshotOutfitCredit(
            itemName = itemName,
            slot = if (isHud) "HUD · $pointName" else pointName,
            creatorName = creatorName,
            creatorId = creatorUuid?.toString(),
            isHud = isHud,
            included = !isHud,
        )
    }

    return out
}

/**
 * Fill in any previously uncached creator display names once [avatarNames] or [knownNames] updates,
 * preserving the user's per-item [SnapshotOutfitCredit.included] selections.
 */
internal fun refreshCachedCreatorNames(
    credits: List<SnapshotOutfitCredit>,
    avatarNames: Map<UUID, AvatarName>,
    knownNames: Map<UUID, String>,
): List<SnapshotOutfitCredit> {
    var changed = false
    val updated = credits.map { credit ->
        if (credit.normalizedCreatorName() != null) {
            credit
        } else {
            val creatorUuid = credit.normalizedCreatorId()?.let { raw ->
                runCatching { UUID.fromString(raw) }.getOrNull()
            }
            val resolved = resolveCachedCreatorName(creatorUuid, avatarNames, knownNames)
            if (resolved != null) {
                changed = true
                credit.copy(creatorName = resolved)
            } else {
                credit
            }
        }
    }
    return if (changed) updated else credits
}

internal fun resolveCachedCreatorName(
    creatorId: UUID?,
    avatarNames: Map<UUID, AvatarName>,
    knownNames: Map<UUID, String>,
): String? {
    if (creatorId == null || creatorId == Messages.NULL_UUID) return null
    val fromAvatarNames = avatarNames[creatorId]
        ?.format(DisplayNameFormat.DISPLAY_NAME_ONLY)
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    if (fromAvatarNames != null) return fromAvatarNames
    return knownNames[creatorId]?.trim()?.takeIf { it.isNotEmpty() }
}

private fun unwrapInventoryLink(
    item: InventoryItem?,
    inventory: InventoryState,
): InventoryItem? {
    if (item == null) return null
    if (!item.isLink) return item
    val targetId = inventory.linkTargetId(item)
    return inventory.findItem(targetId) ?: item
}
