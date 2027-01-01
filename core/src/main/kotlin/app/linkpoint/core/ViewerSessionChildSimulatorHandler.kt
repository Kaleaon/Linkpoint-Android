package app.linkpoint.core

import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.ObjectDecoder
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.terrain.TerrainDecoder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

private fun parseChildTerrainInfo(m: Incoming.RegionHandshake): TerrainInfo? {
    if (m.terrainStartHeights == null || m.terrainHeightRanges == null || m.terrainDetail.size != 4) {
        return null
    }
    val materialIds = List(4) { idx ->
        m.terrainMaterialIds.getOrNull(idx)?.takeIf { id -> id != Messages.NULL_UUID }
    }
    val materialTransforms = List(4) { idx ->
        m.terrainMaterialTransforms.getOrNull(idx) ?: TextureTransform()
    }
    return TerrainInfo(
        detailTextureIds = m.terrainDetail,
        startHeights = m.terrainStartHeights,
        heightRanges = m.terrainHeightRanges,
        materialIds = materialIds,
        materialTransforms = materialTransforms,
    )
}

private fun ViewerSession.resolveChildWorldEntry(
    child: Child,
    ip: String,
    port: Int,
): RegionWorldEntry? {
    val handle = child.handle?.takeIf { it != 0L } ?: return null
    val rootHandle = currentRootRegionHandle()
    if (rootHandle != 0L && handle == rootHandle) return null
    return worldRegions.getOrCreate(
        handle = handle,
        regionSizeX = child.regionSizeX,
        regionSizeY = child.regionSizeY,
        simIp = ip,
        simPort = port,
    )
}

internal fun ViewerSession.currentNeighborReferencePosition(): Pair<Float, Float> {
    val snapshot = currentAgentCameraSnapshot()
    if (snapshot.center.x.isFinite() && snapshot.center.y.isFinite()) {
        return snapshot.center.x to snapshot.center.y
    }
    val selfId = agentIdBacking
    if (selfId != null) {
        val selfObj = scene.findByFullId(selfId)
        val worldPos = selfObj?.let { scene.worldTransform(it)?.first }
        if (worldPos != null && worldPos.x.isFinite() && worldPos.y.isFinite()) {
            return worldPos.x to worldPos.y
        }
    }
    return Float.NaN to Float.NaN
}

internal fun ViewerSession.sendMutedChildAgentUpdates(
    handles: Set<Long>,
    rootHandle: Long = currentRootRegionHandle(),
) {
    if (handles.isEmpty() || tearingDown) return
    val identity = snapshotSessionIdentity() ?: return
    val snapshot = currentAgentCameraSnapshot()
    for (child in children.values) {
        val handle = child.handle ?: continue
        if (handle in handles) {
            child.circuit.send(buildChildAgentUpdate(identity, snapshot, child, rootHandle, muted = true))
        }
    }
}

internal fun ViewerSession.rebalanceNeighborStorage(
    hysteresisMeters: Float = RegionWorldStore.DEFAULT_HYSTERESIS_METERS,
    sendUpdates: Boolean = true,
    resetTrimCap: Boolean = false,
    refX: Float? = null,
    refY: Float? = null,
): NeighborBudgetRebalanceResult {
    val rootHandle = currentRootRegionHandle()
    val (rx, ry) = if (refX != null && refY != null) {
        refX to refY
    } else {
        currentNeighborReferencePosition()
    }
    val result = worldRegions.rebalanceActiveNeighbors(
        rootHandle = rootHandle,
        refX = rx,
        refY = ry,
        hysteresisMeters = hysteresisMeters,
        resetTrimCap = resetTrimCap,
    )
    if (sendUpdates && !tearingDown && (result.promotedHandles.isNotEmpty() || result.demotedHandles.isNotEmpty())) {
        val identity = snapshotSessionIdentity()
        if (identity != null) {
            val snapshot = currentAgentCameraSnapshot()
            for (child in children.values) {
                val handle = child.handle ?: continue
                when (handle) {
                    in result.promotedHandles -> {
                        child.circuit.send(buildChildAgentUpdate(identity, snapshot, child, rootHandle, muted = false))
                    }

                    in result.demotedHandles -> {
                        child.circuit.send(buildChildAgentUpdate(identity, snapshot, child, rootHandle, muted = true))
                    }
                }
            }
        }
    }
    return result
}

