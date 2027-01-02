package app.linkpoint.viewer

import app.linkpoint.core.tools.HopTourShareCodec
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.data.ShoppingWishlistItem
import java.util.WeakHashMap

private val shoppingWishlistControllersLock = Any()
private val shoppingWishlistControllers = WeakHashMap<ViewerHost, ShoppingWishlistController>()

/** Per-host [ShoppingWishlistController] attached without growing `ViewerHost.kt`. */
val ViewerHost.shoppingWishlistController: ShoppingWishlistController
    get() = synchronized(shoppingWishlistControllersLock) {
        shoppingWishlistControllers.getOrPut(this) {
            ShoppingWishlistController(
                store = shoppingWishlistStore,
                hopItineraryController = hopItineraryController,
                scope = scope,
                ioDispatcher = persistenceIoDispatcher,
            )
        }
    }

internal fun ViewerHost.shoppingWishlistControllerIfCreated(): ShoppingWishlistController? = synchronized(shoppingWishlistControllersLock) {
    shoppingWishlistControllers[this]
}

/** Opens the dedicated Shopping Wishlist bottom-sheet drawer. */
fun ViewerHost.openShoppingWishlist() {
    shoppingWishlistController.openDrawer()
}

/** Dismisses the dedicated Shopping Wishlist bottom-sheet drawer. */
fun ViewerHost.dismissShoppingWishlist() {
    shoppingWishlistController.dismissDrawer()
}

/**
 * Pins an in-world vendor object to the bound account's shopping wishlist using the active region's
 * canonical SLURL and grid scope.
 */
fun ViewerHost.pinVendorToWishlist(
    title: String,
    creatorName: String,
    priceLinden: Int,
    worldX: Float? = null,
    worldY: Float? = null,
    worldZ: Float? = null,
    vendorObjectId: String? = null,
    category: String? = null,
    saleEndsAtMs: Long? = null,
    reminderLeadTimeMinutes: Int? = null,
    linkedHuntStopId: String? = null,
): ShoppingWishlistItem {
    val regionName = session.region.value?.name?.trim().orEmpty()
    val selfPos = session.agentPosition.value
    val x = (worldX ?: selfPos?.x)?.toInt()?.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY) ?: SlurlParser.DEFAULT_X
    val y = (worldY ?: selfPos?.y)?.toInt()?.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY) ?: SlurlParser.DEFAULT_Y
    val z = (worldZ ?: selfPos?.z)?.toInt()?.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z) ?: SlurlParser.DEFAULT_Z
    val gridScope = prefs.resolveGridScope(activeGridCacheKey.value)
    val gridHost = gridScope.takeIf { it.contains('.') || it.contains(':') }
    val slurl = if (regionName.isNotEmpty()) {
        HopTourShareCodec.canonicalSlurl(
            regionName = regionName,
            x = x,
            y = y,
            z = z,
            gridHost = gridHost,
        )
    } else {
        ""
    }
    return shoppingWishlistController.pinVendor(
        title = title,
        creatorName = creatorName,
        priceLinden = priceLinden,
        storeSlurl = slurl,
        regionName = regionName,
        x = x,
        y = y,
        z = z,
        gridScope = gridScope,
        category = category,
        vendorObjectId = vendorObjectId,
        saleEndsAtMs = saleEndsAtMs,
        reminderLeadTimeMinutes = reminderLeadTimeMinutes,
        linkedHuntStopId = linkedHuntStopId,
    )
}

/** Teleports directly to a pinned wishlist item's store SLURL via [PreTeleportReadinessCoordinator]. */
fun ViewerHost.teleportToWishlistItem(item: ShoppingWishlistItem): Boolean {
    val slurl = item.resolvedSlurl()
    val parsed = slurl.takeIf { it.isNotEmpty() }?.let(SlurlParser::parse)
    val region = parsed?.region?.takeIf { it.isNotBlank() } ?: item.regionName.trim()
    if (region.isEmpty()) return false
    val x = parsed?.x ?: item.x
    val y = parsed?.y ?: item.y
    val z = parsed?.z ?: item.z
    preTeleportReadinessCoordinator.requestTeleport(
        PreTeleportRequest(
            displayTitle = item.title.ifBlank { region },
            regionName = region,
            x = x,
            y = y,
            z = z,
            origin = PreTeleportOrigin.TELEPORT_SCREEN,
            executeTeleport = {
                session.teleport(region, x.toFloat(), y.toFloat(), z.toFloat())
            },
        ),
    )
    return true
}
