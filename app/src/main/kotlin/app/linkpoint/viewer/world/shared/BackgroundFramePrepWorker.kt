package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-thread background scene preparation worker shared by both OpenGL ES and Filament.
 *
 * Offloads spatial octree frustum culling and candidate sorting from the frame loop so dense
 * regions keep smooth frame pacing while the latest prepared snapshot swaps lock-free via
 * `@Volatile` onto the render thread.
 */
class BackgroundFramePrepWorker(
    threadName: String = "linkpoint-frame-prep",
) {
    data class PreparedScene(
        val sceneVersion: Long,
        val camPos: Vec3,
        val drawDistanceMeters: Float,
        val isMouselook: Boolean,
        val filter: RenderDebugFilter,
        val selfLocalId: Long?,
        val culling: SceneCullingResult,
    ) {
        fun matches(
            sceneVersion: Long,
            camPos: Vec3,
            drawDistanceMeters: Float,
            isMouselook: Boolean,
            filter: RenderDebugFilter,
            selfLocalId: Long?,
            toleranceMetersSq: Float = 2.25f,
        ): Boolean {
            if (this.sceneVersion != sceneVersion) return false
            if (this.drawDistanceMeters != drawDistanceMeters) return false
            if (this.isMouselook != isMouselook) return false
            if (this.filter != filter) return false
            if (this.selfLocalId != selfLocalId) return false
            val dx = this.camPos.x - camPos.x
            val dy = this.camPos.y - camPos.y
            val dz = this.camPos.z - camPos.z
            return (dx * dx + dy * dy + dz * dz) <= toleranceMetersSq
        }
    }

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, threadName).apply { isDaemon = true }
    }
    private val busy = AtomicBoolean(false)
    @Volatile private var closed = false
    @Volatile private var latest: PreparedScene? = null

    /** Submit an async octree culling job if idle; drops duplicate overlapping work. */
    fun schedule(
        scene: SceneStore,
        camPos: Vec3,
        drawDistanceMeters: Float,
        culler: FrustumCuller?,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
        isMouselook: Boolean,
        waterHiddenLocalIds: Set<Long>,
        isJellyDolledSnapshot: Set<Long>,
    ) {
        if (closed || !busy.compareAndSet(false, true)) return
        val versionAtStart = scene.structuralVersion
        val hiddenCopy = if (waterHiddenLocalIds.isEmpty()) emptySet() else HashSet(waterHiddenLocalIds)
        runCatching {
            executor.execute {
                try {
                    if (closed) return@execute
                    val result = SharedSceneCuller.collectCandidates(
                        scene = scene,
                        camX = camPos.x,
                        camY = camPos.y,
                        camZ = camPos.z,
                        drawDistanceMeters = drawDistanceMeters,
                        culler = culler,
                        filter = filter,
                        selfLocalId = selfLocalId,
                        isMouselook = isMouselook,
                        waterHiddenLocalIds = hiddenCopy,
                        isJellyDolled = { id -> id in isJellyDolledSnapshot },
                    )
                    if (!closed) {
                        latest = PreparedScene(
                            sceneVersion = versionAtStart,
                            camPos = camPos,
                            drawDistanceMeters = drawDistanceMeters,
                            isMouselook = isMouselook,
                            filter = filter,
                            selfLocalId = selfLocalId,
                            culling = result,
                        )
                    }
                } finally {
                    busy.set(false)
                }
            }
        }.onFailure {
            busy.set(false)
        }
    }

    /** Consume and clear the latest prepared result if it matches current scene & camera cell. */
    fun consumeIfFresh(
        sceneVersion: Long,
        camPos: Vec3,
        drawDistanceMeters: Float,
        isMouselook: Boolean,
        filter: RenderDebugFilter,
        selfLocalId: Long?,
    ): SceneCullingResult? {
        val snap = latest ?: return null
        if (!snap.matches(sceneVersion, camPos, drawDistanceMeters, isMouselook, filter, selfLocalId)) {
            return null
        }
        latest = null
        return snap.culling
    }

    fun invalidate() {
        latest = null
    }

    fun shutdown() {
        closed = true
        latest = null
        executor.shutdownNow()
    }
}
