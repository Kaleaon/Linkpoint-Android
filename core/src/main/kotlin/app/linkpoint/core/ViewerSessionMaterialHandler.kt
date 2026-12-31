package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.EditableInventoryItemIssue
import app.linkpoint.core.model.EditableInventoryItemKind
import app.linkpoint.core.model.InventoryCreationKind
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MaterialFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** Typed failure reasons for standalone PBR material authoring & `UpdateMaterialAgentInventory` uploads. */
enum class MaterialAuthoringError {
    UNRESOLVED_ITEM,
    NOT_A_MATERIAL,
    LIBRARY_MATERIAL_READ_ONLY,
    MATERIAL_IN_TRASH,
    NO_MODIFY_PERMISSION,
    LIBRARY_FOLDER_READ_ONLY,
    TRASH_FOLDER_READ_ONLY,
    CURRENT_OUTFIT_FOLDER_READ_ONLY,
    CAPABILITY_UNAVAILABLE,
    UPDATE_REQUEST_HTTP_ERROR,
    MALFORMED_UPDATE_RESPONSE,
    UPLOAD_DENIED_BY_REGION,
    UPLOAD_HTTP_ERROR,
    SAVE_FAILED_STATE,
    INVALID_ASSET_ID,
    CREATE_TIMEOUT,
}

/** Validation failure raised before touching the simulator for a material edit/create operation. */
class MaterialAuthoringValidationException(
    val error: MaterialAuthoringError,
    override val message: String,
    val itemName: String? = null,
) : IllegalArgumentException(message)

/** Network/protocol failure raised during `CreateInventoryItem` or `UpdateMaterialAgentInventory`. */
class MaterialAuthoringIoException(
    val error: MaterialAuthoringError,
    override val message: String,
    val httpStatus: Int? = null,
    val detail: String? = null,
    val itemName: String? = null,
) : IOException(message)

/**
 * Standalone Inventory PBR Material (`AT_MATERIAL = 57`, `IT_MATERIAL = 26`) authoring handler
 * extracted from [ViewerSession], mirroring [ViewerSessionGestureHandler].
 */
