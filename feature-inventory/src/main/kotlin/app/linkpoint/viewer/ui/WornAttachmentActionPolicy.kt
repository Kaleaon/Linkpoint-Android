package app.linkpoint.viewer.ui

import android.content.Context
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.host.ViewerResourceBridge
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

data class WornAttachmentActionPolicy(
    val canDetach: Boolean,
    val detachBlockReason: String?,
    val showDrop: Boolean,
    val canDrop: Boolean,
    val dropDisabledReason: String?,
    val requiresDropHudConfirm: Boolean,
)

internal fun evaluateWornAttachmentActionPolicy(
    canMutateOutfit: Boolean,
    hasDetachTarget: Boolean,
    isTemporary: Boolean,
    hasLiveSceneObject: Boolean,
    isHud: Boolean,
    rlvaAllowsRez: Boolean,
    detachBlockReason: String?,
    rezRestrictedReason: String,
    sceneUnavailableReason: String,
): WornAttachmentActionPolicy {
    val normalizedDetachBlockReason = detachBlockReason?.takeIf { it.isNotBlank() }
    val canDetach = canMutateOutfit && hasDetachTarget && normalizedDetachBlockReason == null
    val showDrop = !isTemporary
    val canDrop = showDrop &&
        canMutateOutfit &&
        hasLiveSceneObject &&
        normalizedDetachBlockReason == null &&
        rlvaAllowsRez
    val dropDisabledReason = when {
        !showDrop -> null
        normalizedDetachBlockReason != null -> normalizedDetachBlockReason
        !rlvaAllowsRez -> rezRestrictedReason
        !hasLiveSceneObject -> sceneUnavailableReason
        else -> null
    }
    return WornAttachmentActionPolicy(
        canDetach = canDetach,
        detachBlockReason = normalizedDetachBlockReason,
        showDrop = showDrop,
        canDrop = canDrop,
        dropDisabledReason = dropDisabledReason,
        requiresDropHudConfirm = showDrop && isHud,
    )
}

internal fun evaluateWornAttachmentActionPolicyForMergedEntry(
    session: ViewerSession,
    inv: InventoryState,
    ctx: Context,
    entry: MergedWornAttachment,
    liveLocalId: Long?,
    isHud: Boolean,
    resolvedPointName: String,
    canMutateOutfit: Boolean,
    rlvaEnabled: Boolean,
): WornAttachmentActionPolicy {
    val detachId = entry.detachItemId
    val inventoryItem = entry.inventoryItem
    val liveObj = liveLocalId?.let { session.scene.get(it) }
    val primaryItemId = inventoryItem?.id
        ?: detachId
        ?: liveObj?.attachItemId
        ?: liveObj?.fullId
        ?: UUID(0L, 0L)
    val targetId = detachId
        ?: inventoryItem?.let { inv.linkTargetId(it) }
        ?: liveObj?.attachItemId
        ?: primaryItemId
    val effectivePointName = resolvedPointName.ifEmpty {
        detachId?.let { session.resolveAttachmentPointName(it) }.orEmpty()
    }
    val detachBlockReason = session.queryRlvaDetachBlockReason(
        itemId = primaryItemId,
        targetId = targetId,
        rawPointName = effectivePointName,
    )?.formatLocalized(ctx)
    val rlvaAllowsRez = !rlvaEnabled || session.rlva.canRez()
    return evaluateWornAttachmentActionPolicy(
        canMutateOutfit = canMutateOutfit,
        hasDetachTarget = detachId != null || liveLocalId != null || entry.localId != null,
        isTemporary = entry.isTemporary,
        hasLiveSceneObject = liveLocalId != null,
        isHud = isHud,
        rlvaAllowsRez = rlvaAllowsRez,
        detachBlockReason = detachBlockReason,
        rezRestrictedReason = ctx.getString(
            ViewerResourceBridge.stringResByName(
                "core_notice_rlva_rez_restricted",
                "Rezzing objects is blocked by RLVa restrictions.",
            ),
        ),
        sceneUnavailableReason = ctx.getString(FeatureInventoryR.string.outfits_worn_attachment_scene_unavailable),
    )
}

internal fun evaluateWornAttachmentActionPolicyForInventoryItem(
    session: ViewerSession,
    ctx: Context,
    itemId: UUID,
    targetId: UUID,
    liveAttachedObj: SimObject?,
    canMutateOutfit: Boolean,
    rlvaEnabled: Boolean,
): WornAttachmentActionPolicy {
    val pointName = session.resolveAttachmentPointName(targetId).orEmpty()
    val detachBlockReason = session.queryRlvaDetachBlockReason(
        itemId = itemId,
        targetId = targetId,
        rawPointName = pointName,
    )?.formatLocalized(ctx)
    val isTemporary = liveAttachedObj?.isTemporaryOnRez == true
    val isHud = liveAttachedObj?.let {
        BeaconClassifier.isHudAttachment(session.scene, it)
    } ?: (session.resolveAttachmentPointId(targetId)?.let(AttachmentPoint::isHud) == true)
    val rlvaAllowsRez = !rlvaEnabled || session.rlva.canRez()
    return evaluateWornAttachmentActionPolicy(
        canMutateOutfit = canMutateOutfit,
        hasDetachTarget = true,
        isTemporary = isTemporary,
        hasLiveSceneObject = liveAttachedObj != null,
        isHud = isHud,
        rlvaAllowsRez = rlvaAllowsRez,
        detachBlockReason = detachBlockReason,
        rezRestrictedReason = ctx.getString(
            ViewerResourceBridge.stringResByName(
                "core_notice_rlva_rez_restricted",
                "Rezzing objects is blocked by RLVa restrictions.",
            ),
        ),
        sceneUnavailableReason = ctx.getString(FeatureInventoryR.string.outfits_worn_attachment_scene_unavailable),
    )
}
