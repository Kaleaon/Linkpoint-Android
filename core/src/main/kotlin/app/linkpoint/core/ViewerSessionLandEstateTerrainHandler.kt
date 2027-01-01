package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.MAX_TERRAIN_RAW_DOWNLOAD_BYTES
import app.linkpoint.core.ViewerSession.Companion.TERRAIN_RAW_SIZE_BYTES
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.SceneStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.util.UUID

/** Request an estate Top Scripts or Top Colliders report (`LandStatRequest`, Low 421). */
internal fun ViewerSession.requestLandStatImpl(
    reportType: LandStatReportType,
    requestFlags: Long = LandStatRequestFlags.NONE,
    filter: String = "",
    parcelLocalId: Int = 0,
) {
    requireConnected()
    synchronized(landStatLock) {
        landStatEntriesByKey.clear()
        _landStatReport.value = LandStatReportState(
            reportType = reportType,
            requestFlags = requestFlags,
            entries = emptyList(),
            totalObjectCount = 0,
            isLoading = true,
            hasReceivedReply = false,
        )
    }
    circuit!!.send(
        Messages.landStatRequest(
            agentId = agentId,
            sessionId = sessionId,
            reportType = reportType,
            requestFlags = requestFlags,
            filter = filter,
            parcelLocalId = parcelLocalId,
        ),
    )
}

/**
 * Return a selected object from `LandStatReply` by task UUID (`ParcelReturnObjects` `TaskIDs`)
 * or by local ID (`DeRezObject` `DEST_RETURN_TO_OWNER`) without requiring the object to be in
 * the avatar's local [SceneStore].
 */
internal fun ViewerSession.returnLandStatTaskImpl(
    taskId: UUID,
    taskLocalId: Long = 0L,
    parcelLocalId: Int = this@returnLandStatTaskImpl._parcel.value?.localId ?: 0,
): Boolean {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed(
            localId = taskLocalId.takeIf { it > 0L },
            objectId = taskId.takeIf { it != Messages.NULL_UUID },
        ).isAllowed
    ) {
        return false
    }
    val activeCircuit = circuit
    if (_state.value != ConnectionState.CONNECTED || activeCircuit == null) return false
    return when {
        taskId != Messages.NULL_UUID -> {
            activeCircuit.send(
                Messages.parcelReturnObjects(
                    agentId = agentId,
                    sessionId = sessionId,
                    localId = parcelLocalId.coerceAtLeast(0),
                    returnType = 16L,
                    taskIds = listOf(taskId),
                ),
            )
            system(SystemChatReason.RequestedEstateObjectReturnById(taskId))
            true
        }

        taskLocalId > 0L -> {
            activeCircuit.send(
                Messages.deRezObject(
                    agentId = agentId,
                    sessionId = sessionId,
                    localIds = listOf(taskLocalId),
                    destination = Messages.DEST_RETURN_TO_OWNER,
                    destFolderId = Messages.NULL_UUID,
                    groupId = _activeGroupId.value ?: Messages.NULL_UUID,
                ),
            )
            system(SystemChatReason.RequestedEstateObjectReturnByLocalId(taskLocalId))
            true
        }

        else -> false
    }
}

internal fun ViewerSession.clearLandStatState() {
    synchronized(landStatLock) {
        landStatEntriesByKey.clear()
        _landStatReport.value = LandStatReportState()
    }
}

private fun estateOwnerMessageRequiresRlvaLandEdit(method: String, params: List<String>): Boolean = when (method.trim().lowercase(java.util.Locale.ROOT)) {
    "texturedetail",
    "textureheights",
    "texturecommit",
    "setregionterrain",
    "estateobjectreturn",
    -> true

    "terrain" -> {
        val subcommand = params.firstOrNull()?.trim()?.lowercase(java.util.Locale.ROOT)
        subcommand == "bake" || subcommand == "upload filename"
    }

    else -> false
}

internal fun ViewerSession.sendEstateOwnerMessageImpl(method: String, params: List<String> = emptyList()) {
    if (estateOwnerMessageRequiresRlvaLandEdit(method, params) &&
        !worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed
    ) {
        return
    }
    requireConnected()
    circuit!!.send(Messages.estateOwnerMessage(agentId, sessionId, method, params))
    system(SystemChatReason.SentEstateCommand(method))
}