internal class ViewerSessionMaterialHandler(
    private val session: ViewerSession,
) {
    private fun requireEditableMaterialItem(item: InventoryItem): InventoryItem {
        val inv = session._inventory.value
        val resolved = inv.resolveItem(item)
        if (resolved.assetType == ViewerSession.AT_LINK) {
            val msg = "This material link's target is not loaded yet."
            val _ = session._notices.tryEmit(
                ViewerNotice.Error(
                    text = msg,
                    typedReason = SessionNoticeReason.EditableInventoryItemError(
                        itemKind = EditableInventoryItemKind.MATERIAL,
                        issue = EditableInventoryItemIssue.LINK_TARGET_NOT_LOADED,
                    ),
                ),
            )
            throw MaterialAuthoringValidationException(
                error = MaterialAuthoringError.UNRESOLVED_ITEM,
                message = msg,
                itemName = item.name,
            )
        }
        if (resolved.assetType != ViewerSession.AT_MATERIAL) {
            val msg = "\"${resolved.name}\" is not a PBR material."
            throw MaterialAuthoringValidationException(
                error = MaterialAuthoringError.NOT_A_MATERIAL,
                message = msg,
                itemName = resolved.name,
            )
        }
        if (inv.isLibraryItem(item) || inv.isLibraryItem(resolved)) {
            val msg = "Library materials are read-only. Use Save As to copy this material to your inventory."
            val _ = session._notices.tryEmit(
                ViewerNotice.Error(
                    text = msg,
                    typedReason = SessionNoticeReason.EditableInventoryItemError(
                        itemKind = EditableInventoryItemKind.MATERIAL,
                        issue = EditableInventoryItemIssue.LIBRARY_READ_ONLY,
                    ),
                ),
            )
            throw MaterialAuthoringValidationException(
                error = MaterialAuthoringError.LIBRARY_MATERIAL_READ_ONLY,
                message = msg,
                itemName = resolved.name,
            )
        }
        if (inv.isItemInTrash(item) || inv.isItemInTrash(resolved)) {
            val msg = "Restore this material from Trash before editing."
            val _ = session._notices.tryEmit(
                ViewerNotice.Error(
                    text = msg,
                    typedReason = SessionNoticeReason.EditableInventoryItemError(
                        itemKind = EditableInventoryItemKind.MATERIAL,
                        issue = EditableInventoryItemIssue.IN_TRASH,
                    ),
                ),
            )
            throw MaterialAuthoringValidationException(
                error = MaterialAuthoringError.MATERIAL_IN_TRASH,
                message = msg,
                itemName = resolved.name,
            )
        }
        if (!resolved.canModify) {
            val msg = "You do not have modify permission for \"${resolved.name}\"."
            val _ = session._notices.tryEmit(
                ViewerNotice.Error(
                    text = msg,
                    typedReason = SessionNoticeReason.EditableInventoryItemError(
                        itemKind = EditableInventoryItemKind.MATERIAL,
                        issue = EditableInventoryItemIssue.NO_MODIFY,
                    ),
                ),
            )
            throw MaterialAuthoringValidationException(
                error = MaterialAuthoringError.NO_MODIFY_PERMISSION,
                message = msg,
                itemName = resolved.name,
            )
        }
        return resolved
    }

    private fun requireWritableMaterialFolder(folderId: UUID) {
        val inv = session._inventory.value
        if (inv.isLibraryFolder(folderId)) {
            val msg = "Cannot create materials inside the Library."
            val _ = session._notices.tryEmit(
                ViewerNotice.Error(
                    text = msg,
                    typedReason = SessionNoticeReason.CannotCreateInLibrary(InventoryCreationKind.MATERIAL),
                ),
            )
            throw MaterialAuthoringValidationException(
                error = MaterialAuthoringError.LIBRARY_FOLDER_READ_ONLY,
                message = msg,
            )
        }
        val trashId = inv.trashFolderId()
        if ((trashId != null && folderId == trashId) || inv.isFolderInTrash(folderId)) {
            val msg = "Cannot create materials inside Trash."
            val _ = session._notices.tryEmit(
                ViewerNotice.Error(
                    text = msg,
                    typedReason = SessionNoticeReason.CannotCreateInTrash(InventoryCreationKind.MATERIAL),
                ),
            )
            throw MaterialAuthoringValidationException(
                error = MaterialAuthoringError.TRASH_FOLDER_READ_ONLY,
                message = msg,
            )
        }
        if (inv.isCurrentOutfitFolder(folderId)) {
            val msg = "Cannot create materials inside Current Outfit."
            val _ = session._notices.tryEmit(
                ViewerNotice.Error(
                    text = msg,
                    typedReason = SessionNoticeReason.CannotCreateInCurrentOutfit,
                ),
            )
            throw MaterialAuthoringValidationException(
                error = MaterialAuthoringError.CURRENT_OUTFIT_FOLDER_READ_ONLY,
                message = msg,
            )
        }
    }

    private fun requireUpdateMaterialCapability(): String = session._capabilities.value["UpdateMaterialAgentInventory"]
        ?.takeIf { it.isNotBlank() }
        ?: throw MaterialAuthoringIoException(
            error = MaterialAuthoringError.CAPABILITY_UNAVAILABLE,
            message = "This region does not advertise UpdateMaterialAgentInventory.",
        )

    /**
     * Upload a binary LLSD glTF 2.0 material asset for an existing Inventory item (`AT_MATERIAL = 57`)
     * via the simulator's two-step `UpdateMaterialAgentInventory` capability, update [InventoryState]
     * with the server-returned `new_asset` UUID + recomputed CRC32, and invalidate [materialFetcher].
     */
    suspend fun saveMaterialAsset(
        item: InventoryItem,
        material: GltfMaterial,
        materialFetcher: MaterialFetcher? = null,
    ): UUID? {
        session.requireConnected()
        val resolved = requireEditableMaterialItem(item)
        val cap = requireUpdateMaterialCapability()
        val previousAssetId = resolved.assetId
        val expectedDirGen = session.assetDiskCache?.dirGeneration()
        val reqBody = Llsd.toXml(mapOf("item_id" to resolved.id))
        val step1 = session.http.post(
            cap,
            reqBody.toByteArray(),
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
        )
        if (!step1.ok) {
            throw MaterialAuthoringIoException(
                error = MaterialAuthoringError.UPDATE_REQUEST_HTTP_ERROR,
                message = "Material update request failed (HTTP ${step1.status}).",
                httpStatus = step1.status,
                itemName = resolved.name,
            )
        }
        val m1 = Llsd.parseXml(step1.body).asLlsdMap()
            ?: throw MaterialAuthoringIoException(
                error = MaterialAuthoringError.MALFORMED_UPDATE_RESPONSE,
                message = "Malformed UpdateMaterialAgentInventory response.",
                itemName = resolved.name,
            )
        val uploader = m1["uploader"]?.toString()
        if (uploader.isNullOrBlank()) {
            val serverDetail = m1["error"].asLlsdMap()?.get("message")?.toString()
                ?: m1["state"]?.toString()
            throw MaterialAuthoringIoException(
                error = MaterialAuthoringError.UPLOAD_DENIED_BY_REGION,
                message = serverDetail ?: "Material upload denied by region.",
                detail = serverDetail,
                itemName = resolved.name,
            )
        }
        session.validateUploaderUrl(uploader)
        val payload = material.encodeAsset()
        val step2 = session.http.post(
            uploader,
            payload,
            "application/octet-stream",
            mapOf("Accept" to "application/llsd+xml"),
            45_000,
        )
        if (!step2.ok) {
            throw MaterialAuthoringIoException(
                error = MaterialAuthoringError.UPLOAD_HTTP_ERROR,
                message = "Material upload failed (HTTP ${step2.status}).",
                httpStatus = step2.status,
                itemName = resolved.name,
            )
        }
        val m2 = Llsd.parseXml(step2.body).asLlsdMap().orEmpty()
        val state = m2["state"]?.toString()
        if (state != null && state != "complete") {
            val serverDetail = m2["error"].asLlsdMap()?.get("message")?.toString()
            throw MaterialAuthoringIoException(
                error = MaterialAuthoringError.SAVE_FAILED_STATE,
                message = serverDetail ?: "Material save failed ($state).",
                detail = serverDetail ?: state,
                itemName = resolved.name,
            )
        }
        val newAssetId = when (val parsedAsset = parseLlsdUploadUuid(m2["new_asset"])) {
            is LlsdUploadUuidResult.Valid -> parsedAsset.uuid

            LlsdUploadUuidResult.Absent -> null

            LlsdUploadUuidResult.Invalid -> throw MaterialAuthoringIoException(
                error = MaterialAuthoringError.INVALID_ASSET_ID,
                message = "The region returned an invalid material asset ID.",
                itemName = resolved.name,
            )
        }
        if (newAssetId != null) {
            withContext(Dispatchers.IO) {
                session.assetDiskCache?.put("mat_$newAssetId", payload, expectedDirGeneration = expectedDirGen)
            }
            session.updateInventoryState { st, _ ->
                val list = st.items[resolved.parentId] ?: return@updateInventoryState st
                st.copy(
                    items = st.items + (
                        resolved.parentId to list.map { cur ->
                            if (cur.id == resolved.id) cur.copy(assetId = newAssetId).withRecomputedCrc32() else cur
                        }
                        ),
                )
            }
            if (previousAssetId != null && previousAssetId != newAssetId) {
                materialFetcher?.invalidate(previousAssetId)
            }
            materialFetcher?.invalidate(newAssetId)
        } else if (previousAssetId != null) {
            materialFetcher?.invalidate(previousAssetId)
        }
        return newAssetId
    }

    /**
     * Create a new PBR material item in [folderId] via `CreateInventoryItem` (`AT_MATERIAL = 57`,
     * `IT_MATERIAL = 26`), await the server-assigned item, and upload [material] through
     * `UpdateMaterialAgentInventory`.
     */
    suspend fun createMaterialAsync(
        folderId: UUID,
        name: String,
        material: GltfMaterial = GltfMaterial(),
        description: String = "",
        materialFetcher: MaterialFetcher? = null,
    ): InventoryItem {
        session.requireConnected()
        requireWritableMaterialFolder(folderId)
        val _ = requireUpdateMaterialCapability()
        val cleanName = name.trim().ifBlank { "New Material" }.take(63)
        val cleanDesc = description.trim().take(127)
        val finalItem = session.createInventoryItemViaUdp(
            circuit = session.circuit!!,
            folderId = folderId,
            assetType = ViewerSession.AT_MATERIAL,
            invType = ViewerSession.IT_MATERIAL,
            wearableType = 0,
            name = cleanName,
            description = cleanDesc,
            recordSyntheticItemId = true,
            rejectNullItemId = false,
        ) ?: throw MaterialAuthoringIoException(
            error = MaterialAuthoringError.CREATE_TIMEOUT,
            message = "Timed out waiting for simulator to create material \"$cleanName\". Please try again.",
            itemName = cleanName,
        )
        val newAsset = saveMaterialAsset(finalItem, material, materialFetcher = materialFetcher)
        return if (newAsset != null) finalItem.copy(assetId = newAsset).withRecomputedCrc32() else finalItem
    }
}
