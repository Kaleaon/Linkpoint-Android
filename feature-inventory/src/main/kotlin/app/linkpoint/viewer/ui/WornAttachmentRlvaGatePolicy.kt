package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import app.linkpoint.core.RlvaTouchBlockReason
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CancellationException
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Unified upfront RLVa gating state for worn attachments and HUDs across Outfits and Inventory
 * surfaces.
 */
@Immutable
data class WornAttachmentRlvaGateState(
    val canDetach: Boolean,
    val detachBlockReason: String? = null,
    val canTouch: Boolean,
    val touchBlockReason: String? = null,
)

/**
 * Resolve the read-only RLVa detach block reason for an inventory-backed or temporary/scene-only
 * worn attachment. Preserves the RLVa opt-in guarantee: returns `null` immediately with zero
 * scene traversal when [rlvaEnabled] is `false`.
 */
fun resolveWornAttachmentDetachBlockReason(
    session: ViewerSession,
    rlvaEnabled: Boolean,
    detachItemId: UUID? = null,
    liveLocalId: Long? = null,
    isTemporary: Boolean = false,
    resolvedPointName: String = "",
): SessionNoticeReason? {
    if (!rlvaEnabled) return null
    if ((isTemporary || detachItemId == null) && liveLocalId != null) {
        return session.queryRlvaDetachObjectBlockReason(
            localId = liveLocalId,
            rawPointName = resolvedPointName,
        )
    }
    if (detachItemId != null) {
        val pointName = resolvedPointName.ifEmpty {
            session.resolveAttachmentPointName(detachItemId).orEmpty()
        }
        val itemReason = session.queryRlvaDetachBlockReason(
            itemId = detachItemId,
            rawPointName = pointName,
        )
        if (itemReason != null) return itemReason
        if (liveLocalId != null) {
            return session.queryRlvaDetachObjectBlockReason(
                localId = liveLocalId,
                rawPointName = pointName,
            )
        }
    }
    return null
}

/**
 * Resolve the read-only RLVa touch block reason for a live worn attachment or HUD identified by
 * [liveLocalId]. Preserves the RLVa opt-in guarantee: returns `null` immediately with zero scene
 * traversal when [rlvaEnabled] is `false`.
 */
fun resolveWornAttachmentTouchBlockReason(
    session: ViewerSession,
    rlvaEnabled: Boolean,
    liveLocalId: Long?,
): SessionNoticeReason? {
    if (!rlvaEnabled || liveLocalId == null) return null
    val reach = session.queryRlvaTouchReach(
        localId = liveLocalId,
        position = Vec3.ZERO,
        rlvaEnabled = true,
    )
    if (reach.allowed) return null
    return when (reach.blockReason) {
        RlvaTouchBlockReason.DISTANCE_EXCEEDED ->
            SessionNoticeReason.RlvaTouchDistanceExceeded(reach.maxDistanceMeters ?: 0f)

        RlvaTouchBlockReason.MISSING_POSITION,
        RlvaTouchBlockReason.TOUCH_RESTRICTED,
        RlvaTouchBlockReason.NONE,
        -> if (!session.rlva.canInteract()) {
            SessionNoticeReason.RlvaInteractRestricted
        } else {
            SessionNoticeReason.RlvaTouchRestricted
        }
    }
}

/**
 * Compute [WornAttachmentRlvaGateState] for a worn attachment or HUD using the shared detach and
 * touch RLVa queries.
 */
fun resolveWornAttachmentRlvaGateState(
    session: ViewerSession,
    context: Context,
    canMutate: Boolean,
    rlvaEnabled: Boolean,
    liveLocalId: Long? = null,
    detachItemId: UUID? = null,
    isTemporary: Boolean = false,
    resolvedPointName: String = "",
    hasDetachTarget: Boolean = detachItemId != null || liveLocalId != null,
): WornAttachmentRlvaGateState {
    val detachReason = resolveWornAttachmentDetachBlockReason(
        session = session,
        rlvaEnabled = rlvaEnabled,
        detachItemId = detachItemId,
        liveLocalId = liveLocalId,
        isTemporary = isTemporary,
        resolvedPointName = resolvedPointName,
    )?.formatLocalized(context)
    val touchReason = resolveWornAttachmentTouchBlockReason(
        session = session,
        rlvaEnabled = rlvaEnabled,
        liveLocalId = liveLocalId,
    )?.formatLocalized(context)
    return WornAttachmentRlvaGateState(
        canDetach = canMutate && hasDetachTarget && detachReason == null,
        detachBlockReason = detachReason,
        canTouch = canMutate && liveLocalId != null && touchReason == null,
        touchBlockReason = touchReason,
    )
}

