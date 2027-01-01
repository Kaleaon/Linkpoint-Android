package app.linkpoint.viewer.world

import app.linkpoint.core.parcel.BanLineMode
import app.linkpoint.core.scene.*
import com.google.android.filament.MaterialInstance
import java.util.EnumMap

/**
 * Debug overlay, parcel boundary, beacon, and object-update blip state owned by [WorldRenderer].
 */
internal class WorldRendererOverlayState {
    var lastAppliedWireframeMode: Boolean = false

    var beaconEntity: Int = 0
    var lastParcelOverlayVersion: Int = -1
    var lastParcelTerrainVersion: Int = -1
    var lastParcelShowPropertyLines: Boolean = false
    var lastParcelShowLandOwners: Boolean = false
    var lastParcelBanLineMode: BanLineMode = BanLineMode.HIDE
    var lastParcelAvatarCellX: Int = -1
    var lastParcelAvatarCellY: Int = -1

    @Volatile
    var parcelOverlayGeometryBytes: Long = 0L

    var beaconMaterial: MaterialInstance? = null
    var beaconUsesCustomFilamat = false
    var beaconAddedToScene = false
    val categoryBeaconInScene = ArrayList<Boolean>()
    val categoryBeaconAssignedCategory = ArrayList<BeaconCategory?>()
    val categoryBeaconCustomFilamat = EnumMap<BeaconCategory, Boolean>(BeaconCategory::class.java)
    val categoryBeaconCollector = CategoryBeaconCollector()
    val objectUpdateBlipEntities = ArrayList<Int>()
    val objectUpdateBlipInScene = ArrayList<Boolean>()
    val objectUpdateBlipAssignedKind = ArrayList<ObjectUpdateBlipKind?>()
    val objectUpdateBlipMaterials = EnumMap<ObjectUpdateBlipKind, MaterialInstance>(ObjectUpdateBlipKind::class.java)
    val objectUpdateBlipScratch = ArrayList<ObjectUpdateBlip>(64)
}

internal var WorldRenderer.lastAppliedWireframeMode: Boolean
    get() = overlayState.lastAppliedWireframeMode
    set(value) {
        overlayState.lastAppliedWireframeMode = value
    }
internal var WorldRenderer.beaconEntity: Int
    get() = overlayState.beaconEntity
    set(value) {
        overlayState.beaconEntity = value
    }
internal var WorldRenderer.lastParcelOverlayVersion: Int
    get() = overlayState.lastParcelOverlayVersion
    set(value) {
        overlayState.lastParcelOverlayVersion = value
    }
internal var WorldRenderer.lastParcelTerrainVersion: Int
    get() = overlayState.lastParcelTerrainVersion
    set(value) {
        overlayState.lastParcelTerrainVersion = value
    }
internal var WorldRenderer.lastParcelShowPropertyLines: Boolean
    get() = overlayState.lastParcelShowPropertyLines
    set(value) {
        overlayState.lastParcelShowPropertyLines = value
    }
internal var WorldRenderer.lastParcelShowLandOwners: Boolean
    get() = overlayState.lastParcelShowLandOwners
    set(value) {
        overlayState.lastParcelShowLandOwners = value
    }
internal var WorldRenderer.lastParcelBanLineMode: BanLineMode
    get() = overlayState.lastParcelBanLineMode
    set(value) {
        overlayState.lastParcelBanLineMode = value
    }
internal var WorldRenderer.lastParcelAvatarCellX: Int
    get() = overlayState.lastParcelAvatarCellX
    set(value) {
        overlayState.lastParcelAvatarCellX = value
    }
internal var WorldRenderer.lastParcelAvatarCellY: Int
    get() = overlayState.lastParcelAvatarCellY
    set(value) {
        overlayState.lastParcelAvatarCellY = value
    }
internal var WorldRenderer.parcelOverlayGeometryBytes: Long
    get() = overlayState.parcelOverlayGeometryBytes
    set(value) {
        overlayState.parcelOverlayGeometryBytes = value
    }
internal var WorldRenderer.beaconMaterial: MaterialInstance?
    get() = overlayState.beaconMaterial
    set(value) {
        overlayState.beaconMaterial = value
    }
internal var WorldRenderer.beaconUsesCustomFilamat: Boolean
    get() = overlayState.beaconUsesCustomFilamat
    set(value) {
        overlayState.beaconUsesCustomFilamat = value
    }
internal var WorldRenderer.beaconAddedToScene: Boolean
    get() = overlayState.beaconAddedToScene
    set(value) {
        overlayState.beaconAddedToScene = value
    }
internal val WorldRenderer.categoryBeaconInScene: ArrayList<Boolean> get() = overlayState.categoryBeaconInScene
internal val WorldRenderer.categoryBeaconAssignedCategory: ArrayList<BeaconCategory?> get() = overlayState.categoryBeaconAssignedCategory
internal val WorldRenderer.categoryBeaconCustomFilamat: EnumMap<BeaconCategory, Boolean> get() = overlayState.categoryBeaconCustomFilamat
internal val WorldRenderer.categoryBeaconCollector: CategoryBeaconCollector get() = overlayState.categoryBeaconCollector
internal val WorldRenderer.objectUpdateBlipEntities: ArrayList<Int> get() = overlayState.objectUpdateBlipEntities
internal val WorldRenderer.objectUpdateBlipInScene: ArrayList<Boolean> get() = overlayState.objectUpdateBlipInScene
internal val WorldRenderer.objectUpdateBlipAssignedKind: ArrayList<ObjectUpdateBlipKind?> get() = overlayState.objectUpdateBlipAssignedKind
internal val WorldRenderer.objectUpdateBlipMaterials: EnumMap<ObjectUpdateBlipKind, MaterialInstance> get() = overlayState.objectUpdateBlipMaterials
internal val WorldRenderer.objectUpdateBlipScratch: ArrayList<ObjectUpdateBlip> get() = overlayState.objectUpdateBlipScratch
