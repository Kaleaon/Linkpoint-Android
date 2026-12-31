package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.PendingWearableEditRequest
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.CancellationException
import java.util.UUID

private fun defaultAttachmentPointLabel(pt: Int): String = AttachmentPoints.ALL.firstOrNull { it.first == pt }?.second.orEmpty().ifBlank { "Point $pt" }

/**
 * Resolve the worn attachment point label (e.g. `"Chest"` or `"HUD Top Right"`) for a COF
 * attachment item by correlating its inventory UUID against live scene objects via `AttachItemID`,
 * with an optional [resolveTrackedPointId] fallback backed by `WornAttachmentTracker`.
 * Falls back to [fallback] (`"Attachment"`) when neither source has a point ID yet.
 */
fun resolveWornAttachmentLabel(
    item: InventoryItem,
    scene: SceneStore,
    fallback: String,
    resolveTrackedPointId: ((UUID) -> Int?)? = null,
    ownerLocalId: Long? = null,
    pointLabelResolver: (Int) -> String = ::defaultAttachmentPointLabel,
): String {
    val targetId = item.assetId ?: item.id
    val liveObj =
        scene.findByAttachItemId(targetId, ownerLocalId = ownerLocalId)
            ?: if (item.id != targetId) scene.findByAttachItemId(item.id, ownerLocalId = ownerLocalId) else null
    val pt =
        liveObj?.attachmentPoint?.takeIf { it > 0 }
            ?: resolveTrackedPointId?.invoke(targetId)?.takeIf { it > 0 }
            ?: (if (item.id != targetId) resolveTrackedPointId?.invoke(item.id)?.takeIf { it > 0 } else null)
            ?: 0
    return if (pt > 0) pointLabelResolver(pt) else fallback
}

data class MergedWornAttachment(
    val key: String,
    val name: String,
    val inventoryItem: InventoryItem? = null,
    val detachItemId: UUID? = null,
    val localId: Long? = null,
    val attachmentPoint: Int = 0,
    val testTagId: String,
    val isTemporary: Boolean = false,
)

fun resolveLiveWornAttachmentLocalId(
    entry: MergedWornAttachment,
    scene: SceneStore,
    ownerLocalId: Long? = null,
): Long? {
    entry.localId?.let { id ->
        if (scene.get(id) != null) return id
    }
    entry.detachItemId?.let { id ->
        scene.findByAttachItemId(id, ownerLocalId = ownerLocalId)?.localId?.let { return it }
    }
    entry.inventoryItem?.let { item ->
        val targetId = item.assetId ?: item.id
        scene.findByAttachItemId(targetId, ownerLocalId = ownerLocalId)?.localId?.let { return it }
        if (item.id != targetId) {
            scene.findByAttachItemId(item.id, ownerLocalId = ownerLocalId)?.localId?.let { return it }
        }
    }
    return null
}

fun resolveWornAttachmentRevealItemId(entry: MergedWornAttachment): UUID? {
    if (entry.inventoryItem != null) return entry.inventoryItem.id
    if (entry.isTemporary) return null
    return entry.detachItemId
}

fun matchAttachmentComplexity(
    entry: MergedWornAttachment,
    report: AvatarComplexityReport?,
): AttachmentComplexity? {
    val attachments = report?.attachments
    if (attachments.isNullOrEmpty()) return null
    entry.localId?.let { localId ->
        attachments.firstOrNull { it.localId == localId }?.let { return it }
    }
    entry.detachItemId?.let { detachId ->
        attachments.firstOrNull { it.attachItemId == detachId }?.let { return it }
    }
    entry.inventoryItem?.let { item ->
        val targetId = item.assetId ?: item.id
        attachments.firstOrNull { it.attachItemId == targetId }?.let { return it }
        if (item.id != targetId) {
            attachments.firstOrNull { it.attachItemId == item.id }?.let { return it }
        }
    }
    return null
}

fun sortMergedWornAttachmentsByArc(
    attachments: List<MergedWornAttachment>,
    report: AvatarComplexityReport?,
): List<MergedWornAttachment> {
    if (attachments.size <= 1 || report == null || report.attachments.isEmpty()) return attachments
    return attachments
        .withIndex()
        .sortedWith(
            compareByDescending<IndexedValue<MergedWornAttachment>> {
                matchAttachmentComplexity(it.value, report)?.score ?: Int.MIN_VALUE
            }.thenBy { it.index },
        )
        .map { it.value }
}

/**
 * Merge Current Outfit Folder attachments, live [wornAttachmentIds], and live self-avatar
 * [sceneObjects] into a deduplicated list for `OutfitsAndWornTab`, excluding wearables already
 * in [wornWearableItemIds] and falling back to live scene metadata when an attachment is missing
 * from inventory.
 */