/**
 * Returns true when the current agent is authorized to freeze, unfreeze, eject, or
 * eject-and-ban residents on [parcel] (parcel owner, estate owner, estate manager,
 * or owning-group member with `GP_LAND_ADMIN`).
 */
internal fun ViewerSession.canModerateParcelAvatarsImpl(
    parcel: ParcelInfo? = this@canModerateParcelAvatarsImpl._parcel.value,
    region: RegionInfo? = this@canModerateParcelAvatarsImpl._region.value,
): Boolean = run {
    app.linkpoint.core.model.canModerateParcelAvatars(
        parcel = parcel,
        selfId = selfId,
        groups = _groups.value,
        estateOwnerId = _estateCovenant.value?.estateOwnerId,
        isEstateManager = canManageEstate(region),
    )
}

/**
 * Sends a reliable `FreezeUser` (Low 168) UDP packet to freeze (`unfreeze = false`, `Flags = 0`)
 * or unfreeze (`unfreeze = true`, `Flags = 1`) [targetId] on the current parcel.
 * Returns `false` if [targetId] is self/nil or the current agent lacks parcel moderation rights.
 */
internal fun ViewerSession.freezeParcelUserImpl(targetId: UUID, unfreeze: Boolean = false): Boolean = run {
    if (targetId == selfId || (targetId.mostSignificantBits == 0L && targetId.leastSignificantBits == 0L)) return false
    if (!canModerateParcelAvatars()) return false
    requireConnected()
    circuit!!.send(Messages.freezeUser(agentId, sessionId, targetId, unfreeze = unfreeze))
    system(SystemChatReason.SentParcelFreezeAction(targetId, unfreeze = unfreeze))
    true
}

/**
 * Sends a reliable `EjectUser` (Low 167) UDP packet to eject (`banFromParcel = false`, `Flags = 0`)
 * or eject and ban (`banFromParcel = true`, `Flags = 1`) [targetId] from the current parcel.
 * Returns `false` if [targetId] is self/nil or the current agent lacks parcel moderation rights.
 */
internal fun ViewerSession.ejectParcelUserImpl(targetId: UUID, banFromParcel: Boolean = false): Boolean = run {
    if (targetId == selfId || (targetId.mostSignificantBits == 0L && targetId.leastSignificantBits == 0L)) return false
    if (!canModerateParcelAvatars()) return false
    requireConnected()
    circuit!!.send(Messages.ejectUser(agentId, sessionId, targetId, banFromParcel = banFromParcel))
    system(SystemChatReason.SentParcelEjectAction(targetId, banFromParcel = banFromParcel))
    true
}

/** Request live `RegionInfo` (Low 142) metadata from the current simulator. */
internal fun ViewerSession.requestRegionInfoImpl() {
    requireConnected()
    circuit!!.send(Messages.requestRegionInfo(agentId, sessionId))
}

/** Request both `RegionInfo` and estate settings/access lists (`getinfo`). */
internal fun ViewerSession.requestEstateInfoImpl() {
    requireConnected()
    circuit!!.send(Messages.requestRegionInfo(agentId, sessionId))
    circuit!!.send(Messages.estateOwnerMessage(agentId, sessionId, "getinfo"))
}

/**
 * Add or remove an avatar or group from an estate access list using `estateaccessdelta`.
 * [flags] should be a combination of [EstateAccessDeltaFlags].
 */
internal fun ViewerSession.updateEstateAccessImpl(flags: Int, targetId: UUID) {
    sendEstateOwnerMessage(
        method = "estateaccessdelta",
        params = listOf(agentId.toString(), flags.toString(), targetId.toString()),
    )
}