/**
 * Reactively remember [WornAttachmentRlvaGateState], recomputing whenever RLVa enablement,
 * active RLVa restrictions, worn attachment IDs, scene attachment revision, or locale changes.
 */
@Composable
fun rememberWornAttachmentRlvaGateState(
    session: ViewerSession,
    context: Context,
    canMutate: Boolean,
    rlvaEnabled: Boolean,
    rlvaRestrictions: Any?,
    wornAttachmentIds: Set<UUID>,
    selfAttachmentRevision: Long,
    activeLocaleTags: String,
    liveLocalId: Long? = null,
    detachItemId: UUID? = null,
    isTemporary: Boolean = false,
    resolvedPointName: String = "",
    hasDetachTarget: Boolean = detachItemId != null || liveLocalId != null,
): WornAttachmentRlvaGateState = remember(
    session,
    context,
    canMutate,
    rlvaEnabled,
    rlvaRestrictions,
    wornAttachmentIds,
    selfAttachmentRevision,
    activeLocaleTags,
    liveLocalId,
    detachItemId,
    isTemporary,
    resolvedPointName,
    hasDetachTarget,
) {
    resolveWornAttachmentRlvaGateState(
        session = session,
        context = context,
        canMutate = canMutate,
        rlvaEnabled = rlvaEnabled,
        liveLocalId = liveLocalId,
        detachItemId = detachItemId,
        isTemporary = isTemporary,
        resolvedPointName = resolvedPointName,
        hasDetachTarget = hasDetachTarget,
    )
}

/**
 * Format a structured [SessionActionResult] from [ViewerSession.touchObjectResult] into a
 * localized [OutfitStatusMessage], surfacing the localized [SessionNoticeReason] on RLVa blocks
 * instead of the generic `outfits_worn_attachment_touch_failed` fallback.
 */
fun formatWornAttachmentTouchOutcome(
    context: Context,
    attachmentName: String,
    result: SessionActionResult,
): OutfitStatusMessage = when (result) {
    SessionActionResult.Executed -> OutfitStatusMessage(
        text = context.getString(FeatureInventoryR.string.outfits_worn_attachment_touched, attachmentName),
        isError = false,
    )

    is SessionActionResult.BlockedByRlva -> {
        val localized = result.typedReason?.formatLocalized(context)?.takeIf { it.isNotBlank() }
            ?: result.reason.takeIf { it.isNotBlank() }
            ?: context.getString(FeatureInventoryR.string.outfits_worn_attachment_touch_failed, attachmentName)
        OutfitStatusMessage(
            text = localized,
            isError = true,
        )
    }

    is SessionActionResult.Skipped -> OutfitStatusMessage(
        text = context.getString(FeatureInventoryR.string.outfits_worn_attachment_touch_failed, attachmentName),
        isError = true,
    )
}

/**
 * Execute a worn attachment touch via [ViewerSession.touchObjectResult] and format the outcome.
 */
fun executeWornAttachmentTouch(
    session: ViewerSession,
    context: Context,
    attachmentName: String,
    localId: Long,
): OutfitStatusMessage {
    val result = try {
        session.touchObjectResult(
            localId = localId,
            faceIndex = 0,
            position = Vec3.ZERO,
            uv = Vec3.ZERO,
            st = Vec3.ZERO,
        )
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        SessionActionResult.Skipped("Touch failed")
    }
    return formatWornAttachmentTouchOutcome(
        context = context,
        attachmentName = attachmentName,
        result = result,
    )
}