fun mergeWornAttachments(
    cofItems: List<InventoryItem>,
    inv: InventoryState,
    wornWearableItemIds: Set<UUID>,
    wornAttachmentIds: Set<UUID>,
    sceneObjects: List<SimObject>,
    objectProperties: Map<UUID, ObjectPropertiesInfo>,
    selfLocalId: Long?,
    attachmentFallbackLabel: String = "Attachment",
    isWearableItem: (InventoryItem, InventoryState) -> Boolean = { _, _ -> false },
    resolveTrackedPointId: ((UUID) -> Int?)? = null,
    pointLabelResolver: (Int) -> String = ::defaultAttachmentPointLabel,
    pointFallbackNameFormatter: (String) -> String = { ptLabel -> "$ptLabel $attachmentFallbackLabel" },
): List<MergedWornAttachment> {
    val sceneRoots =
        if (selfLocalId != null) {
            sceneObjects.filter { it.parentId == selfLocalId }
        } else {
            emptyList()
        }
    val sceneByAttachItemId = HashMap<UUID, MutableList<SimObject>>()
    val sceneByLowerName = HashMap<String, MutableList<SimObject>>()
    for (obj in sceneRoots) {
        val attachId = obj.attachItemId
        val propName = obj.fullId?.let { objectProperties[it]?.name }?.takeIf { it.isNotBlank() }
        if (attachId != null) {
            val _ = sceneByAttachItemId.getOrPut(attachId) { ArrayList() }.add(obj)
        } else if (propName != null) {
            val _ = sceneByLowerName.getOrPut(propName.lowercase()) { ArrayList() }.add(obj)
        }
    }

    val out = ArrayList<MergedWornAttachment>(cofItems.size + wornAttachmentIds.size + sceneRoots.size)
    val seenItemIds = HashSet<UUID>()
    val seenSceneLocalIds = HashSet<Long>()

    fun matchSceneObject(
        primaryId: UUID,
        secondaryId: UUID?,
        fallbackName: String?,
    ): SimObject? {
        val byPrimary = sceneByAttachItemId[primaryId]?.firstOrNull { it.localId !in seenSceneLocalIds }
        if (byPrimary != null) return byPrimary
        if (secondaryId != null && secondaryId != primaryId) {
            val bySecondary = sceneByAttachItemId[secondaryId]?.firstOrNull { it.localId !in seenSceneLocalIds }
            if (bySecondary != null) return bySecondary
        }
        if (!fallbackName.isNullOrBlank()) {
            return sceneByLowerName[fallbackName.lowercase()]?.firstOrNull { it.localId !in seenSceneLocalIds }
        }
        return null
    }

    // 1. Current Outfit Folder attachments (preserving existing COF item keys, names, and test tags).
    val cofAttachments =
        InventoryActionLogic.filterCofWornAttachments(
            state = inv,
            cofItems = cofItems,
            wornWearableItemIds = wornWearableItemIds,
            isSessionWearable = { item -> isWearableItem(item, inv) },
        )
    for (item in cofAttachments) {
        val targetId = inv.linkTargetId(item)
        if (item.id in seenItemIds || targetId in seenItemIds) continue
        val _ = seenItemIds.add(item.id)
        val _ = seenItemIds.add(targetId)
        val resolvedName = inv.resolveItem(item).name.ifBlank { item.name }
        val matchedScene = matchSceneObject(targetId, item.id, resolvedName)
        if (matchedScene != null) {
            val _ = seenSceneLocalIds.add(matchedScene.localId)
        }
        val _ = out.add(
            MergedWornAttachment(
                key = "worn_${item.id}",
                name = resolvedName,
                inventoryItem = item,
                detachItemId = targetId,
                localId = matchedScene?.localId,
                attachmentPoint = matchedScene?.attachmentPoint ?: 0,
                testTagId = item.id.toString(),
                isTemporary = matchedScene?.isTemporaryOnRez == true,
            ),
        )
    }

    // 2. Live attached items from ViewerSession.wornAttachmentIds not already represented in COF.
    for (attachmentId in wornAttachmentIds) {
        if (attachmentId in wornWearableItemIds || attachmentId in seenItemIds) continue
        val raw = inv.findItem(attachmentId)
        val resolved = raw?.let { inv.resolveItem(it) }
        if (resolved != null) {
            val targetId = inv.linkTargetId(resolved)
            if (resolved.id in wornWearableItemIds ||
                targetId in wornWearableItemIds ||
                InventoryActionLogic.isWearable(inv, resolved) ||
                isWearableItem(resolved, inv)
            ) {
                continue
            }
            if (resolved.id in seenItemIds || targetId in seenItemIds) continue
            val _ = seenItemIds.add(attachmentId)
            val _ = seenItemIds.add(resolved.id)
            val _ = seenItemIds.add(targetId)
            if (raw.id != resolved.id) {
                val _ = seenItemIds.add(raw.id)
            }
            val matchedScene = matchSceneObject(targetId, attachmentId, resolved.name)
            if (matchedScene != null) {
                val _ = seenSceneLocalIds.add(matchedScene.localId)
            }
            val _ = out.add(
                MergedWornAttachment(
                    key = "worn_${resolved.id}",
                    name = resolved.name.ifBlank { attachmentFallbackLabel },
                    inventoryItem = resolved,
                    detachItemId = targetId,
                    localId = matchedScene?.localId,
                    attachmentPoint = matchedScene?.attachmentPoint ?: 0,
                    testTagId = resolved.id.toString(),
                    isTemporary = matchedScene?.isTemporaryOnRez == true,
                ),
            )
        } else {
            val matchedScene = matchSceneObject(attachmentId, null, null)
            if (matchedScene != null) {
                val _ = seenSceneLocalIds.add(matchedScene.localId)
            }
            val _ = seenItemIds.add(attachmentId)
            val pt =
                matchedScene?.attachmentPoint?.takeIf { it > 0 }
                    ?: resolveTrackedPointId?.invoke(attachmentId)?.takeIf { it > 0 }
                    ?: 0
            val propName =
                matchedScene?.fullId?.let { objectProperties[it]?.name }?.takeIf { it.isNotBlank() }
            val displayName =
                propName
                    ?: if (pt > 0) pointFallbackNameFormatter(pointLabelResolver(pt)) else attachmentFallbackLabel
            val _ = out.add(
                MergedWornAttachment(
                    key = "worn_$attachmentId",
                    name = displayName,
                    inventoryItem = null,
                    detachItemId = attachmentId,
                    localId = matchedScene?.localId,
                    attachmentPoint = pt,
                    testTagId = attachmentId.toString(),
                    isTemporary = matchedScene?.isTemporaryOnRez == true,
                ),
            )
        }
    }

    // 3. Live self-avatar scene objects not matched by COF or wornAttachmentIds.
    for (obj in sceneRoots) {
        if (obj.localId in seenSceneLocalIds) continue
        val attachId = obj.attachItemId
        if (attachId != null && (attachId in seenItemIds || attachId in wornWearableItemIds)) {
            val _ = seenSceneLocalIds.add(obj.localId)
            continue
        }
        val resolved = attachId?.let { inv.findItem(it)?.let { item -> inv.resolveItem(item) } }
        if (resolved != null) {
            val targetId = inv.linkTargetId(resolved)
            if (resolved.id in wornWearableItemIds ||
                targetId in wornWearableItemIds ||
                InventoryActionLogic.isWearable(inv, resolved) ||
                isWearableItem(resolved, inv) ||
                resolved.id in seenItemIds ||
                targetId in seenItemIds
            ) {
                val _ = seenSceneLocalIds.add(obj.localId)
                continue
            }
            val _ = seenItemIds.add(attachId)
            val _ = seenItemIds.add(resolved.id)
            val _ = seenItemIds.add(targetId)
            val _ = seenSceneLocalIds.add(obj.localId)
            val _ = out.add(
                MergedWornAttachment(
                    key = "worn_${resolved.id}",
                    name = resolved.name.ifBlank { attachmentFallbackLabel },
                    inventoryItem = resolved,
                    detachItemId = targetId,
                    localId = obj.localId,
                    attachmentPoint = obj.attachmentPoint,
                    testTagId = resolved.id.toString(),
                    isTemporary = obj.isTemporaryOnRez,
                ),
            )
            continue
        }
        val _ = seenSceneLocalIds.add(obj.localId)
        if (attachId != null) {
            val _ = seenItemIds.add(attachId)
        }
        val pt = obj.attachmentPoint
        val propName = obj.fullId?.let { objectProperties[it]?.name }?.takeIf { it.isNotBlank() }
        val displayName =
            propName
                ?: if (pt > 0) pointFallbackNameFormatter(pointLabelResolver(pt)) else attachmentFallbackLabel
        val _ = out.add(
            MergedWornAttachment(
                key = "worn_scene_${obj.localId}",
                name = displayName,
                inventoryItem = null,
                detachItemId = attachId,
                localId = obj.localId,
                attachmentPoint = pt,
                testTagId = attachId?.toString() ?: "scene_${obj.localId}",
                isTemporary = obj.isTemporaryOnRez,
            ),
        )
    }

    return out
}

