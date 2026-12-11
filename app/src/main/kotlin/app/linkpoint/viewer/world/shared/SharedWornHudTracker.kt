package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.viewer.world.HudOption
import java.util.UUID

/** Shared worn-HUD discovery and auto-display/detach tracker for Filament and OpenGL ES. */
class SharedWornHudTracker(
    private val scene: SceneStore,
    private val knownName: (UUID) -> String?,
) {
    private var lastWornHudIds: Set<Long> = emptySet()

    fun update(
        ownLocalId: Long?,
        currentDisplayedHudId: Long?,
        onWornHudsChanged: (List<HudOption>) -> Unit,
        onSelectHud: (Long?) -> Unit,
    ) {
        if (ownLocalId == null) { onWornHudsChanged(emptyList()); lastWornHudIds = emptySet(); return }
        val list = scene.wornHudCandidates(ownLocalId).mapNotNull { o ->
            val point = AttachmentPoint.of(o.attachmentPoint) ?: return@mapNotNull null
            val name = o.fullId?.let(knownName)
            if (name != null && name.startsWith("#")) return@mapNotNull null
            HudOption(o.localId, o.attachmentPoint, name ?: "HUD · ${point.name}", point.name)
        }
        onWornHudsChanged(list)
        val ids = list.map { it.localId }.toSet()
        if (currentDisplayedHudId != null && currentDisplayedHudId !in ids) onSelectHud(null)
        else if (currentDisplayedHudId == null && lastWornHudIds.isEmpty() && ids.size == 1) onSelectHud(ids.first())
        lastWornHudIds = ids
    }
}
