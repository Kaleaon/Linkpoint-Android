package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionDebugConsoleCapability
import app.linkpoint.core.model.RegionDebugConsoleError
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.SimWideDeletesFlags
import app.linkpoint.core.model.SystemChatReason
import app.linkpoint.core.model.TelehubState
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import java.util.UUID

internal fun ViewerSession.returnEstateObjectsInternal(
    targetId: UUID,
    scriptedOnly: Boolean,
    othersLandOnly: Boolean,
    allEstateRegions: Boolean,
) {
    if (!worldInteractionRlvaGate.requireRlvaLandEditAllowed().isAllowed) return
    requireConnected()
    var flags = SimWideDeletesFlags.ALWAYS_RETURN_OBJECTS
    if (scriptedOnly) flags = flags or SimWideDeletesFlags.SCRIPTED_ONLY
    if (othersLandOnly) flags = flags or SimWideDeletesFlags.OTHERS_LAND_ONLY
    if (allEstateRegions) {
        sendEstateOwnerMessage(
            method = "estateobjectreturn",
            params = listOf((flags.toLong() and 0xFFFFFFFFL).toString(), targetId.toString()),
        )
    } else {
        circuit!!.send(Messages.simWideDeletes(agentId, sessionId, targetId, flags))
        system(SystemChatReason.RequestedSimWideObjectReturn(targetId))
    }
}

