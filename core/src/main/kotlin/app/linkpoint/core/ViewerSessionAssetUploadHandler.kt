package app.linkpoint.core

import app.linkpoint.core.audio.OggInfo
import app.linkpoint.core.image.J2kHeader
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BvhToAnimCompiler
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.MeshUploadEncoder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

internal fun ViewerSession.isAssetUploadQuoteCurrentImpl(quote: AssetUploadQuote): Boolean = uploadScopeTracker.isQuoteCurrent(quote)

/**
 * Upload a PNG snapshot to the resident's Second Life Profile Feed at L$0 cost using the
 * three-step web profile S3 upload flow (OpenID cookie -> `snapshots/s3_upload_config` ->
 * multipart S3 POST -> HTTPS `Location` redirect publish).
 */
internal suspend fun ViewerSession.uploadSnapshotToProfileFeedImpl(
    pngBytes: ByteArray,
    caption: String = "",
    includeLocation: Boolean = true,
): ProfileFeedUploadResult {
    requireConnected()
    val creds = webProfileCredentials
        ?: throw java.io.IOException("Profile Feed is not available on this grid.")
    val simProfileUrl = (_gridCapabilityProfile.value.simulatorFeatures["OpenProfileURL"] as? String)
        ?.trim()
        ?.takeIf { it.startsWith("https://", ignoreCase = true) }
    val effectiveIncludeLocation = RlvaLocationGate.effectiveIncludeSnapshotLocation(
        rlva = rlva,
        requestedIncludeLocation = includeLocation,
    )
    val (result, updatedCookie) = WebProfileSnapshotClient.uploadSnapshot(
        http = http,
        credentials = creds,
        cachedCookie = webProfileCookie,
        pngBytes = pngBytes,
        caption = caption,
        includeLocation = effectiveIncludeLocation,
        webProfileBaseUrl = creds.webProfileUrl ?: simProfileUrl,
        endpointPolicy = endpointPolicy,
    )
    webProfileCookie = updatedCookie
    system(SystemChatReason.PostedSnapshotToProfileFeed)
    return result
}

/**
 * Send a JPEG snapshot as an in-world email postcard via the region's `SendPostcard`
 * capability (`LLPostcardUploadInfo`). Never logs recipient email addresses.
 */
