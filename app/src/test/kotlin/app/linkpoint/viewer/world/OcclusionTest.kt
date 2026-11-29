package app.linkpoint.viewer.world

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The occlusion (R) channel of the metallic-roughness texture (design §6,
 * occlusion bullet; session 193). The mapping lives entirely in the two lit
 * materials' fragment shaders, so this pins the shader source itself:
 *
 * - the MR sample's R channel feeds Filament's `material.ambientOcclusion`
 *   unmultiplied (the viewer carries R verbatim into the deferred G-buffer,
 *   pbropaqueF.glsl:116, and LLGLTFMaterial has NO occlusion factor —
 *   llgltfmaterial.h:100-106 aliases GLTF_TEXTURE_INFO_OCCLUSION onto
 *   METALLIC_ROUGHNESS, "only ORM materials are supported");
 * - without the MR map occlusion is 1.0 (the viewer's default ORM occlusion,
 *   pbropaqueF.glsl:95);
 * - no `uOcclusion` parameter exists — there is no factor to upload.
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`).
 */
class OcclusionTest {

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
    fun bothLitMaterialsFeedMrRedIntoOcclusion() {
        for (name in listOf("prim_lit.mat", "prim_lit_mask.mat")) {
            val src = mat(name)
            assertTrue("$name: R channel must feed material.ambientOcclusion", src.contains("material.ambientOcclusion = mr.r;"))
        }
    }

    @Test
    fun occlusionIsOneWithoutTheMrMap() {
        for (name in listOf("prim_lit.mat", "prim_lit_mask.mat")) {
            val src = mat(name)
            assertTrue("$name: occlusion must fall back to 1.0 without the MR map", src.contains("material.ambientOcclusion = 1.0;"))
        }
    }

    @Test
    fun noOcclusionFactorParameterExists() {
        // Pinned: LLGLTFMaterial has no occlusion factor/strength member and
        // bind() uploads no occlusion uniform — the trunk must not invent one.
        for (name in listOf("prim_lit.mat", "prim_lit_mask.mat")) {
            val src = mat(name)
            assertFalse("$name: no uOcclusion parameter may exist", src.contains("uOcclusion"))
            assertFalse("$name: the old 'not consumed' gap wording must be gone", src.contains("not consumed"))
        }
    }
}
