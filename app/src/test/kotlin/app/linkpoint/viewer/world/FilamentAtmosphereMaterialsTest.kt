package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies the mobile-compiled Filament atmospheric shaders under
 * `app/src/main/assets/materials/` so regressions that previously produced a
 * full-screen hazy white oval cannot return:
 *
 * - Hardware depth culling (`depthCulling : true`) enabled with `depthWrite : false`.
 * - No `clip.xyww` far-plane bug (which pins to the near plane under Filament reversed-Z).
 * - Projection-derived 1050m sky dome / far-clip depth (valid on both OpenGL ES and Vulkan).
 * - Premultiplied alpha and zero-alpha `discard` in `clouds.mat` so clear sky pixels
 *   cannot additively wash out opaque world geometry under Filament's `transparent` blend.
 */
class FilamentAtmosphereMaterialsTest {

    private fun assetsMaterialsDir(): File {
        val candidates = listOf(
            File("src/main/assets/materials"),
            File("app/src/main/assets/materials"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("assets/materials dir not found; tried: ${candidates.joinToString()}")
    }

    private fun readAssetMat(name: String): String {
        val file = File(assetsMaterialsDir(), name)
        assertTrue("$name missing under ${assetsMaterialsDir()}", file.isFile)
        return file.readText()
    }

    @Test
    fun `all atmospheric overlay shaders parse cleanly with depthCulling true and depthWrite false`() {
        val names = listOf("clouds.mat", "stars.mat", "aurora_sky.mat", "god_rays.mat")
        for (name in names) {
            val source = readAssetMat(name)
            val parsed = MatFileParser.parse(source)
            assertTrue("$name must enable hardware depthCulling", parsed.depthCulling)
            assertEquals("$name must disable depthWrite", false, parsed.depthWrite)
            assertEquals("$name must use device vertex domain", "device", parsed.vertexDomain)
            val vertexCode = parsed.vertexCode
            assertNotNull("$name must define a vertex block", vertexCode)
            assertFalse("$name must never use clip.xyww", vertexCode!!.contains("clip.xyww"))
        }
    }

    @Test
    fun `mobile clouds shader premultiplies alpha, discards clear sky, and projects onto 1050m dome`() {
        val source = readAssetMat("clouds.mat")
        val parsed = MatFileParser.parse(source)

        assertEquals("unlit", parsed.shadingModel)
        assertEquals("transparent", parsed.blending)
        assertTrue(
            "clouds.mat vertex shader must project onto 1050m dome via getClipFromWorldMatrix()",
            parsed.vertexCode!!.contains("getWorldCameraPosition() + getPosition().xyz * 1050.0"),
        )
        assertTrue(
            "clouds.mat must discard near-zero alpha sky pixels",
            parsed.fragmentCode.contains("if (alpha1 <= 0.001)"),
        )
        assertTrue(
            "clouds.mat must premultiply tone-mapped RGB by alpha1 for Filament transparent blending",
            parsed.fragmentCode.contains("material.baseColor = vec4(mapped * alpha1, alpha1);"),
        )
        assertFalse(
            "clouds.mat must not output un-premultiplied vec4(toneMapSky(color), alpha1)",
            parsed.fragmentCode.contains("material.baseColor = vec4(toneMapSky(color), alpha1);"),
        )
    }

    @Test
    fun `mobile stars, aurora, and god rays shaders use projection-derived far depth and discard zero alpha`() {
        val stars = MatFileParser.parse(readAssetMat("stars.mat"))
        assertTrue(stars.vertexCode!!.contains("getWorldCameraPosition() + p * 1050.0"))
        assertTrue(stars.fragmentCode.contains("discard;"))
        assertTrue(stars.fragmentCode.contains("material.baseColor = vec4(col.rgb * col.a, col.a);"))

        val aurora = MatFileParser.parse(readAssetMat("aurora_sky.mat"))
        assertTrue(aurora.vertexCode!!.contains("getWorldCameraPosition() + getPosition().xyz * 1050.0"))
        assertTrue(aurora.fragmentCode.contains("discard;"))
        assertTrue(aurora.fragmentCode.contains("material.baseColor = vec4(auroraCol * alpha, alpha);"))

        val godRays = MatFileParser.parse(readAssetMat("god_rays.mat"))
        assertTrue(godRays.vertexCode!!.contains("getClipFromViewMatrix() * vec4(0.0, 0.0, -1050.0, 1.0)"))
        assertTrue(godRays.fragmentCode.contains("if (materialParams.uRayStrength <= 0.005)"))
        assertTrue(godRays.fragmentCode.contains("0.0, 0.45"))
    }
}