internal suspend fun ViewerSession.sendSnapshotPostcardImpl(
    jpegBytes: ByteArray,
    recipientEmail: String,
    senderName: String = this@sendSnapshotPostcardImpl.selfName.orEmpty(),
    subject: String = "",
    message: String = "",
    globalPosition: Triple<Double, Double, Double>? = null,
) {
    requireConnected()
    RlvaLocationGate.requireShowLocationOrNotice(this)
    require(jpegBytes.isNotEmpty()) { "Encoded JPEG postcard payload is empty" }
    val cleanRecipient = recipientEmail.trim()
    require(EmailValidator.isValidEmail(cleanRecipient)) { "Enter a valid recipient email address." }
    val cap = _capabilities.value["SendPostcard"]?.takeIf { it.isNotBlank() }
        ?: throw java.io.IOException("Email postcards are not supported in this region.")
    val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(cap)
    val _ = endpointPolicy.validateUrl(cap, allowUnresolvedHost = true)

    val resolvedGlobalPos = globalPosition ?: run {
        val reg = _region.value
        val pos = _agentPosition.value
        val originX = if (reg != null) (reg.handle ushr 32).toDouble() else 0.0
        val originY = if (reg != null) (reg.handle and 0xFFFFFFFFL).toDouble() else 0.0
        Triple(
            originX + (pos?.x?.toDouble() ?: 128.0),
            originY + (pos?.y?.toDouble() ?: 128.0),
            pos?.z?.toDouble() ?: 25.0,
        )
    }
    val cleanSenderName = senderName.trim().ifEmpty { selfName.orEmpty().ifBlank { "Resident" } }.take(63)
    val cleanSubject = subject.trim().take(255)
    val cleanMessage = message.trim().take(1024)

    val reqMap = linkedMapOf<String, Any?>(
        "pos-global" to listOf(resolvedGlobalPos.first, resolvedGlobalPos.second, resolvedGlobalPos.third),
        "to" to cleanRecipient,
        "from" to "",
        "name" to cleanSenderName,
        "subject" to cleanSubject,
        "msg" to cleanMessage,
        "allow_publish" to false,
        "mature_publish" to false,
    )
    val step1 = http.post(
        url = cap,
        body = Llsd.toXml(reqMap).toByteArray(Charsets.UTF_8),
        contentType = "application/llsd+xml",
        headers = mapOf("Accept" to "application/llsd+xml"),
        timeoutMs = 30_000,
    )
    if (!step1.ok) {
        throw java.io.IOException("Postcard request failed (HTTP ${step1.status})")
    }
    val m1 = Llsd.parseXml(step1.body).asLlsdMap()
        ?: throw java.io.IOException("Malformed postcard upload response")
    val state = m1["state"]?.toString().orEmpty()
    val uploader = m1["uploader"]?.toString()?.trim().orEmpty()
    if ((state != "upload" && state != "complete") || uploader.isEmpty()) {
        val err = m1["error"].asLlsdMap()?.get("message")?.toString()?.takeIf { it.isNotBlank() }
            ?: m1["message"]?.toString()?.takeIf { it.isNotBlank() }
            ?: "Postcard request denied"
        throw java.io.IOException(err)
    }
    validateUploaderUrl(uploader)
    val step2 = http.post(
        url = uploader,
        body = jpegBytes,
        contentType = "application/octet-stream",
        headers = mapOf("Accept" to "application/llsd+xml"),
        timeoutMs = 60_000,
    )
    if (!step2.ok) {
        throw java.io.IOException("Postcard image upload failed (HTTP ${step2.status})")
    }
    val m2 = Llsd.parseXml(step2.body).asLlsdMap()
        ?: throw java.io.IOException("Malformed postcard completion response")
    val finalState = m2["state"]?.toString().orEmpty()
    if (finalState != "complete") {
        val err = m2["error"].asLlsdMap()?.get("message")?.toString()?.takeIf { it.isNotBlank() }
            ?: m2["message"]?.toString()?.takeIf { it.isNotBlank() }
            ?: "Postcard delivery failed"
        throw java.io.IOException(err)
    }
    system(SystemChatReason.SentSnapshotPostcard)
}

/**
 * Step 1 of Second Life's `NewFileAgentInventory` capability (with `MeshUploadFlag` fallback
 * for mesh uploads): POST asset metadata (and `asset_resources` for meshes) to obtain a
 * server-quoted `upload_price`, Land Impact weights, and one-time `uploader` URL without
 * transmitting step 2 bytes or deducting L$.
 */
