package app.linkpoint.core

import app.linkpoint.core.audio.OggInfo
import app.linkpoint.core.env.EnvironmentSelection
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParcelEnvironment
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.Water
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.BvhToAnimCompiler
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.tools.PresenceStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.json.put
import java.util.UUID

internal fun ViewerSession.requestMuteListFromServer() {
    val self = agentIdBacking ?: return
    val sid = sessionIdBacking ?: return
    val cachedCrc = muteCacheStore.load(self)?.crc ?: 0L
    circuit?.send(Messages.muteListRequest(self, sid, cachedCrc))
}

internal fun ViewerSession.onMuteListUpdate(m: Incoming.MuteListUpdate) {
    val self = agentIdBacking ?: return
    if (m.agentId != self) return
    val cleanFilename = m.filename.substringAfterLast('/').substringAfterLast('\\').trim()
    if (cleanFilename.isEmpty()) return
    while (activeMuteXfers.size >= MAX_ACTIVE_MUTE_XFERS) {
        val oldestId = activeMuteXfers.keys.minOrNull() ?: break
        activeMuteXfers.remove(oldestId)?.timeoutJob?.cancel()
    }
    val xferId = nextXferId.getAndIncrement()
    val pending = PendingMuteXfer(xferId, cleanFilename)
    val timeoutMs = muteXferTimeoutMs
    activeMuteXfers[xferId] = pending
    val timeoutJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        delay(timeoutMs)
        activeMuteXfers.remove(xferId, pending)
    }
    pending.timeoutJob = timeoutJob
    val _ = timeoutJob.invokeOnCompletion { cause ->
        if (cause != null) {
            activeMuteXfers.remove(xferId, pending)
        }
    }
    if (activeMuteXfers[xferId] !== pending) {
        timeoutJob.cancel()
    }
    circuit?.send(
        Messages.requestXfer(
            xferId = xferId,
            filename = cleanFilename,
            filePath = Messages.XFER_FILE_PATH_CACHE,
            deleteOnCompletion = true,
            useBigPackets = false,
        ),
    )
}

internal fun ViewerSession.onUseCachedMuteList(m: Incoming.UseCachedMuteList) {
    val self = agentIdBacking ?: return
    if (m.agentId != MuteListCodec.NULL_UUID && m.agentId != self) return
    muteListSyncedFromServer = true
    val cached = muteCacheStore.load(self)
    if (cached != null) {
        applyMuteEntries(cached.entries, persistToCache = false)
    }
}

internal fun ViewerSession.onGenericMessage(m: Incoming.GenericMessage) {
    if (!m.method.equals("emptymutelist", ignoreCase = true)) return
    val self = agentIdBacking ?: return
    if (m.agentId != MuteListCodec.NULL_UUID && m.agentId != self) return
    muteListSyncedFromServer = true
    muteCacheStore.save(self, "", 0L)
    applyMuteEntries(emptyList(), persistToCache = false)
}

internal fun ViewerSession.onReplyTaskInventory(m: Incoming.ReplyTaskInventory) {
    val cleanFilename = m.filename.substringAfterLast('/').substringAfterLast('\\').trim()
    if (cleanFilename.isEmpty()) {
        putTaskInventory(m.taskId, emptyList())
        putTaskInventoryState(m.taskId, TaskInventoryLoadState.Loaded(emptyList()))
        return
    }
    // Cancel any previous in-flight transfer for the same task so stale replies cannot race.
    for ((existingId, existingXfer) in activeTaskInvXfers.entries.toList()) {
        if (existingXfer.taskId == m.taskId && activeTaskInvXfers.remove(existingId, existingXfer)) {
            existingXfer.timeoutJob?.cancel()
        }
    }
    val xferId = nextXferId.getAndIncrement()
    val pending = PendingTaskInvXfer(xferId, m.taskId, cleanFilename)
    val timeoutMs = taskInventoryXferTimeoutMs
    pending.timeoutJob = scope.launch {
        delay(timeoutMs)
        if (activeTaskInvXfers.remove(xferId, pending)) {
            putTaskInventoryState(
                pending.taskId,
                TaskInventoryLoadState.Failed("Task inventory transfer timed out."),
            )
        }
    }
    activeTaskInvXfers[xferId] = pending
    putTaskInventoryState(m.taskId, TaskInventoryLoadState.Loading)
    circuit?.send(
        Messages.requestXfer(
            xferId = xferId,
            filename = cleanFilename,
            filePath = Messages.XFER_FILE_PATH_CACHE,
            deleteOnCompletion = true,
            useBigPackets = false,
        ),
    )
}

