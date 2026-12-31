package app.linkpoint.viewer.world

import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.shared.WorldFrameTrace
import com.google.android.filament.Camera
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import java.util.EnumMap

/**
 * Distinct secondary Filament [View] roles used by multi-pass rendering modes so each pass
 * maintains independent TAA and SSR temporal history buffers without mutating the primary [View].
 */
internal enum class SecondaryViewRole {
    /** Right-eye pass during stereoscopic side-by-side preview (primary View renders left eye). */
    STEREO_RIGHT_EYE,

    /** Before-look left half during Phototools live split-wipe (primary View renders right half). */
    SPLIT_WIPE_LEFT,

    /** External display mirroring pass sized to the external presentation surface. */
    EXTERNAL_MIRROR,

    /** Viewport video recording / instant-replay pass sized to the encoder surface. */
    VIDEO_RECORDING,
}

/**
 * Lazy, lifecycle-managed allocator for secondary Filament [View] instances.
 *
 * Mono single-display sessions allocate zero secondary views. Each role's [View] is allocated on
 * first [acquire], synchronized with the primary [View] via [configureView], released when its
 * multi-pass mode deactivates, and torn down during [WorldRenderer] destruction while honoring
 * [isTeardownAbandoned] so stalled Filament shutdowns cannot wedge the main thread.
 */
internal class SecondaryFilamentViewPool<V : Any>(
    private val createView: (SecondaryViewRole) -> V,
    private val configureView: (SecondaryViewRole, V) -> Unit,
    private val destroyView: (V) -> Unit,
    private val isTeardownAbandoned: () -> Boolean = { false },
) {
    private val views = EnumMap<SecondaryViewRole, V>(SecondaryViewRole::class.java)

    val activeCount: Int
        get() = views.size

    fun isAllocated(role: SecondaryViewRole): Boolean = views.containsKey(role)

    fun getOrNull(role: SecondaryViewRole): V? = views[role]

    fun acquire(role: SecondaryViewRole): V {
        val existing = views[role]
        if (existing != null) return existing
        val created = createView(role)
        views[role] = created
        configureView(role, created)
        return created
    }

    fun forEachActive(action: (SecondaryViewRole, V) -> Unit) {
        if (views.isEmpty()) return
        for ((role, view) in views) {
            action(role, view)
        }
    }

    fun release(role: SecondaryViewRole) {
        val existing = views.remove(role) ?: return
        if (!isTeardownAbandoned()) {
            destroyView(existing)
        }
    }

    fun releaseAll() {
        if (views.isEmpty()) return
        val snapshot = ArrayList<V>(views.values)
        views.clear()
        if (!isTeardownAbandoned()) {
            for (view in snapshot) {
                destroyView(view)
            }
        }
    }

    fun abandonAll() {
        views.clear()
    }
}

/**
 * Updates [View.viewport] only when the target rectangle differs from the current viewport,
 * avoiding redundant native calls on steady-state frames.
 */
internal fun View.setViewportIfChanged(
    left: Int,
    bottom: Int,
    width: Int,
    height: Int,
) {
    val current = viewport
    if (
        current.left != left ||
        current.bottom != bottom ||
        current.width != width ||
        current.height != height
    ) {
        viewport = Viewport(left, bottom, width, height)
    }
}

internal fun WorldRenderer.syncSecondaryOverlayLayerEnabled(enabled: Boolean) {
    secondaryViews.forEachActive { role, secondaryView ->
        secondaryView.setLayerEnabled(
            WaterRenderLayers.SCREEN_OVERLAY_LAYER,
            role != SecondaryViewRole.STEREO_RIGHT_EYE && enabled,
        )
    }
}

internal fun WorldRenderer.onSplitWipeTemporalSuspendChanged() {
    qualityPostDirty = true
    environmentDelegate.syncQualityPostOptions()
}

internal fun WorldRenderer.releaseSplitWipeForNonMonoPass() {
    lookCompareDelegate.onSplitWipeInactive(
        view = null,
        activeWidth = viewportWidth,
        activeHeight = viewportHeight,
        releaseSplitLeftView = { secondaryViews.release(SecondaryViewRole.SPLIT_WIPE_LEFT) },
        onSplitWipeTemporalSuspendChanged = { onSplitWipeTemporalSuspendChanged() },
    )
}

/**
 * Pure-JVM helper for the secondary external-display mirror pass so ARCore projection adaptation,
 * aspect-matched camera quad UV updates, and `finally`-block primary state restoration are
 * directly unit-testable without native Filament bindings.
 */