internal suspend fun ViewerSession.requestAssetUploadQuoteImpl(
    assetType: String,
    inventoryType: String,
    assetTypeCode: Int,
    invTypeCode: Int,
    typeDefaultFolder: Int,
    name: String,
    description: String = "Uploaded from Linkpoint",
    expectedCost: Int? = null,
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
    assetResources: Map<String, Any?>? = null,
    groupMask: Int? = null,
    everyoneMask: Int? = null,
): AssetUploadQuote {
    requireConnected()
    val uploadScope = uploadScopeTracker.currentUploadScope()
        ?: throw IllegalStateException("Upload quote requires an active session.")
    val cap = _capabilities.value["NewFileAgentInventory"]?.takeIf { it.isNotBlank() }
        ?: if (assetType == "mesh") {
            _capabilities.value["MeshUploadFlag"]?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        ?: throw java.io.IOException("This region does not advertise NewFileAgentInventory")
    val targetFolder = targetFolderId
        ?: _inventory.value.personalSystemFolderId(typeDefaultFolder)
        ?: _inventory.value.rootId
        ?: Messages.NULL_UUID
    requireCreationDestinationAllowed(
        folderId = targetFolder,
        kind = InventoryCreationKind.UPLOAD,
        libraryMessage = "Cannot upload assets into the Library.",
        trashMessage = "Cannot upload assets into Trash.",
        currentOutfitMessage = "Cannot upload assets into Current Outfit.",
    )
    val cleanName = name.take(63)
    val cleanDesc = description.take(127)
    val categoryDefaults = defaultCreationPermissions().forUploadAssetType(assetType, inventoryType)
    val resolvedNextOwnerMask = nextOwnerMask ?: categoryDefaults.nextOwnerMask.toInt()
    val resolvedGroupMask = groupMask ?: categoryDefaults.groupMask.toInt()
    val resolvedEveryoneMask = everyoneMask ?: categoryDefaults.everyoneMask.toInt()
    val reqMap = linkedMapOf<String, Any?>(
        "asset_type" to assetType,
        "inventory_type" to inventoryType,
        "folder_id" to targetFolder,
        "name" to cleanName,
        "description" to cleanDesc,
        "everyone_mask" to resolvedEveryoneMask,
        "group_mask" to resolvedGroupMask,
        "next_owner_mask" to resolvedNextOwnerMask,
    )
    if (expectedCost != null) {
        reqMap["expected_upload_cost"] = expectedCost
    }
    if (assetResources != null) {
        reqMap["asset_resources"] = assetResources
    }
    val reqBody = Llsd.toXml(reqMap)
    uploadScopeTracker.requireScopeUnchanged(uploadScope.id)
    val step1 = http.post(cap, reqBody.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 30_000)
    uploadScopeTracker.requireScopeUnchanged(uploadScope.id)
    if (!step1.ok) throw java.io.IOException("Upload quote request failed (HTTP ${step1.status})")
    val m1 = Llsd.parseXml(step1.body).asLlsdMap()
        ?: throw java.io.IOException("Malformed upload quote response")
    val state = m1["state"]?.toString().orEmpty()
    val uploader = m1["uploader"]?.toString()
    if ((state != "upload" && state != "complete") || uploader.isNullOrBlank()) {
        val err = m1["error"].asLlsdMap()?.get("message")?.toString()
            ?: m1["message"]?.toString()?.takeIf { it.isNotBlank() }
            ?: state.ifBlank { "Upload denied" }
        throw java.io.IOException(err)
    }
    validateUploaderUrl(uploader)
    val quotedPrice = (m1["upload_price"] as? Number)?.toInt()
        ?: (m1["upload_fee"] as? Number)?.toInt()
        ?: (m1["expected_upload_cost"] as? Number)?.toInt()
        ?: (expectedCost ?: 0)
    val resourceCost = (m1["resource_cost"] as? Number)?.toDouble()
    val downloadCost = (m1["mesh_streaming_cost"] as? Number)?.toDouble()
        ?: (m1["download_cost"] as? Number)?.toDouble()
        ?: (m1["streaming_cost"] as? Number)?.toDouble()
        ?: resourceCost
    val physicsCost = (m1["physics_cost"] as? Number)?.toDouble()
    val serverCost = (m1["simulation_cost"] as? Number)?.toDouble()
        ?: (m1["server_cost"] as? Number)?.toDouble()

    uploadScopeTracker.requireScopeUnchanged(uploadScope.id)
    return AssetUploadQuote(
        assetType = assetType,
        inventoryType = inventoryType,
        assetTypeCode = assetTypeCode,
        invTypeCode = invTypeCode,
        folderId = targetFolder,
        name = cleanName,
        description = cleanDesc,
        nextOwnerMask = resolvedNextOwnerMask,
        uploaderUrl = uploader,
        uploadPrice = quotedPrice.coerceAtLeast(0),
        state = state,
        resourceCost = resourceCost,
        downloadCost = downloadCost,
        physicsCost = physicsCost,
        serverCost = serverCost,
        uploadScopeId = uploadScope.id,
    )
}

/**
 * Upload a `bodypart` or `clothing` `LLWearable` asset via UDP `CreateInventoryItem` +
 * `AssetUploadRequest` + acknowledged `UpdateInventoryItem`.
 */
internal suspend fun ViewerSession.uploadWearableAssetImpl(
    name: String,
    wearable: LLWearable,
    description: String = wearable.description.ifBlank { "Uploaded from Linkpoint" },
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): UUID {
    requireConnected()
    val wearableType = wearable.wearableType
    val isBodyPart = wearableType?.isBodyPart == true
    val wearableDefaults = defaultCreationPermissions().wearables
    val resolvedNextOwnerMask = nextOwnerMask?.let { it.toLong() and 0xFFFFFFFFL }
        ?: wearableDefaults.nextOwnerMask
    val (_, assetId, _) = persistWearableCopyViaUdp(
        wearableType = wearableType,
        wearableTypeCode = wearable.typeCode,
        isBodyPart = isBodyPart,
        wearable = wearable,
        name = name,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = resolvedNextOwnerMask,
        groupMask = wearableDefaults.groupMask,
        everyoneMask = wearableDefaults.everyoneMask,
    )
    return assetId
}

/**
 * Step 2 of `NewFileAgentInventory`: transmit encoded [payload] bytes to [quote.uploaderUrl],
 * validate completion state and returned UUIDs, optimistically insert `new_inventory_item`
 * into [_inventory], optionally reconcile the target folder via [fetchInventoryFolder] when
 * [syncFolder] is true, and optionally call [refreshBalance] when [refreshBalanceAfter] is
 * true so the resident's L$ balance reflects any fee charged. Throws
 * [UploadQuoteExpiredException] if the one-time uploader URL has expired (HTTP 404/410 or
 * expired-uploader simulator error).
 */
internal suspend fun ViewerSession.confirmAssetUploadImpl(
    quote: AssetUploadQuote,
    payload: ByteArray,
    syncFolder: Boolean = true,
    refreshBalanceAfter: Boolean = true,
): AssetUploadResult {
    requireConnected()
    require(payload.isNotEmpty()) { "Encoded asset payload is empty" }
    validateUploaderUrl(quote.uploaderUrl)
    val uploadScope = uploadScopeTracker.currentUploadScope()
    if (quote.uploadScopeId == null || uploadScope == null || quote.uploadScopeId != uploadScope.id) {
        throw IllegalStateException("Upload session changed. Request a new quote.")
    }
    val step2 = http.post(
        quote.uploaderUrl,
        payload,
        quote.uploadContentType,
        mapOf("Accept" to "application/llsd+xml"),
        60_000,
    )
    if (step2.status == 404 || step2.status == 410) {
        throw UploadQuoteExpiredException(
            "Upload quote expired (HTTP ${step2.status}). Request a fresh quote and try again.",
        )
    }
    if (!step2.ok) throw java.io.IOException("Asset upload failed (HTTP ${step2.status})")
    val m2 = Llsd.parseXml(step2.body).asLlsdMap()
        ?: throw java.io.IOException("Malformed upload completion response")
    val state = m2["state"]?.toString().orEmpty()
    if (state != "complete") {
        val err = m2["error"].asLlsdMap()?.get("message")?.toString()?.takeIf { it.isNotBlank() }
            ?: m2["message"]?.toString()?.takeIf { it.isNotBlank() }
            ?: "Asset upload failed (${state.ifBlank { "incomplete" }})"
        if (err.contains("expired", ignoreCase = true) || err.contains("invalid uploader", ignoreCase = true)) {
            throw UploadQuoteExpiredException(err)
        }
        throw java.io.IOException(err)
    }
    // A sentinel id in the completion reply names no minted asset/item:
    // a blank/invisible/BoM new_asset on a non-texture upload (or a BoM
    // sentinel on any upload) and any sentinel new_inventory_item are
    // masked like the null UUID, so the surviving real id is used and a
    // sentinel is never inserted into inventory or handed back as the
    // upload result. Blank/invisible stay real on texture uploads.
    val rawAssetId = parseNonNilLlsdUuid(m2["new_asset"])?.takeUnless {
        AvatarTextureSlots.isBomSentinel(it) ||
            (quote.assetType != "texture" && isSentinelTextAssetId(it))
    }
    val rawItemId = parseReadableTextAssetId(m2["new_inventory_item"])
    if (rawAssetId == null && rawItemId == null) {
        val err = m2["error"].asLlsdMap()?.get("message")?.toString()?.takeIf { it.isNotBlank() }
            ?: "Asset upload completed without returning an asset or inventory item ID"
        throw java.io.IOException(err)
    }
    val resolvedAssetId = rawAssetId ?: rawItemId!!
    val resolvedItemId = rawItemId ?: rawAssetId!!
    return uploadScopeTracker.publishCommittedUploadReceipt(
        quote = quote,
        uploadScope = uploadScope,
        resolvedAssetId = resolvedAssetId,
        resolvedItemId = resolvedItemId,
        syncFolder = syncFolder,
        refreshBalanceAfter = refreshBalanceAfter,
    )
}

/** Convenience wrapper for [confirmAssetUpload] returning only the created asset UUID. */
internal suspend fun ViewerSession.completeAssetUploadImpl(
    quote: AssetUploadQuote,
    payload: ByteArray,
): UUID = run {
    confirmAssetUpload(quote, payload).assetId
}

/** Request a server fee quote for a JPEG2000 (`.j2c`) texture upload. */
internal suspend fun ViewerSession.requestTextureUploadQuoteImpl(
    name: String,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = run {
    requestAssetUploadQuote(
        assetType = "texture",
        inventoryType = "texture",
        assetTypeCode = 0,
        invTypeCode = 0,
        typeDefaultFolder = 0,
        name = name,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )
}

/**
 * Request a server fee quote for a JPEG2000 (`.j2c`) snapshot upload targeting the resident's
 * Photo Album folder (`typeDefault = 15`) with `inventory_type = "snapshot"` (`invTypeCode = 15`).
 */
internal suspend fun ViewerSession.requestSnapshotUploadQuoteImpl(
    name: String,
    description: String = "Snapshot from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = run {
    requestAssetUploadQuote(
        assetType = "texture",
        inventoryType = "snapshot",
        assetTypeCode = 0,
        invTypeCode = 15,
        typeDefaultFolder = 15,
        name = name,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )
}

/**
 * Request a server fee quote and Land Impact calculation for a multi-LOD 3D mesh upload.
 * Sends `inventory_type = "object"`, Objects folder (`6`), and `asset_resources` per
 * Official Viewer `llmeshrepository.cpp`.
 */
internal suspend fun ViewerSession.requestMeshUploadQuoteImpl(
    name: String,
    assetResources: Map<String, Any?>,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = run {
    requestAssetUploadQuote(
        assetType = "mesh",
        inventoryType = "object",
        assetTypeCode = 6,
        invTypeCode = 6,
        typeDefaultFolder = 6,
        name = name,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
        assetResources = assetResources,
    )
}

private fun ViewerSession.buildDefaultMeshAssetResources(
    name: String,
    llMeshBytes: ByteArray,
): Map<String, Any?> = linkedMapOf(
    "metric" to "MUT_Unspecified",
    "mesh_list" to listOf(llMeshBytes),
    "texture_list" to emptyList<ByteArray>(),
    "instance_list" to listOf(
        linkedMapOf(
            "mesh" to 0,
            "mesh_name" to name.take(63),
            "position" to listOf(0.0, 0.0, 0.0),
            "rotation" to listOf(0.0, 0.0, 0.0, 1.0),
            "scale" to listOf(1.0, 1.0, 1.0),
            "physics_shape_type" to 2,
        ),
    ),
)

/** Convenience overload for requesting a mesh upload quote directly from encoded LLMesh bytes. */
internal suspend fun ViewerSession.requestMeshUploadQuoteImpl(
    name: String,
    llMeshBytes: ByteArray,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = requestMeshUploadQuote(
    name = name,
    assetResources = buildDefaultMeshAssetResources(name, llMeshBytes),
    description = description,
    targetFolderId = targetFolderId,
    nextOwnerMask = nextOwnerMask,
)

/** Request a server fee quote for an Ogg Vorbis sound upload. */
internal suspend fun ViewerSession.requestSoundUploadQuoteImpl(
    name: String,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = run {
    requestAssetUploadQuote(
        assetType = "sound",
        inventoryType = "sound",
        assetTypeCode = 1,
        invTypeCode = 1,
        typeDefaultFolder = 1,
        name = name,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )
}

/** Request a server fee quote for a binary `.anim` animation upload. */
internal suspend fun ViewerSession.requestAnimationUploadQuoteImpl(
    name: String,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = run {
    requestAssetUploadQuote(
        assetType = "animation",
        inventoryType = "animation",
        assetTypeCode = 20,
        invTypeCode = 19,
        typeDefaultFolder = 20,
        name = name,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )
}

/** Request a server fee quote for a glTF 2.0 PBR material (`AT_MATERIAL = 57`) upload. */
internal suspend fun ViewerSession.requestMaterialUploadQuoteImpl(
    name: String,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = run {
    requestAssetUploadQuote(
        assetType = "material",
        inventoryType = "material",
        assetTypeCode = 57,
        invTypeCode = 26,
        typeDefaultFolder = 57,
        name = name,
        description = description,
        expectedCost = 0,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )
}

/** Request a server fee quote for a plain-text notecard (`typeDefault = 7`) upload. */
internal suspend fun ViewerSession.requestNotecardUploadQuoteImpl(
    name: String,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = run {
    requestAssetUploadQuote(
        assetType = "notecard",
        inventoryType = "notecard",
        assetTypeCode = 7,
        invTypeCode = 7,
        typeDefaultFolder = 7,
        name = name,
        description = description,
        expectedCost = 0,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )
}

/** Request a server fee quote for an LSL script (`typeDefault = 10`) upload. */
internal suspend fun ViewerSession.requestScriptUploadQuoteImpl(
    name: String,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
): AssetUploadQuote = run {
    requestAssetUploadQuote(
        assetType = "lsltext",
        inventoryType = "script",
        assetTypeCode = 10,
        invTypeCode = 10,
        typeDefaultFolder = 10,
        name = name,
        description = description,
        expectedCost = 0,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )
}

/**
 * Upload a texture asset via the region's `NewFileAgentInventory` capability.
 * Interactive UI flows should prefer [requestTextureUploadQuote] + [confirmAssetUpload].
 */
internal suspend fun ViewerSession.uploadTextureImpl(
    name: String,
    imageBytes: ByteArray,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
    quote: AssetUploadQuote? = null,
): UploadedAssetResult {
    require(MeshUploadEncoder.isJpeg2000Codestream(imageBytes) && J2kHeader.probe(imageBytes) != null) {
        "Texture upload payload must be a valid JPEG 2000 (.j2c) codestream"
    }
    val activeQuote = quote ?: requestTextureUploadQuote(name, description, targetFolderId, nextOwnerMask)
    val res = confirmAssetUpload(activeQuote, imageBytes)
    return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
}

/**
 * Upload a 3D mesh asset (`.llmesh` binary) via `NewFileAgentInventory` into the `Objects`
 * folder (`typeDefault == 6`). Interactive UI flows should prefer [requestMeshUploadQuote] +
 * [confirmAssetUpload].
 */
internal suspend fun ViewerSession.uploadMeshModelImpl(
    name: String,
    llMeshBytes: ByteArray,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
    quote: AssetUploadQuote? = null,
    assetResources: Map<String, Any?>? = null,
    syncFolder: Boolean = true,
    refreshBalanceAfter: Boolean = true,
): UploadedAssetResult {
    val effectiveResources = assetResources ?: buildDefaultMeshAssetResources(name, llMeshBytes)
    val activeQuote = quote ?: requestMeshUploadQuote(
        name = name,
        assetResources = effectiveResources,
        description = description,
        targetFolderId = targetFolderId,
        nextOwnerMask = nextOwnerMask,
    )
    val step2Payload = Llsd.toXml(effectiveResources).toByteArray(Charsets.UTF_8)
    val res = confirmAssetUpload(
        quote = activeQuote,
        payload = step2Payload,
        syncFolder = syncFolder,
        refreshBalanceAfter = refreshBalanceAfter,
    )
    return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
}

/** Upload a validated 44.1 kHz Ogg Vorbis sound asset (`asset_type = sound`) via `NewFileAgentInventory`. */
internal suspend fun ViewerSession.uploadSoundAssetImpl(
    name: String,
    wavBytes: ByteArray,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
    quote: AssetUploadQuote? = null,
): UploadedAssetResult {
    val info = try {
        OggInfo.parse(wavBytes)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException(
            "Sound upload requires validated 44.1 kHz Ogg Vorbis (.ogg) audio (${e.message ?: "invalid header"}).",
            e,
        )
    }
    require(info.sampleRate == 44_100) {
        "Sound sample rate is ${info.sampleRate} Hz; Second Life requires 44,100 Hz Ogg Vorbis audio."
    }
    require(info.totalSamples > 0L) {
        "Ogg Vorbis sound clip has zero duration."
    }
    require(info.durationSeconds <= 30.05f) {
        "Sound clip is %.1fs; Second Life limits sound uploads to 30 seconds.".format(info.durationSeconds)
    }
    val activeQuote = quote ?: requestSoundUploadQuote(name, description, targetFolderId, nextOwnerMask)
    val res = confirmAssetUpload(activeQuote, wavBytes)
    return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
}

/** Upload a `.bvh` (compiled to SL `.anim` v1.0) or binary `.anim` asset (`asset_type = animation`) via `NewFileAgentInventory`. */
internal suspend fun ViewerSession.uploadAnimationAssetImpl(
    name: String,
    animBytes: ByteArray,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
    quote: AssetUploadQuote? = null,
): UploadedAssetResult {
    val preparedPayload = BvhToAnimCompiler.prepareForUpload(animBytes)
    val activeQuote = quote ?: requestAnimationUploadQuote(name, description, targetFolderId, nextOwnerMask)
    val res = confirmAssetUpload(activeQuote, preparedPayload)
    return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
}

/** Upload a glTF 2.0 PBR material asset (`asset_type = material`, AT_MATERIAL = 57) via `NewFileAgentInventory`. */
internal suspend fun ViewerSession.uploadMaterialAssetImpl(
    name: String,
    gltfMaterialBytes: ByteArray,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
    quote: AssetUploadQuote? = null,
): UploadedAssetResult {
    val activeQuote = quote ?: requestMaterialUploadQuote(name, description, targetFolderId, nextOwnerMask)
    val res = confirmAssetUpload(activeQuote, gltfMaterialBytes)
    return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
}

/** Upload a plain-text or Linden-formatted notecard asset (`asset_type = notecard`, typeDefault = 7) via `NewFileAgentInventory`. */
internal suspend fun ViewerSession.uploadNotecardAssetImpl(
    name: String,
    notecardBytes: ByteArray,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
    quote: AssetUploadQuote? = null,
): UploadedAssetResult {
    val preparedPayload = NotecardParser.ensureLindenNotecard(notecardBytes)
    val activeQuote = quote ?: requestNotecardUploadQuote(name, description, targetFolderId, nextOwnerMask)
    val res = confirmAssetUpload(activeQuote, preparedPayload)
    return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
}

/** Upload an LSL script source asset (`asset_type = lsltext`, typeDefault = 10) via `NewFileAgentInventory`. */
internal suspend fun ViewerSession.uploadScriptAssetImpl(
    name: String,
    scriptBytes: ByteArray,
    description: String = "Uploaded from Linkpoint",
    targetFolderId: UUID? = null,
    nextOwnerMask: Int? = null,
    quote: AssetUploadQuote? = null,
): UploadedAssetResult {
    val activeQuote = quote ?: requestScriptUploadQuote(name, description, targetFolderId, nextOwnerMask)
    val res = confirmAssetUpload(activeQuote, scriptBytes)
    return UploadedAssetResult(res.assetId, res.inventoryItemId, res.folderId)
}
