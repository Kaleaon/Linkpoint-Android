package app.linkpoint.viewer.data

import app.linkpoint.core.scene.StudioBuildConflictResolution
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
internal class OfflineOutboxSyncClaim(val item: OfflineOutboxItem)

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