fun resolveMergedWornAttachmentLabel(
    entry: MergedWornAttachment,
    scene: SceneStore,
    fallback: String,
    resolveTrackedPointId: ((UUID) -> Int?)? = null,
    ownerLocalId: Long? = null,
    pointLabelResolver: (Int) -> String = ::defaultAttachmentPointLabel,
): String {
    if (entry.inventoryItem != null) {
        return resolveWornAttachmentLabel(
            item = entry.inventoryItem,
            scene = scene,
            fallback = fallback,
            resolveTrackedPointId = resolveTrackedPointId,
            ownerLocalId = ownerLocalId,
            pointLabelResolver = pointLabelResolver,
        )
    }
    val pt =
        entry.attachmentPoint.takeIf { it > 0 }
            ?: entry.detachItemId?.let { id ->
                scene.findByAttachItemId(id, ownerLocalId = ownerLocalId)?.attachmentPoint?.takeIf { it > 0 }
                    ?: resolveTrackedPointId?.invoke(id)?.takeIf { it > 0 }
            }
            ?: 0
    return if (pt > 0) pointLabelResolver(pt) else fallback
}

fun filterMergedWornAttachments(
    attachments: List<MergedWornAttachment>,
    query: String,
    slotLabelFor: (MergedWornAttachment) -> String,
): List<MergedWornAttachment> {
    val needle = query.trim()
    if (needle.isEmpty()) return attachments
    return attachments.filter { entry ->
        entry.name.contains(needle, ignoreCase = true) ||
            slotLabelFor(entry).contains(needle, ignoreCase = true)
    }
}

