package app.linkpoint.viewer

import app.linkpoint.core.model.RegionInfo
import java.util.UUID

/** Identity of a world-pin projection. Never persist or log the resident/account identifiers. */
internal data class SpatialPinRenderScope(
    val accountEpoch: Long,
    val residentId: UUID,
    val accountScope: String,
    val gridScope: String,
    val regionName: String,
    val regionHandle: Long,
    val regionId: UUID?,
)

internal fun resolveSpatialPinRenderScope(
    connected: Boolean,
    expectedResidentId: UUID?,
    residentId: UUID?,
    accountScope: String?,
    sessionGrid: String,
    activeGrid: String,
    region: RegionInfo?,
    accountEpoch: Long,
): SpatialPinRenderScope? {
    if (!connected || residentId == null || residentId != expectedResidentId) return null
    val account = accountScope?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val grid = activeGrid.trim().takeIf { it.isNotEmpty() && it == sessionGrid } ?: return null
    val currentRegion = region ?: return null
    val regionName = currentRegion.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return SpatialPinRenderScope(
        accountEpoch = accountEpoch,
        residentId = residentId,
        accountScope = account,
        gridScope = grid,
        regionName = regionName,
        regionHandle = currentRegion.handle,
        regionId = currentRegion.regionId,
    )
}
