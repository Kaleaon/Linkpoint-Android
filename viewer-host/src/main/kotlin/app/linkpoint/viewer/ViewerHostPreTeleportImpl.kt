package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TeleportHistoryEntry
import java.util.UUID

/**
 * Pre-teleport landmark/history routing bodies, extracted verbatim from
 * ViewerHost.kt so that file stays within its shrinking file-size
 * ratchet budget. The member delegates keep the public signatures.
 */
/** Route a landmark teleport through the shared pre-teleport crowd readiness coordinator. */
internal fun ViewerHost.requestPreTeleportLandmarkImpl(
    assetId: UUID,
    landmarkName: String,
    regionName: String? = null,
    x: Int? = null,
    y: Int? = null,
    z: Int? = null,
    gridX: Int? = null,
    gridY: Int? = null,
    origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
) {
    if (session.state.value != ConnectionState.CONNECTED) return
    val cachedResolved = session.resolvedLandmarks.value.values.firstOrNull { it.assetId == assetId }
    val resolvedRegionName = regionName?.trim()?.takeIf { it.isNotEmpty() }
        ?: cachedResolved?.regionName?.trim()?.takeIf { it.isNotEmpty() }
    val resolvedGridX = gridX ?: cachedResolved?.gridX
    val resolvedGridY = gridY ?: cachedResolved?.gridY
    val resolvedX = x ?: cachedResolved?.localX?.toInt()
    val resolvedY = y ?: cachedResolved?.localY?.toInt()
    val resolvedZ = z ?: cachedResolved?.localZ?.toInt()
    preTeleportReadinessCoordinator.requestTeleport(
        PreTeleportRequest(
            displayTitle = landmarkName.trim().takeIf { it.isNotEmpty() } ?: (resolvedRegionName ?: "Landmark"),
            regionName = resolvedRegionName,
            x = resolvedX,
            y = resolvedY,
            z = resolvedZ,
            gridX = resolvedGridX,
            gridY = resolvedGridY,
            origin = origin,
            resolveTargetMetadata = if (resolvedRegionName == null && (resolvedGridX == null || resolvedGridY == null)) {
                {
                    val parsed = session.fetchLandmarkAsset(assetId)
                    if (parsed != null) {
                        val gx = parsed.gridX.takeIf { parsed.regionHandle != 0L }
                        val gy = parsed.gridY.takeIf { parsed.regionHandle != 0L }
                        PreTeleportResolvedTarget(
                            regionName = if (gx != null && gy != null) {
                                session.mapBlocks.value[gx to gy]?.name?.takeIf { it.isNotBlank() }
                            } else {
                                null
                            },
                            x = parsed.localX.toInt(),
                            y = parsed.localY.toInt(),
                            z = parsed.localZ.toInt(),
                            gridX = gx,
                            gridY = gy,
                        )
                    } else {
                        null
                    }
                }
            } else {
                null
            },
            executeTeleport = {
                session.teleportToLandmark(assetId, landmarkName)
            },
        ),
    )
}

/** Route a teleport-history entry through the shared pre-teleport crowd readiness coordinator. */
internal fun ViewerHost.requestPreTeleportHistoryImpl(
    entry: TeleportHistoryEntry,
    origin: PreTeleportOrigin = PreTeleportOrigin.TELEPORT_SCREEN,
) {
    if (session.state.value != ConnectionState.CONNECTED) return
    val gx = entry.gridX.takeIf { entry.regionHandle != 0L }
    val gy = entry.gridY.takeIf { entry.regionHandle != 0L }
    preTeleportReadinessCoordinator.requestTeleport(
        PreTeleportRequest(
            displayTitle = entry.regionName,
            regionName = entry.regionName,
            x = entry.x.toInt(),
            y = entry.y.toInt(),
            z = entry.z.toInt(),
            gridX = gx,
            gridY = gy,
            origin = origin,
            executeTeleport = {
                if (!session.teleportToHistoryEntry(entry)) {
                    session.teleport(entry.regionName, entry.x, entry.y, entry.z)
                }
            },
        ),
    )
}