/**
 * Returns `true` when at least one worn attachment in [wornAttachments] or [wornAttachmentIds] is
 * not on a known HUD attachment point (`AttachmentPoints.isHud`). Attachments with an unknown
 * point (`0` or `null`, such as pending default-point attaches) count as detachable so users can
 * still clear pending body attachments.
 */
fun hasDetachableBodyAttachments(
    wornAttachments: List<MergedWornAttachment>,
    wornAttachmentIds: Set<UUID> = emptySet(),
    resolveTrackedPointId: ((UUID) -> Int?)? = null,
): Boolean {
    val representedIds = HashSet<UUID>(wornAttachments.size * 2)
    for (entry in wornAttachments) {
        entry.detachItemId?.let { val _ = representedIds.add(it) }
        entry.inventoryItem?.let { item ->
            val _ = representedIds.add(item.id)
            item.assetId?.let { val _ = representedIds.add(it) }
        }
        val pt =
            entry.attachmentPoint.takeIf { it > 0 }
                ?: entry.detachItemId?.let { resolveTrackedPointId?.invoke(it)?.takeIf { p -> p > 0 } }
                ?: entry.inventoryItem?.id?.let { id ->
                    if (id != entry.detachItemId) resolveTrackedPointId?.invoke(id)?.takeIf { p -> p > 0 } else null
                }
                ?: 0
        if (pt <= 0 || !AttachmentPoints.isHud(pt)) {
            return true
        }
    }
    for (attachmentId in wornAttachmentIds) {
        if (attachmentId in representedIds) continue
        val pt = resolveTrackedPointId?.invoke(attachmentId)?.takeIf { it > 0 } ?: 0
        if (pt <= 0 || !AttachmentPoints.isHud(pt)) {
            return true
        }
    }
    return false
}

fun resolveActiveOutfitTitle(
    activeBaseOutfitId: UUID?,
    inv: InventoryState,
    fallbackTitle: String,
): String {
    val folderName = activeBaseOutfitId?.let { inv.folders[it]?.name?.trim() }
    return folderName?.takeIf { it.isNotEmpty() } ?: fallbackTitle
}

fun resolveWornAttachmentPointId(
    entry: MergedWornAttachment,
    scene: SceneStore? = null,
    resolveTrackedPointId: ((UUID) -> Int?)? = null,
    ownerLocalId: Long? = null,
): Int {
    entry.attachmentPoint.takeIf { it > 0 }?.let { return it }
    entry.inventoryItem?.let { item ->
        val targetId = item.assetId ?: item.id
        scene?.findByAttachItemId(targetId, ownerLocalId = ownerLocalId)?.attachmentPoint?.takeIf { it > 0 }?.let { return it }
        if (item.id != targetId) {
            scene?.findByAttachItemId(item.id, ownerLocalId = ownerLocalId)?.attachmentPoint?.takeIf { it > 0 }?.let { return it }
        }
        resolveTrackedPointId?.invoke(targetId)?.takeIf { it > 0 }?.let { return it }
        if (item.id != targetId) {
            resolveTrackedPointId?.invoke(item.id)?.takeIf { it > 0 }?.let { return it }
        }
    }
    entry.detachItemId?.let { id ->
        scene?.findByAttachItemId(id, ownerLocalId = ownerLocalId)?.attachmentPoint?.takeIf { it > 0 }?.let { return it }
        resolveTrackedPointId?.invoke(id)?.takeIf { it > 0 }?.let { return it }
    }
    return 0
}

fun isWornHudAttachment(
    entry: MergedWornAttachment,
    scene: SceneStore? = null,
    resolveTrackedPointId: ((UUID) -> Int?)? = null,
    ownerLocalId: Long? = null,
): Boolean {
    val pt = resolveWornAttachmentPointId(entry, scene, resolveTrackedPointId, ownerLocalId = ownerLocalId)
    return pt > 0 && AttachmentPoints.isHud(pt)
}

fun countWornHudAttachments(
    wornAttachments: List<MergedWornAttachment>,
    scene: SceneStore? = null,
    resolveTrackedPointId: ((UUID) -> Int?)? = null,
    ownerLocalId: Long? = null,
): Int = wornAttachments.count { isWornHudAttachment(it, scene, resolveTrackedPointId, ownerLocalId = ownerLocalId) }

data class WornItemGroups(
    val bodyAndShape: List<WornWearable>,
    val clothingAndLayers: List<WornWearable>,
    val attachmentsAndHuds: List<MergedWornAttachment>,
)

fun partitionWornItems(
    wearables: List<WornWearable>,
    attachments: List<MergedWornAttachment>,
): WornItemGroups {
    val bodyAndShape = ArrayList<WornWearable>()
    val clothingAndLayers = ArrayList<WornWearable>()
    for (wearable in wearables) {
        if (wearable.wearableType.isMandatoryBodyPart || wearable.wearableType == WearableType.PHYSICS) {
            val _ = bodyAndShape.add(wearable)
        } else {
            val _ = clothingAndLayers.add(wearable)
        }
    }
    return WornItemGroups(
        bodyAndShape = bodyAndShape,
        clothingAndLayers = clothingAndLayers,
        attachmentsAndHuds = attachments,
    )
}

/**
 * Structured status banner message for outfit actions, carrying semantic error classification so
 * failures render in `cs.error` with assertive alerts while confirmations render in `cs.primary`
 * with polite live-region announcements.
 */
