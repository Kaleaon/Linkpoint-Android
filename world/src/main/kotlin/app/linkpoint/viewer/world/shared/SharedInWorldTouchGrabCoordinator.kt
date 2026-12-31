package app.linkpoint.viewer.world.shared

import android.view.View
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.WorldHapticCue
import app.linkpoint.viewer.world.WorldHostBridge
import app.linkpoint.viewer.world.runConnectedWorldSessionAction
import java.util.UUID

/**
 * Shared in-world long-press touch grab coordinator used identically by both Filament
 * (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 *
 * Manages the three-phase LSL touch lifecycle (`beginTouchObject` -> throttled `updateTouchObject`
 * -> `endTouchObject`) for non-avatar, touch-scripted `ClickAction.TOUCH` prims, bounding drag
 * repicking to the 20 Hz update cadence ([updateMinIntervalMs]) and emitting
 * [TOUCH_INVALID_FACE] / [TOUCH_INVALID_TEXCOORD] sentinels whenever the pointer leaves the
 * grabbed prim.
 */
class SharedInWorldTouchGrabCoordinator(
    private val isDestroyed: () -> Boolean,
    private val isDiagnosticPickMode: () -> Boolean,
    private val pickAtScreen: (xPx: Float, yPx: Float, widthPx: Int, heightPx: Int) -> PickHit?,
    private val sceneObjectProvider: (localId: Long) -> SimObject?,
    private val performHaptic: (View?, WorldHapticCue) -> Unit,
    private val beginTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Boolean,
    private val updateTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Boolean,
    private val endTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Unit,
    private val isTouchGrabActive: (localId: Long) -> Boolean = { true },
    private val nowMsProvider: () -> Long = { System.currentTimeMillis() },
    private val updateMinIntervalMs: Long = ViewerSession.TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS,
) {
    constructor(
        session: ViewerSession,
        viewportPicker: SharedViewportPickCoordinator,
        isDestroyed: () -> Boolean,
        isDiagnosticPickMode: () -> Boolean,
        isHapticsEnabled: () -> Boolean,
    ) : this(
        viewportPicker = viewportPicker,
        isDestroyed = isDestroyed,
        isDiagnosticPickMode = isDiagnosticPickMode,
        sceneObjectProvider = session.scene::get,
        performHaptic = { view, cue -> WorldHostBridge.performHaptic(view, cue, isHapticsEnabled()) },
        beginTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
            var started = false
            val _ = runConnectedWorldSessionAction(session) {
                started = session.beginTouchObject(localId, faceIndex, position, uv, st, normal, binormal)
            }
            started
        },
        updateTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
            var updated = false
            val _ = runConnectedWorldSessionAction(session) {
                updated = session.updateTouchObject(localId, faceIndex, position, uv, st, normal, binormal)
            }
            updated
        },
        endTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
            val _ = session.endTouchObject(localId, faceIndex, position, uv, st, normal, binormal)
        },
        isTouchGrabActive = session::isTouchGrabActive,
    )

    internal constructor(
        viewportPicker: SharedViewportPickCoordinator,
        isDestroyed: () -> Boolean,
        isDiagnosticPickMode: () -> Boolean,
        sceneObjectProvider: (localId: Long) -> SimObject?,
        performHaptic: (View?, WorldHapticCue) -> Unit,
        beginTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Boolean,
        updateTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Boolean,
        endTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Unit,
        isTouchGrabActive: (localId: Long) -> Boolean = { true },
        nowMsProvider: () -> Long = { System.currentTimeMillis() },
        updateMinIntervalMs: Long = ViewerSession.TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS,
    ) : this(
        isDestroyed = isDestroyed,
        isDiagnosticPickMode = isDiagnosticPickMode,
        pickAtScreen = { xPx, yPx, widthPx, heightPx ->
            viewportPicker.pickAtScreen(
                xPx = xPx,
                yPx = yPx,
                widthPx = widthPx,
                heightPx = heightPx,
                ignoreClickActionIgnore = true,
            )
        },
        sceneObjectProvider = sceneObjectProvider,
        performHaptic = performHaptic,
        beginTouchObject = beginTouchObject,
        updateTouchObject = updateTouchObject,
        endTouchObject = endTouchObject,
        isTouchGrabActive = isTouchGrabActive,
        nowMsProvider = nowMsProvider,
        updateMinIntervalMs = updateMinIntervalMs,
    )

    private data class ActiveWorldGrab(
        val localId: Long,
        val objectId: UUID,
        val faceIndex: Int,
        val lastWorldPoint: Vec3,
        val uv: Vec3,
        val st: Vec3,
        val normal: Vec3,
        val binormal: Vec3,
        val lastRepickMs: Long,
    )

    private var activeGrab: ActiveWorldGrab? = null

    /** True while an in-world touch grab is currently held. */
    val hasActiveGrab: Boolean
        get() = activeGrab != null

    fun onWorldGrabHold(view: View, x: Float, y: Float): Boolean = onWorldGrabHold(
        viewWidth = view.width,
        viewHeight = view.height,
        x = x,
        y = y,
        view = view,
    )

    fun onWorldGrabHold(
        viewWidth: Int,
        viewHeight: Int,
        x: Float,
        y: Float,
        view: View? = null,
    ): Boolean {
        cancelActiveGrab()
        if (isDestroyed() || isDiagnosticPickMode() || viewWidth <= 0 || viewHeight <= 0) {
            return false
        }
        val hit = pickAtScreen(x, y, viewWidth, viewHeight) ?: return false
        if (hit.isAvatar || hit.obj.isAvatar) return false
        // Local IDs are recycled by the simulator. Geometry and surface coordinates from
        // a stale pick must never start a grab on a replacement (or removed) prim.
        val liveObj = sceneObjectProvider(hit.obj.localId) ?: return false
        val pickedId = hit.fullId ?: hit.obj.fullId ?: return false
        if (pickedId.mostSignificantBits == 0L && pickedId.leastSignificantBits == 0L) return false
        if (liveObj.fullId != pickedId) return false
        if (liveObj.isAvatar) return false
        val objectId = pickedId
        if (resolveEffectiveClickAction(liveObj) != ClickAction.TOUCH) return false
        if (!hasTouchHandler(liveObj)) return false

        val started = try {
            beginTouchObject(
                hit.obj.localId,
                hit.faceIndex,
                hit.worldPoint,
                hit.uv,
                hit.st,
                hit.normal,
                hit.binormal,
            )
        } catch (_: IllegalStateException) {
            false
        }
        if (!started) return false

        activeGrab = ActiveWorldGrab(
            localId = hit.obj.localId,
            objectId = objectId,
            faceIndex = hit.faceIndex,
            lastWorldPoint = hit.worldPoint,
            uv = hit.uv,
            st = hit.st,
            normal = hit.normal,
            binormal = hit.binormal,
            lastRepickMs = nowMsProvider(),
        )
        performHaptic(view, WorldHapticCue.GESTURE_START)
        return true
    }

    fun onWorldGrabMove(view: View, x: Float, y: Float) {
        onWorldGrabMove(viewWidth = view.width, viewHeight = view.height, x = x, y = y)
    }

    fun onWorldGrabMove(
        viewWidth: Int,
        viewHeight: Int,
        x: Float,
        y: Float,
    ) {
        val grab = activeGrab ?: return
        if (isDestroyed() || sceneObjectProvider(grab.localId)?.fullId != grab.objectId) {
            cancelActiveGrab()
            return
        }
        if (!isTouchGrabActive(grab.localId)) {
            activeGrab = null
            return
        }
        val nowMs = nowMsProvider()
        if (nowMs - grab.lastRepickMs < updateMinIntervalMs) {
            return
        }
        val repick = if (viewWidth > 0 && viewHeight > 0) {
            pickAtScreen(x, y, viewWidth, viewHeight)
                ?.takeIf { !it.isAvatar && !it.obj.isAvatar && it.obj.localId == grab.localId && it.obj.fullId == grab.objectId }
        } else {
            null
        }
        val nextFace = repick?.faceIndex ?: TOUCH_INVALID_FACE
        val nextPos = repick?.worldPoint ?: grab.lastWorldPoint
        val nextUv = repick?.uv ?: TOUCH_INVALID_TEXCOORD
        val nextSt = repick?.st ?: TOUCH_INVALID_TEXCOORD
        val nextNormal = repick?.normal ?: Vec3.ZERO
        val nextBinormal = repick?.binormal ?: Vec3.ZERO
        activeGrab = grab.copy(
            faceIndex = nextFace,
            lastWorldPoint = nextPos,
            uv = nextUv,
            st = nextSt,
            normal = nextNormal,
            binormal = nextBinormal,
            lastRepickMs = nowMs,
        )
        val _ = updateTouchObject(grab.localId, nextFace, nextPos, nextUv, nextSt, nextNormal, nextBinormal)
        if (!isTouchGrabActive(grab.localId)) {
            activeGrab = null
        }
    }

    fun onWorldGrabUp(view: View, x: Float, y: Float) {
        onWorldGrabUp(viewWidth = view.width, viewHeight = view.height, x = x, y = y)
    }

    fun onWorldGrabUp(
        viewWidth: Int,
        viewHeight: Int,
        x: Float,
        y: Float,
    ) {
        val grab = activeGrab ?: return
        activeGrab = null
        if (!isTouchGrabActive(grab.localId)) return
        val repick = if (viewWidth > 0 && viewHeight > 0 && sceneObjectProvider(grab.localId)?.fullId == grab.objectId) {
            pickAtScreen(x, y, viewWidth, viewHeight)
                ?.takeIf { !it.isAvatar && !it.obj.isAvatar && it.obj.localId == grab.localId && it.obj.fullId == grab.objectId }
        } else {
            null
        }
        val endFace = repick?.faceIndex ?: TOUCH_INVALID_FACE
        val endPos = repick?.worldPoint ?: grab.lastWorldPoint
        val endUv = repick?.uv ?: TOUCH_INVALID_TEXCOORD
        val endSt = repick?.st ?: TOUCH_INVALID_TEXCOORD
        val endNormal = repick?.normal ?: Vec3.ZERO
        val endBinormal = repick?.binormal ?: Vec3.ZERO
        endTouchObject(grab.localId, endFace, endPos, endUv, endSt, endNormal, endBinormal)
    }

    fun onWorldGrabCancel() {
        cancelActiveGrab()
    }

    fun cancelActiveGrab() {
        val grab = activeGrab ?: return
        activeGrab = null
        if (!isTouchGrabActive(grab.localId)) return
        endTouchObject(
            grab.localId,
            grab.faceIndex,
            grab.lastWorldPoint,
            grab.uv,
            grab.st,
            grab.normal,
            grab.binormal,
        )
    }

    private fun resolveEffectiveClickAction(obj: SimObject): Int {
        if (obj.clickAction != ClickAction.TOUCH) return obj.clickAction
        var cur = obj
        var hops = 0
        while (cur.parentId != 0L && hops++ < MAX_LINKSET_PARENT_HOPS) {
            val parent = sceneObjectProvider(cur.parentId) ?: break
            if (parent.isAvatar) break
            if (parent.clickAction != ClickAction.TOUCH) return parent.clickAction
            cur = parent
        }
        return obj.clickAction
    }

    private fun hasTouchHandler(obj: SimObject): Boolean {
        if ((obj.updateFlags and BeaconClassifier.FLAG_HANDLE_TOUCH) != 0L) return true
        var cur = obj
        var hops = 0
        while (cur.parentId != 0L && hops++ < MAX_LINKSET_PARENT_HOPS) {
            val parent = sceneObjectProvider(cur.parentId) ?: break
            if (parent.isAvatar) break
            if ((parent.updateFlags and BeaconClassifier.FLAG_HANDLE_TOUCH) != 0L) return true
            cur = parent
        }
        return false
    }

    companion object {
        private const val MAX_LINKSET_PARENT_HOPS: Int = 8

        /** LSL `TOUCH_INVALID_FACE` sentinel emitted when an in-world drag leaves the grabbed prim. */
        const val TOUCH_INVALID_FACE: Int = SharedHudControlCoordinator.TOUCH_INVALID_FACE

        /** LSL `TOUCH_INVALID_TEXCOORD` sentinel emitted for UV/ST when an in-world drag leaves the grabbed prim. */
        val TOUCH_INVALID_TEXCOORD: Vec3 = SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD
    }
}
