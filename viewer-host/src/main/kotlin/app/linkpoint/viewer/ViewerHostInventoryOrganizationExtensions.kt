package app.linkpoint.viewer

import app.linkpoint.viewer.data.InventoryItemTagStore
import app.linkpoint.viewer.data.InventorySmartCollectionStore

/**
 * Eager per-host [InventorySmartCollectionStore] owned by [ViewerHostRuntime] without growing `ViewerHost.kt`.
 * Stores per-account, grid-scoped saved inventory filter presets purely locally (zero server mutations).
 */
val ViewerHost.inventorySmartCollectionStore: InventorySmartCollectionStore
    get() = runtime.inventorySmartCollectionStore

/**
 * Eager per-host [InventoryItemTagStore] owned by [ViewerHostRuntime] without growing `ViewerHost.kt`.
 * Stores per-account, grid-scoped custom item/folder tags and color labels purely locally (zero server mutations).
 */
val ViewerHost.inventoryItemTagStore: InventoryItemTagStore
    get() = runtime.inventoryItemTagStore

/**
 * Eager per-host [InventoryOrganizationController] owned by [ViewerHostRuntime] without growing `ViewerHost.kt`.
 * Coordinates reactive smart collections and item tags with serialized I/O and purge fencing.
 */
val ViewerHost.inventoryOrganizationController: InventoryOrganizationController
    get() = runtime.inventoryOrganizationController