data class OutfitStatusMessage(
    val text: String,
    val isError: Boolean,
)

/**
 * Runs an outfit Wear/Add coroutine action at the UI boundary so recoverable inventory or network
 * failures surface a clean status message instead of crashing uncaught on the main thread.
 */
suspend fun android.content.Context.executeOutfitWearAction(
    folderName: String,
    replace: Boolean,
    action: suspend () -> Any,
): OutfitStatusMessage = executeOutfitWearActionInternal(
    context = this,
    folderName = folderName,
    replace = replace,
    action = action,
)

suspend fun executeOutfitWearAction(
    folderName: String,
    replace: Boolean,
    action: suspend () -> Any,
): OutfitStatusMessage = executeOutfitWearActionInternal(
    context = null,
    folderName = folderName,
    replace = replace,
    action = action,
)

private suspend fun executeOutfitWearActionInternal(
    context: android.content.Context?,
    folderName: String,
    replace: Boolean,
    action: suspend () -> Any,
): OutfitStatusMessage = try {
    when (val res = action()) {
        is OutfitActionResult -> {
            val successText = if (context != null) {
                context.getString(
                    if (replace) ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ITEM_WEARING) else ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ITEM_ADDED),
                    folderName,
                )
            } else if (replace) {
                "Wearing $folderName"
            } else {
                "Added $folderName"
            }
            val text = if (context != null) {
                InventoryActionLogic.formatOutfitActionResult(context, res) { successText }
            } else {
                when (val fb = InventoryActionLogic.resolveOutfitActionResult(res) { OutfitActionFeedback.Text(successText) }) {
                    is OutfitActionFeedback.Text -> fb.message
                    is OutfitActionFeedback.Resource -> ""
                }
            }
            OutfitStatusMessage(
                text = text,
                isError = !res.isSuccess,
            )
        }

        true -> {
            OutfitStatusMessage(
                text = if (context != null) {
                    context.getString(
                        if (replace) ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ITEM_WEARING) else ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ITEM_ADDED),
                        folderName,
                    )
                } else if (replace) {
                    "Wearing $folderName"
                } else {
                    "Added $folderName"
                },
                isError = false,
            )
        }

        false -> {
            OutfitStatusMessage(
                text = context?.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.OUTFITS_ACTION_BLOCKED_BY_RLVA)) ?: "Blocked by RLVa",
                isError = true,
            )
        }

        else -> {
            OutfitStatusMessage(
                text = if (context != null) {
                    context.getString(
                        if (replace) ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_ERROR_WEAR_OUTFIT) else ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_ERROR_ADD_OUTFIT),
                        folderName,
                    )
                } else if (replace) {
                    "Could not wear $folderName"
                } else {
                    "Could not add $folderName"
                },
                isError = true,
            )
        }
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    OutfitStatusMessage(
        text = context?.let {
            ViewerHostBridge.formatExceptionUserFacing(
                it,
                e,
                fallbackMessage = it.getString(
                    if (replace) ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_ERROR_WEAR_OUTFIT) else ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_ERROR_ADD_OUTFIT),
                    folderName,
                ),
            )
        } ?: if (replace) "Could not wear $folderName" else "Could not add $folderName",
        isError = true,
    )
}

/**
 * Runs an outfit folder removal coroutine action at the UI boundary so recoverable inventory or
 * network failures surface a clean status message without crashing the main thread.
 */
suspend fun android.content.Context.executeOutfitRemoveAction(
    folderName: String,
    fallbackSuccess: String = getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_STATUS_REMOVED_OUTFIT), folderName),
    fallbackError: String = getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SETTINGS_OUTFITS_ERROR_REMOVE_OUTFIT), folderName),
    action: suspend () -> OutfitActionResult,
): OutfitStatusMessage = executeOutfitRemoveActionInternal(
    context = this,
    fallbackSuccess = fallbackSuccess,
    fallbackError = fallbackError,
    action = action,
)

suspend fun executeOutfitRemoveAction(
    folderName: String,
    fallbackSuccess: String = "Removed $folderName",
    fallbackError: String = "Could not remove $folderName",
    action: suspend () -> OutfitActionResult,
): OutfitStatusMessage = executeOutfitRemoveActionInternal(
    context = null,
    fallbackSuccess = fallbackSuccess,
    fallbackError = fallbackError,
    action = action,
)

private suspend fun executeOutfitRemoveActionInternal(
    context: android.content.Context?,
    fallbackSuccess: String,
    fallbackError: String,
    action: suspend () -> OutfitActionResult,
): OutfitStatusMessage = try {
    val res = action()
    val text = if (context != null) {
        InventoryActionLogic.formatOutfitActionResult(context, res) { ok ->
            ok.detail?.takeIf { it.isNotBlank() } ?: fallbackSuccess
        }
    } else {
        when (
            val fb = InventoryActionLogic.resolveOutfitActionResult(res) { ok ->
                OutfitActionFeedback.Text(ok.detail?.takeIf { it.isNotBlank() } ?: fallbackSuccess)
            }
        ) {
            is OutfitActionFeedback.Text -> fb.message
            is OutfitActionFeedback.Resource -> fallbackError
        }
    }
    OutfitStatusMessage(
        text = text,
        isError = res !is OutfitActionResult.Success && res !is OutfitActionResult.NotWorn,
    )
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    OutfitStatusMessage(
        text = context?.let { ViewerHostBridge.formatExceptionUserFacing(it, e) } ?: fallbackError,
        isError = true,
    )
}

