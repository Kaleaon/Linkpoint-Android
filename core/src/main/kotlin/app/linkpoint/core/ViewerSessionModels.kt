package app.linkpoint.core

import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.voice.VoiceChannelInfo
import app.linkpoint.core.voice.VoiceFailure
import java.util.UUID

data class ChatSessionRequestResult(
    val ok: Boolean,
    val body: Map<String, Any?>? = null,
    val voiceChannelInfo: VoiceChannelInfo? = null,
    val httpCode: Int? = null,
    val errorDetail: String? = null,
) {
    fun toSignalingFailure(): VoiceFailure.SignalingError = VoiceFailure.SignalingError(
        httpCode = httpCode,
        detail = errorDetail,
    )
}

/** Side-effect-free result of evaluating RLVa touch eligibility and reachability. */
data class RlvaTouchReach(
    val allowed: Boolean,
    val maxDistanceMeters: Float? = null,
    val avatarDistanceMeters: Float? = null,
    val exemptAsHudOrSelfAttachment: Boolean = false,
    val blockReason: RlvaTouchBlockReason = if (allowed) {
        RlvaTouchBlockReason.NONE
    } else if (maxDistanceMeters != null) {
        RlvaTouchBlockReason.DISTANCE_EXCEEDED
    } else {
        RlvaTouchBlockReason.TOUCH_RESTRICTED
    },
) {
    val blockedByRlva: Boolean get() = !allowed
}

/** Side-effect-free result of evaluating RLVa sit eligibility and reachability (`@sit=n`, `@sittp`, `@unsit=n`). */
data class RlvaSitReach(
    val allowed: Boolean,
    val blockedBySitRestriction: Boolean = false,
    val blockedByDistance: Boolean = false,
    val blockedByMissingPosition: Boolean = false,
    val blockedByUnsitRestriction: Boolean = false,
    val maxDistanceMeters: Float? = null,
    val avatarDistanceMeters: Float? = null,
) {
    val blockedByRlva: Boolean get() = !allowed
}

/**
 * Side-effect-free result of evaluating RLVa eligibility for a viewport click action or first-click
 * Shared Media tap via [WorldInteractionRlvaGate.queryClickAction].
 */
data class RlvaClickActionDecision(
    val allowed: Boolean,
    val typedReason: SessionNoticeReason? = null,
) {
    val blockedByRlva: Boolean get() = !allowed

    companion object {
        val ALLOWED = RlvaClickActionDecision(allowed = true)
    }
}

/**
 * Slot-scoped appearance draft invalidation event emitted when individual wearable slots are
 * worn, taken off, or partially updated without a full outfit replacement or session reset.
 */
data class AppearanceSlotInvalidation(
    val slots: Set<WearableType>,
    val itemIds: Set<UUID> = emptySet(),
)

/** Summary of folders loaded and explicitly rejected in a `FetchInventoryDescendents2` batch fetch. */
data class InventoryBatchFetchResult(
    val loadedIds: Set<UUID> = emptySet(),
    val badFolderIds: Set<UUID> = emptySet(),
)