/** Update region-level flags, agent limit, object bonus, and maturity via `setregioninfo`. */
internal fun ViewerSession.setRegionInfoImpl(
    blockTerraform: Boolean,
    blockFly: Boolean,
    allowDamage: Boolean,
    allowLandResell: Boolean,
    agentLimit: Int,
    objectBonus: Float,
    simAccess: Int,
    restrictPushObject: Boolean,
    allowParcelChanges: Boolean,
    allowEnvironmentOverride: Boolean? = null,
) {
    fun yn(v: Boolean): String = if (v) "Y" else "N"
    val params = buildList {
        add(yn(blockTerraform))
        add(yn(blockFly))
        add(yn(allowDamage))
        add(yn(allowLandResell))
        add(agentLimit.coerceAtLeast(1).toString())
        add(String.format(java.util.Locale.US, "%.2f", objectBonus.coerceAtLeast(0f)))
        add(simAccess.toString())
        add(yn(restrictPushObject))
        add(yn(allowParcelChanges))
        if (allowEnvironmentOverride != null) {
            add(yn(allowEnvironmentOverride))
        }
    }
    sendEstateOwnerMessage(
        method = "setregioninfo",
        params = params,
    )
    if (allowEnvironmentOverride != null) {
        applyRegionEnvironmentOverrideFlag(allowEnvironmentOverride)
    }
}

/**
 * Toggle whether parcel owners may override the region EEP environment (`RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE`).
 * Prefers the `DispatchRegionInfo` capability when advertised and falls back to `setregioninfo`.
 */
internal suspend fun ViewerSession.setRegionAllowEnvironmentOverrideImpl(allow: Boolean): Boolean {
    requireConnected()
    val capUrl = _capabilities.value[Caps.CAP_DISPATCH_REGION_INFO]
    if (!capUrl.isNullOrBlank()) {
        val _ = endpointPolicy.requireHttpsOrLoopbackOrGridOptIn(capUrl)
        val payload = mapOf<String, Any>("allow_environment_override" to allow)
        try {
            val resp = http.post(
                capUrl,
                Llsd.toXml(payload).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
                mapOf("Accept" to "application/llsd+xml"),
                30_000,
            )
            if (resp.ok) {
                applyRegionEnvironmentOverrideFlag(allow)
                return true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall back to legacy UDP setregioninfo below.
        }
    }
    val region = _region.value
    setRegionInfoImpl(
        blockTerraform = region?.blockTerraform ?: false,
        blockFly = region?.blockFly ?: false,
        allowDamage = region?.allowDamage ?: false,
        allowLandResell = region?.allowLandResell ?: true,
        agentLimit = (region?.maxAgents ?: 40).coerceAtLeast(1),
        objectBonus = region?.objectBonusFactor ?: 1f,
        simAccess = region?.access ?: 13,
        restrictPushObject = region?.restrictPushObject ?: false,
        allowParcelChanges = region?.allowParcelChanges ?: true,
        allowEnvironmentOverride = allow,
    )
    return true
}

private fun ViewerSession.applyRegionEnvironmentOverrideFlag(allow: Boolean) {
    _region.update { existing ->
        if (existing == null) {
            null
        } else {
            val updatedBase = if (allow) {
                existing.regionFlags or RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE
            } else {
                existing.regionFlags and RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE.inv()
            }
            val updatedExt = if (existing.regionFlagsExtended != 0L) {
                if (allow) {
                    existing.regionFlagsExtended or RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE
                } else {
                    existing.regionFlagsExtended and RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE.inv()
                }
            } else {
                0L
            }
            existing.copy(
                regionFlags = updatedBase,
                regionFlagsExtended = updatedExt,
            )
        }
    }
}

/** Toggle region debug switches (`Disable Scripts`, `Disable Collisions`, `Disable Physics`). */
internal fun ViewerSession.setRegionDebugImpl(
    disableScripts: Boolean,
    disableCollisions: Boolean,
    disablePhysics: Boolean,
) {
    fun yn(v: Boolean): String = if (v) "Y" else "N"
    sendEstateOwnerMessage(
        method = "setregiondebug",
        params = listOf(yn(disableScripts), yn(disableCollisions), yn(disablePhysics)),
    )
}

/**
 * Update the 4 region ground diffuse detail textures via `EstateOwnerMessage("texturedetail", ...)`.
 * Follow with [commitTerrainTextures] to publish the change to the region.
 */
internal fun ViewerSession.setTerrainDetailTexturesImpl(textureIds: List<UUID>) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    val normalized = List(4) { idx -> textureIds.getOrNull(idx) ?: Messages.NULL_UUID }
    sendEstateOwnerMessage(
        method = "texturedetail",
        params = normalized.mapIndexed { idx, id -> "$idx $id" },
    )
}

/**
 * Update the 4 corner terrain elevation start heights and height ranges (SW, NW, SE, NE)
 * via `EstateOwnerMessage("textureheights", ...)`, clamping negative values to `0f`.
 * Follow with [commitTerrainTextures] to publish the change to the region.
 */
