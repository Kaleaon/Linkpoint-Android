package app.linkpoint.core

import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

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
    pendingChildren.remove(key)
    val existing = children[key]
    if (existing != null) {
        if (existing.handle == null && handle != null) {
            existing.handle = handle
        }
        if (sanitizedSizeX != null) existing.regionSizeX = sanitizedSizeX
        if (sanitizedSizeY != null) existing.regionSizeY = sanitizedSizeY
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
        c.close()
        return
    }
    val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        c.messages.collect { rx ->
            child.heard = true
            if (rx.id == Msg.RegionHandshake) {
                child.handshake = rx
                val identity = snapshotSessionIdentity() ?: return@collect
                c.send(Messages.regionHandshakeReply(identity.agentId, identity.sessionId))
                c.send(Messages.agentThrottle(identity.agentId, identity.sessionId, circuitCode, activeThrottleBps()))
                c.send(buildChildAgentUpdate(identity, currentAgentCameraSnapshot(), child))
            }
        }
    }
    child.job = job
    if (children[key] !== child) {
        job.cancel()
        c.close()
        return
    }
    val identity = snapshotSessionIdentity() ?: run {
        job.cancel()
        children.remove(key, child)
        c.close()
        return
    }
    c.start()
    c.send(Messages.useCircuitCode(circuitCode, identity.sessionId, identity.agentId))
}

internal fun ViewerSession.disableChild(ip: String, port: Int) {
    val key = "$ip:$port"
    pendingChildren.remove(key)
    children.remove(key)?.let { child ->
        child.job?.cancel()
        child.circuit.close()
    }
}

internal fun ViewerSession.disableChildByHandle(handle: Long) {
    for ((key, pending) in pendingChildren.entries.toList()) {
        if (pending.handle == handle) {
            pendingChildren.remove(key)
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
    val end = monotonicClock() + maxWaitMs
    while (monotonicClock() < end && children.values.any { !it.heard && monotonicClock() - it.openedAt < maxWaitMs }) settleDelay(50)
    if (children.isNotEmpty()) settleDelay(500) // the neighbour answered; let its presence finish setting up
}

internal fun ViewerSession.closeChildren(skipCloseCircuitFor: Set<Circuit> = emptySet()) {
    pendingChildren.clear()
    for (k in children.keys.toList()) {
        children.remove(k)?.let {
            it.job?.cancel()
            it.circuit.close(sendCloseCircuit = it.circuit !in skipCloseCircuitFor)
        }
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
