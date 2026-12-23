package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.SimWideDeletesFlags
import app.linkpoint.core.model.TelehubState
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
        system("Requested sim-wide object return for $targetId")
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
                system("Updated estate settings via EstateChangeInfo capability")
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
