package app.linkpoint.viewer.world

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies Filament and GLES renderers wire frame `dt`, zero-allocation `Heightmap.sampleBilinear`
 * sampling, and region-change damping resets into `CameraRig.resolveMono`.
 */
class CameraDampingRendererWiringTest {
    private fun loadSource(relativePath: String): String {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate $relativePath from ${File(".").absolutePath}")
        return file.readText()
    }

    @Test
    fun baseRendererCachesZeroAllocationBilinearHeightmapSampler() {
        val baseSource = loadSource("world/src/main/kotlin/app/linkpoint/viewer/world/BaseWorldRenderEngine.kt")
        assertTrue(
            "BaseWorldRenderEngine must cache terrainHeightSampler backed by session.heightmap.sampleBilinear",
            baseSource.contains("internal val terrainHeightSampler: (Float, Float) -> Float? = { x, y -> session.heightmap.sampleBilinear(x, y) }"),
        )
    }

    @Test
    fun filamentAndGlesSceneSyncPassDtAndTerrainSamplerAndResetOnRegionChange() {
        val filamentSync = loadSource("world/src/main/kotlin/app/linkpoint/viewer/world/WorldRendererSceneSyncFrameUpdate.kt")
        val glesSync = loadSource("world/src/main/kotlin/app/linkpoint/viewer/world/gles/GlesWorldRendererSceneSync.kt")

        for ((name, source) in listOf("Filament" to filamentSync, "GLES" to glesSync)) {
            assertTrue(
                "$name scene sync must pass dtSeconds = dt into cameraRig.resolveMono",
                source.contains("dtSeconds = dt,"),
            )
            assertTrue(
                "$name scene sync must pass terrainHeightAt = terrainHeightSampler into cameraRig.resolveMono",
                source.contains("terrainHeightAt = terrainHeightSampler,"),
            )
            assertTrue(
                "$name scene sync must reset camera motion damping on region handoff",
                source.contains("cameraRig.resetMotionDamping()"),
            )
        }
    }
}