internal fun ViewerSession.setTerrainElevationRangesImpl(
    startHeights: FloatArray,
    heightRanges: FloatArray,
) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    val params = List(4) { idx ->
        val rawStart = startHeights.getOrNull(idx) ?: 10f
        val rawRange = heightRanges.getOrNull(idx) ?: 40f
        val start = (if (rawStart.isFinite()) rawStart else 10f).coerceAtLeast(0f)
        val range = (if (rawRange.isFinite()) rawRange else 40f).coerceAtLeast(0f)
        String.format(java.util.Locale.US, "%d %.4f %.4f", idx, start, range)
    }
    sendEstateOwnerMessage(
        method = "textureheights",
        params = params,
    )
}

/** Commit pending `texturedetail` and `textureheights` updates via `EstateOwnerMessage("texturecommit")`. */
internal fun ViewerSession.commitTerrainTexturesImpl() {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    sendEstateOwnerMessage(
        method = "texturecommit",
        params = emptyList(),
    )
}

/** Bake the region's current terrain heightmap as the revert baseline via `EstateOwnerMessage("terrain", ["bake"])`. */
internal fun ViewerSession.bakeTerrainImpl() {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    sendEstateOwnerMessage(
        method = "terrain",
        params = listOf("bake"),
    )
}

/**
 * Request and download the region's `.raw` terrain file via `EstateOwnerMessage("terrain", ["download filename", filename])`
 * followed by `InitiateDownload` -> `RequestXfer` -> `SendXferPacket` / `ConfirmXferPacket`.
 */
internal suspend fun ViewerSession.downloadTerrainRawImpl(
    filename: String = this@downloadTerrainRawImpl.defaultTerrainRawFilename(),
    onProgress: (receivedBytes: Int, totalBytes: Int?) -> Unit = { _, _ -> },
): ByteArray {
    requireConnected()
    val cleanName = filename.substringAfterLast('/').substringAfterLast('\\').trim()
        .ifBlank { defaultTerrainRawFilename() }
    val pending = PendingTerrainDownload(filename = cleanName, onProgress = onProgress)
    pendingTerrainDownloads[cleanName] = pending
    try {
        sendEstateOwnerMessage(
            method = "terrain",
            params = listOf("download filename", cleanName),
        )
        return withTimeoutOrNull(terrainRawXferTimeoutMs) { pending.completion.await() }
            ?: throw java.io.IOException("Timed out waiting for terrain RAW download.")
    } finally {
        pendingTerrainDownloads.remove(cleanName, pending)
        pending.activeXferId?.let { activeTerrainDownloadXfers.remove(it) }
    }
}

/**
 * Validate and upload a 256×256 `.raw` terrain file (`851,968` bytes) via
 * `EstateOwnerMessage("terrain", ["upload filename", filename])` and outbound Xfer
 * (`RequestXfer` -> `SendXferPacket` / `ConfirmXferPacket`).
 */
internal suspend fun ViewerSession.uploadTerrainRawImpl(
    payload: ByteArray,
    filename: String = this@uploadTerrainRawImpl.defaultTerrainRawFilename(),
    onProgress: (sentBytes: Int, totalBytes: Int) -> Unit = { _, _ -> },
) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    require(payload.size == TERRAIN_RAW_SIZE_BYTES) {
        "Terrain RAW file must be exactly $TERRAIN_RAW_SIZE_BYTES bytes (256x256x13), got ${payload.size} bytes."
    }
    requireConnected()
    val cleanName = filename.substringAfterLast('/').substringAfterLast('\\').trim()
        .ifBlank { defaultTerrainRawFilename() }
    val pending = PendingTerrainUpload(
        filename = cleanName,
        payload = payload,
        onProgress = onProgress,
    )
    pendingTerrainUploads[cleanName] = pending
    try {
        sendEstateOwnerMessage(
            method = "terrain",
            params = listOf("upload filename", cleanName),
        )
        withTimeoutOrNull(terrainRawXferTimeoutMs) { pending.completion.await() }
            ?: throw java.io.IOException("Timed out waiting for terrain RAW upload.")
    } finally {
        pendingTerrainUploads.remove(cleanName, pending)
        pending.activeXferId?.let { xferId ->
            activeTerrainUploadXfers.remove(xferId)?.let { active ->
                synchronized(active) {
                    active.retryJob?.cancel()
                    active.retryJob = null
                }
            }
        }
    }
}

