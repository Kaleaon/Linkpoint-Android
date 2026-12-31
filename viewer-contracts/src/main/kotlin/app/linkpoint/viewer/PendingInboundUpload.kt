package app.linkpoint.viewer

import java.util.UUID

/** Queued inbound share or upload shortcut waiting for `AssetUploadScreen` to consume. */
sealed class PendingInboundUpload {
    data class StagedImage(
        val filePath: String,
        val displayName: String,
        val sourceAppLabel: String? = null,
    ) : PendingInboundUpload()

    data class StagedImageItem(
        val filePath: String,
        val displayName: String,
    )

    data class StagedImageBatch(
        val batchDirPath: String,
        val items: List<StagedImageItem>,
        val sourceAppLabel: String? = null,
    ) : PendingInboundUpload()

    data object OpenTextureMode : PendingInboundUpload()

    data class SharedText(
        val text: String,
        val subject: String? = null,
    ) : PendingInboundUpload()

    /** One-tap promotion of a session-scoped Local Texture into Upload Studio's two-step quote flow. */
    data class LocalTexturePromotion(
        val localTextureId: UUID,
        val displayName: String,
    ) : PendingInboundUpload()

    /** One-tap promotion of a session-scoped Local PBR Material pack into Upload Studio. */
    data class LocalPbrMaterialPromotion(
        val localMaterialId: UUID,
        val displayName: String,
    ) : PendingInboundUpload()

    /** One-tap promotion of a session-scoped Local Mesh into Upload Studio's L$ quote flow. */
    data class LocalMeshPromotion(
        val localMeshId: UUID,
        val displayName: String,
    ) : PendingInboundUpload()
}