internal fun ViewerSession.onSendXferPacket(m: Incoming.SendXferPacket) {
    val terrainXfer = activeTerrainDownloadXfers[m.xferId]
    if (terrainXfer != null) {
        onTerrainDownloadSendXferPacket(terrainXfer, m)
        return
    }

    val taskXfer = activeTaskInvXfers[m.xferId]
    if (taskXfer != null) {
        synchronized(taskXfer) {
            if (activeTaskInvXfers[m.xferId] !== taskXfer) return
            val pktNum = m.packetNum
            if (pktNum < taskXfer.expectedPacket) {
                circuit?.send(Messages.confirmXferPacket(m.xferId, pktNum.toLong()))
                return
            }
            if (pktNum > taskXfer.expectedPacket) {
                val distance = pktNum - taskXfer.expectedPacket
                if (distance <= MAX_BUFFERED_TASK_XFER_PACKETS &&
                    taskXfer.futurePackets.size < MAX_BUFFERED_TASK_XFER_PACKETS
                ) {
                    taskXfer.futurePackets.putIfAbsent(pktNum, m)
                }
                return
            }
            val maxTaskBytes = maxTaskInventoryXferBytes
            var current: Incoming.SendXferPacket? = m
            while (current != null) {
                if (current.packetNum == 0) {
                    if (current.data.size < 4) {
                        activeTaskInvXfers.remove(m.xferId, taskXfer)
                        taskXfer.timeoutJob?.cancel()
                        putTaskInventoryState(
                            taskXfer.taskId,
                            TaskInventoryLoadState.Failed("Task inventory transfer packet 0 was truncated."),
                        )
                        return
                    }
                    val declaredSize = WireReader(current.data).s32()
                    val payloadLen = current.data.size - 4
                    if (declaredSize < 0 || declaredSize > maxTaskBytes || payloadLen > maxTaskBytes) {
                        activeTaskInvXfers.remove(m.xferId, taskXfer)
                        taskXfer.timeoutJob?.cancel()
                        putTaskInventoryState(
                            taskXfer.taskId,
                            TaskInventoryLoadState.Failed("Task inventory transfer exceeded maximum allowed size."),
                        )
                        return
                    }
                    taskXfer.declaredSize = declaredSize
                    taskXfer.buffer.write(current.data, 4, payloadLen)
                } else {
                    if (current.data.size > maxTaskBytes - taskXfer.buffer.size()) {
                        activeTaskInvXfers.remove(m.xferId, taskXfer)
                        taskXfer.timeoutJob?.cancel()
                        putTaskInventoryState(
                            taskXfer.taskId,
                            TaskInventoryLoadState.Failed("Task inventory transfer exceeded maximum allowed size."),
                        )
                        return
                    }
                    taskXfer.buffer.write(current.data)
                }
                taskXfer.expectedPacket++
                circuit?.send(Messages.confirmXferPacket(m.xferId, current.packetNum.toLong()))
                if (current.isLastPacket) {
                    activeTaskInvXfers.remove(m.xferId, taskXfer)
                    taskXfer.timeoutJob?.cancel()
                    val assembled = taskXfer.buffer.toByteArray().let { bytes ->
                        if (taskXfer.declaredSize in 0 until bytes.size) bytes.copyOf(taskXfer.declaredSize) else bytes
                    }
                    val rawText = String(assembled, Charsets.UTF_8)
                    val items = TaskInventoryParser.parse(rawText)
                    putTaskInventory(taskXfer.taskId, items)
                    putTaskInventoryState(taskXfer.taskId, TaskInventoryLoadState.Loaded(items))
                    scheduleScriptRunningQueries(taskXfer.taskId, items)
                    return
                }
                current = taskXfer.futurePackets.remove(taskXfer.expectedPacket)
            }
        }
        return
    }

    val xfer = activeMuteXfers[m.xferId] ?: return
    synchronized(xfer) {
        if (activeMuteXfers[m.xferId] !== xfer) return
        val pktNum = m.packetNum
        if (pktNum != xfer.expectedPacket) {
            if (pktNum == xfer.expectedPacket - 1) {
                circuit?.send(Messages.confirmXferPacket(m.xferId, pktNum.toLong()))
            }
            return
        }
        val maxMuteBytes = maxMuteListXferBytes
        if (pktNum == 0) {
            if (m.data.size < 4) {
                activeMuteXfers.remove(m.xferId, xfer)
                xfer.timeoutJob?.cancel()
                return
            }
            val declaredSize = WireReader(m.data).s32()
            val payloadLen = m.data.size - 4
            if (declaredSize < 0 || declaredSize > maxMuteBytes || payloadLen > maxMuteBytes) {
                activeMuteXfers.remove(m.xferId, xfer)
                xfer.timeoutJob?.cancel()
                return
            }
            xfer.declaredSize = declaredSize
            xfer.buffer.write(m.data, 4, payloadLen)
        } else {
            if (m.data.size > maxMuteBytes - xfer.buffer.size()) {
                activeMuteXfers.remove(m.xferId, xfer)
                xfer.timeoutJob?.cancel()
                return
            }
            xfer.buffer.write(m.data)
        }
        xfer.expectedPacket++
        circuit?.send(Messages.confirmXferPacket(m.xferId, pktNum.toLong()))
        if (m.isLastPacket) {
            activeMuteXfers.remove(m.xferId, xfer)
            xfer.timeoutJob?.cancel()
            val assembled = xfer.buffer.toByteArray().let { bytes ->
                if (xfer.declaredSize in 0 until bytes.size) bytes.copyOf(xfer.declaredSize) else bytes
            }
            val rawText = String(assembled, Charsets.UTF_8)
            val parsed = MuteListCodec.parse(rawText)
            val crc = MuteListCodec.crc32(assembled)
            agentIdBacking?.let { self ->
                muteCacheStore.save(self, rawText, crc)
            }
            muteListSyncedFromServer = true
            applyMuteEntries(parsed, persistToCache = false)
        }
    }
}

