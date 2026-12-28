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
    val extAspect = extW.toDouble() / extH.coerceAtLeast(1)
    val externalView = secondaryViews.acquire(SecondaryViewRole.EXTERNAL_MIRROR)
    return try {
        externalView.setViewportIfChanged(0, 0, extW, extH)
        camera.setProjection(
            fovDegrees.toDouble(),
            extAspect,
            WorldRenderer.CAMERA_NEAR.toDouble(),
            WorldRenderer.CAMERA_FAR.toDouble(),
            Camera.Fov.VERTICAL,
        )
        executeSecondaryExternalMirrorPass(
            beginFrameBackoff = beginFrameBackoff,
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
            onConsecutiveSkipsUpdated = { skips ->
                consecutiveSkippedBeginFrames = skips
            },
        )
    } finally {
        if (viewportWidth > 0 && viewportHeight > 0) {
            camera.setProjection(
                fovDegrees.toDouble(),
                aspect,
                WorldRenderer.CAMERA_NEAR.toDouble(),
                WorldRenderer.CAMERA_FAR.toDouble(),
                Camera.Fov.VERTICAL,
            )
            hudRenderer.setViewport(viewportWidth, viewportHeight)
        }
    }
}