private fun ViewerSession.launchChildMessageCollector(
    child: Child,
    ip: String,
    port: Int,
): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
    val c = child.circuit
    val circuitCode = child.circuitCode
    c.messages.collect { rx ->
        child.heard = true
        if (rx.id in ObjectDecoder.MESSAGE_IDS) {
            val entry = resolveChildWorldEntry(child, ip, port) ?: return@collect
            if (!worldRegions.isStorageActive(entry.handle)) {
                return@collect
            }
            val childScene = entry.getOrCreateScene()
            val missing = childScene.process(rx, maxObjects = worldRegions.maxNeighborObjectsPerRegion)
            val _ = childScene.drainKilledObjects()
            val identity = snapshotSessionIdentity()
            if (missing.isNotEmpty() && identity != null) {
                for (chunk in missing.chunked(255)) {
                    c.send(Messages.requestMultipleObjects(identity.agentId, identity.sessionId, chunk))
                }
            }
            worldRegions.notifyUpdated()
            return@collect
        }
        when (val m = Messages.parse(rx.id, rx.body)) {
            is Incoming.RegionHandshake -> {
                child.handshake = rx
                val entry = resolveChildWorldEntry(child, ip, port)
                if (entry != null) {
                    entry.regionName = m.regionName
                    entry.waterHeight = m.waterHeight
                    entry.terrainInfo = parseChildTerrainInfo(m)
                    val _ = rebalanceNeighborStorage(sendUpdates = false)
                    worldRegions.notifyTerrainUpdated()
                }
                val identity = snapshotSessionIdentity() ?: return@collect
                val isMuted = entry != null && !worldRegions.isStorageActive(entry.handle)
                c.send(Messages.regionHandshakeReply(identity.agentId, identity.sessionId))
                c.send(Messages.agentThrottle(identity.agentId, identity.sessionId, circuitCode, activeThrottleBps()))
                c.send(buildChildAgentUpdate(identity, currentAgentCameraSnapshot(), child, muted = isMuted))
            }

            is Incoming.TerrainLayer -> {
                val entry = resolveChildWorldEntry(child, ip, port) ?: return@collect
                if (!worldRegions.isStorageActive(entry.handle)) {
                    return@collect
                }
                try {
                    val patches = TerrainDecoder.decode(m.data).patches
                    if (patches.isNotEmpty()) {
                        val childHeightmap = entry.getOrCreateHeightmap()
                        patches.forEach(childHeightmap::put)
                        worldRegions.notifyTerrainUpdated()
                    }
                } catch (_: IllegalArgumentException) {
                    // Damaged layer packet from child simulator: keep existing terrain patches.
                }
            }

            is Incoming.CoarseLocations -> {
                val entry = resolveChildWorldEntry(child, ip, port) ?: return@collect
                entry.coarseLocations = m
                worldRegions.notifyUpdated()
                rebuildAggregatedNearby(detectTransitions = true)
            }

            is Incoming.RegionInfo -> {
                resolveChildWorldEntry(child, ip, port)?.let { entry ->
                    if (m.simName.isNotBlank()) entry.regionName = m.simName
                    if (m.waterHeight.isFinite()) entry.waterHeight = m.waterHeight
                    worldRegions.notifyUpdated()
                }
            }

            is Incoming.GenericStreaming -> {
                val entry = resolveChildWorldEntry(child, ip, port) ?: return@collect
                if (!worldRegions.isStorageActive(entry.handle)) {
                    return@collect
                }
                if (onGenericStreaming(m, entry.getOrCreateScene())) {
                    worldRegions.notifyUpdated()
                }
            }

            else -> Unit
        }
    }
}

