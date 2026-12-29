package app.linkpoint.viewer

import android.os.Handler
import android.os.Looper

/**
 * Deduplicatable snapshot of the state needed to build `PictureInPictureParams`.
 */
internal data class PipParamsSnapshot(
    val autoEnter: Boolean,
    val voiceMuted: Boolean,
    val geometry: PictureInPicturePolicy.PipGeometrySpec,
)

/**
 * Coordinates live 3D viewport bounds, PiP eligibility/mute state, post-layout main-looper
 * coalescing, and snapshot deduplication before invoking `Activity.setPictureInPictureParams`.
 */
internal class PictureInPictureGeometryCoordinator(
    private val isPipSupported: () -> Boolean,
    private val postToMainLooper: (Runnable) -> Unit,
    private val removeFromMainLooper: (Runnable) -> Unit,
    private val applyParams: (PipParamsSnapshot) -> Boolean,
) {
    private var autoEnter: Boolean = false
    private var voiceMuted: Boolean = false
    private var viewportBounds: PictureInPicturePolicy.PipViewportBounds? = null
    private var lastAppliedSnapshot: PipParamsSnapshot? = null
    private var pendingRefresh: Boolean = false
    private var destroyed: Boolean = false

    private val flushRunnable = Runnable {
        pendingRefresh = false
        if (destroyed || !isPipSupported()) return@Runnable
        val snapshot = currentSnapshot()
        if (snapshot == lastAppliedSnapshot) return@Runnable
        if (applyParams(snapshot)) {
            lastAppliedSnapshot = snapshot
        }
    }

    fun updateEligibilityState(
        autoEnter: Boolean,
        voiceMuted: Boolean,
    ) {
        if (destroyed) return
        val changed = this.autoEnter != autoEnter || this.voiceMuted != voiceMuted
        this.autoEnter = autoEnter
        this.voiceMuted = voiceMuted
        if (changed || lastAppliedSnapshot == null) {
            schedulePostLayoutRefresh()
        }
    }

    fun onViewportBoundsChanged(bounds: PictureInPicturePolicy.PipViewportBounds?) {
        if (destroyed) return
        val normalized = bounds?.takeIf { PictureInPicturePolicy.isValidViewportBounds(it) }
        if (viewportBounds == normalized && lastAppliedSnapshot != null) return
        viewportBounds = normalized
        schedulePostLayoutRefresh()
    }

    fun schedulePostLayoutRefresh() {
        if (destroyed || !isPipSupported()) return
        if (pendingRefresh) return
        pendingRefresh = true
        postToMainLooper(flushRunnable)
    }

    fun currentGeometry(): PictureInPicturePolicy.PipGeometrySpec = PictureInPicturePolicy.resolveGeometry(viewportBounds)

    fun currentSnapshot(): PipParamsSnapshot = PipParamsSnapshot(
        autoEnter = autoEnter,
        voiceMuted = voiceMuted,
        geometry = currentGeometry(),
    )

    fun destroy() {
        destroyed = true
        if (pendingRefresh) {
            pendingRefresh = false
            removeFromMainLooper(flushRunnable)
        }
    }

    companion object {
        fun forMainLooper(
            isPipSupported: () -> Boolean,
            applyParams: (PipParamsSnapshot) -> Boolean,
            mainHandler: Handler = Handler(Looper.getMainLooper()),
        ): PictureInPictureGeometryCoordinator = PictureInPictureGeometryCoordinator(
            isPipSupported = isPipSupported,
            postToMainLooper = { runnable ->
                val _ = mainHandler.post(runnable)
            },
            removeFromMainLooper = mainHandler::removeCallbacks,
            applyParams = applyParams,
        )
    }
}
