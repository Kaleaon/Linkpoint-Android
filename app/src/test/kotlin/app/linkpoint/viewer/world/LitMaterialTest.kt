package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.viewer.world.LitMaterial.LitVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * The lit/unlit selection rule (design §6, Lumiya P3 s31 splice step 5). Pure Kotlin
 * over FaceAppearance, so it runs on the JVM with no Filament or Android runtime.
 */
class LitMaterialTest {

    private fun app(
        color: FloatArray = floatArrayOf(1f, 1f, 1f, 1f),
        glow: Float = 0f,
        fullbright: Boolean = false,
    ) = FaceAppearance(UUID(0, 0), color, 1f, 1f, glow, fullbright = fullbright)

    @Test
    fun plainOpaqueFaceIsLit() {
        assertTrue(LitMaterial.shouldUseLit(app(), blend = false))
    }

    @Test
    fun fullbrightFaceStaysUnlit() {
        assertFalse(LitMaterial.shouldUseLit(app(fullbright = true), blend = false))
    }

    @Test
    fun glowingOpaqueFaceIsLit() {
        // Design §6, E-5 emissive-alpha + PASS_GLOW (session 258): the
        // viewer's both-passes shape — a glowing opaque face renders in the
        // normal pool AND the glow pass (llvovolume.cpp:6940–6950), so lit
        // shading is preserved and the TE glow is an emissive additive in
        // prim_lit.mat (uGlow). Glow no longer forces UNLIT for OPAQUE.
        assertEquals(LitVariant.OPAQUE, LitMaterial.litVariant(app(glow = 0.5f), blend = false, AlphaMode.OPAQUE))
        assertEquals(LitVariant.OPAQUE, LitMaterial.litVariant(app(glow = 1.0f), blend = false, AlphaMode.OPAQUE))
        assertTrue(LitMaterial.shouldUseLit(app(glow = 0.5f), blend = false))
        // A zero glow is no glow.
        assertTrue(LitMaterial.shouldUseLit(app(glow = 0f), blend = false))
        // Fullbright still wins over glow.
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(glow = 0.5f, fullbright = true), blend = false, AlphaMode.OPAQUE))
    }

    @Test
    fun glowingMaskFaceStaysUnlit() {
        // canRenderAsMask (llface.cpp:1192–1194): "glowing masks are hard to
        // implement - don't mask". The viewer routes a glowing mask to the
        // alpha list (llvovolume.cpp:5972–5994); the trunk routes it UNLIT,
        // where prim_blend already carries uGlow.
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(glow = 0.5f), blend = false, AlphaMode.MASK))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(glow = 0.5f), blend = true, AlphaMode.MASK))
        // No glow, no exclusion: a plain mask is still masked-lit.
        assertEquals(LitVariant.MASKED, LitMaterial.litVariant(app(glow = 0f), blend = false, AlphaMode.MASK))
    }

    @Test
    fun glowingBlendFaceUsesLitBlendWhenLit() {
        // prim_lit_blend carries uGlow as an emissive additive, so glowing
        // BLEND faces stay on LitVariant.BLEND unless fullbright or
        // allowLitBlend is disabled (Battery Saver / Low-tier fallback).
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(glow = 0.5f), blend = false, AlphaMode.BLEND))
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(glow = 0.5f), blend = true, AlphaMode.BLEND))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(glow = 0.5f, fullbright = true), blend = true, AlphaMode.BLEND))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(glow = 0.5f), blend = true, AlphaMode.BLEND, allowLitBlend = false))
    }

    @Test
    fun transparentFaceStaysUnlit() {
        assertFalse(LitMaterial.shouldUseLit(app(color = floatArrayOf(1f, 1f, 1f, 0.5f)), blend = false))
        assertFalse(LitMaterial.shouldUseLit(app(), blend = true))
        // Alpha just under the opaque threshold stays unlit; exactly at it is lit.
        assertFalse(LitMaterial.shouldUseLit(app(color = floatArrayOf(1f, 1f, 1f, 0.98f)), blend = false))
        assertTrue(LitMaterial.shouldUseLit(app(color = floatArrayOf(1f, 1f, 1f, 0.99f)), blend = false))
    }

    @Test
    fun defaultsAreTheDesignValues() {
        // Pinned by spec-capture (session 182): LLGLTFMaterial's constructor sets
        // mMetallicFactor = mRoughnessFactor = 1.f (official viewer, pinned commit
        // cf58687, indra/llprimitive/llgltfmaterial.cpp) — the glTF spec defaults.
        assertEquals(1.0f, LitMaterial.ROUGHNESS_DEFAULT)
        assertEquals(1.0f, LitMaterial.METALLIC_DEFAULT)
    }

    // ---- Alpha mode / cutoff / double-sided (design §6, step 6; session 192) ----

    @Test
    fun maskFaceTakesMaskedLitVariant() {
        // Pinned llvovolume.cpp:5932-5935 — MASK is forced into the opaque PBR
        // pool, regardless of the TE alpha: a MASK face is lit even when its
        // face colour is semi-transparent or its texture has alpha.
        assertEquals(LitVariant.MASKED, LitMaterial.litVariant(app(), blend = false, AlphaMode.MASK))
        assertEquals(LitVariant.MASKED, LitMaterial.litVariant(app(color = floatArrayOf(1f, 1f, 1f, 0.5f)), blend = true, AlphaMode.MASK))
    }

    @Test
    fun maskExclusionsStillApply() {
        // Fullbright is checked before the alpha mode, and a glowing mask is
        // excluded by the canRenderAsMask glow leg (llface.cpp:1192–1194) —
        // both stay unlit even for MASK.
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(fullbright = true), blend = false, AlphaMode.MASK))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(glow = 0.5f), blend = false, AlphaMode.MASK))
    }

    @Test
    fun blendFaceTakesLitBlendVariantUnlessFullbrightOrFallback() {
        // AlphaMode.BLEND routes to LitVariant.BLEND when lit so glass, tinted
        // windows, and translucent hair receive IBL reflections and directional
        // lighting; fullbright or Battery Saver / Low-tier override falls back
        // to LitVariant.UNLIT.
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(), blend = false, AlphaMode.BLEND))
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(), blend = true, AlphaMode.BLEND))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(fullbright = true), blend = false, AlphaMode.BLEND))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(fullbright = true), blend = true, AlphaMode.BLEND))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(), blend = true, AlphaMode.BLEND, allowLitBlend = false))
    }

    @Test
    fun opaqueVariantKeepsTheOldRule() {
        assertEquals(LitVariant.OPAQUE, LitMaterial.litVariant(app(), blend = false, AlphaMode.OPAQUE))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(), blend = true, AlphaMode.OPAQUE))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(color = floatArrayOf(1f, 1f, 1f, 0.5f)), blend = false, AlphaMode.OPAQUE))
    }

    @Test
    fun minimumAlphaIsCutoffOnlyForMask() {
        // Pinned llfetchedgltfmaterial.cpp bind (:88-94): MASK sends the cutoff
        // as minimum_alpha; OPAQUE and BLEND send -1.0, which can never discard.
        assertEquals(0.3f, LitMaterial.minimumAlpha(AlphaMode.MASK, 0.3f))
        assertEquals(0.5f, LitMaterial.minimumAlpha(AlphaMode.MASK, 0.5f))
        assertEquals(-1.0f, LitMaterial.minimumAlpha(AlphaMode.OPAQUE, 0.5f))
        assertEquals(-1.0f, LitMaterial.minimumAlpha(AlphaMode.BLEND, 0.5f))
    }
}