/** Resolve child prims to their root prim UUID (`get_object_to_mute_from_id` in `llmutelist.cpp`). */
private fun ViewerSession.resolveMuteTargetId(id: UUID): UUID {
    val obj = scene.findByFullId(id) ?: return id
    if (obj.isAvatar || obj.parentId == 0L) return id
    var cur = obj
    var hops = 0
    while (cur.parentId != 0L && hops < 32) {
        val parent = scene.get(cur.parentId) ?: break
        if (parent.fullId == agentIdBacking) break
        cur = parent
        hops++
    }
    return cur.fullId ?: id
}

/** True when [id] or legacy [name] is muted for [propertyFlag] (`0L` checks any/overall mute). */
internal fun ViewerSession.isMutedImpl(id: UUID?, name: String = "", propertyFlag: Long = 0L): Boolean {
    val entries = _muteList.value
    if (entries.isEmpty()) {
        return id != null && id != MuteListCodec.NULL_UUID && id in _mutedIds.value
    }
    if (id != null && id != MuteListCodec.NULL_UUID) {
        val rootId = resolveMuteTargetId(id)
        val match = entries.firstOrNull {
            it.type != MuteType.BY_NAME && (it.id == id || it.id == rootId)
        }
        if (match != null) return match.blocksProperty(propertyFlag)
    }
    val cleanName = name.trim()
    if (cleanName.isNotEmpty()) {
        val isKnownAvatar = id != null && scene.findByFullId(id)?.isAvatar == true
        if (!isKnownAvatar && entries.any { it.type == MuteType.BY_NAME && it.name.equals(cleanName, ignoreCase = true) }) {
            return true
        }
    }
    return false
}

internal fun ViewerSession.applyMuteEntries(entries: List<MuteEntry>, persistToCache: Boolean) {
    val previousVoiceMutes = _muteList.value
        .filter { it.id != MuteListCodec.NULL_UUID && it.blocksProperty(MuteFlags.VOICE_CHAT) }
        .map { it.id }
        .toSet()
    val enriched = entries.map { e ->
        if (e.name.isBlank() && e.id != MuteListCodec.NULL_UUID) {
            names[e.id]?.let { e.copy(name = it) } ?: e
        } else {
            e
        }
    }
    _muteList.value = enriched
    val uuidSet = enriched
        .filter { it.id != MuteListCodec.NULL_UUID }
        .map { it.id }
        .toSet()
    _mutedIds.value = uuidSet
    recomputeChatUnreadState()

    val currentVoiceMutes = enriched
        .filter { it.id != MuteListCodec.NULL_UUID && it.blocksProperty(MuteFlags.VOICE_CHAT) }
        .map { it.id }
        .toSet()
    for (id in currentVoiceMutes - previousVoiceMutes) voice.setPeerMuted(id, true)
    for (id in previousVoiceMutes - currentVoiceMutes) voice.setPeerMuted(id, false)

    if (enriched.isNotEmpty()) {
        purgeMutedPrompts()
        val unknownAgents = enriched
            .filter { it.type == MuteType.AGENT && it.id != MuteListCodec.NULL_UUID && it.name.isBlank() }
            .map { it.id }
        if (unknownAgents.isNotEmpty()) requestNames(unknownAgents)
    }
    val self = agentIdBacking
    if (persistToCache && self != null) {
        val formatted = MuteListCodec.format(enriched)
        muteCacheStore.save(self, formatted, MuteListCodec.crc32(formatted))
    }
}

