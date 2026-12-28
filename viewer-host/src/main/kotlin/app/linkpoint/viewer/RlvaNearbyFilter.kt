package app.linkpoint.viewer

import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.RlvaEngine

/**
 * Centralized RLVa `@shownearby` visibility filter shared by UI, search, MCP, and companion
 * surfaces.
 *
 * Raw `ViewerSession.nearby` must remain untouched so protocol sync, avatar rendering, and
 * internal name resolution continue to operate on live presence state.
 */
object RlvaNearbyFilter {
    fun canShowNearby(
        rlvaEnabled: Boolean,
        rlva: RlvaEngine,
    ): Boolean = !rlvaEnabled || rlva.canShowNearby()

    fun filter(
        nearby: List<NearbyAvatar>,
        canShowNearby: Boolean,
    ): List<NearbyAvatar> = if (canShowNearby) nearby else emptyList()

    fun filter(
        nearby: List<NearbyAvatar>,
        rlvaEnabled: Boolean,
        rlva: RlvaEngine,
    ): List<NearbyAvatar> = filter(
        nearby = nearby,
        canShowNearby = canShowNearby(rlvaEnabled = rlvaEnabled, rlva = rlva),
    )
}