internal fun ViewerSession.demoteRootCircuitToChild(
    circuit: Circuit,
    circuitCode: Int,
    handle: Long? = null,
    regionSizeX: Float? = null,
    regionSizeY: Float? = null,
    handshake: Received? = null,
) {
    if (tearingDown || _state.value == ConnectionState.DISCONNECTED || _state.value == ConnectionState.LOGGING_OUT) {
        circuit.close(sendCloseCircuit = false)
        return
    }
    val remote = circuit.remote
    val ip = remote.address.hostAddress ?: run {
        circuit.close(sendCloseCircuit = false)
        return
    }
    val port = remote.port
    val key = "$ip:$port"
    val sanitizedSizeX = RegionInfo.sanitizeSizeMeters(regionSizeX)
    val sanitizedSizeY = RegionInfo.sanitizeSizeMeters(regionSizeY)
    val _ = pendingChildren.remove(key)
    val child = Child(
        circuit = circuit,
        job = null,
        openedAt = monotonicClock(),
        circuitCode = circuitCode,
        handshake = handshake,
        handle = handle?.takeIf { it != 0L },
        regionSizeX = sanitizedSizeX,
        regionSizeY = sanitizedSizeY,
    ).apply {
        heard = true
    }
    val raced = children.putIfAbsent(key, child)
    if (raced != null) {
        if (raced.handle == null && child.handle != null) {
            raced.handle = child.handle
        }
        if (raced.handshake == null && handshake != null) {
            raced.handshake = handshake
        }
        if (sanitizedSizeX != null) raced.regionSizeX = sanitizedSizeX
        if (sanitizedSizeY != null) raced.regionSizeY = sanitizedSizeY
        val _ = resolveChildWorldEntry(raced, ip, port)
        val _ = rebalanceNeighborStorage(sendUpdates = false)
        if (raced.circuit !== circuit) {
            circuit.close(sendCloseCircuit = false)
        }
        return
    }
    val entry = resolveChildWorldEntry(child, ip, port)
    val _ = rebalanceNeighborStorage(sendUpdates = false)
    val job = launchChildMessageCollector(child, ip, port)
    child.job = job
    if (children[key] !== child) {
        job.cancel()
        circuit.close(sendCloseCircuit = false)
        return
    }
    val identity = snapshotSessionIdentity() ?: return
    val isMuted = entry != null && !worldRegions.isStorageActive(entry.handle)
    circuit.send(buildChildAgentUpdate(identity, currentAgentCameraSnapshot(), child, muted = isMuted))
}

