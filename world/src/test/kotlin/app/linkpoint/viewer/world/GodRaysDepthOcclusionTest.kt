package app.linkpoint.viewer.world

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies the canonical Filament `materials/god_rays.mat` depth-occluded screen-space radial
 * march shader contract (exempt from Kotlin source-scraping rules because it inspects `.mat`
 * shader assets only).
 */
class GodRaysDepthOcclusionTest {

    private fun readGodRaysMat(): String {
        val candidates = listOf(
            File("../materials/god_rays.mat"),
            File("materials/god_rays.mat"),
        )
        val matFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate materials/god_rays.mat from ${File(".").absolutePath}")
        return matFile.readText()
    }

    @Test
    fun godRaysMaterialRendersForegroundOverlayWithReversedZDepthRadialMarch() {
        val src = readGodRaysMat()
        assertTrue("god_rays.mat must disable hardware depthCulling", src.contains("depthCulling : false"))
        assertTrue("god_rays.mat must disable depthWrite", src.contains("depthWrite : false"))
        assertTrue("god_rays.mat must use additive blending", src.contains("blending : add"))
        assertTrue("god_rays.mat must declare uSceneDepthMap sampler", src.contains("name : uSceneDepthMap"))
        assertTrue("god_rays.mat must declare uUseSceneDepth uniform", src.contains("name : uUseSceneDepth"))
        assertTrue("god_rays.mat must declare uDepthNear uniform", src.contains("name : uDepthNear"))
        assertTrue("god_rays.mat must declare uDepthFar uniform", src.contains("name : uDepthFar"))
        assertTrue("god_rays.mat must linearize Filament reversed-Z depth via getViewFromClipMatrix()", src.contains("getViewFromClipMatrix()"))
        assertTrue("god_rays.mat must sample materialParams_uSceneDepthMap", src.contains("materialParams_uSceneDepthMap"))
        assertTrue("god_rays.mat must use interleaved screen-space jitter", src.contains("godRaysInterleavedNoise"))
        assertTrue("god_rays.mat must perform bounded 16-step radial march", src.contains("NUM_SAMPLES = 16"))
        assertFalse("god_rays.mat must not keep legacy procedural radial sine-wave shafts", src.contains("sin(angle * 11.0"))
    }
}
