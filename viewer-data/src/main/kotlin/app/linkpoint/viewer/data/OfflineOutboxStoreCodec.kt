package app.linkpoint.viewer.data

import app.linkpoint.core.scene.StudioBuildConflictResolution
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

private val outboxJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

internal fun encodeOutboxItems(items: List<OfflineOutboxItem>): String {
    val dtos = items.map { item ->
        when (val payload = item.payload) {
            is OfflineOutboxPayload.QueuedImReply -> OutboxItemDto(
                id = item.id,
                accountScope = item.accountScope,
                createdAtMs = item.createdAtMs,
                updatedAtMs = item.updatedAtMs,
                status = item.status.name,
                lastError = item.lastError,
                lastErrorCode = item.lastErrorCode?.name,
                kind = "im_reply",
                peerId = payload.peerId,
                peerDisplayName = payload.peerDisplayName,
                messageBody = payload.messageBody,
            )

            is OfflineOutboxPayload.OfflineNotecardDraft -> OutboxItemDto(
                id = item.id,
                accountScope = item.accountScope,
                createdAtMs = item.createdAtMs,
                updatedAtMs = item.updatedAtMs,
                status = item.status.name,
                lastError = item.lastError,
                lastErrorCode = item.lastErrorCode?.name,
                kind = "notecard_draft",
                title = payload.title,
                description = payload.description,
                bodyText = payload.bodyText,
            )

            is OfflineOutboxPayload.DeferredOutfitEquip -> OutboxItemDto(
                id = item.id,
                accountScope = item.accountScope,
                createdAtMs = item.createdAtMs,
                updatedAtMs = item.updatedAtMs,
                status = item.status.name,
                lastError = item.lastError,
                lastErrorCode = item.lastErrorCode?.name,
                kind = "outfit_equip",
                folderId = payload.folderId,
                outfitTitle = payload.outfitTitle,
                replace = payload.replace,
            )

            is OfflineOutboxPayload.DeferredStudioBuildSync -> OutboxItemDto(
                id = item.id,
                accountScope = item.accountScope,
                createdAtMs = item.createdAtMs,
                updatedAtMs = item.updatedAtMs,
                status = item.status.name,
                lastError = item.lastError,
                lastErrorCode = item.lastErrorCode?.name,
                lastQuotedUploadFeeLinden = item.lastQuotedUploadFeeLinden?.takeIf { it > 0 },
                kind = "studio_build_sync",
                projectId = payload.projectId,
                projectName = payload.projectName,
                pfsFilePath = payload.pfsFilePath,
                targetRegionName = payload.targetRegionName,
                targetRegionHandle = payload.targetRegionHandle,
                targetParcelName = payload.targetParcelName,
                uploadBundledAssets = payload.uploadBundledAssets,
                approvedUploadFeeLinden = payload.approvedUploadFeeLinden,
                conflictResolution = payload.conflictResolution.name,
                manifestProvenanceToken = payload.manifestProvenanceToken,
                allowInPlaceUpdates = payload.allowInPlaceUpdates,
            )
        }
    }
    return outboxJson.encodeToString(
        OutboxEnvelopeDto.serializer(),
        OutboxEnvelopeDto(version = 1, items = dtos),
    )
}

