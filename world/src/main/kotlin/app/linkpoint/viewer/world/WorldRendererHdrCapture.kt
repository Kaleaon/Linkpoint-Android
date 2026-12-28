package app.linkpoint.viewer.world

import com.google.android.filament.Engine
import com.google.android.filament.RenderTarget
import com.google.android.filament.Texture
import com.google.android.filament.View
import java.util.concurrent.atomic.AtomicBoolean

internal class HdrCaptureGpuResources(
    val colorTexture: Texture,
    val depthTexture: Texture,
    val renderTarget: RenderTarget,
    val hdrView: View,
) : HdrCaptureResourceHandle {
    private val releaseGuard = HdrCaptureReleaseGuard()

    override val isReleased: Boolean
        get() = releaseGuard.isReleased

    override fun markAbandoned() {
        releaseGuard.markAbandoned()
    }

    fun release(engine: Engine, textureDestroyer: FilamentTextureDestroyer) {
        val _ = releaseGuard.releaseOnce {
            val _ = runCatching { engine.destroyView(hdrView) }
            val _ = runCatching { engine.destroyRenderTarget(renderTarget) }
            textureDestroyer.enqueue(colorTexture)
            textureDestroyer.enqueue(depthTexture)
        }
    }
}

internal class PendingHdrCaptureRequest(
    val maxEdgePx: Int,
    private val onComplete: (HdrLinearFrame?) -> Unit,
) {
    val cancelled = AtomicBoolean(false)
    private val completed = AtomicBoolean(false)

    fun finish(frame: HdrLinearFrame?) {
        if (completed.compareAndSet(false, true)) {
            onComplete(frame)
        }
    }
}