internal fun ViewerSession.enableChild(
    ip: String,
    port: Int,
    circuitCode: Int = this@enableChild.login!!.circuitCode,
    handle: Long? = null,
    regionSizeX: Float? = null,
    regionSizeY: Float? = null,
) {
    if (_state.value == ConnectionState.DISCONNECTED) return
    endpointPolicy.resolveAndValidate(ip)
    val sanitizedSizeX = RegionInfo.sanitizeSizeMeters(regionSizeX)
    val sanitizedSizeY = RegionInfo.sanitizeSizeMeters(regionSizeY)
    // Opening a child circuit while a teleport is under way makes OpenSim race our UseCircuitCode against the
    // teleport's agent update (it throws and the teleport fails); we will be told about the neighbours again on arrival.
    if (teleportInFlight) {
        val key = "$ip:$port"
        val prevPending = pendingChildren[key]
        pendingChildren[key] = PendingChild(
            circuitCode = circuitCode,
            handle = handle ?: prevPending?.handle,
            regionSizeX = sanitizedSizeX ?: prevPending?.regionSizeX,
            regionSizeY = sanitizedSizeY ?: prevPending?.regionSizeY,
        )
        return
    }
    val key = "$ip:$port"
    val _ = pendingChildren.remove(key)
    val existing = children[key]
    if (existing != null) {
        if (existing.handle == null && handle != null) {
            existing.handle = handle
        }
        if (sanitizedSizeX != null) existing.regionSizeX = sanitizedSizeX
        if (sanitizedSizeY != null) existing.regionSizeY = sanitizedSizeY
        val _ = resolveChildWorldEntry(existing, ip, port)
        val _ = rebalanceNeighborStorage(sendUpdates = false)
        return
    }
    val root = circuit?.remote
    if (root != null && root.address.hostAddress == ip && root.port == port) return
    val c = createCircuit(scope, ip, port)
    val child = Child(
        circuit = c,
        job = null,
        openedAt = monotonicClock(),
        circuitCode = circuitCode,
        handshake = null,
        handle = handle,
        regionSizeX = sanitizedSizeX,
        regionSizeY = sanitizedSizeY,
    )
    val raced = children.putIfAbsent(key, child)
    if (raced != null) {
        if (raced.handle == null && handle != null) {
            raced.handle = handle
        }
        if (sanitizedSizeX != null) raced.regionSizeX = sanitizedSizeX
        if (sanitizedSizeY != null) raced.regionSizeY = sanitizedSizeY
        val _ = resolveChildWorldEntry(raced, ip, port)
        val _ = rebalanceNeighborStorage(sendUpdates = false)
        c.close()
        return
    }
    val _ = resolveChildWorldEntry(child, ip, port)
    val _ = rebalanceNeighborStorage(sendUpdates = false)
    val job = launchChildMessageCollector(child, ip, port)
    child.job = job
    if (children[key] !== child) {
        job.cancel()
        c.close()
        return
    }
    val identity = snapshotSessionIdentity() ?: run {
        job.cancel()
        val _ = children.remove(key, child)
        c.close()
        return
    }
    c.start()
    c.send(Messages.useCircuitCode(circuitCode, identity.sessionId, identity.agentId))
}

internal fun ViewerSession.disableChild(ip: String, port: Int) {
    val key = "$ip:$port"
    val _ = pendingChildren.remove(key)
    val removedChild = children.remove(key)
    if (removedChild != null) {
        removedChild.job?.cancel()
        removedChild.circuit.close()
    }
    val removedHandle = removedChild?.handle?.takeIf { it != 0L }
    val removedWorld = if (removedHandle != null) {
        worldRegions.remove(removedHandle)
    } else {
        worldRegions.removeByEndpoint(ip, port)
    }
    if (removedWorld != null) {
        val _ = rebalanceNeighborStorage(sendUpdates = true)
        rebuildAggregatedNearby(detectTransitions = true)
    }
}

internal fun ViewerSession.disableChildByHandle(handle: Long) {
    for ((key, pending) in pendingChildren.entries.toList()) {
        if (pending.handle == handle) {
            val _ = pendingChildren.remove(key)
        }
    }
    for ((key, child) in children.entries.toList()) {
        if (child.handle == handle) {
            children.remove(key)?.let { removed ->
                removed.job?.cancel()
                removed.circuit.close()
            }
        }
    }
    if (worldRegions.remove(handle) != null) {
        val _ = rebalanceNeighborStorage(sendUpdates = true)
        rebuildAggregatedNearby(detectTransitions = true)
    }
}

internal fun ViewerSession.parseSimulatorIp(raw: Any?): String? = run {
    when (raw) {
        is ByteArray -> raw.takeIf { it.size == 4 }?.joinToString(".") { (it.toInt() and 0xFF).toString() }
        is String -> raw.takeIf { it.isNotBlank() }
        else -> null
    }
}

