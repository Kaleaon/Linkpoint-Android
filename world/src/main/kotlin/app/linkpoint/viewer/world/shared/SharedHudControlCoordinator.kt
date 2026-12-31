package app.linkpoint.viewer.world.shared

import android.view.View
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaImplState
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.HudLayoutTransform
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudPickHit
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.HudTapMacroResolution
import app.linkpoint.viewer.world.HudTapMacroResolver
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.ViewportTapDetector
import app.linkpoint.viewer.world.VirtualWorldNode
import app.linkpoint.viewer.world.WorldHapticCue
import app.linkpoint.viewer.world.WorldHostBridge
import app.linkpoint.viewer.world.WorldSharedMediaTapEvaluator
import app.linkpoint.viewer.world.WorldSurfaceView
import app.linkpoint.viewer.world.runConnectedWorldSessionAction
import java.util.UUID

/**
 * Shared HUD control, layout, tap-dispatch, focused-prim activation, and touch-grab coordinator
 * used by both Filament (`WorldRenderer`) and OpenGL ES (`GlesWorldRenderer`).
 */
class SharedHudControlCoordinator(
    val multiHudState: MultiHudState,
    private val wornHudTracker: SharedWornHudTracker,
    private val isDestroyed: () -> Boolean,
    private val isStereoPreviewEnabled: () -> Boolean,
    private val isDiagnosticPickMode: () -> Boolean,
    private val surfaceProvider: () -> WorldSurfaceView?,
    private val invalidateVirtualNodes: () -> Unit,
    private val performHaptic: (View?, WorldHapticCue) -> Unit,
    private val focusedHudNodeProvider: () -> VirtualWorldNode?,
    private val surfaceSizeProvider: () -> Pair<Int, Int>,
    private val pickAt: (x: Float, y: Float, viewWidth: Int, viewHeight: Int) -> HudPickHit?,
    private val pickHud: (hudRootId: Long, x: Float, y: Float, viewWidth: Int, viewHeight: Int, targetLocalId: Long?) -> HudPickHit?,
    private val onTap: (x: Float, y: Float, viewWidth: Int, viewHeight: Int) -> HudTapOutcome,
    private val activateVirtualPrim: (localId: Long, centerX: Float, centerY: Float, viewWidth: Int, viewHeight: Int) -> Boolean,
    private val beginTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Boolean,
    private val updateTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Unit,
    private val endTouchObject: (localId: Long, faceIndex: Int, position: Vec3, uv: Vec3, st: Vec3, normal: Vec3, binormal: Vec3) -> Unit,
    private val sceneObjectProvider: (Long) -> SimObject? = { null },
    private val linksetRootProvider: (SimObject) -> SimObject? = { null },
    private val mediaImplProvider: (UUID, Int) -> MediaImplState? = { _, _ -> null },
    private val mediaEnabledProvider: () -> Boolean = { true },
    private val focusObjectMedia: (UUID, Int) -> Unit = { _, _ -> },
    private val clearObjectMediaFocus: () -> Unit = {},
    private val onHudMediaPickProvider: () -> ((PickHit) -> Unit)? = { null },
    private val onHudClickActionProvider: () -> ((PickHit, Int) -> Unit)? = { null },
    private val canShowHudProvider: () -> Boolean = { true },
    private val canTouchHudProvider: (childId: UUID?, rootId: UUID?) -> Boolean = { _, _ -> true },
    private val onHudStateMutated: (immediate: Boolean) -> Unit = {},
    private val mediaActorRelationProvider: (SimObject) -> Pair<Boolean, Boolean> = { true to false },
    touchSlopPx: Float = ViewportTapDetector.DEFAULT_TOUCH_SLOP_PX,
) {
    constructor(
        session: ViewerSession,
        multiHudState: MultiHudState,
        isDestroyed: () -> Boolean,
        isStereoPreviewEnabled: () -> Boolean,
        isDiagnosticPickMode: () -> Boolean,
        isHapticsEnabled: () -> Boolean,
        surfaceProvider: () -> WorldSurfaceView?,
        pickAt: (x: Float, y: Float, viewWidth: Int, viewHeight: Int) -> HudPickHit?,
        pickHud: (hudRootId: Long, x: Float, y: Float, viewWidth: Int, viewHeight: Int, targetLocalId: Long?) -> HudPickHit?,
        onTap: (x: Float, y: Float, viewWidth: Int, viewHeight: Int) -> HudTapOutcome,
        activateVirtualPrim: (localId: Long, centerX: Float, centerY: Float, viewWidth: Int, viewHeight: Int) -> Boolean,
        onHudMediaPickProvider: () -> ((PickHit) -> Unit)? = { null },
        onHudClickActionProvider: () -> ((PickHit, Int) -> Unit)? = { null },
        mediaEnabledProvider: () -> Boolean = { true },
        cameraModeProvider: () -> CameraMode = { CameraMode.ORBIT },
        showHudsInMouselookProvider: () -> Boolean = { false },
        onHudStateMutated: (immediate: Boolean) -> Unit = {},
        touchSlopPx: Float = ViewportTapDetector.DEFAULT_TOUCH_SLOP_PX,
    ) : this(
        multiHudState = multiHudState,
        wornHudTracker = SharedWornHudTracker(session.scene, session::knownName),
        isDestroyed = isDestroyed,
        isStereoPreviewEnabled = isStereoPreviewEnabled,
        isDiagnosticPickMode = isDiagnosticPickMode,
        surfaceProvider = surfaceProvider,
        invalidateVirtualNodes = { surfaceProvider()?.invalidateVirtualNodes() },
        performHaptic = { view, effect -> WorldHostBridge.performHaptic(view, effect, isHapticsEnabled()) },
        focusedHudNodeProvider = { surfaceProvider()?.focusedVirtualNode()?.takeIf { it.isHudPrim } },
        surfaceSizeProvider = {
            val sv = surfaceProvider()
            if (sv == null) 0 to 0 else sv.width to sv.height
        },
        pickAt = pickAt,
        pickHud = pickHud,
        onTap = onTap,
        activateVirtualPrim = activateVirtualPrim,
        beginTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
            var started = false
            val _ = runConnectedWorldSessionAction(session) {
                started = session.beginTouchObject(localId, faceIndex, position, uv, st, normal, binormal)
            }
            started
        },
        updateTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
            val _ = runConnectedWorldSessionAction(session) {
                val _ = session.updateTouchObject(localId, faceIndex, position, uv, st, normal, binormal)
            }
        },
        endTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
            val _ = session.endTouchObject(localId, faceIndex, position, uv, st, normal, binormal)
        },
        sceneObjectProvider = { localId -> session.scene.get(localId) },
        linksetRootProvider = session.scene::linksetRoot,
        mediaImplProvider = { fullId, faceIndex -> session.mediaImplFor(fullId, faceIndex) },
        mediaEnabledProvider = mediaEnabledProvider,
        focusObjectMedia = session::focusObjectMedia,
        clearObjectMediaFocus = session::clearObjectMediaFocus,
        onHudMediaPickProvider = onHudMediaPickProvider,
        onHudClickActionProvider = onHudClickActionProvider,
        canShowHudProvider = {
            canShowHuds(
                rlvaCanShowHud = session.rlva.canShowHud(),
                cameraMode = cameraModeProvider(),
                showHudsInMouselook = showHudsInMouselookProvider(),
            )
        },
        canTouchHudProvider = session.rlva::canTouchHud,
        onHudStateMutated = onHudStateMutated,
        mediaActorRelationProvider = { obj ->
            session.mediaActorRelationFor(obj, assumeWornHudOwner = true)
        },
        touchSlopPx = touchSlopPx,
    )

    private sealed interface PendingHudActionKind {
        data class OpenMediaSheet(
            val obj: SimObject,
            val faceIndex: Int,
        ) : PendingHudActionKind

        data class FocusMediaFace(
            val fullId: UUID,
            val faceIndex: Int,
        ) : PendingHudActionKind

        data class RouteClickAction(
            val obj: SimObject,
            val effectiveAction: Int,
        ) : PendingHudActionKind
    }

    private data class PendingHudAction(
        val hit: HudPickHit,
        val downX: Float,
        val downY: Float,
        val kind: PendingHudActionKind,
    )

    @Volatile
    private var touchSlopPx: Float = touchSlopPx.coerceAtLeast(1f)

    @Volatile
    private var lastObservedCanShowHud: Boolean? = null

    @Volatile
    var wornHuds: List<HudOption> = emptyList()
        private set

    @Volatile
    var hudEditLayoutMode: Boolean = false

    @Volatile
    var activeHudGrab: HudPickHit? = null
        private set

    @Volatile
    private var pendingHudAction: PendingHudAction? = null

    internal fun setTouchSlopPx(slopPx: Float) {
        touchSlopPx = slopPx.coerceAtLeast(1f)
    }

    val visibleHudIds: List<Long> get() = multiHudState.visibleHudIds
    val effectiveVisibleHudIds: List<Long>
        get() = if (canShowHudProvider()) multiHudState.visibleHudIds else emptyList()
    val hudStateRevision: Long get() = multiHudState.stateRevision
    val displayedHudId: Long? get() = multiHudState.displayedHudId
    val hudScaleFactor: Float get() = multiHudState.activeTransform().scaleFactor
    val hudOffsetX: Float get() = multiHudState.activeTransform().offsetX
    val hudOffsetY: Float get() = multiHudState.activeTransform().offsetY

    fun canShowHud(): Boolean = canShowHudProvider()

    fun canTouchHudPrim(childLocalId: Long, hudRootLocalId: Long): Boolean {
        if (!canShowHudProvider()) return false
        val rootUuid = sceneObjectProvider(hudRootLocalId)?.fullId
            ?: wornHuds.firstOrNull { it.localId == hudRootLocalId }?.fullId
        val childUuid = if (childLocalId == hudRootLocalId) {
            rootUuid
        } else {
            sceneObjectProvider(childLocalId)?.fullId
        }
        return canTouchHudProvider(childUuid, rootUuid)
    }

    fun canTouchHudRoot(hudRootLocalId: Long): Boolean = canTouchHudPrim(hudRootLocalId, hudRootLocalId)

    /**
     * Reconcile active HUD grab, layout edit mode, and accessibility virtual nodes against
     * current RLVa `@showhud` / `@touchhud` restrictions and mouselook visibility without
     * mutating [multiHudState].
     */
    fun syncHudVisibilityRestrictions(): Boolean {
        val canShow = canShowHudProvider()
        lastObservedCanShowHud = canShow
        var changed = false
        if (!canShow) {
            if (hudEditLayoutMode) {
                hudEditLayoutMode = false
                changed = true
            }
            if (activeHudGrab != null || pendingHudAction != null) {
                cancelActiveHudGrab()
                changed = true
            }
        } else {
            val grab = activeHudGrab
            if (grab != null && !canTouchHudPrim(grab.pick.localId, grab.hudRootId)) {
                cancelActiveHudGrab()
                changed = true
            }
            val pending = pendingHudAction
            if (pending != null && !canTouchHudPrim(pending.hit.pick.localId, pending.hit.hudRootId)) {
                pendingHudAction = null
                changed = true
            }
        }
        invalidateVirtualNodes()
        return changed
    }

    /**
     * Reconcile active HUD grab, layout edit mode, and accessibility virtual nodes only when
     * the effective HUD visibility gate has changed since the previous observation (for example,
     * on entering or exiting [CameraMode.MOUSELOOK]).
     */
    fun syncHudVisibilityIfChanged(): Boolean {
        val current = canShowHudProvider()
        val previous = lastObservedCanShowHud
        if (previous == current) return false
        lastObservedCanShowHud = current
        return syncHudVisibilityRestrictions()
    }

    /**
     * Reconcile active HUD grab, layout edit mode, and accessibility virtual nodes against
     * current RLVa `@showhud` / `@touchhud` restrictions without mutating [multiHudState].
     */
    fun syncRlvaHudRestrictions(): Boolean = syncHudVisibilityRestrictions()

    fun hudTransformFor(id: Long): HudLayoutTransform = multiHudState.transformFor(id)
    fun hudLayoutSnapshots(): Map<Long, HudLayoutTransform> = multiHudState.layoutSnapshots()

    fun selectHud(id: Long?) {
        val beforeDurable = multiHudState.durableStateRevision
        multiHudState.selectHud(id)
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(true)
        }
        if (displayedHudId == null) {
            hudEditLayoutMode = false
            cancelActiveHudGrab()
        }
        invalidateVirtualNodes()
    }

    fun setHudVisible(id: Long, visible: Boolean) {
        if (!canShowHudProvider()) return
        val beforeDurable = multiHudState.durableStateRevision
        val changed = multiHudState.setVisible(id, visible)
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(true)
        }
        if (changed) {
            if (!visible) {
                if (activeHudGrab?.hudRootId == id) cancelActiveHudGrab()
                if (pendingHudAction?.hit?.hudRootId == id) pendingHudAction = null
            }
            if (visibleHudIds.isEmpty()) hudEditLayoutMode = false
            invalidateVirtualNodes()
        }
    }

    fun toggleHudVisibility(id: Long) {
        if (!canShowHudProvider()) return
        val wasVisible = id in visibleHudIds
        setHudVisible(id, !wasVisible)
    }

    fun bringHudToFront(id: Long): Boolean {
        if (!canShowHudProvider()) return false
        val changed = multiHudState.bringToFront(id)
        if (changed) {
            invalidateVirtualNodes()
        }
        return changed
    }

    fun showAllHuds() {
        if (!canShowHudProvider()) return
        val beforeDurable = multiHudState.durableStateRevision
        val changed = multiHudState.showAll(wornHuds.map { it.localId })
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(true)
        }
        if (changed) {
            invalidateVirtualNodes()
        }
    }

    fun hideAllHuds() {
        if (!canShowHudProvider()) return
        val beforeDurable = multiHudState.durableStateRevision
        val changed = multiHudState.hideAll()
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(true)
        }
        if (changed) {
            hudEditLayoutMode = false
            cancelActiveHudGrab()
            invalidateVirtualNodes()
        }
    }

    fun suppressAllHudsTemporarily(): MultiHudState.HudVisibilitySnapshot {
        val snapshot = multiHudState.suppressAllTemporarily()
        if (snapshot.visibleIds.isNotEmpty() || snapshot.activeEditHudId != null) {
            hudEditLayoutMode = false
            cancelActiveHudGrab()
            invalidateVirtualNodes()
        }
        return snapshot
    }

    fun restoreTemporaryHudSuppression(snapshot: MultiHudState.HudVisibilitySnapshot) {
        if (multiHudState.restoreTemporarySuppression(snapshot)) {
            invalidateVirtualNodes()
        }
    }

    fun startEditingHud(id: Long) {
        cancelActiveHudGrab()
        if (!canShowHudProvider()) {
            hudEditLayoutMode = false
            invalidateVirtualNodes()
            return
        }
        val beforeDurable = multiHudState.durableStateRevision
        multiHudState.focusForEdit(id, promoteToFront = true)
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(true)
        }
        hudEditLayoutMode = true
        invalidateVirtualNodes()
    }

    fun adjustHudScale(delta: Float) {
        val beforeDurable = multiHudState.durableStateRevision
        val res = multiHudState.adjustScale(delta)
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(false)
        }
        if (res != null && res.second) {
            performHaptic(surfaceProvider(), WorldHapticCue.SLIDER_STEP)
        }
        invalidateVirtualNodes()
    }

    fun nudgeHudOffset(deltaX: Float, deltaY: Float) {
        val beforeDurable = multiHudState.durableStateRevision
        multiHudState.nudgeOffset(deltaX, deltaY)
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(false)
        }
        invalidateVirtualNodes()
    }

    fun resetHudLayout() {
        val beforeDurable = multiHudState.durableStateRevision
        multiHudState.resetActiveLayout()
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(true)
        }
        performHaptic(surfaceProvider(), WorldHapticCue.CONFIRM)
        invalidateVirtualNodes()
    }

    fun setGlobalHudLayout(
        globalScale: Float,
        paddingH: Float,
        paddingTop: Float,
        paddingBottom: Float,
    ) {
        if (multiHudState.setGlobalLayout(globalScale, paddingH, paddingTop, paddingBottom)) {
            invalidateVirtualNodes()
        }
    }

    fun restoreHudLayout(
        displayedHudId: Long?,
        scaleFactor: Float,
        offsetX: Float,
        offsetY: Float,
        visibleHudIds: List<Long> = listOfNotNull(displayedHudId),
        layouts: Map<Long, HudLayoutTransform> = emptyMap(),
        knownWornHudIds: List<Long> = emptyList(),
    ) {
        multiHudState.restore(
            displayedHudId = displayedHudId,
            scaleFactor = scaleFactor,
            offsetX = offsetX,
            offsetY = offsetY,
            visibleIds = visibleHudIds,
            savedLayouts = layouts,
            knownWornIds = knownWornHudIds,
        )
        if (this.displayedHudId == null) hudEditLayoutMode = false
        val pending = pendingHudAction
        if (pending != null && pending.hit.hudRootId !in visibleHudIds) {
            pendingHudAction = null
        }
        invalidateVirtualNodes()
    }

    fun cancelActiveHudGrab() {
        pendingHudAction = null
        val grab = activeHudGrab ?: return
        activeHudGrab = null
        endTouchObject(
            grab.pick.localId,
            grab.pick.faceIndex,
            grab.position,
            grab.pick.uv,
            grab.pick.st,
            grab.pick.normal,
            grab.pick.binormal,
        )
    }

    fun updateWornHuds(ownLocalId: Long?) {
        val beforeDurable = multiHudState.durableStateRevision
        wornHudTracker.updateMultiHud(
            ownLocalId = ownLocalId,
            multiHudState = multiHudState,
            onWornHudsChanged = { wornHuds = it },
            onVisibilityChanged = ::handleWornHudVisibilityChanged,
        )
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(false)
        }
    }

    fun handleWornHudVisibilityChanged() {
        val activeGrab = activeHudGrab
        if (activeGrab != null && activeGrab.hudRootId !in visibleHudIds) {
            cancelActiveHudGrab()
        }
        val pending = pendingHudAction
        if (pending != null && pending.hit.hudRootId !in visibleHudIds) {
            pendingHudAction = null
        }
        if (visibleHudIds.isEmpty()) hudEditLayoutMode = false
        invalidateVirtualNodes()
    }

    /** Activate the currently accessibility-focused HUD prim or a HUD prim under the viewport center. */
    fun activateFocusedHudPrim(): Boolean {
        if (isDestroyed() || isStereoPreviewEnabled() || !canShowHudProvider()) return false
        if (effectiveVisibleHudIds.isEmpty()) return false
        val (w, h) = surfaceSizeProvider()
        if (w <= 0 || h <= 0) return false
        val focused = focusedHudNodeProvider()
        if (focused != null) {
            val focusedObj = sceneObjectProvider(focused.localId)
            if (focusedObj != null) {
                val rootId = linksetRootProvider(focusedObj)?.localId ?: focusedObj.localId
                if (!canTouchHudPrim(focused.localId, rootId)) return false
            }
            val handled = activateVirtualPrim(focused.localId, focused.centerXPx, focused.centerYPx, w, h)
            if (handled) performHaptic(surfaceProvider(), WorldHapticCue.HUD_TAP)
            return handled
        }
        if (!hudEditLayoutMode) {
            if (!canTouchHudProvider(null, null)) {
                val hit = pickAt(w * 0.5f, h * 0.5f, w, h)
                if (hit != null && !canTouchHudPrim(hit.pick.localId, hit.hudRootId)) return false
            }
            if (onTap(w * 0.5f, h * 0.5f, w, h) == HudTapOutcome.HANDLED) {
                performHaptic(surfaceProvider(), WorldHapticCue.HUD_TAP)
                return true
            }
        }
        return false
    }

    /** Hit-test visible worn HUDs at screen coordinates ([x], [y]), or return null when none hit. */
    fun pickVisibleHudAt(
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
    ): HudPickHit? {
        if (isDestroyed() || isStereoPreviewEnabled() || !canShowHudProvider() || effectiveVisibleHudIds.isEmpty() || viewWidth <= 0 || viewHeight <= 0) {
            return null
        }
        return pickAt(x, y, viewWidth, viewHeight)
    }

    /**
     * Attempt to handle a viewport tap on visible HUDs.
     *
     * Returns:
     * - `true` if a HUD prim handled the tap,
     * - `false` if Adjust HUD mode, an RLVa `@touchhud` lock, or a `CONSUME_NO_OP` HUD prim
     *   absorbed the tap without world fallthrough,
     * - `null` if no HUD consumed the tap and the caller should fall through to 3D world picking.
     */
    fun dispatchHudTap(
        hostView: View?,
        tapX: Float,
        tapY: Float,
        viewWidth: Int,
        viewHeight: Int,
        isDiagnosticPick: Boolean,
    ): Boolean? {
        if (!isDiagnosticPick && !isStereoPreviewEnabled() && canShowHudProvider() && effectiveVisibleHudIds.isNotEmpty()) {
            if (hudEditLayoutMode) return false
            val needsPrePick = !canTouchHudProvider(null, null) || effectiveVisibleHudIds.size > 1
            val hit = if (needsPrePick && viewWidth > 0 && viewHeight > 0) {
                pickAt(tapX, tapY, viewWidth, viewHeight)
            } else {
                null
            }
            if (hit != null && !canTouchHudPrim(hit.pick.localId, hit.hudRootId)) return false
            when (onTap(tapX, tapY, viewWidth, viewHeight)) {
                HudTapOutcome.HANDLED -> {
                    if (hit != null) {
                        val _ = bringHudToFront(hit.hudRootId)
                    }
                    performHaptic(hostView, WorldHapticCue.HUD_TAP)
                    return true
                }

                HudTapOutcome.CONSUMED_NO_OP -> return false

                HudTapOutcome.MISS -> Unit
            }
        }
        return null
    }

    fun dispatchHudTap(
        hostView: View,
        tapX: Float,
        tapY: Float,
        isDiagnosticPick: Boolean,
    ): Boolean? = dispatchHudTap(hostView, tapX, tapY, hostView.width, hostView.height, isDiagnosticPick)

    // ---- ViewportTouchController HUD callbacks -------------------------------------------------

    fun hitsVisibleHud(x: Float, y: Float, viewWidth: Int, viewHeight: Int): Boolean {
        if (!canShowHudProvider() || isStereoPreviewEnabled() || effectiveVisibleHudIds.isEmpty() || viewWidth <= 0 || viewHeight <= 0) {
            return false
        }
        val hit = pickAt(x, y, viewWidth, viewHeight) ?: return false
        return canTouchHudPrim(hit.pick.localId, hit.hudRootId)
    }

    /**
     * Returns `true` when the precision HUD magnifier loupe may start at ([x], [y]), enforcing
     * RLVa `canShowHudProvider` and `canTouchHudPrim` guards and suppressing loupe while HUD
     * layout edit mode or diagnostic pick mode is active.
     */
    fun canStartHudLoupeAt(view: View, x: Float, y: Float): Boolean = canStartHudLoupeAt(view.width, view.height, x, y)

    fun canStartHudLoupeAt(viewWidth: Int, viewHeight: Int, x: Float, y: Float): Boolean {
        if (isHudEditActive() || isDiagnosticPickMode()) return false
        return hitsVisibleHud(x, y, viewWidth, viewHeight)
    }

    /**
     * Commits a precision loupe tap at ([x], [y]) while enforcing `canShowHudProvider` and
     * `canTouchHudPrim`. Returns the committed [HudPickHit] (for optional macro recording) or
     * `null` if blocked by RLVa or no HUD prim was hit.
     */
    fun commitHudLoupeTap(
        view: View?,
        viewWidth: Int,
        viewHeight: Int,
        x: Float,
        y: Float,
    ): HudPickHit? {
        if (isHudEditActive() || !canShowHudProvider() || isDiagnosticPickMode() || isStereoPreviewEnabled() || effectiveVisibleHudIds.isEmpty() || viewWidth <= 0 || viewHeight <= 0) {
            return null
        }
        val hit = pickAt(x, y, viewWidth, viewHeight) ?: return null
        if (!canTouchHudPrim(hit.pick.localId, hit.hudRootId)) {
            return null
        }
        val handled = onHudGrabDown(view, viewWidth, viewHeight, x, y)
        if (!handled) return null
        if (activeHudGrab != null || pendingHudAction != null) {
            onHudGrabUp(view, viewWidth, viewHeight, x, y)
        }
        return hit
    }

    /**
     * Resolves and replays a saved [HudTapMacro] against [scene] while enforcing RLVa
     * `canShowHudProvider` and `canTouchHudProvider` guards, dispatching standard Second Life
     * `beginTouchObject` / `endTouchObject` surface coordinates.
     */
    fun executeHudTapMacro(
        macro: HudTapMacro,
        ownLocalId: Long,
        scene: SceneStore,
        knownName: (UUID) -> String?,
        view: View? = surfaceProvider(),
    ): HudTapMacroResolution {
        val resolution = HudTapMacroResolver.resolve(
            macro = macro,
            scene = scene,
            ownLocalId = ownLocalId,
            knownName = knownName,
            canShowHud = canShowHudProvider,
            canTouchHud = canTouchHudProvider,
        )
        if (resolution !is HudTapMacroResolution.Resolved) {
            return resolution
        }
        val started = try {
            beginTouchObject(
                resolution.targetLocalId,
                resolution.faceIndex,
                resolution.hitPosition,
                resolution.uv,
                resolution.st,
                resolution.normal,
                resolution.binormal,
            )
        } catch (_: IllegalStateException) {
            false
        }
        if (!started) {
            return HudTapMacroResolution.ChildPrimNotFound(macro.label)
        }
        endTouchObject(
            resolution.targetLocalId,
            resolution.faceIndex,
            resolution.hitPosition,
            resolution.uv,
            resolution.st,
            resolution.normal,
            resolution.binormal,
        )
        performHaptic(view, WorldHapticCue.HUD_TAP)
        return resolution
    }

    fun isHudEditActive(): Boolean = canShowHudProvider() && displayedHudId != null && hudEditLayoutMode

    fun onHudPinch(ratio: Float) {
        val beforeState = multiHudState.stateRevision
        val beforeDurable = multiHudState.durableStateRevision
        multiHudState.multiplyScale(ratio)
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(false)
        }
        if (multiHudState.stateRevision != beforeState) {
            invalidateVirtualNodes()
        }
    }

    fun onHudPan(panDx: Float, panDy: Float, viewHeight: Int) {
        val unit = viewHeight.coerceAtLeast(1) / 2f
        val beforeState = multiHudState.stateRevision
        val beforeDurable = multiHudState.durableStateRevision
        multiHudState.nudgeOffset(-panDx / unit, -panDy / unit)
        if (multiHudState.durableStateRevision != beforeDurable) {
            onHudStateMutated(false)
        }
        if (multiHudState.stateRevision != beforeState) {
            invalidateVirtualNodes()
        }
    }

    fun onHudGrabDown(view: View, x: Float, y: Float): Boolean = onHudGrabDown(view, view.width, view.height, x, y)

    fun onHudGrabDown(view: View?, viewWidth: Int, viewHeight: Int, x: Float, y: Float): Boolean {
        val hudEditActive = isHudEditActive()
        if (!hudEditActive && canShowHudProvider() && !isDiagnosticPickMode() && !isStereoPreviewEnabled() && effectiveVisibleHudIds.isNotEmpty() && viewWidth > 0 && viewHeight > 0) {
            val hit = pickAt(x, y, viewWidth, viewHeight)
            if (hit != null && !canTouchHudPrim(hit.pick.localId, hit.hudRootId)) {
                cancelActiveHudGrab()
                return false
            }
            if (hit != null) {
                val liveObj = sceneObjectProvider(hit.pick.localId)
                if (liveObj != null) {
                    val onMediaPick = onHudMediaPickProvider()
                    if (onMediaPick != null) {
                        val mediaEnabled = mediaEnabledProvider()
                        val mediaImpl = liveObj.fullId?.let { mediaImplProvider(it, hit.pick.faceIndex) }
                        val (isOwner, isGroupMember) = mediaActorRelationProvider(liveObj)
                        when (
                            val decision = WorldSharedMediaTapEvaluator.evaluateMediaTap(
                                obj = liveObj,
                                pickedFaceIndex = hit.pick.faceIndex,
                                mediaImpl = mediaImpl,
                                mediaEnabled = mediaEnabled,
                                isOwner = isOwner,
                                isGroupMember = isGroupMember,
                            )
                        ) {
                            is WorldSharedMediaTapEvaluator.TapDecision.OpenSheet -> {
                                cancelActiveHudGrab()
                                pendingHudAction = PendingHudAction(
                                    hit = hit,
                                    downX = x,
                                    downY = y,
                                    kind = PendingHudActionKind.OpenMediaSheet(
                                        obj = liveObj,
                                        faceIndex = decision.face.faceIndex,
                                    ),
                                )
                                return true
                            }

                            is WorldSharedMediaTapEvaluator.TapDecision.FocusFace -> {
                                val fullId = liveObj.fullId
                                if (fullId != null) {
                                    cancelActiveHudGrab()
                                    pendingHudAction = PendingHudAction(
                                        hit = hit,
                                        downX = x,
                                        downY = y,
                                        kind = PendingHudActionKind.FocusMediaFace(
                                            fullId = fullId,
                                            faceIndex = decision.faceIndex,
                                        ),
                                    )
                                    return true
                                }
                            }

                            WorldSharedMediaTapEvaluator.TapDecision.Fallthrough -> Unit
                        }
                    }
                    val fallbackRoot = if (hit.hudRootId != liveObj.localId) {
                        sceneObjectProvider(hit.hudRootId)
                    } else {
                        null
                    }
                    val effectiveAction = resolveEffectiveHudClickAction(
                        obj = liveObj,
                        linksetRootProvider = linksetRootProvider,
                        fallbackRoot = fallbackRoot,
                    )
                    when (classifyHudClickAction(effectiveAction)) {
                        HudClickActionDisposition.CONSUME_NO_OP -> {
                            clearObjectMediaFocus()
                            cancelActiveHudGrab()
                            return true
                        }

                        HudClickActionDisposition.PASS_THROUGH -> {
                            clearObjectMediaFocus()
                            cancelActiveHudGrab()
                            return false
                        }

                        HudClickActionDisposition.ROUTE_CALLBACK -> {
                            cancelActiveHudGrab()
                            if (onHudClickActionProvider() == null) {
                                clearObjectMediaFocus()
                                return false
                            }
                            pendingHudAction = PendingHudAction(
                                hit = hit,
                                downX = x,
                                downY = y,
                                kind = PendingHudActionKind.RouteClickAction(
                                    obj = liveObj,
                                    effectiveAction = effectiveAction,
                                ),
                            )
                            return true
                        }

                        HudClickActionDisposition.TOUCH -> {
                            clearObjectMediaFocus()
                        }
                    }
                }
            }
            pendingHudAction = null
            val started = if (hit != null) {
                try {
                    beginTouchObject(
                        hit.pick.localId,
                        hit.pick.faceIndex,
                        hit.position,
                        hit.pick.uv,
                        hit.pick.st,
                        hit.pick.normal,
                        hit.pick.binormal,
                    )
                } catch (_: IllegalStateException) {
                    false
                }
            } else {
                false
            }
            if (hit != null && started) {
                val _ = bringHudToFront(hit.hudRootId)
                activeHudGrab = hit
                performHaptic(view, WorldHapticCue.HUD_TAP)
                return true
            } else {
                activeHudGrab = null
                return false
            }
        } else {
            cancelActiveHudGrab()
            return false
        }
    }

    fun onHudGrabMove(view: View, x: Float, y: Float) {
        onHudGrabMove(view.width, view.height, x, y)
    }

    fun onHudGrabMove(viewWidth: Int, viewHeight: Int, x: Float, y: Float) {
        val pending = pendingHudAction
        if (pending != null) {
            if (
                isDestroyed() ||
                isHudEditActive() ||
                !canShowHudProvider() ||
                isDiagnosticPickMode() ||
                isStereoPreviewEnabled() ||
                pending.hit.hudRootId !in effectiveVisibleHudIds ||
                !canTouchHudPrim(pending.hit.pick.localId, pending.hit.hudRootId) ||
                exceedsTouchSlop(pending.downX, pending.downY, x, y)
            ) {
                pendingHudAction = null
            }
            return
        }
        val grab = activeHudGrab ?: return
        if (!canShowHudProvider() || !canTouchHudPrim(grab.pick.localId, grab.hudRootId)) {
            cancelActiveHudGrab()
            return
        }
        val repick = if (viewWidth > 0 && viewHeight > 0) {
            pickHud(grab.hudRootId, x, y, viewWidth, viewHeight, grab.pick.localId)
                ?.takeIf { it.pick.localId == grab.pick.localId }
        } else {
            null
        }
        val nextPos = repick?.position ?: run {
            val transform = hudTransformFor(grab.hudRootId)
            HudLayout.touchPosition(
                point = grab.point,
                touchX = x,
                touchY = y,
                viewportWidth = viewWidth.coerceAtLeast(1).toFloat(),
                viewportHeight = viewHeight.coerceAtLeast(1).toFloat(),
                userScale = transform.scaleFactor,
                offsetH = transform.offsetX,
                offsetV = transform.offsetY,
                paddingH = transform.paddingH,
                paddingTop = transform.paddingTop,
                paddingBottom = transform.paddingBottom,
            )
        }
        val nextFace = repick?.pick?.faceIndex ?: TOUCH_INVALID_FACE
        val nextUv = repick?.pick?.uv ?: TOUCH_INVALID_TEXCOORD
        val nextSt = repick?.pick?.st ?: TOUCH_INVALID_TEXCOORD
        val nextNormal = repick?.pick?.normal ?: Vec3.ZERO
        val nextBinormal = repick?.pick?.binormal ?: Vec3.ZERO
        activeHudGrab = repick ?: grab.copy(
            pick = grab.pick.copy(
                faceIndex = TOUCH_INVALID_FACE,
                position = nextPos,
                uv = TOUCH_INVALID_TEXCOORD,
                st = TOUCH_INVALID_TEXCOORD,
                normal = Vec3.ZERO,
                binormal = Vec3.ZERO,
            ),
            position = nextPos,
        )
        updateTouchObject(grab.pick.localId, nextFace, nextPos, nextUv, nextSt, nextNormal, nextBinormal)
    }

    fun onHudGrabUp(view: View, x: Float, y: Float) {
        onHudGrabUp(view, view.width, view.height, x, y)
    }

    fun onHudGrabUp(viewWidth: Int, viewHeight: Int, x: Float, y: Float) {
        onHudGrabUp(null, viewWidth, viewHeight, x, y)
    }

    fun onHudGrabUp(view: View?, viewWidth: Int, viewHeight: Int, x: Float, y: Float) {
        val pending = pendingHudAction
        if (pending != null) {
            pendingHudAction = null
            dispatchPendingHudActionOnUp(view, viewWidth, viewHeight, x, y, pending)
            return
        }
        val grab = activeHudGrab ?: return
        activeHudGrab = null
        val repick = if (viewWidth > 0 && viewHeight > 0) {
            pickHud(grab.hudRootId, x, y, viewWidth, viewHeight, grab.pick.localId)
                ?.takeIf { it.pick.localId == grab.pick.localId }
        } else {
            null
        }
        val endPos = repick?.position ?: run {
            val transform = hudTransformFor(grab.hudRootId)
            HudLayout.touchPosition(
                point = grab.point,
                touchX = x,
                touchY = y,
                viewportWidth = viewWidth.coerceAtLeast(1).toFloat(),
                viewportHeight = viewHeight.coerceAtLeast(1).toFloat(),
                userScale = transform.scaleFactor,
                offsetH = transform.offsetX,
                offsetV = transform.offsetY,
                paddingH = transform.paddingH,
                paddingTop = transform.paddingTop,
                paddingBottom = transform.paddingBottom,
            )
        }
        val endFace = repick?.pick?.faceIndex ?: TOUCH_INVALID_FACE
        val endUv = repick?.pick?.uv ?: TOUCH_INVALID_TEXCOORD
        val endSt = repick?.pick?.st ?: TOUCH_INVALID_TEXCOORD
        val endNormal = repick?.pick?.normal ?: Vec3.ZERO
        val endBinormal = repick?.pick?.binormal ?: Vec3.ZERO
        endTouchObject(grab.pick.localId, endFace, endPos, endUv, endSt, endNormal, endBinormal)
    }

    fun onHudGrabCancel() {
        cancelActiveHudGrab()
    }

    private fun exceedsTouchSlop(downX: Float, downY: Float, x: Float, y: Float): Boolean {
        val dx = x - downX
        val dy = y - downY
        val limitSq = touchSlopPx * touchSlopPx
        return !(dx * dx + dy * dy <= limitSq)
    }

    private fun dispatchPendingHudActionOnUp(
        view: View?,
        viewWidth: Int,
        viewHeight: Int,
        x: Float,
        y: Float,
        pending: PendingHudAction,
    ) {
        if (
            isDestroyed() ||
            isHudEditActive() ||
            !canShowHudProvider() ||
            isDiagnosticPickMode() ||
            isStereoPreviewEnabled() ||
            effectiveVisibleHudIds.isEmpty() ||
            viewWidth <= 0 ||
            viewHeight <= 0
        ) {
            return
        }
        if (pending.hit.hudRootId !in effectiveVisibleHudIds) return
        if (exceedsTouchSlop(pending.downX, pending.downY, x, y)) return
        if (!canTouchHudPrim(pending.hit.pick.localId, pending.hit.hudRootId)) return
        val releaseHit = pickAt(x, y, viewWidth, viewHeight) ?: return
        if (releaseHit.hudRootId != pending.hit.hudRootId || releaseHit.pick.localId != pending.hit.pick.localId) {
            return
        }
        when (val kind = pending.kind) {
            is PendingHudActionKind.OpenMediaSheet -> {
                if (!mediaEnabledProvider()) return
                val onMediaPick = onHudMediaPickProvider() ?: return
                val _ = bringHudToFront(pending.hit.hudRootId)
                performHaptic(view, WorldHapticCue.HUD_TAP)
                onMediaPick(
                    buildHudMediaPickHit(
                        obj = kind.obj,
                        faceIndex = kind.faceIndex,
                        position = releaseHit.position,
                        localPos = releaseHit.pick.position,
                        uv = releaseHit.pick.uv,
                        st = releaseHit.pick.st,
                        normal = releaseHit.pick.normal,
                        binormal = releaseHit.pick.binormal,
                    ),
                )
            }

            is PendingHudActionKind.FocusMediaFace -> {
                if (!mediaEnabledProvider()) return
                val _ = bringHudToFront(pending.hit.hudRootId)
                focusObjectMedia(kind.fullId, kind.faceIndex)
                performHaptic(view, WorldHapticCue.HUD_TAP)
            }

            is PendingHudActionKind.RouteClickAction -> {
                val onClickAction = onHudClickActionProvider() ?: return
                clearObjectMediaFocus()
                val _ = bringHudToFront(pending.hit.hudRootId)
                performHaptic(view, WorldHapticCue.HUD_TAP)
                onClickAction(
                    buildHudMediaPickHit(
                        obj = kind.obj,
                        faceIndex = releaseHit.pick.faceIndex,
                        position = releaseHit.position,
                        localPos = releaseHit.pick.position,
                        uv = releaseHit.pick.uv,
                        st = releaseHit.pick.st,
                        normal = releaseHit.pick.normal,
                        binormal = releaseHit.pick.binormal,
                    ),
                    kind.effectiveAction,
                )
            }
        }
    }

    companion object {
        /** LSL `TOUCH_INVALID_FACE` sentinel emitted when a HUD drag leaves the grabbed prim. */
        const val TOUCH_INVALID_FACE: Int = -1

        /** LSL `TOUCH_INVALID_TEXCOORD` sentinel emitted for UV/ST when a HUD drag leaves the grabbed prim. */
        val TOUCH_INVALID_TEXCOORD: Vec3 = Vec3(-1f, -1f, 0f)

        /**
         * Unified HUD visibility gate shared across rendering, picking, touch interception,
         * and accessibility projection. RLVa `@showhud=n` always takes precedence over
         * [showHudsInMouselook].
         */
        fun canShowHuds(
            rlvaCanShowHud: Boolean,
            cameraMode: CameraMode,
            showHudsInMouselook: Boolean,
        ): Boolean = rlvaCanShowHud && (cameraMode != CameraMode.MOUSELOOK || showHudsInMouselook)
    }
}