internal fun ViewerSession.onInitiateDownload(m: Incoming.InitiateDownload) {
    val viewerClean = m.viewerFilename.substringAfterLast('/').substringAfterLast('\\').trim()
    val simClean = m.simFilename.substringAfterLast('/').substringAfterLast('\\').trim()
    val pending = pendingTerrainDownloads[m.viewerFilename]
        ?: pendingTerrainDownloads[viewerClean]
        ?: pendingTerrainDownloads[m.simFilename]
        ?: pendingTerrainDownloads[simClean]
        ?: pendingTerrainDownloads.values.singleOrNull()
        ?: return
    if (pending.activeXferId != null) return
    val xferId = nextXferId.getAndIncrement()
    val active = ActiveTerrainDownloadXfer(xferId = xferId, download = pending)
    pending.activeXferId = xferId
    activeTerrainDownloadXfers[xferId] = active
    circuit?.send(
        Messages.requestXfer(
            xferId = xferId,
            filename = m.simFilename.ifBlank { pending.filename },
            filePath = Messages.XFER_FILE_PATH_NONE,
            deleteOnCompletion = true,
            useBigPackets = false,
        ),
    )
}

internal fun ViewerSession.onTerrainDownloadSendXferPacket(
    xfer: ActiveTerrainDownloadXfer,
    m: Incoming.SendXferPacket,
) {
    synchronized(xfer) {
        if (activeTerrainDownloadXfers[m.xferId] !== xfer) return
        val pktNum = m.packetNum
        if (pktNum < xfer.expectedPacket) {
            circuit?.send(Messages.confirmXferPacket(m.xferId, pktNum.toLong()))
            return
        }
        if (pktNum > xfer.expectedPacket) {
            val distance = pktNum - xfer.expectedPacket
            if (distance <= MAX_BUFFERED_TASK_XFER_PACKETS &&
                xfer.futurePackets.size < MAX_BUFFERED_TASK_XFER_PACKETS
            ) {
                xfer.futurePackets.putIfAbsent(pktNum, m)
            }
            return
        }
        var current: Incoming.SendXferPacket? = m
        while (current != null) {
            if (current.packetNum == 0) {
                if (current.data.size < 4) {
                    activeTerrainDownloadXfers.remove(m.xferId, xfer)
                    val _ = xfer.download.completion.completeExceptionally(
                        java.io.IOException("Terrain RAW download packet 0 was truncated."),
                    )
                    return
                }
                val declaredSize = WireReader(current.data).s32()
                val payloadLen = current.data.size - 4
                if (declaredSize < 0 || declaredSize > MAX_TERRAIN_RAW_DOWNLOAD_BYTES || payloadLen > MAX_TERRAIN_RAW_DOWNLOAD_BYTES) {
                    activeTerrainDownloadXfers.remove(m.xferId, xfer)
                    val _ = xfer.download.completion.completeExceptionally(
                        java.io.IOException("Terrain RAW download exceeded maximum allowed size."),
                    )
                    return
                }
                xfer.declaredSize = declaredSize
                xfer.buffer.write(current.data, 4, payloadLen)
            } else {
                if (current.data.size > MAX_TERRAIN_RAW_DOWNLOAD_BYTES - xfer.buffer.size()) {
                    activeTerrainDownloadXfers.remove(m.xferId, xfer)
                    val _ = xfer.download.completion.completeExceptionally(
                        java.io.IOException("Terrain RAW download exceeded maximum allowed size."),
                    )
                    return
                }
                xfer.buffer.write(current.data)
            }
            xfer.expectedPacket++
            circuit?.send(Messages.confirmXferPacket(m.xferId, current.packetNum.toLong()))
            val totalHint = xfer.declaredSize.takeIf { it > 0 }
            xfer.download.onProgress(xfer.buffer.size(), totalHint)
            if (current.isLastPacket) {
                activeTerrainDownloadXfers.remove(m.xferId, xfer)
                val assembled = xfer.buffer.toByteArray().let { bytes ->
                    if (xfer.declaredSize in 0 until bytes.size) bytes.copyOf(xfer.declaredSize) else bytes
                }
                val _ = xfer.download.completion.complete(assembled)
                return
            }
            current = xfer.futurePackets.remove(xfer.expectedPacket)
        }
    }
}

