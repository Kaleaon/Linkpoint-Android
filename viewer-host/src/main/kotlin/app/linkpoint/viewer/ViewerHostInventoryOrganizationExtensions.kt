package app.linkpoint.viewer

import app.linkpoint.viewer.data.InventoryItemTagStore
import app.linkpoint.viewer.data.InventorySmartCollectionStore
import java.util.WeakHashMap

private val inventorySmartCollectionStoresLock = Any()
private val inventorySmartCollectionStores = WeakHashMap<ViewerHost, InventorySmartCollectionStore>()

private val inventoryItemTagStoresLock = Any()
private val inventoryItemTagStores = WeakHashMap<ViewerHost, InventoryItemTagStore>()

/**
 * Per-host [InventorySmartCollectionStore] attached via [WeakHashMap] without growing `ViewerHost.kt`.
 * Stores per-account, grid-scoped saved inventory filter presets purely locally (zero server mutations).
 */
val ViewerHost.inventorySmartCollectionStore: InventorySmartCollectionStore
    get() = synchronized(inventorySmartCollectionStoresLock) {
        inventorySmartCollectionStores.getOrPut(this) {
            InventorySmartCollectionStore(runtime.app)
        }
    }

/**
 * Per-host [InventoryItemTagStore] attached via [WeakHashMap] without growing `ViewerHost.kt`.
 * Stores per-account, grid-scoped custom item/folder tags and color labels purely locally (zero server mutations).
 */
val ViewerHost.inventoryItemTagStore: InventoryItemTagStore
    get() = synchronized(inventoryItemTagStoresLock) {
        inventoryItemTagStores.getOrPut(this) {
            InventoryItemTagStore(runtime.app)
        }
    }