/**
 * Runs an inventory folder fetch at the UI boundary, rethrowing [CancellationException] and
 * returning a user-facing error message on failure (or `null` on success).
 */
suspend fun executeInventoryFolderFetch(
    fallbackError: String = "Could not load inventory folder.",
    context: android.content.Context? = null,
    fetch: suspend () -> Unit,
): String? = try {
    fetch()
    null
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    val normalizedFallback = fallbackError.ifBlank { "Could not load inventory folder." }
    context?.let { ViewerHostBridge.formatExceptionUserFacing(it, e) }
        ?.takeIf { it.isNotBlank() }
        ?: normalizedFallback
}

const val SAVED_OUTFIT_PREFETCH_BATCH_SIZE = 8

/**
 * Selects expanded outfit folders that are not yet loaded, not already in-flight, and not
 * suppressed by a prior failure so reactive reload effects deduplicate requests and avoid
 * infinite retry loops.
 */
fun selectExpandedOutfitFoldersToReload(
    expandedOutfitIds: Collection<UUID>,
    loadedFolders: Set<UUID>,
    loadingOutfitIds: Set<UUID>,
    failedOutfitIds: Set<UUID> = emptySet(),
): List<UUID> = buildList {
    for (folderId in expandedOutfitIds) {
        if (
            folderId !in loadedFolders &&
            folderId !in loadingOutfitIds &&
            folderId !in failedOutfitIds &&
            folderId !in this
        ) {
            add(folderId)
        }
    }
}

/**
 * Selects a bounded batch of unloaded saved outfit folders to prefetch in the background so
 * collapsed cards can show item count and summary metadata without flooding inventory sync.
 */
fun selectSavedOutfitFoldersToPrefetch(
    savedOutfitIds: Collection<UUID>,
    loadedFolders: Set<UUID>,
    loadingOutfitIds: Set<UUID>,
    failedOutfitIds: Set<UUID> = emptySet(),
    attemptedPrefetchIds: Set<UUID> = emptySet(),
    maxBatchSize: Int = SAVED_OUTFIT_PREFETCH_BATCH_SIZE,
): List<UUID> = buildList {
    if (maxBatchSize <= 0) return@buildList
    for (folderId in savedOutfitIds) {
        if (size >= maxBatchSize) break
        if (
            folderId !in loadedFolders &&
            folderId !in loadingOutfitIds &&
            folderId !in failedOutfitIds &&
            folderId !in attemptedPrefetchIds &&
            folderId !in this
        ) {
            add(folderId)
        }
    }
}

/**
 * Batches the Current Outfit, My Outfits, optional active/breadcrumb category folders, and
 * optional expanded outfit folder fetches into a single `FetchInventoryDescendents2` request.
 * When [loadedFolders] is provided, already-loaded folders are skipped; when `null`, all non-null
 * folders are refreshed.
 */
suspend fun fetchOutfitScreenFolders(
    cofId: UUID?,
    myOutfitsId: UUID?,
    loadedFolders: Set<UUID>?,
    expandedOutfitIds: Collection<UUID> = emptyList(),
    categoryFolderIds: Collection<UUID> = emptyList(),
    fallbackError: String = "Could not load outfit folders.",
    context: android.content.Context? = null,
    fetchFolders: suspend (List<UUID>) -> Unit,
): String? {
    val folderIds =
        buildList {
            if (cofId != null && (loadedFolders == null || cofId !in loadedFolders)) add(cofId)
            if (myOutfitsId != null && myOutfitsId !in this && (loadedFolders == null || myOutfitsId !in loadedFolders)) add(myOutfitsId)
            for (categoryId in categoryFolderIds) {
                if (categoryId !in this && (loadedFolders == null || categoryId !in loadedFolders)) {
                    add(categoryId)
                }
            }
            for (outfitId in expandedOutfitIds) {
                if (outfitId !in this && (loadedFolders == null || outfitId !in loadedFolders)) {
                    add(outfitId)
                }
            }
        }
    if (folderIds.isEmpty()) return null
    return executeInventoryFolderFetch(fallbackError, context = context) {
        fetchFolders(folderIds)
    }
}

/**
 * Runs a Shape save-and-sync coroutine action at the UI boundary so disconnected states or
 * unexpected exceptions never crash the main thread while [CancellationException] still propagates.
 */
suspend fun executeShapeSyncAction(
    isConnected: Boolean,
    disconnectedError: String = "Disconnected from grid. Reconnect to save and sync your shape.",
    fallbackError: String = "Shape sync failed.",
    context: android.content.Context? = null,
    action: suspend () -> Boolean,
): String? = if (!isConnected) {
    disconnectedError
} else {
    try {
        val _ = action()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        context?.let { ViewerHostBridge.formatExceptionUserFacing(it, e, fallbackMessage = fallbackError) } ?: fallbackError
    }
}