internal fun ViewerSession.onTerrainUploadRequestXfer(m: Incoming.RequestXfer): Boolean {
    val cleanName = m.filename.substringAfterLast('/').substringAfterLast('\\').trim()
    val pending = pendingTerrainUploads[m.filename]
        ?: pendingTerrainUploads[cleanName]
        ?: return false
    if (pending.activeXferId == m.xferId && activeTerrainUploadXfers.containsKey(m.xferId)) {
        return true
    }
    val chunkSize = if (m.useBigPackets) {
        UdpAssetUploader.BIG_XFER_CHUNK_BYTES
    } else {
        UdpAssetUploader.DEFAULT_XFER_CHUNK_BYTES
    }
    val totalPackets = maxOf(1, (pending.payload.size + chunkSize - 1) / chunkSize)
    val active = ActiveTerrainUploadXfer(
        xferId = m.xferId,
        upload = pending,
        chunkSize = chunkSize,
        totalPackets = totalPackets,
    )
    pending.activeXferId = m.xferId
    activeTerrainUploadXfers[m.xferId] = active
    synchronized(active) {
        if (activeTerrainUploadXfers[m.xferId] === active) {
            sendTerrainUploadPacketLocked(active)
        }
    }
    return true
}

internal fun ViewerSession.onTerrainUploadConfirmXferPacket(m: Incoming.ConfirmXferPacket): Boolean {
    val active = activeTerrainUploadXfers[m.xferId] ?: return false
    synchronized(active) {
        if (activeTerrainUploadXfers[m.xferId] !== active) return false
        if (m.packetNum != active.currentPacket) return true
        active.retryJob?.cancel()
        active.retryJob = null
        val confirmedBytes = minOf((active.currentPacket + 1) * active.chunkSize, active.upload.payload.size)
        active.upload.onProgress(confirmedBytes, active.upload.payload.size)
        if (active.currentPacket + 1 >= active.totalPackets) {
            activeTerrainUploadXfers.remove(m.xferId, active)
            val _ = active.upload.completion.complete(Unit)
        } else {
            active.currentPacket++
            sendTerrainUploadPacketLocked(active)
        }
    }
    return true
}

private fun ViewerSession.sendTerrainUploadPacketLocked(active: ActiveTerrainUploadXfer) {
    val pktNum = active.currentPacket
    val payload = active.upload.payload
    val offset = pktNum * active.chunkSize
    val end = minOf(offset + active.chunkSize, payload.size)
    val chunk = if (offset < end) payload.copyOfRange(offset, end) else ByteArray(0)
    val isLast = pktNum == active.totalPackets - 1
    val totalSizePrefix = if (pktNum == 0) payload.size else null
    val outgoing = Messages.sendXferPacket(
        xferId = active.xferId,
        packetNum = pktNum,
        payload = chunk,
        isLast = isLast,
        totalSizePrefix = totalSizePrefix,
    )
    circuit?.send(outgoing)
    active.retryJob?.cancel()
    val retryInterval = terrainRawRetryIntervalMs
    val maxRetries = terrainRawMaxRetries
    active.retryJob = scope.launch {
        repeat(maxRetries) {
            delay(retryInterval)
            val shouldResend = synchronized(active) {
                activeTerrainUploadXfers[active.xferId] === active && active.currentPacket == pktNum
            }
            if (!shouldResend) return@launch
            circuit?.send(outgoing)
        }
        delay(retryInterval)
        val exhausted = synchronized(active) {
            if (activeTerrainUploadXfers[active.xferId] === active && active.currentPacket == pktNum) {
                activeTerrainUploadXfers.remove(active.xferId, active)
                active.retryJob = null
                true
            } else {
                false
            }
        }
        if (exhausted) {
            try {
                circuit?.send(Messages.abortXfer(active.xferId, -1))
            } catch (_: Exception) {
                // Best-effort abort notification.
            }
            val _ = active.upload.completion.completeExceptionally(
                java.io.IOException("Timed out waiting for simulator to confirm terrain RAW packet $pktNum."),
            )
        }
    }
}

