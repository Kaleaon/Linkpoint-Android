package app.linkpoint.viewer.data

import app.linkpoint.core.scene.StudioBuildConflictResolution
import kotlinx.serialization.Serializable
import java.util.UUID

enum class OfflineOutboxItemStatus {
    PENDING,
    SYNCING,
    FAILED,
}

sealed interface OfflineOutboxPayload {
    data class QueuedImReply(
        val peerId: String,
        val peerDisplayName: String,
        val messageBody: String,
    ) : OfflineOutboxPayload {
        fun peerUuidOrNull(): UUID? = runCatching { UUID.fromString(peerId.trim()) }.getOrNull()
    }

    data class OfflineNotecardDraft(
        val title: String,
        val description: String = "",
        val bodyText: String,
    ) : OfflineOutboxPayload

    data class DeferredOutfitEquip(
        val folderId: String,
        val outfitTitle: String,
        val replace: Boolean = true,
    ) : OfflineOutboxPayload {
        fun folderUuidOrNull(): UUID? = runCatching { UUID.fromString(folderId.trim()) }.getOrNull()
    }

    /**
     * Lightweight deferred studio build sync reference encrypted inside `outbox.enc`.
     * Stores only the `.pfs` file reference, target region metadata, and explicit user
     * approval state — never duplicating `.pfs` binary blobs inside the outbox store.
     */
    data class DeferredStudioBuildSync(
        val projectId: String,
        val projectName: String,
        val pfsFilePath: String,
        val targetRegionName: String? = null,
        val targetRegionHandle: Long? = null,
        val targetParcelName: String? = null,
        val uploadBundledAssets: Boolean = true,
        val approvedUploadFeeLinden: Int? = null,
        val conflictResolution: StudioBuildConflictResolution = StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
        val manifestProvenanceToken: String? = null,
        val allowInPlaceUpdates: Boolean = false,
    ) : OfflineOutboxPayload
}

data class OfflineOutboxItem(
    val id: String,
    val accountScope: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val status: OfflineOutboxItemStatus = OfflineOutboxItemStatus.PENDING,
    val lastError: String? = null,
    val lastErrorCode: OfflineOutboxSyncFailureCode? = null,
    val lastQuotedUploadFeeLinden: Int? = null,
    val payload: OfflineOutboxPayload,
) {
    fun isStale(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs - createdAtMs >= OfflineOutboxStore.STALE_ITEM_AGE_MS
}

/** Process-local identity for a durably claimed outbox record. */
internal class OfflineOutboxSyncClaim(
    val item: OfflineOutboxItem,
    val snapshotAfterClaim: List<OfflineOutboxItem>,
)

internal data class OfflineOutboxSyncClaimResult(
    val claim: OfflineOutboxSyncClaim?,
    val snapshot: List<OfflineOutboxItem>?,
)

internal data class OfflineOutboxSyncMutationResult(
    val succeeded: Boolean,
    val snapshot: List<OfflineOutboxItem>?,
)

data class CachedImPeer(
    val channelKey: String,
    val peerId: String,
    val displayName: String,
    val updatedAtMs: Long,
) {
    fun peerUuidOrNull(): UUID? = runCatching { UUID.fromString(peerId.trim()) }.getOrNull()
}

enum class OfflineOutboxError {
    ENCRYPTION_UNAVAILABLE,
    QUEUE_FULL,
    EMPTY_CONTENT,
    NOTECARD_TOO_LARGE,
    INVALID_TARGET,
    ITEM_NOT_FOUND,
}

sealed interface OfflineOutboxResult<out T> {
    data class Ok<T>(val value: T) : OfflineOutboxResult<T>
    data class Error(val code: OfflineOutboxError, val detail: String? = null) : OfflineOutboxResult<Nothing>
}

sealed interface OfflineOutboxLoadResult {
    data class Ok(val items: List<OfflineOutboxItem>) : OfflineOutboxLoadResult
    data object EncryptionUnavailable : OfflineOutboxLoadResult
}

@Serializable
internal data class OutboxItemDto(
    val id: String = "",
    val accountScope: String = "",
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long? = null,
    val status: String = OfflineOutboxItemStatus.PENDING.name,
    val lastError: String? = null,
    val lastErrorCode: String? = null,
    val kind: String = "",
    val peerId: String? = null,
    val peerDisplayName: String? = null,
    val messageBody: String? = null,
    val title: String? = null,
    val description: String? = null,
    val bodyText: String? = null,
    val folderId: String? = null,
    val outfitTitle: String? = null,
    val replace: Boolean? = null,
    val projectId: String? = null,
    val projectName: String? = null,
    val pfsFilePath: String? = null,
    val targetRegionName: String? = null,
    val targetRegionHandle: Long? = null,
    val targetParcelName: String? = null,
    val uploadBundledAssets: Boolean? = null,
    val approvedUploadFeeLinden: Int? = null,
    val lastQuotedUploadFeeLinden: Int? = null,
    val conflictResolution: String? = null,
    val manifestProvenanceToken: String? = null,
    val allowInPlaceUpdates: Boolean? = null,
)

@Serializable
internal data class OutboxEnvelopeDto(
    val version: Int = 1,
    val items: List<OutboxItemDto>,
)

@Serializable
internal data class CachedImPeerDto(
    val channelKey: String = "",
    val peerId: String = "",
    val displayName: String = "",
    val updatedAtMs: Long = 0L,
)

@Serializable
internal data class PeersEnvelopeDto(
    val version: Int = 1,
    val peers: List<CachedImPeerDto>,
)
