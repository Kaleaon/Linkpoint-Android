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

    private fun readMat(name: String): String {
        val candidates = listOf(
            File("../materials/$name"),
            File("materials/$name"),
        )
        val matFile = candidates.firstOrNull { it.isFile }
            ?: error("Could not locate materials/$name from ${File(".").absolutePath}")
        return matFile.readText()
    }

    @Test
    fun godRaysMaterialRendersForegroundOverlayWithReversedZDepthRadialMarch() {
        val src = readMat("god_rays.mat")
        assertTrue("god_rays.mat must disable hardware depthCulling", src.contains("depthCulling : false"))
        assertTrue("god_rays.mat must disable depthWrite", src.contains("depthWrite : false"))
        assertTrue("god_rays.mat must use additive blending", src.contains("blending : add"))
        assertTrue("god_rays.mat must declare uSceneDepthMap sampler", src.contains("name : uSceneDepthMap"))
        assertTrue("god_rays.mat must declare uUseSceneDepth uniform", src.contains("name : uUseSceneDepth"))
        assertTrue("god_rays.mat must declare uDepthNear uniform", src.contains("name : uDepthNear"))
        assertTrue("god_rays.mat must declare uDepthFar uniform", src.contains("name : uDepthFar"))
        assertTrue("god_rays.mat must declare uSampleCount uniform", src.contains("name : uSampleCount"))
        assertTrue("god_rays.mat must linearize Filament reversed-Z depth via getViewFromClipMatrix()", src.contains("getViewFromClipMatrix()"))
        assertTrue("god_rays.mat must sample materialParams_uSceneDepthMap", src.contains("materialParams_uSceneDepthMap"))
        assertTrue("god_rays.mat must use interleaved screen-space jitter", src.contains("godRaysInterleavedNoise"))
        assertTrue("god_rays.mat must bound adaptive radial march to MAX_SAMPLES = 16", src.contains("MAX_SAMPLES = 16"))
        assertTrue("god_rays.mat must early-exit loop at adaptive sampleCount", src.contains("if (i >= sampleCount)"))
        val cutoffIndex = src.indexOf("if (verticalMask <= 0.001 || dist >= MAX_RADIAL_DIST)")
        val loopIndex = src.indexOf("for (int i = 0; i < MAX_SAMPLES; i++)")
        assertTrue("god_rays.mat must declare early radial cutoff and verticalMask bailout", cutoffIndex >= 0)
        assertTrue("god_rays.mat must run early cutoff before depth raymarch loop", loopIndex > cutoffIndex)
        assertFalse("god_rays.mat must not keep legacy procedural radial sine-wave shafts", src.contains("sin(angle * 11.0"))
    }

    @Test
    fun godRaysCompositeMaterialUsesAdditiveUpsamplingAndOptionalBilateralDepth() {
        val src = readMat("god_rays_composite.mat")
        assertTrue("god_rays_composite.mat must use additive blending", src.contains("blending : add"))
        assertTrue("god_rays_composite.mat must disable hardware depthCulling", src.contains("depthCulling : false"))
        assertTrue("god_rays_composite.mat must disable depthWrite", src.contains("depthWrite : false"))
        assertTrue("god_rays_composite.mat must declare uGodRaysMap sampler", src.contains("name : uGodRaysMap"))
        assertTrue("god_rays_composite.mat must declare uHasGodRaysMap guard", src.contains("name : uHasGodRaysMap"))
        assertTrue("god_rays_composite.mat must declare uUseBilateralDepth toggle", src.contains("name : uUseBilateralDepth"))
        assertTrue("god_rays_composite.mat must discard when uHasGodRaysMap is unbound", src.contains("if (materialParams.uHasGodRaysMap <= 0.5)"))
    }
}