internal fun decodeOutboxItems(raw: String): List<OfflineOutboxItem> {
    val root = outboxJson.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
    val array = root["items"] as? JsonArray ?: return emptyList()
    val out = ArrayList<OfflineOutboxItem>(array.size)
    for (elem in array) {
        if (elem !is JsonObject) continue
        val dto = runCatching {
            outboxJson.decodeFromJsonElement(OutboxItemDto.serializer(), elem)
        }.getOrNull() ?: continue
        val id = dto.id.trim()
        val scope = dto.accountScope.trim()
        if (id.isEmpty() || scope.isEmpty()) continue
        val createdAtMs = dto.createdAtMs
        val updatedAtMs = dto.updatedAtMs ?: createdAtMs
        val status = runCatching {
            OfflineOutboxItemStatus.valueOf(dto.status)
        }.getOrDefault(OfflineOutboxItemStatus.PENDING)
        val lastError = dto.lastError?.takeIf { it.isNotBlank() }
        val lastErrorCode = dto.lastErrorCode?.let { rawCode ->
            runCatching { OfflineOutboxSyncFailureCode.valueOf(rawCode) }.getOrNull()
        }
        val payload: OfflineOutboxPayload = when (dto.kind) {
            "im_reply" -> OfflineOutboxPayload.QueuedImReply(
                peerId = dto.peerId.orEmpty(),
                peerDisplayName = dto.peerDisplayName.orEmpty(),
                messageBody = dto.messageBody.orEmpty(),
            )

            "notecard_draft" -> OfflineOutboxPayload.OfflineNotecardDraft(
                title = dto.title.orEmpty(),
                description = dto.description.orEmpty(),
                bodyText = dto.bodyText.orEmpty(),
            )

            "outfit_equip" -> OfflineOutboxPayload.DeferredOutfitEquip(
                folderId = dto.folderId.orEmpty(),
                outfitTitle = dto.outfitTitle.orEmpty(),
                replace = dto.replace ?: true,
            )

            "studio_build_sync" -> {
                val projectId = dto.projectId?.trim().orEmpty()
                val pfsFilePath = dto.pfsFilePath?.trim().orEmpty()
                if (projectId.isEmpty() || pfsFilePath.isEmpty()) continue
                val resolution = dto.conflictResolution?.let { rawRes ->
                    runCatching { StudioBuildConflictResolution.valueOf(rawRes) }.getOrNull()
                } ?: StudioBuildConflictResolution.PAUSE_ON_CONFLICT
                OfflineOutboxPayload.DeferredStudioBuildSync(
                    projectId = projectId,
                    projectName = dto.projectName?.trim()?.ifBlank { projectId } ?: projectId,
                    pfsFilePath = pfsFilePath,
                    targetRegionName = dto.targetRegionName?.trim()?.takeIf { it.isNotEmpty() },
                    targetRegionHandle = dto.targetRegionHandle?.takeIf { it != 0L },
                    targetParcelName = dto.targetParcelName?.trim()?.takeIf { it.isNotEmpty() },
                    uploadBundledAssets = dto.uploadBundledAssets ?: true,
                    approvedUploadFeeLinden = dto.approvedUploadFeeLinden?.coerceAtLeast(0),
                    conflictResolution = resolution,
                    manifestProvenanceToken = dto.manifestProvenanceToken?.trim()?.takeIf { it.isNotEmpty() },
                    allowInPlaceUpdates = dto.allowInPlaceUpdates ?: false,
                )
            }

            else -> continue
        }
        out += OfflineOutboxItem(
            id = id,
            accountScope = scope,
            createdAtMs = createdAtMs,
            updatedAtMs = updatedAtMs,
            status = status,
            lastError = lastError,
            lastErrorCode = lastErrorCode,
            lastQuotedUploadFeeLinden = dto.lastQuotedUploadFeeLinden?.takeIf { it > 0 },
            payload = payload,
        )
    }
    return out
}

internal fun encodePeers(peers: List<CachedImPeer>): String {
    val dtos = peers.map { peer ->
        CachedImPeerDto(
            channelKey = peer.channelKey,
            peerId = peer.peerId,
            displayName = peer.displayName,
            updatedAtMs = peer.updatedAtMs,
        )
    }
    return outboxJson.encodeToString(
        PeersEnvelopeDto.serializer(),
        PeersEnvelopeDto(version = 1, peers = dtos),
    )
}

internal fun decodePeers(raw: String): List<CachedImPeer> {
    val root = outboxJson.parseToJsonElement(raw) as? JsonObject ?: return emptyList()
    val array = root["peers"] as? JsonArray ?: return emptyList()
    val out = ArrayList<CachedImPeer>(array.size)
    for (elem in array) {
        if (elem !is JsonObject) continue
        val dto = runCatching {
            outboxJson.decodeFromJsonElement(CachedImPeerDto.serializer(), elem)
        }.getOrNull() ?: continue
        val channelKey = dto.channelKey.trim()
        val peerId = dto.peerId.trim()
        val displayName = dto.displayName.trim()
        val updatedAtMs = dto.updatedAtMs
        if (channelKey.isEmpty() || peerId.isEmpty()) continue
        out += CachedImPeer(
            channelKey = channelKey,
            peerId = peerId,
            displayName = displayName,
            updatedAtMs = updatedAtMs,
        )
    }
    return out
}