/**
 * Outcome of a Shape save-and-sync action at the UI boundary: [persisted] is true when the
 * wearable upload and equip completed, separately from [baked] and any rebake [errorMessage].
 */
data class ShapeSyncUiOutcome(
    val persisted: Boolean,
    val baked: Boolean,
    val errorMessage: String? = null,
)

/**
 * Runs a Shape save-and-sync action at the UI boundary, clearing stale sync status beforehand
 * and separating persistence success from post-upload rebake failures while propagating
 * [CancellationException].
 */
suspend fun executeShapeSync(
    isConnected: Boolean,
    disconnectedError: String = "Disconnected from grid. Reconnect to save and sync your shape.",
    clearSyncStatus: () -> Unit = {},
    currentSyncState: () -> AppearanceSyncState = { AppearanceSyncState.Idle },
    fallbackError: String = "Shape sync failed.",
    context: android.content.Context? = null,
    action: suspend () -> Boolean,
): ShapeSyncUiOutcome {
    if (!isConnected) {
        return ShapeSyncUiOutcome(persisted = false, baked = false, errorMessage = disconnectedError)
    }
    clearSyncStatus()
    var syncedOk = false
    val err = executeShapeSyncAction(
        isConnected = true,
        disconnectedError = disconnectedError,
        fallbackError = fallbackError,
        context = context,
    ) {
        syncedOk = action()
        syncedOk
    }
    if (err != null) {
        return ShapeSyncUiOutcome(persisted = false, baked = false, errorMessage = err)
    }
    if (syncedOk) {
        return ShapeSyncUiOutcome(persisted = true, baked = true, errorMessage = null)
    }
    val failed = currentSyncState() as? AppearanceSyncState.Failed
    return ShapeSyncUiOutcome(
        persisted = failed?.persisted == true,
        baked = false,
        errorMessage = failed?.let { state -> context?.let { ViewerHostBridge.formatAppearanceSyncFailed(it, state) } }
            ?.takeIf { it.isNotBlank() }
            ?: fallbackError,
    )
}

/**
 * Outcome of an in-place wearable save action at the UI boundary: [saved] is true when
 * the wearable asset persisted and was equipped, separately from any [errorMessage]
 * (such as a post-upload [AppearanceSyncState.Failed] rebake error).
 */
data class WearableSaveUiOutcome(
    val saved: Boolean,
    val errorMessage: String? = null,
)

/**
 * Runs an in-place wearable save action at the UI boundary so metadata hydration errors,
 * unconfirmed simulator updates, or failed appearance sync states surface an error banner
 * instead of a false "Saved" status while separating persistence from rebake failures and
 * propagating [CancellationException].
 */
