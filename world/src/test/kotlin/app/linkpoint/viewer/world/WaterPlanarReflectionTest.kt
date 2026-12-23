package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WaterPlanarReflectionTest {

    private fun materialsDir(): File {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates = listOfNotNull(
            prop?.let { File(it) },
            File("materials"),
            File("../materials"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("materials dir not found; tried: ${candidates.joinToString()}")
    }

    private fun mat(name: String): String {
        val f = File(materialsDir(), name)
        assertTrue("$name missing under ${materialsDir()}", f.isFile)
        return f.readText()
    }

    @Test
    fun waterPlanarReflectionBindingStateIsIdentityGatedAndHandlesUnbind() {
        val state = WaterPlanarReflectionBindingState<String>()
        assertFalse(state.hasBoundReflection)
        assertNull(state.currentTexture)

        // Unbinding while already unbound is a no-op.
        assertFalse(state.update(null, null, 0f))

        val texA = StringBuilder("texA").toString()
        val matA = FloatArray(16) { i -> if (i % 5 == 0) 1f else 0f }
        assertTrue(state.update(texA, matA, 4f))
        assertTrue(state.hasBoundReflection)
        assertSame(texA, state.currentTexture)
        assertEquals(4f, state.currentMaxLod, 1e-6f)

        // Identical texture, matrix, and maxLod is a no-op.
        assertFalse(state.update(texA, matA.copyOf(), 4f))

        // Matrix change triggers update.
        val matB = matA.copyOf().apply { this[12] = 2.5f }
        assertTrue(state.update(texA, matB, 4f))
        assertEquals(2.5f, state.currentMatrix[12], 1e-6f)

        // maxLod change triggers update and clamps negative values to 0.
        assertTrue(state.update(texA, matB, -2f))
        assertEquals(0f, state.currentMaxLod, 1e-6f)

        // Short matrix or null texture unbinds cleanly.
        assertTrue(state.update(texA, FloatArray(4), 3f))
        assertFalse(state.hasBoundReflection)
        assertNull(state.currentTexture)
        assertEquals(0f, state.currentMaxLod, 1e-6f)

        // Rebind then unbind with null texture.
        assertTrue(state.update(texA, matB, 5f))
        assertTrue(state.update(null, matB, 5f))
        assertFalse(state.hasBoundReflection)
        assertFalse(state.update(null, null, 0f))
    }

    @Test
    fun waterPlanarReflectionPassScopeUnbindsBeforePanoramaAndStereoRenders() {
        val events = mutableListOf<String>()
        WaterPlanarReflectionPassScope.renderPanoramaPass(
            unbindWaterPlanarReflection = { events += "unbind-panorama" },
            renderPanoramaView = { events += "render-panorama" },
        )
        WaterPlanarReflectionPassScope.renderStereoPass(
            unbindWaterPlanarReflection = { events += "unbind-stereo" },
            renderStereoEyes = { events += "render-stereo" },
        )
        assertEquals(
            listOf("unbind-panorama", "render-panorama", "unbind-stereo", "render-stereo"),
            events,
        )
    }

    @Test
    fun monoPassScopeUnbindsWaterPlanarReflectionBeforeOffscreenRedrawsAndRunsAfterMirror() {
        val events = mutableListOf<String>()
        WaterRefractionPassScope.renderMonoPasses(
            runRefraction = true,
            redrawRefraction = true,
            redrawLocalProbe = false,
            redrawPlanarMirror = true,
            redrawWaterPlanarReflection = true,
            unbindRefraction = { events += "unbind-refraction" },
            unbindWaterPlanarReflection = { events += "unbind-water-reflection" },
            renderRefractionPass = { events += "render-refraction" },
            renderLocalProbePass = { events += "render-local-probe" },
            renderPlanarMirrorPass = { events += "render-planar-mirror" },
            renderWaterPlanarReflectionPass = { events += "render-water-reflection" },
            bindMonoRefraction = { events += "bind-refraction" },
            renderMainView = { events += "render-main" },
        )
        assertEquals(
            listOf(
                "unbind-refraction",
                "unbind-water-reflection",
                "render-refraction",
                "render-local-probe",
                "render-planar-mirror",
                "render-water-reflection",
                "bind-refraction",
                "render-main",
            ),
            events,
        )
    }

    @Test
    fun aggressiveOffscreenTeardownUnbindsWaterPlanarReflectionBeforeReleasingTarget() {
        val events = mutableListOf<String>()
        runAggressiveOffscreenPassTeardown(
            unbindAndReleaseProjectorShadow = { events += "projector" },
            unbindAndReleaseRefraction = { events += "refraction" },
            unbindAndReleaseSceneDepth = { events += "scene-depth" },
            unbindPlanarMirror = { events += "unbind-mirror" },
            releasePlanarMirrorTarget = { events += "release-mirror" },
            unbindWaterPlanarReflection = { events += "unbind-water-reflection" },
            releaseWaterPlanarReflectionTarget = { events += "release-water-reflection" },
            hasActiveLocalProbe = false,
            restoreOutdoorReflections = {},
            hasAllocatedLocalProbeTargets = false,
            releaseLocalProbeTargets = {},
        )
        val unbindIdx = events.indexOf("unbind-water-reflection")
        val releaseIdx = events.indexOf("release-water-reflection")
        assertTrue("unbind-water-reflection must execute", unbindIdx >= 0)
        assertTrue("release-water-reflection must execute after unbind", releaseIdx > unbindIdx)
    }

    @Test
    fun waterMatAndWaterLitMatDeclareSevenSamplersOmitSsrAndSamplePlanarReflectionWithEdgeFade() {
        val samplerRegex = Regex("""\{\s*type\s*:\s*sampler""")
        for (name in listOf("water.mat", "water_lit.mat")) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            assertFalse(
                "$name must never include ssr in variantFilter (Filament 1.82 Variant::SSR crash)",
                "ssr" in parsed.variantFilter,
            )
            val samplerCount = samplerRegex.findAll(src).count()
            assertEquals("$name must declare exactly 7 user samplers (<= 9 FL1 limit)", 7, samplerCount)
            assertTrue("$name declares uPlanarReflectionMap", src.contains("{ type : sampler2d, name : uPlanarReflectionMap }"))
            assertTrue("$name declares uUsePlanarReflection", src.contains("{ type : float,  name : uUsePlanarReflection, default : 0.0 }"))
            assertTrue("$name declares uPlanarReflectionMaxLod", src.contains("{ type : float,  name : uPlanarReflectionMaxLod, default : 0.0 }"))
            assertTrue(
                "$name declares highp uPlanarReflectionMatrix",
                src.contains("{ type : mat4,   name : uPlanarReflectionMatrix, precision : high }"),
            )
            assertTrue(
                "$name projects vWorld through uPlanarReflectionMatrix",
                src.contains("materialParams.uPlanarReflectionMatrix * vec4(vWorld, 1.0)"),
            )
            assertTrue(
                "$name samples uPlanarReflectionMap with textureLod",
                src.contains("textureLod(materialParams_uPlanarReflectionMap, planarRtUv, planarLod).rgb"),
            )
            assertTrue(
                "$name blends planar reflection into skyReflection with screen-edge fade",
                src.contains("skyReflection = mix(skyReflection, planarReflection, edgeFade);"),
            )
        }
    }
}