internal fun ViewerSession.parseRegionHandle(raw: Any?): Long? = run {
    when (raw) {
        is Number -> raw.toLong()

        is ByteArray -> if (raw.size == 8) {
            var value = 0L
            for (b in raw) {
                value = (value shl 8) or (b.toLong() and 0xFFL)
            }
            value
        } else {
            null
        }

        else -> null
    }
}

internal fun ViewerSession.parseRegionSize(raw: Any?): Float? {
    val value = when (raw) {
        is Number -> raw.toFloat()
        is String -> raw.trim().toFloatOrNull()
        else -> null
    }
    return RegionInfo.sanitizeSizeMeters(value)
}

internal fun ViewerSession.processPendingChildren() {
    if (teleportInFlight) return
    val pending = pendingChildren.toMap()
    for ((key, entry) in pending) {
        val ip = key.substringBeforeLast(":")
        val portStr = key.substringAfterLast(":")
        val port = portStr.toIntOrNull() ?: continue
        enableChild(ip, port, entry.circuitCode, entry.handle, entry.regionSizeX, entry.regionSizeY)
    }
}

/**
 * Give child circuits that were opened a moment ago time to be accepted before a teleport request goes out. OpenSim
 * handles a UseCircuitCode for a region and a teleport into that same region concurrently, throws, drops our
 * presence there and fails the teleport 25 s later ("UpdateAgent failed"); seen live when a viewer teleports within
 * a second of arriving next to the target. Bounded so a silent neighbour cannot stall a teleport.
 */
internal suspend fun ViewerSession.settleChildren(maxWaitMs: Long = 3_000) {
    val startWait = monotonicClock()
    while (teleportInFlight && monotonicClock() - startWait < 30_000) delay(50)
    // Right after arriving, the new region's event queue has usually not announced its neighbours yet; if we sent the
    // request now they would be announced (and connected) in the middle of the teleport. Let that happen first.
    val grace = arrivedAt + arrivalGraceMs - monotonicClock()
    if (arrivedAt != 0L && grace > 0) settleDelay(grace)
    if (pendingChildren.isNotEmpty()) {
        processPendingChildren()
    }
    val end = monotonicClock() + maxWaitMs
    while (
        monotonicClock() < end &&
        (pendingChildren.isNotEmpty() || children.values.any { !it.heard && monotonicClock() - it.openedAt < maxWaitMs })
    ) {
        if (pendingChildren.isNotEmpty()) {
            processPendingChildren()
        }
        settleDelay(50)
    }
    if (children.isNotEmpty()) settleDelay(500) // the neighbour answered; let its presence finish setting up
}

internal fun ViewerSession.closeChildren(
    skipCloseCircuitFor: Set<Circuit> = emptySet(),
    clearWorldRegions: Boolean = true,
    sendCloseCircuit: Boolean = true,
) {
    pendingChildren.clear()
    for (k in children.keys.toList()) {
        children.remove(k)?.let {
            it.job?.cancel()
            it.circuit.close(sendCloseCircuit = sendCloseCircuit && it.circuit !in skipCloseCircuitFor)
        }
    }
    if (clearWorldRegions) {
        worldRegions.clearAll()
    }
}

internal fun ViewerSession.handleDisableSimulatorEvent(body: Map<String, Any?>) {
    fun disableFromMap(m: Map<String, Any?>) {
        val ip = parseSimulatorIp(m["IP"] ?: m["SimIP"])
        val port = ((m["Port"] ?: m["SimPort"]) as? Number)?.toInt()
        if (ip != null && port != null) {
            disableChild(ip, port)
        }
        val handle = parseRegionHandle(m["Handle"])
        if (handle != null) {
            disableChildByHandle(handle)
        }
    }
    val simInfos = body["SimulatorInfo"].asLlsdList()
    if (!simInfos.isNullOrEmpty()) {
        for (info in simInfos) {
            info.asLlsdMap()?.let(::disableFromMap)
        }
    } else {
        disableFromMap(body)
    }
}
