package app.linkpoint.viewer.ui

import app.linkpoint.core.inventory.BrokenLinkScope
import java.util.UUID

/** Segmented tabs inside [InventoryLinkManagerSheet]. */
enum class LinkManagerTab {
    FIND_LINKS,
    REPLACE,
    BROKEN_LINKS,
}

/** Source item or folder descriptor passed into [InventoryLinkManagerSheet]. */
data class LinkManagerSource(
    val targetId: UUID,
    val displayName: String,
    val folderBreadcrumb: String,
    val isFolder: Boolean = false,
    val isBrokenSource: Boolean = false,
    val assetType: Int = InventoryActionLogic.ASSET_CLOTHING,
)

/** Launch configuration for opening [InventoryLinkManagerSheet] from menus, actions, or notices. */
data class LinkManagerLaunchRequest(
    val initialTab: LinkManagerTab = LinkManagerTab.FIND_LINKS,
    val source: LinkManagerSource? = null,
    val initialBrokenScope: BrokenLinkScope = BrokenLinkScope.MY_OUTFITS,
)
