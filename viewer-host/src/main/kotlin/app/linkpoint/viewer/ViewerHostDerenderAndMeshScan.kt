package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MeshAssetDiagnostics
import app.linkpoint.core.diagnostics.SceneMeshScanSummary
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.viewer.ViewerHost.Companion.MESH_SCAN_MAX_PRIMS_CONSTRAINED
import app.linkpoint.viewer.ViewerHost.Companion.MESH_SCAN_MAX_REPORTS_CONSTRAINED
import app.linkpoint.viewer.data.saveAssetBlacklist
import kotlinx.coroutines.CancellationException
import java.util.UUID

internal fun ViewerHostRenderDomainImpl.derenderTemporaryImpl(
    id: UUID,
    name: String,
    type: AssetBlacklistType,
): Boolean {
    with(runtime.host) {
        val selfId = runtime.session.selfId
        if (!AssetBlacklistStore.isValidTarget(id, selfId)) return false
        val regionName = runtime.session.region.value?.name?.takeIf { it.isNotBlank() } ?: runtime.lastKnownRegionName ?: "—"
        return runtime.assetBlacklistStore.addTemporary(
            entry = AssetBlacklistEntry(
                id = id,
                name = name.trim(),
                type = type,
                regionName = regionName,
                timestampMs = System.currentTimeMillis(),
            ),
            selfAvatarId = selfId,
        )
    }
}

internal fun ViewerHostRenderDomainImpl.derenderPermanentImpl(
    id: UUID,
    name: String,
    type: AssetBlacklistType,
): Boolean {
    with(runtime.host) {
        val selfId = runtime.session.selfId
        if (!AssetBlacklistStore.isValidTarget(id, selfId)) return false
        val regionName = runtime.session.region.value?.name?.takeIf { it.isNotBlank() } ?: runtime.lastKnownRegionName ?: "—"
        val added = runtime.assetBlacklistStore.addPermanent(
            entry = AssetBlacklistEntry(
                id = id,
                name = name.trim(),
                type = type,
                regionName = regionName,
                timestampMs = System.currentTimeMillis(),
            ),
            selfAvatarId = selfId,
        )
        if (added) {
            runtime.prefs.saveAssetBlacklist(
                activeAccountKey(),
                runtime.assetBlacklistStore.state.value.permanentEntries,
                legacyActiveAccountKey(),
            )
        }
        return added
    }
}

internal fun ViewerHostRenderDomainImpl.clearTemporaryDerendersImpl(): Boolean = with(runtime.host) {
    val cleared = runtime.assetBlacklistStore.clearTemporary()
    griefGuard.onSessionOrRegionReset()
    cleared
}

internal fun ViewerHostRenderDomainImpl.restoreTemporaryDerendersImpl(
    entries: List<AssetBlacklistEntry>,
): Int = with(runtime.host) {
    val restored = runtime.assetBlacklistStore.restoreTemporary(
        entries = entries,
        selfAvatarId = runtime.session.selfId,
    )
    if (restored > 0) {
        for (entry in entries) {
            val _ = griefGuard.revokeSessionExempt(entry.id)
        }
    }
    restored
}

internal fun ViewerHostRenderDomainImpl.scanLoaded3DMeshesImpl(
    includePrimsAndAvatar: Boolean,
    isCancelled: () -> Boolean,
): SceneMeshScanSummary {
    with(runtime.host) {
        if (isCancelled()) throw CancellationException("Mesh asset scan cancelled")
        val propsByUuid = runtime.session.objectProperties.value
        val sceneObjects = runtime.session.scene.snapshot()
        val namesByLocalId = HashMap<Long, String>()
        for (obj in sceneObjects) {
            if (isCancelled()) throw CancellationException("Mesh asset scan cancelled")
            val name = obj.fullId?.let { propsByUuid[it]?.name }?.takeIf { it.isNotBlank() }
            if (name != null) {
                namesByLocalId[obj.localId] = name
            }
        }
        val constrained = runtime.deviceTier == DeviceTier.CONSTRAINED
        val summary = MeshAssetDiagnostics.scanSceneAndLoadedAssets(
            scene = runtime.session.scene,
            meshFetcher = meshes,
            sculptFetcher = sculpts,
            objectNames = namesByLocalId,
            includePrimsAndAvatar = includePrimsAndAvatar,
            sceneObjects = sceneObjects,
            maxPrimScans = if (constrained) MESH_SCAN_MAX_PRIMS_CONSTRAINED else Int.MAX_VALUE,
            maxReports = if (constrained) MESH_SCAN_MAX_REPORTS_CONSTRAINED else Int.MAX_VALUE,
            isCancelled = isCancelled,
        )
        runtime.bugReporter.recordBreadcrumb(
            "mesh_scan",
            "Scanned ${summary.totalAssetsScanned} 3D assets: ${summary.flaggedCount} flagged " +
                "(revNormals=${summary.reversedNormalsCount}, invUV=${summary.invertedUvsCount}, negScale=${summary.negativeScalingCount})",
        )
        return summary
    }
}