internal fun ViewerSession.onTerrainAbortXfer(m: Incoming.AbortXfer) {
    val dl = activeTerrainDownloadXfers.remove(m.xferId)
    if (dl != null) {
        val _ = dl.download.completion.completeExceptionally(
            java.io.IOException("Simulator aborted terrain RAW download (code ${m.result})."),
        )
    }
    val ul = activeTerrainUploadXfers.remove(m.xferId)
    if (ul != null) {
        synchronized(ul) {
            ul.retryJob?.cancel()
            ul.retryJob = null
        }
        val _ = ul.upload.completion.completeExceptionally(
            java.io.IOException("Simulator aborted terrain RAW upload (code ${m.result})."),
        )
    }
}

internal fun ViewerSession.applyRegionTerrainTexturesAndHeightsImpl(
    textureIds: List<UUID>,
    startHeights: FloatArray,
    heightRanges: FloatArray,
) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    setRegionTerrainTextures(textureIds)
    setRegionTerrainHeights(startHeights, heightRanges)
    commitRegionTerrainTextures()
}

/**
 * Assign a new estate covenant notecard by asset UUID (or pass [Messages.NULL_UUID] to reset
 * the covenant) via `EstateOwnerMessage("estatechangecovenantid", ...)`, then request a
 * refreshed covenant reply.
 */
internal fun ViewerSession.changeEstateCovenantImpl(assetId: UUID) {
    sendEstateOwnerMessage("estatechangecovenantid", listOf(assetId.toString()))
    requestEstateCovenant()
}

internal fun ViewerSession.handleEstateOwnerReply(reply: EstateOwnerReply) {
    when (reply) {
        is EstateOwnerReply.EstateUpdateInfo -> {
            _estateSettings.value = EstateSettingsState(
                estateId = reply.estateId,
                parentEstateId = reply.parentEstateId,
                estateName = reply.estateName,
                estateOwnerId = reply.estateOwnerId,
                estateFlags = reply.estateFlags,
                sunHour = reply.sunHour,
                covenantId = reply.covenantId,
                covenantTimestamp = reply.covenantTimestamp,
                abuseEmail = reply.abuseEmail,
                loaded = true,
            )
            reply.estateOwnerId?.let { requestNames(listOf(it)) }
        }

        is EstateOwnerReply.SetAccess -> {
            _estateAccess.update { cur ->
                cur.copy(
                    estateId = if (reply.estateId != 0L) reply.estateId else cur.estateId,
                    allowedAgents = reply.allowedAgents ?: cur.allowedAgents,
                    allowedGroups = reply.allowedGroups ?: cur.allowedGroups,
                    bannedAgents = reply.bannedAgents ?: cur.bannedAgents,
                    managers = reply.managers ?: cur.managers,
                    loaded = true,
                )
            }
            val avatarIds = buildList {
                reply.allowedAgents?.let(::addAll)
                reply.bannedAgents?.let(::addAll)
                reply.managers?.let(::addAll)
            }
            if (avatarIds.isNotEmpty()) requestNames(avatarIds)
            reply.allowedGroups?.takeIf { it.isNotEmpty() }?.let { requestGroupNames(it) }
        }

        is EstateOwnerReply.SetManagers -> {
            _estateAccess.update { cur ->
                cur.copy(
                    estateId = reply.estateId ?: cur.estateId,
                    managers = reply.managers,
                    loaded = true,
                )
            }
            if (reply.managers.isNotEmpty()) requestNames(reply.managers)
        }

        is EstateOwnerReply.SetAllowedGroups -> {
            _estateAccess.update { cur ->
                cur.copy(
                    estateId = reply.estateId ?: cur.estateId,
                    allowedGroups = reply.allowedGroups,
                    loaded = true,
                )
            }
            if (reply.allowedGroups.isNotEmpty()) requestGroupNames(reply.allowedGroups)
        }

        is EstateOwnerReply.SetBanned -> {
            _estateAccess.update { cur ->
                cur.copy(
                    estateId = reply.estateId ?: cur.estateId,
                    bannedAgents = reply.bannedAgents,
                    loaded = true,
                )
            }
            if (reply.bannedAgents.isNotEmpty()) requestNames(reply.bannedAgents)
        }

        is EstateOwnerReply.Unknown -> Unit
    }
}