internal inline fun executeSecondaryExternalMirrorWithProjection(
    extWidth: Int,
    extHeight: Int,
    displayWidth: Int,
    displayHeight: Int,
    displayAspect: Double,
    fovDegrees: Double,
    near: Double,
    far: Double,
    arCoreSessionActive: Boolean,
    customProjectionMatrix: DoubleArray?,
    setExternalViewport: (width: Int, height: Int) -> Unit,
    setVerticalProjection: (fovDegrees: Double, aspect: Double, near: Double, far: Double) -> Unit,
    setCustomProjection: (matrix: DoubleArray, near: Double, far: Double) -> Unit,
    applyExternalAspectUvs: (displayAspect: Double, targetAspect: Double) -> Boolean,
    restoreDisplayAspectUvs: () -> Unit,
    restoreHudViewport: (width: Int, height: Int) -> Unit,
    executeMirrorPass: () -> Long,
): Long {
    if (extWidth <= 0 || extHeight <= 0) return 0L
    val extAspect = extWidth.toDouble() / extHeight.coerceAtLeast(1)
    val activeCustomProjection = if (arCoreSessionActive) {
        customProjectionMatrix?.takeIf { it.size >= 16 }
    } else {
        null
    }
    var externalUvsApplied = false
    return try {
        setExternalViewport(extWidth, extHeight)
        if (activeCustomProjection != null) {
            val adaptedProjection = ArCoreCoordinateBridge.adaptProjectionForAspect(
                arProjection = activeCustomProjection,
                displayAspect = displayAspect,
                targetAspect = extAspect,
            )
            setCustomProjection(adaptedProjection, near, far)
            externalUvsApplied = applyExternalAspectUvs(displayAspect, extAspect)
        } else {
            setVerticalProjection(fovDegrees, extAspect, near, far)
        }
        executeMirrorPass()
    } finally {
        if (displayWidth > 0 && displayHeight > 0) {
            if (activeCustomProjection != null) {
                setCustomProjection(activeCustomProjection, near, far)
            } else {
                setVerticalProjection(fovDegrees, displayAspect, near, far)
            }
            restoreHudViewport(displayWidth, displayHeight)
        } else if (activeCustomProjection != null) {
            setCustomProjection(activeCustomProjection, near, far)
        }
        if (externalUvsApplied) {
            restoreDisplayAspectUvs()
        }
    }
}

/**
 * Secondary render pass to [extSc] when mirroring alongside the primary window, rendering through
 * a dedicated [SecondaryViewRole.EXTERNAL_MIRROR] [View] so the primary [View] viewport and
 * temporal history remain untouched.
 */
internal fun WorldRenderer.renderSecondaryExternalFrameWithDedicatedView(
    extSc: SwapChain,
    frameTimeNanos: Long,
): Long {
    val extW = externalViewportWidth
    val extH = externalViewportHeight
    if (extW <= 0 || extH <= 0) return 0L
    val externalView = secondaryViews.acquire(SecondaryViewRole.EXTERNAL_MIRROR)
    return executeSecondaryExternalMirrorWithProjection(
        extWidth = extW,
        extHeight = extH,
        displayWidth = viewportWidth,
        displayHeight = viewportHeight,
        displayAspect = aspect,
        fovDegrees = fovDegrees.toDouble(),
        near = WorldRenderer.CAMERA_NEAR.toDouble(),
        far = WorldRenderer.CAMERA_FAR.toDouble(),
        arCoreSessionActive = arCoreSessionActive,
        customProjectionMatrix = arCoreCustomProjection,
        setExternalViewport = { width, height ->
            externalView.setViewportIfChanged(0, 0, width, height)
        },
        setVerticalProjection = { fov, projAspect, near, far ->
            camera.setProjection(fov, projAspect, near, far, Camera.Fov.VERTICAL)
        },
        setCustomProjection = { matrix, near, far ->
            camera.setCustomProjection(matrix, near, far)
        },
        applyExternalAspectUvs = { dispAspect, targetAspect ->
            arCoreSceneLayer?.applyVideoRecordingAspectUvs(
                displayAspect = dispAspect,
                videoAspect = targetAspect,
            ) ?: false
        },
        restoreDisplayAspectUvs = {
            arCoreSceneLayer?.restoreDisplayAspectUvs()
        },
        restoreHudViewport = { width, height ->
            hudRenderer.setViewport(width, height)
        },
        executeMirrorPass = {
            executeSecondaryExternalMirrorPass(
                mirrorPacer = externalDisplayMirrorPacer,
                beginFrame = { renderer.beginFrame(extSc, frameTimeNanos) },
                renderPass = {
                    renderSecondaryExternalFramePasses(
                        arCoreSessionActive = arCoreSessionActive,
                        renderArCoreBackground = {
                            arCoreSceneLayer?.renderCameraBackground(renderer, extW, extH)
                        },
                        renderMainView = {
                            renderer.render(externalView)
                        },
                        shouldRenderHuds = showWornHudsOnExternalDisplay && !pictureInPictureMode && canShowHuds(),
                        renderHuds = {
                            hudRenderer.setViewport(extW, extH)
                            hudRenderer.render(renderer)
                        },
                    )
                },
                endFrame = {
                    WorldFrameTrace.swapAndSubmit {
                        renderer.endFrame()
                    }
                },
            )
        },
    )
}
