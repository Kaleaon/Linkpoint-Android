package app.linkpoint.viewer.world

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * TE glow as an emissive additive in the lit material (design §6, E-5
 * emissive-alpha + PASS_GLOW; session 258). The viewer's both-passes shape
 * (llvovolume.cpp:6940–6950): a glowing opaque face renders in the normal
 * pool AND the glow pass, so lit shading is preserved and the glow only
 * adds. The trunk's forward analogue is `emissive += c.rgb * uGlow` in
 * `prim_lit.mat` — the unlit `prim.mat:54` shape moved into
 * `material.emissive`, so the fragment exceeds 1.0 and the Filament bloom
 * threshold fires. The masked sibling declares no `uGlow`: glowing masks
 * never reach it (litVariant routes them UNLIT — canRenderAsMask fails on
 * glow, llface.cpp:1192–1194).
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`).
 */
class GlowFaceMaterialTest {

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

    private val lit get() = mat("prim_lit.mat")
    private val masked get() = mat("prim_lit_mask.mat")

    @Test fun glowParameterDeclaredInLitMaterial() {
        assertTrue("uGlow parameter", lit.contains("{ type : float,  name : uGlow }"))
    }

    @Test fun glowAdditiveFeedsEmissive() {
        // The face colour times the TE glow, added to the resolved emissive
        // (factor × map) before it is assigned to material.emissive.
        assertTrue("glow additive", lit.contains("emissive += c.rgb * materialParams.uGlow;"))
        val additive = lit.indexOf("emissive += c.rgb * materialParams.uGlow;")
        val assignment = lit.indexOf("material.emissive = vec4(emissive, 1.0);")
        assertTrue("additive precedes the emissive assignment", additive in 0 until assignment)
    }

    @Test fun maskedSiblingHasNoGlowParameter() {
        // Glowing masks route UNLIT (litVariant) and never reach the masked
        // variant, so it declares no uGlow — a setParameter call for it
        // would have nowhere to land.
        assertFalse("masked material must not declare uGlow", masked.contains("name : uGlow"))
        assertFalse("masked material must not add a glow term", masked.contains("materialParams.uGlow"))
    }
}