suspend fun executeWearableInPlaceSave(
    isConnected: Boolean,
    disconnectedError: String = "Disconnected from grid. Reconnect to save your wearable.",
    clearSyncStatus: () -> Unit = {},
    currentSyncState: () -> AppearanceSyncState = { AppearanceSyncState.Idle },
    fallbackError: String = "Could not save wearable",
    context: android.content.Context? = null,
    action: suspend () -> Unit,
): WearableSaveUiOutcome {
    if (!isConnected) {
        return WearableSaveUiOutcome(saved = false, errorMessage = disconnectedError)
    }
    clearSyncStatus()
    return try {
        action()
        val failed = currentSyncState() as? AppearanceSyncState.Failed
        if (failed != null) {
            WearableSaveUiOutcome(
                saved = failed.persisted,
                errorMessage = context?.let { ViewerHostBridge.formatAppearanceSyncFailed(it, failed) }?.takeIf { it.isNotBlank() } ?: fallbackError,
            )
        } else {
            WearableSaveUiOutcome(saved = true)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        WearableSaveUiOutcome(
            saved = false,
            errorMessage = context?.let { ViewerHostBridge.formatExceptionUserFacing(it, e, fallbackMessage = fallbackError) } ?: fallbackError,
        )
    }
}

/**
 * Outcome of a wearable copy-save action at the UI boundary: [newWorn] carries the newly
 * persisted and equipped wearable copy separately from any [errorMessage] (such as an
 * [AppearanceSyncState.Failed] bake error after the copy was already worn).
 */
data class WearableCopySaveUiOutcome(
    val newWorn: WornWearable? = null,
    val errorMessage: String? = null,
    val persisted: Boolean = newWorn != null,
)

/**
 * Runs a wearable copy-save action at the UI boundary so disconnected sessions are rejected
 * before launching network work, stale sync status is cleared beforehand, bake failures are
 * surfaced alongside the persisted [WornWearable], and [CancellationException] propagates.
 */
suspend fun executeWearableCopySave(
    isConnected: Boolean,
    disconnectedError: String = "Disconnected from grid. Reconnect to save your wearable.",
    clearSyncStatus: () -> Unit = {},
    currentSyncState: () -> AppearanceSyncState = { AppearanceSyncState.Idle },
    fallbackError: String = "Could not save wearable copy",
    context: android.content.Context? = null,
    action: suspend () -> WornWearable,
): WearableCopySaveUiOutcome {
    if (!isConnected) {
        return WearableCopySaveUiOutcome(newWorn = null, errorMessage = disconnectedError)
    }
    clearSyncStatus()
    return try {
        val newWorn = action()
        val latestSync = currentSyncState()
        if (latestSync is AppearanceSyncState.Failed) {
            WearableCopySaveUiOutcome(
                newWorn = newWorn,
                errorMessage = context?.let { ViewerHostBridge.formatAppearanceSyncFailed(it, latestSync) }?.takeIf { it.isNotBlank() } ?: fallbackError,
            )
        } else {
            WearableCopySaveUiOutcome(newWorn = newWorn)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        WearableCopySaveUiOutcome(
            newWorn = null,
            errorMessage = context?.let { ViewerHostBridge.formatExceptionUserFacing(it, e, fallbackMessage = fallbackError) } ?: fallbackError,
            persisted = (currentSyncState() as? AppearanceSyncState.Failed)?.persisted == true,
        )
    }
}

/**
 * Runs a BoM / avatar rebake or wearable action safely at the UI boundary without throwing
 * uncaught exceptions when disconnected.
 */
fun executeRebakeAction(
    isConnected: Boolean,
    disconnectedError: String = "Not connected to a grid.",
    fallbackError: String = "Rebake unavailable.",
    context: android.content.Context? = null,
    action: () -> Unit,
): String? = if (!isConnected) {
    disconnectedError
} else {
    try {
        action()
        null
    } catch (e: Exception) {
        context?.let { ViewerHostBridge.formatExceptionUserFacing(it, e, fallbackMessage = fallbackError) } ?: fallbackError
    }
}

sealed interface FailedWearableSaveIntent {
    val slot: WearableType
    val itemId: UUID?

    data class InPlace(
        override val slot: WearableType,
        override val itemId: UUID?,
    ) : FailedWearableSaveIntent

    data class Copy(
        override val slot: WearableType,
        override val itemId: UUID?,
        val chosenName: String,
    ) : FailedWearableSaveIntent
}

sealed interface AppearanceEditorRetryAction {
    data object Ignore : AppearanceEditorRetryAction

    data object Rebake : AppearanceEditorRetryAction

    data object RetryShapeInPlace : AppearanceEditorRetryAction

    data class RetryShapeSaveAsNew(
        val newShapeName: String?,
    ) : AppearanceEditorRetryAction

    data object RetryWearableInPlace : AppearanceEditorRetryAction

    data class RetryWearableCopy(
        val chosenName: String,
    ) : AppearanceEditorRetryAction

    data object OpenSaveCopyDialog : AppearanceEditorRetryAction
}

fun resolveAppearanceEditorRetryAction(
    selectedSlot: WearableType,
    wornItemId: UUID?,
    syncState: AppearanceSyncState,
    lastFailedWearableSave: FailedWearableSaveIntent?,
    canModify: Boolean,
    hasActiveWearable: Boolean,
    savingWearable: Boolean,
    isSyncActive: Boolean,
    shapeSyncRetryRequest: ShapeSyncRetryRequest? = null,
): AppearanceEditorRetryAction {
    val rebakeOnly = (syncState as? AppearanceSyncState.Failed)?.persisted == true
    if (rebakeOnly) {
        return AppearanceEditorRetryAction.Rebake
    }
    if (selectedSlot == WearableType.SHAPE) {
        return if (shapeSyncRetryRequest?.saveAsNew == true) {
            AppearanceEditorRetryAction.RetryShapeSaveAsNew(shapeSyncRetryRequest.newShapeName)
        } else {
            AppearanceEditorRetryAction.RetryShapeInPlace
        }
    }
    if (savingWearable || isSyncActive || !hasActiveWearable) {
        return AppearanceEditorRetryAction.Ignore
    }
    val matchingIntent =
        lastFailedWearableSave?.takeIf { intent ->
            intent.slot == selectedSlot && intent.itemId == wornItemId
        }
    return when (matchingIntent) {
        is FailedWearableSaveIntent.Copy -> {
            AppearanceEditorRetryAction.RetryWearableCopy(matchingIntent.chosenName)
        }

        is FailedWearableSaveIntent.InPlace, null -> {
            if (canModify) {
                AppearanceEditorRetryAction.RetryWearableInPlace
            } else {
                AppearanceEditorRetryAction.OpenSaveCopyDialog
            }
        }
    }
}

data class WearableEditTargetResolution(
    val selectedSlot: WearableType,
    val selectedLayerIds: Map<WearableType, UUID>,
)

fun resolvePendingWearableEditTarget(
    request: PendingWearableEditRequest,
    availableSlots: List<WearableType>,
    wornWearables: Map<WearableType, List<WornWearable>>,
    currentSelectedLayerIds: Map<WearableType, UUID>,
): WearableEditTargetResolution {
    val targetSlot = if (request.wearableType in availableSlots) {
        request.wearableType
    } else {
        WearableType.SHAPE
    }
    val requestedItemId = request.itemId
    val matchingLayer = requestedItemId != null &&
        wornWearables[targetSlot].orEmpty().any { it.itemId == requestedItemId }
    val nextLayerIds = if (matchingLayer) {
        currentSelectedLayerIds + (targetSlot to requestedItemId)
    } else {
        currentSelectedLayerIds
    }
    return WearableEditTargetResolution(
        selectedSlot = targetSlot,
        selectedLayerIds = nextLayerIds,
    )
}
