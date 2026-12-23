package app.linkpoint.viewer.world

import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.util.UUID

/**
 * Durable user-pinned 3D HUD button tap shortcut.
 *
 * Anchors to a worn HUD root via [HudStableKey.AttachItem] or [HudStableKey.ObjectUuid] so it
 * survives teleports and region crossings when simulator `localId` values change. Within the
 * linkset, replay resolves the target child prim by [childFullId] first, then [childName], then
 * nearest linkset-relative transform ([relativePosition], [relativeRotation]), and dispatches
 * standard Second Life `beginTouchObject` / `endTouchObject` surface coordinates.
 */
data class HudTapMacro(
    val id: String,
    val label: String,
    val hudKey: HudStableKey,
    val hudLabel: String,
    val childFullId: UUID? = null,
    val childName: String? = null,
    val relativePosition: Vec3 = Vec3.ZERO,
    val relativeRotation: Quat = Quat.IDENTITY,
    val faceIndex: Int = 0,
    val hitPosition: Vec3 = Vec3.ZERO,
    val uv: Vec3 = Vec3.ZERO,
    val st: Vec3 = Vec3.ZERO,
    val normal: Vec3 = Vec3.ZERO,
    val binormal: Vec3 = Vec3.ZERO,
    val pinned: Boolean = true,
) {
    val isDurable: Boolean
        get() = hudKey.isDurable && id.isNotBlank() && label.isNotBlank()
}