private fun ViewerSession.purgeMutedPrompts() {
    _dialogs.update { list ->
        list.filterNot { d -> isMuted(d.objectId, d.objectName) || isMuted(d.ownerId, d.ownerName) }
    }
    _offers.update { list ->
        list.filterNot { o -> isMuted(o.fromAgentId, o.fromName) }
    }
    _scriptPermissions.update { list ->
        list.filterNot { p -> isMuted(p.taskId, p.objectName) || isMuted(null, p.objectOwner) }
    }
    _experiencePermissions.update { list ->
        list.filterNot { p -> isMuted(p.objectId, p.objectName) || isMuted(p.ownerId, p.ownerName) }
    }
    _scriptDebugState.value = scriptDebugStore.purgeMuted { objectId, objectName, ownerId ->
        isMuted(objectId, objectName, MuteFlags.TEXT_CHAT) ||
            (ownerId != null && isMuted(ownerId, "", MuteFlags.TEXT_CHAT))
    }
    overheadChatBuffer.purgeMuted { speakerId, speakerName, ownerId ->
        isMuted(speakerId, speakerName, MuteFlags.TEXT_CHAT) ||
            (ownerId != null && isMuted(ownerId, "", MuteFlags.TEXT_CHAT))
    }
    synchronized(localTypingLock) {
        val mutedLocalTypers = _localTypingPeers.value
            .filter { (peerId, peerName) ->
                !MuteListCodec.isLinden(peerName) && isMuted(peerId, peerName, MuteFlags.TEXT_CHAT)
            }
            .keys
        if (mutedLocalTypers.isNotEmpty()) {
            mutedLocalTypers.forEach { localTypingPeerTracker.noteStop(it) }
            _localTypingPeers.update { it - mutedLocalTypers }
        }
    }
}

/** Block / mute a resident, object, or group and persist to the simulator mute list. */
internal fun ViewerSession.muteEntityImpl(
    id: UUID,
    name: String,
    isObject: Boolean = false,
    flags: Long = MuteFlags.DEFAULT,
    muteType: MuteType? = null,
) {
    requireConnected()
    val requestedType = muteType ?: when {
        id == MuteListCodec.NULL_UUID -> MuteType.BY_NAME
        isObject -> MuteType.OBJECT
        else -> MuteType.AGENT
    }
    if (requestedType == MuteType.AGENT && id == agentId) return
    if (requestedType == MuteType.AGENT && MuteListCodec.isLinden(name) && (flags and MuteFlags.TEXT_CHAT) == 0L) return
    val targetId = if (requestedType == MuteType.OBJECT && id != MuteListCodec.NULL_UUID) resolveMuteTargetId(id) else id
    val cleanName = name.trim().ifEmpty {
        if (requestedType == MuteType.GROUP) {
            resolveGroupNameOrNull(targetId).orEmpty()
        } else {
            names[targetId].orEmpty()
        }
    }
    val type = if (targetId == MuteListCodec.NULL_UUID) MuteType.BY_NAME else requestedType
    if (type == MuteType.BY_NAME && cleanName.isEmpty()) return
    val entry = MuteEntry(targetId, cleanName, type, flags and 0xFFFFFFFFL)
    val updated = _muteList.value.filterNot {
        if (entry.type == MuteType.BY_NAME) {
            it.type == MuteType.BY_NAME && it.name.equals(entry.name, ignoreCase = true)
        } else {
            it.type != MuteType.BY_NAME && it.id == entry.id
        }
    } + entry
    muteListSyncedFromServer = true
    applyMuteEntries(updated, persistToCache = true)
    circuit!!.send(Messages.updateMuteListEntry(agentId, sessionId, entry.id, entry.name, entry.type.code, entry.flags))
    system("Muted ${cleanName.ifBlank { entry.id.toString() }}")
}

/** Legacy name-only mute (`MuteType.BY_NAME`, null UUID). */
internal fun ViewerSession.muteByNameImpl(name: String) {
    val clean = name.trim()
    if (clean.isEmpty()) return
    muteEntity(MuteListCodec.NULL_UUID, clean, isObject = false)
}

/** Unblock / unmute a resident, object, or legacy name mute. */
internal fun ViewerSession.unmuteEntityImpl(id: UUID, name: String = "") {
    requireConnected()
    val existing = _muteList.value.firstOrNull {
        if (id == MuteListCodec.NULL_UUID) {
            it.type == MuteType.BY_NAME && it.name.equals(name.trim(), ignoreCase = true)
        } else {
            it.type != MuteType.BY_NAME && it.id == id
        }
    }
    val wireName = name.trim().ifEmpty { existing?.name ?: names[id].orEmpty() }
    val updated = _muteList.value.filterNot {
        if (id == MuteListCodec.NULL_UUID) {
            it.type == MuteType.BY_NAME && it.name.equals(wireName, ignoreCase = true)
        } else {
            it.type != MuteType.BY_NAME && it.id == id
        }
    }
    applyMuteEntries(updated, persistToCache = true)
    circuit!!.send(Messages.removeMuteListEntry(agentId, sessionId, id, wireName))
    system("Unmuted ${wireName.ifBlank { id.toString() }}")
}