internal suspend fun ViewerSession.updateEstateInfoInternal(
    estateName: String,
    estateFlags: Long,
    sunHour: Float,
    invoice: UUID,
): Boolean {
    requireConnected()
    val capUrl = _capabilities.value["EstateChangeInfo"]
    if (!capUrl.isNullOrBlank()) {
        val payload = linkedMapOf<String, Any>(
            "estate_name" to estateName,
            "invoice" to invoice,
            "sun_hour" to sunHour.toDouble(),
            "is_sun_fixed" to ((estateFlags and RegionFlags.SUN_FIXED) != 0L),
            "is_externally_visible" to ((estateFlags and RegionFlags.EXTERNALLY_VISIBLE) != 0L),
            "allow_direct_teleport" to ((estateFlags and RegionFlags.ALLOW_DIRECT_TELEPORT) != 0L),
            "deny_anonymous" to ((estateFlags and RegionFlags.DENY_ANONYMOUS) != 0L),
            "deny_age_unverified" to ((estateFlags and RegionFlags.DENY_AGEUNVERIFIED) != 0L),
            "block_bots" to ((estateFlags and RegionFlags.DENY_BOTS) != 0L),
            "allow_voice_chat" to ((estateFlags and RegionFlags.ALLOW_VOICE) != 0L),
            "override_public_access" to ((estateFlags and RegionFlags.ALLOW_ACCESS_OVERRIDE) != 0L),
            "block_fly_over" to ((estateFlags and RegionFlags.BLOCK_FLYOVER) != 0L),
        )
        try {
            val resp = http.post(
                capUrl,
                Llsd.toXml(payload).toByteArray(Charsets.UTF_8),
                "application/llsd+xml",
                mapOf("Accept" to "application/llsd+xml"),
                30_000,
            )
            if (resp.ok) {
                _estateSettings.update {
                    it.copy(
                        estateName = estateName,
                        estateFlags = estateFlags,
                        sunHour = sunHour,
                        loaded = true,
                    )
                }
                system(SystemChatReason.UpdatedEstateSettings)
                return true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall back to UDP estatechangeinfo below.
        }
    }
    val sunHourScaled = (sunHour * 1024f).toInt()
    sendEstateOwnerMessage(
        method = "estatechangeinfo",
        params = listOf(estateName, estateFlags.toString(), sunHourScaled.toString()),
    )
    _estateSettings.update {
        it.copy(
            estateName = estateName,
            estateFlags = estateFlags,
            sunHour = sunHour,
            loaded = true,
        )
    }
    return true
}

internal fun ViewerSession.handleTelehubInfoInternal(m: Incoming.TelehubInfo) {
    _telehubState.value = TelehubState(
        objectId = m.objectId,
        objectName = m.objectName,
        position = m.position,
        rotation = m.rotation,
        spawnPoints = m.spawnPoints.take(TelehubState.MAX_SPAWNPOINTS),
        loaded = true,
    )
}

internal fun ViewerSession.requestTelehubInfoInternal() {
    sendEstateOwnerMessage(
        method = "telehub",
        params = listOf("info ui"),
    )
}

internal fun ViewerSession.connectTelehubInternal(objectId: UUID) {
    sendEstateOwnerMessage(
        method = "telehub",
        params = listOf("connect", objectId.toString()),
    )
}

internal fun ViewerSession.disconnectTelehubInternal() {
    sendEstateOwnerMessage(
        method = "telehub",
        params = listOf("delete"),
    )
}

internal fun ViewerSession.addTelehubSpawnPointInternal(objectId: UUID) {
    sendEstateOwnerMessage(
        method = "telehub",
        params = listOf("spawnpoint add", objectId.toString()),
    )
}

internal fun ViewerSession.removeTelehubSpawnPointInternal(index: Int) {
    require(index >= 0) { "Spawnpoint index must be non-negative: $index" }
    sendEstateOwnerMessage(
        method = "telehub",
        params = listOf("spawnpoint remove", index.toString()),
    )
}

internal fun ViewerSession.activeSimConsoleCapabilityInternal(): RegionDebugConsoleCapability {
    val caps = _capabilities.value
    return when {
        !caps[Caps.CAP_SIM_CONSOLE_ASYNC].isNullOrBlank() -> RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC
        !caps[Caps.CAP_SIM_CONSOLE].isNullOrBlank() -> RegionDebugConsoleCapability.SIM_CONSOLE
        else -> RegionDebugConsoleCapability.NONE
    }
}

internal fun ViewerSession.onSimConsoleResponseInternal(responseText: String) {
    val cleaned = responseText.trimEnd('\r', '\n')
    _regionDebugConsoleState.value = regionDebugConsoleStore.appendResponse(
        responseText = cleaned,
        timestampMs = clock(),
        regionName = _region.value?.name,
    )
}

internal fun ViewerSession.onRegionDebugConsoleRegionChangedInternal(newRegionName: String?) {
    _regionDebugConsoleState.value = regionDebugConsoleStore.onRegionChanged(
        newRegionName = newRegionName,
        timestampMs = clock(),
    )
}

internal suspend fun ViewerSession.sendRegionDebugConsoleCommandInternal(command: String): Boolean {
    val trimmed = command.trim()
    if (trimmed.isEmpty()) return false
    val regionName = _region.value?.name
    val nowMs = clock()
    if (_state.value != ConnectionState.CONNECTED) {
        _regionDebugConsoleState.value = regionDebugConsoleStore.appendError(
            errorText = "Not connected to a simulator.",
            timestampMs = nowMs,
            regionName = regionName,
            errorReason = RegionDebugConsoleError.NotConnected,
        )
        return false
    }
    if (!canManageEstate()) {
        _regionDebugConsoleState.value = regionDebugConsoleStore.appendError(
            errorText = "Estate manager or region owner permissions are required.",
            timestampMs = nowMs,
            regionName = regionName,
            errorReason = RegionDebugConsoleError.PermissionDenied,
        )
        return false
    }
    val caps = _capabilities.value
    val asyncUrl = caps[Caps.CAP_SIM_CONSOLE_ASYNC]?.takeIf { it.isNotBlank() }
    val syncUrl = caps[Caps.CAP_SIM_CONSOLE]?.takeIf { it.isNotBlank() }
    val capUrl = asyncUrl ?: syncUrl
    val isAsync = asyncUrl != null
    if (capUrl == null) {
        _regionDebugConsoleState.value = regionDebugConsoleStore.appendError(
            errorText = "Simulator does not advertise SimConsoleAsync or SimConsole.",
            timestampMs = nowMs,
            regionName = regionName,
            errorReason = RegionDebugConsoleError.CapabilityUnavailable,
        )
        return false
    }

    _regionDebugConsoleState.value = regionDebugConsoleStore.appendCommand(
        command = trimmed,
        timestampMs = nowMs,
        regionName = regionName,
        setPending = true,
    )

    // Capability URLs are opaque and MUST be used verbatim (including http:// on OpenSim grids).
    return try {
        val resp = http.post(
            capUrl,
            Llsd.toXml(trimmed).toByteArray(Charsets.UTF_8),
            "application/llsd+xml",
            mapOf("Accept" to "application/llsd+xml"),
            30_000,
        )
        if (!resp.ok) {
            val capName = if (isAsync) Caps.CAP_SIM_CONSOLE_ASYNC else Caps.CAP_SIM_CONSOLE
            _regionDebugConsoleState.value = regionDebugConsoleStore.appendError(
                errorText = "$capName failed (HTTP ${resp.status}).",
                timestampMs = clock(),
                regionName = _region.value?.name,
                errorReason = RegionDebugConsoleError.HttpError(
                    capabilityName = capName,
                    statusCode = resp.status,
                ),
            )
            return false
        }
        if (!isAsync) {
            val decoded = parseSimConsoleBody(resp.body)
            _regionDebugConsoleState.value = regionDebugConsoleStore.appendResponse(
                responseText = decoded,
                timestampMs = clock(),
                regionName = _region.value?.name,
            )
        } else {
            val inline = parseSimConsoleBody(resp.body)
            if (inline.isNotEmpty()) {
                _regionDebugConsoleState.value = regionDebugConsoleStore.appendResponse(
                    responseText = inline,
                    timestampMs = clock(),
                    regionName = _region.value?.name,
                )
            }
        }
        true
    } catch (ce: CancellationException) {
        _regionDebugConsoleState.value = regionDebugConsoleStore.setPending(false)
        throw ce
    } catch (t: Throwable) {
        val rawDetail = t.message?.takeIf { it.isNotBlank() }
        val errorReason = if (rawDetail != null) {
            RegionDebugConsoleError.RequestFailed(rawDetail)
        } else {
            RegionDebugConsoleError.Unknown
        }
        val detail = rawDetail ?: t::class.simpleName ?: "Unknown error"
        _regionDebugConsoleState.value = regionDebugConsoleStore.appendError(
            errorText = "Console request failed: $detail",
            timestampMs = clock(),
            regionName = _region.value?.name,
            errorReason = errorReason,
        )
        false
    }
}

private fun parseSimConsoleBody(body: ByteArray): String {
    if (body.isEmpty()) return ""
    val parsed = runCatching { Llsd.parseXml(body) }.getOrNull()
    return when (parsed) {
        is String -> parsed.trimEnd('\r', '\n')

        null -> {
            val raw = String(body, Charsets.UTF_8).trim()
            if (raw.startsWith("<?xml", ignoreCase = true) || raw.startsWith("<llsd", ignoreCase = true)) {
                ""
            } else {
                raw
            }
        }

        else -> ""
    }
}

internal fun ViewerSession.requestEstateCovenantImpl() {
    requireConnected()
    circuit!!.send(Messages.estateCovenantRequest(agentId, sessionId))
}
