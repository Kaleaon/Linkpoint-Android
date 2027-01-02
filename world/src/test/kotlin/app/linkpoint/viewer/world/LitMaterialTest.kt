package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.VisualComfortSettings
import app.linkpoint.viewer.world.LitMaterial.LitVariant
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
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
    fun glowingMaskFaceStaysMaskedLit() {
        // prim_lit_mask.mat now carries uGlow as an emissive additive, so
        // glowing MASK faces keep lit PBR shading + alpha cutout instead of
        // falling back to UNLIT. Fullbright still routes UNLIT.
        assertEquals(LitVariant.MASKED, LitMaterial.litVariant(app(glow = 0.5f), blend = false, AlphaMode.MASK))
        assertEquals(LitVariant.MASKED, LitMaterial.litVariant(app(glow = 0.5f), blend = true, AlphaMode.MASK))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(glow = 0.5f, fullbright = true), blend = false, AlphaMode.MASK))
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
    fun transparentFaceUsesLitBlendUnlessDisabled() {
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(color = floatArrayOf(1f, 1f, 1f, 0.5f)), blend = false))
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(), blend = true))
        assertTrue(LitMaterial.shouldUseLit(app(color = floatArrayOf(1f, 1f, 1f, 0.5f)), blend = false))
        assertTrue(LitMaterial.shouldUseLit(app(), blend = true))
        // Alpha just under the opaque threshold routes to lit BLEND; exactly at it is lit OPAQUE.
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(color = floatArrayOf(1f, 1f, 1f, 0.98f)), blend = false))
        assertEquals(LitVariant.OPAQUE, LitMaterial.litVariant(app(color = floatArrayOf(1f, 1f, 1f, 0.99f)), blend = false))
        // Battery Saver / Low-tier override falls back to UNLIT.
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(color = floatArrayOf(1f, 1f, 1f, 0.5f)), blend = false, allowLitBlend = false))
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
        // Fullbright is checked before the alpha mode and stays unlit; glowing
        // MASK faces stay on LitVariant.MASKED because prim_lit_mask declares uGlow.
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(fullbright = true), blend = false, AlphaMode.MASK))
        assertEquals(LitVariant.MASKED, LitMaterial.litVariant(app(glow = 0.5f), blend = false, AlphaMode.MASK))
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
    fun opaqueVariantRoutesSemiTransparentToLitBlendWhenAllowed() {
        assertEquals(LitVariant.OPAQUE, LitMaterial.litVariant(app(), blend = false, AlphaMode.OPAQUE))
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(), blend = true, AlphaMode.OPAQUE))
        assertEquals(LitVariant.BLEND, LitMaterial.litVariant(app(color = floatArrayOf(1f, 1f, 1f, 0.5f)), blend = false, AlphaMode.OPAQUE))
        assertEquals(LitVariant.UNLIT, LitMaterial.litVariant(app(), blend = true, AlphaMode.OPAQUE, allowLitBlend = false))
        assertEquals(
            LitVariant.UNLIT,
            LitMaterial.litVariant(app(color = floatArrayOf(1f, 1f, 1f, 0.5f)), blend = false, AlphaMode.OPAQUE, allowLitBlend = false),
        )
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

    // ---- Base-color alpha multiplication (uColor uniform) ----

    @Test
    fun resolveLitColorPreservesFaceColorForDefaultNonPbr() {
        val face = app(color = floatArrayOf(0.8f, 0.6f, 0.4f, 0.75f))
        val resolved = ResolvedPbr.resolve(null, null)
        val uColor = LitMaterial.resolveLitColor(face, resolved)
        assertEquals(DynamicSH.srgbToLinear(0.8).toFloat(), uColor[0], 1e-6f)
        assertEquals(DynamicSH.srgbToLinear(0.6).toFloat(), uColor[1], 1e-6f)
        assertEquals(DynamicSH.srgbToLinear(0.4).toFloat(), uColor[2], 1e-6f)
        assertEquals(0.75f, uColor[3], 1e-6f)
    }

    @Test
    fun resolveLitColorMultipliesMaskedBaseColorFactorAlpha() {
        val face = app(color = floatArrayOf(0.8f, 0.6f, 0.4f, 1.0f))
        val resolved = ResolvedPbr.resolve(
            base = null,
            override = MaterialOverride(
                baseColor = floatArrayOf(0.5f, 0.5f, 0.5f, 0.3f),
                alphaMode = AlphaMode.MASK,
                alphaCutoff = 0.5f,
            ),
        )
        val uColor = LitMaterial.resolveLitColor(face, resolved)
        assertEquals(DynamicSH.srgbToLinear(0.8).toFloat() * 0.5f, uColor[0], 1e-6f)
        assertEquals(DynamicSH.srgbToLinear(0.6).toFloat() * 0.5f, uColor[1], 1e-6f)
        assertEquals(DynamicSH.srgbToLinear(0.4).toFloat() * 0.5f, uColor[2], 1e-6f)
        assertEquals(0.3f, uColor[3], 1e-6f)
        assertTrue("baseColorFactor alpha below cutoff must remain below cutoff", uColor[3] < resolved.alphaCutoff)
    }

    @Test
    fun resolveLitColorLinearizesSrgbBoundariesAndClampsNegativeRgbWhileKeepingAlphaLinear() {
        val resolved = ResolvedPbr.resolve(null, null)

        val lowAndMid = LitMaterial.resolveLitColor(
            app(color = floatArrayOf(0.0f, 0.04045f, 0.5f, 0.5f)),
            resolved,
        )
        assertEquals(0.0f, lowAndMid[0], 1e-6f)
        assertEquals((0.04045 / 12.92).toFloat(), lowAndMid[1], 1e-6f)
        assertEquals(0.21404114f, lowAndMid[2], 1e-6f)
        assertEquals(0.5f, lowAndMid[3], 1e-6f)

        val highAndNegative = LitMaterial.resolveLitColor(
            app(color = floatArrayOf(1.0f, -0.25f, -1.0f, 0.04045f)),
            resolved,
        )
        assertEquals(1.0f, highAndNegative[0], 1e-6f)
        assertEquals(0.0f, highAndNegative[1], 1e-6f)
        assertEquals(0.0f, highAndNegative[2], 1e-6f)
        assertEquals(0.04045f, highAndNegative[3], 1e-6f)
    }

    @Test
    fun resolveLitColorMultipliesFaceAndMaterialAlphaTogether() {
        val face = app(color = floatArrayOf(1f, 1f, 1f, 0.8f))
        val resolved = ResolvedPbr.resolve(
            base = null,
            override = MaterialOverride(
                baseColor = floatArrayOf(1f, 1f, 1f, 0.5f),
                alphaMode = AlphaMode.MASK,
            ),
        )
        val uColor = LitMaterial.resolveLitColor(face, resolved)
        assertEquals(0.4f, uColor[3], 1e-6f)
    }

    @Test
    fun resolveLitColorPreservesHiddenFaceZeroAlpha() {
        val hidden = app(color = floatArrayOf(1f, 1f, 1f, 0f))
        val resolved = ResolvedPbr.resolve(null, null)
        val uColor = LitMaterial.resolveLitColor(hidden, resolved)
        assertEquals(0f, uColor[3], 1e-6f)
    }

    @Test
    fun resolveMirrorColorLinearizesSrgbTintsClampsBoundsAndFixesOpaqueAlpha() {
        // Mid-grey 0.5 sRGB decodes to ~0.2140 linear; alpha is always 1f for opaque prim_mirror.
        val midGrey = LitMaterial.resolveMirrorColor(
            app(color = floatArrayOf(0.5f, 0.5f, 0.5f, 0.25f)),
        )
        assertEquals(0.21404114f, midGrey[0], 1e-6f)
        assertEquals(0.21404114f, midGrey[1], 1e-6f)
        assertEquals(0.21404114f, midGrey[2], 1e-6f)
        assertEquals(1f, midGrey[3], 1e-6f)

        // Dark tints and low-end linear segment boundary decode accurately; zero face alpha still yields 1f.
        val darkTint = LitMaterial.resolveMirrorColor(
            app(color = floatArrayOf(0.2f, 0.04045f, 0.0f, 0.0f)),
        )
        assertEquals(DynamicSH.srgbToLinear(0.2).toFloat(), darkTint[0], 1e-6f)
        assertEquals((0.04045 / 12.92).toFloat(), darkTint[1], 1e-6f)
        assertEquals(0.0f, darkTint[2], 1e-6f)
        assertEquals(1.0f, darkTint[3], 1e-6f)

        // Pure white and black remain exact.
        val white = LitMaterial.resolveMirrorColor(app(color = floatArrayOf(1f, 1f, 1f, 1f)))
        assertEquals(1f, white[0], 1e-6f)
        assertEquals(1f, white[1], 1e-6f)
        assertEquals(1f, white[2], 1e-6f)
        assertEquals(1f, white[3], 1e-6f)

        val black = LitMaterial.resolveMirrorColor(app(color = floatArrayOf(0f, 0f, 0f, 0f)))
        assertEquals(0f, black[0], 1e-6f)
        assertEquals(0f, black[1], 1e-6f)
        assertEquals(0f, black[2], 1e-6f)
        assertEquals(1f, black[3], 1e-6f)

        // Out-of-range RGB values clamp to 0..1 without NaN or overshoot.
        val clamped = LitMaterial.resolveMirrorColor(
            app(color = floatArrayOf(-0.25f, 1.5f, -1.0f, 0.5f)),
        )
        assertEquals(0f, clamped[0], 1e-6f)
        assertFalse(clamped[0].isNaN())
        assertEquals(1f, clamped[1], 1e-6f)
        assertEquals(0f, clamped[2], 1e-6f)
        assertFalse(clamped[2].isNaN())
        assertEquals(1f, clamped[3], 1e-6f)

        // When ResolvedPbr is provided, linear baseColorFactor multiplies the linearized face tint while alpha stays 1f.
        val defaultPbr = ResolvedPbr.resolve(null, null)
        val pbrTinted = LitMaterial.resolveMirrorColor(
            app(color = floatArrayOf(0.5f, 1.0f, 0.5f, 0.3f)),
            defaultPbr.copy(baseColor = floatArrayOf(0.5f, 0.25f, 0.8f, 0.4f)),
        )
        assertEquals(0.21404114f * 0.5f, pbrTinted[0], 1e-6f)
        assertEquals(1.0f * 0.25f, pbrTinted[1], 1e-6f)
        assertEquals(0.21404114f * 0.8f, pbrTinted[2], 1e-6f)
        assertEquals(1f, pbrTinted[3], 1e-6f)
    }

    @Test
    fun mirrorMaterialKeyDistinguishesDistinctFacesOnSameMirrorAndSharesIdenticalFaces() {
        val face = app(color = floatArrayOf(1f, 1f, 1f, 1f))
        val id = TextureTransform()
        val defaultPbr = ResolvedPbr.resolve(null, null)
        val marble = defaultPbr.copy(roughness = 0.08f, metallic = 0.0f, baseColor = floatArrayOf(0.9f, 0.85f, 0.8f, 1f))
        val frostedChrome = defaultPbr.copy(roughness = 0.4f, metallic = 1.0f, baseColor = floatArrayOf(1f, 1f, 1f, 1f))

        val k1 = MirrorMaterialKey.of(
            mirrorLocalId = 100L,
            app = face,
            textureNative = 1L,
            resolved = marble,
            khrBase = id,
            normalNative = 2L,
            khrNormal = id,
            mrNative = 3L,
            khrMr = id,
        )
        val k1Copy = MirrorMaterialKey.of(
            mirrorLocalId = 100L,
            app = face,
            textureNative = 1L,
            resolved = marble,
            khrBase = id,
            normalNative = 2L,
            khrNormal = id,
            mrNative = 3L,
            khrMr = id,
        )
        val k2DifferentMaterial = MirrorMaterialKey.of(
            mirrorLocalId = 100L,
            app = face,
            textureNative = 1L,
            resolved = frostedChrome,
            khrBase = id,
            normalNative = 2L,
            khrNormal = id,
            mrNative = 3L,
            khrMr = id,
        )
        val k3DifferentMirror = MirrorMaterialKey.of(
            mirrorLocalId = 200L,
            app = face,
            textureNative = 1L,
            resolved = marble,
            khrBase = id,
            normalNative = 2L,
            khrNormal = id,
            mrNative = 3L,
            khrMr = id,
        )
        assertEquals(k1, k1Copy)
        assertNotEquals(k1, k2DifferentMaterial)
        assertNotEquals(k1, k3DifferentMirror)
    }

    @Test
    fun resolveLitColorLinearizesSrgbFaceTintsAndPreservesLinearBaseColor() {
        val defaultResolved = ResolvedPbr.resolve(null, null)

        // Mid-gray 0.5 sRGB decodes to ~0.2140 linear; alpha stays linear.
        val midGray = LitMaterial.resolveLitColor(
            app(color = floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f)),
            defaultResolved,
        )
        assertEquals(0.2140f, midGray[0], 1e-4f)
        assertEquals(0.2140f, midGray[1], 1e-4f)
        assertEquals(0.2140f, midGray[2], 1e-4f)
        assertEquals(0.5f, midGray[3], 1e-6f)

        // Boundary values 0 and 1 map cleanly to 0 and 1, and out-of-range floats clamp without NaN.
        val bounds = LitMaterial.resolveLitColor(
            app(color = floatArrayOf(0f, 1f, -0.25f, 1f)),
            defaultResolved,
        )
        assertEquals(0f, bounds[0], 1e-6f)
        assertEquals(1f, bounds[1], 1e-6f)
        assertEquals(0f, bounds[2], 1e-6f)
        assertFalse(bounds[2].isNaN())

        val upperClamp = LitMaterial.resolveLitColor(
            app(color = floatArrayOf(1.5f, 1f, 0f, 1f)),
            defaultResolved,
        )
        assertEquals(1f, upperClamp[0], 1e-6f)

        // Linear glTF baseColorFactor is not double-decoded when multiplied with white face tint.
        val linearPbr = ResolvedPbr.resolve(
            base = null,
            override = MaterialOverride(
                baseColor = floatArrayOf(0.5f, 0.25f, 0.1f, 0.8f),
            ),
        )
        val whiteFaceWithLinearPbr = LitMaterial.resolveLitColor(
            app(color = floatArrayOf(1f, 1f, 1f, 1f)),
            linearPbr,
        )
        assertEquals(0.5f, whiteFaceWithLinearPbr[0], 1e-6f)
        assertEquals(0.25f, whiteFaceWithLinearPbr[1], 1e-6f)
        assertEquals(0.1f, whiteFaceWithLinearPbr[2], 1e-6f)
        assertEquals(0.8f, whiteFaceWithLinearPbr[3], 1e-6f)
    }

    // ---- Static PBR shader KHR_texture_transform UV independence ----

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
        val dir = materialsDir()
        val f = File(dir, name)
        assertTrue("$name missing under $dir", f.isFile)
        return MatFileParser.expandIncludes(f.readText()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    @Test
    fun staticLitShadersPreservePostTeUvBeforeSecondaryKhrTransforms() {
        val uvOverwritePattern = Regex("""\buv\s*=\s*khrUv\(""")
        for (name in listOf("prim_lit.mat", "prim_lit_mask.mat", "prim_lit_blend.mat")) {
            val src = mat(name)
            assertFalse(
                "$name: base-color khrUv must not overwrite post-TE uv in place",
                uvOverwritePattern.containsMatchIn(src),
            )
            assertTrue(
                "$name: base-color khrUv must be stored in baseUv",
                src.contains("vec2 baseUv = khrUv(uv, materialParams.uKhrXform, materialParams.uKhrRotation);"),
            )
            assertTrue(
                "$name: uTexture must sample with baseUv",
                src.contains("tex = texture(materialParams_uTexture, baseUv);"),
            )
            assertTrue(
                "$name: metallic-roughness khrUv must transform unmodified post-TE uv",
                src.contains("vec2 mruv = khrUv(uv, materialParams.uKhrMrXform, materialParams.uKhrMrRotation);"),
            )
            assertTrue(
                "$name: emissive khrUv must transform unmodified post-TE uv",
                src.contains("vec2 euv = khrUv(uv, materialParams.uKhrEmissiveXform, materialParams.uKhrEmissiveRotation);"),
            )
            assertTrue(
                "$name: uLegacyNormalUv parameter must be declared",
                src.contains("{ type : float,  name : uLegacyNormalUv }"),
            )
            assertTrue(
                "$name: teUv helper must use Second Life TextureEntry center pivot and (-sin, +sin) rotation",
                src.contains("return vec2(centered.x * rot.x - centered.y * rot.y, centered.x * rot.y + centered.y * rot.x) * repeat + vec2(0.5) + offset;"),
            )
            assertTrue(
                "$name: raw getUV0() must be preserved in rawUv before diffuse TE transform",
                src.contains("vec2 rawUv = getUV0();"),
            )
            assertTrue(
                "$name: legacy normal map must transform rawUv with teUv",
                src.contains("teUv(rawUv, materialParams.uKhrNormalXform.zw, materialParams.uKhrNormalXform.xy, materialParams.uKhrNormalRotation)"),
            )
            assertTrue(
                "$name: glTF normal khrUv must transform unmodified post-TE uv",
                src.contains("khrUv(uv, materialParams.uKhrNormalXform, materialParams.uKhrNormalRotation);"),
            )
            assertTrue(
                "$name: normal UV selection must branch on uLegacyNormalUv > 0.5",
                src.contains("vec2 nuv = materialParams.uLegacyNormalUv > 0.5"),
            )
            assertTrue(
                "$name: khrUv must use glTF KHR_texture_transform rotation matrix sign",
                src.contains("return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;"),
            )
        }
    }

    @Test
    fun legacyPrimPbrFallbackIsMatteDielectricAndPreservesFaceColor() {
        val fallback = LitMaterial.LEGACY_PRIM_PBR
        assertEquals(0.0f, fallback.metallic, 0f)
        assertTrue("Legacy prim fallback must be matte dielectric", fallback.roughness in 0.5f..1.0f)
        assertEquals(AlphaMode.OPAQUE, fallback.alphaMode)

        val face = app(color = floatArrayOf(0.8f, 0.6f, 0.4f, 0.75f))
        val uColor = LitMaterial.resolveLitColor(face, fallback)
        assertEquals(DynamicSH.srgbToLinear(0.8).toFloat(), uColor[0], 1e-6f)
        assertEquals(DynamicSH.srgbToLinear(0.6).toFloat(), uColor[1], 1e-6f)
        assertEquals(DynamicSH.srgbToLinear(0.4).toFloat(), uColor[2], 1e-6f)
        assertEquals(0.75f, uColor[3], 1e-6f)
    }

    @Test
    fun worldRendererResolvesNonPbrStaticFacesToDielectricWhilePreservingGltfPrecedence() {
        // Static non-PBR face without legacy material -> dielectric LEGACY_PRIM_PBR (metallic = 0.0f).
        val staticNonPbr = resolveEffectiveFacePbr(pbr = null, legacyMaterial = null, isBom = false, isGpuSkinned = false, hud = false)
        assertEquals(0.0f, staticNonPbr.metallic, 0f)
        assertEquals(LitMaterial.LEGACY_PRIM_PBR.roughness, staticNonPbr.roughness, 0f)

        // BoM / GPU-skinned non-PBR face without legacy material -> AVATAR_SKIN_PBR (metallic = 0.0f).
        val bomNonPbr = resolveEffectiveFacePbr(pbr = null, legacyMaterial = null, isBom = true, isGpuSkinned = false, hud = false)
        assertEquals(0.0f, bomNonPbr.metallic, 0f)
        assertEquals(LitMaterial.AVATAR_SKIN_PBR.roughness, bomNonPbr.roughness, 0f)

        // Non-PBR face with legacy Blinn-Phong material -> converted dielectric PBR with NormMap + roughness.
        val legacyNorm = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val legacyNormXform = TextureTransform(offsetU = 0.25f, scaleU = 2f, scaleV = 2f)
        val legacy = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
            normMap = legacyNorm,
            normTransform = legacyNormXform,
            specExp = 200,
            envIntensity = 80,
        )
        val fromLegacy = resolveEffectiveFacePbr(pbr = null, legacyMaterial = legacy)
        assertEquals(0.0f, fromLegacy.metallic, 0f)
        assertEquals(legacyNorm, fromLegacy.textures[TextureSlot.NORMAL])
        assertEquals(legacyNormXform, fromLegacy.transforms[TextureSlot.NORMAL])
        assertEquals(legacyNorm, resolveEffectiveNormalTextureId(pbr = null, legacyMaterial = legacy))
        assertNull(resolveEffectiveNormalTextureId(pbr = null, legacyMaterial = legacy, hud = true))
        assertTrue(resolveDiffuseAlphaEmissiveMask(pbr = null, legacyMaterial = legacy, hud = false))
        assertFalse(resolveDiffuseAlphaEmissiveMask(pbr = null, legacyMaterial = legacy, hud = true))
        assertTrue(resolveLegacyNormalUv(pbr = null, legacyMaterial = legacy, hud = false))
        assertFalse(resolveLegacyNormalUv(pbr = null, legacyMaterial = legacy, hud = true))
        assertFalse(resolveLegacyNormalUv(pbr = null, legacyMaterial = LegacyMaterial(normMap = null), hud = false))
        assertFalse(resolveLegacyNormalUv(pbr = null, legacyMaterial = null, hud = false))

        // Explicit glTF PBR (even with default metallic = 1.0f) strictly overrides legacy material.
        val explicitGltf = ResolvedPbr.resolve(null, null)
        assertEquals(1.0f, explicitGltf.metallic, 0f)
        val withGltf = resolveEffectiveFacePbr(pbr = explicitGltf, legacyMaterial = legacy)
        assertEquals(1.0f, withGltf.metallic, 0f)
        assertNull(resolveEffectiveNormalTextureId(pbr = explicitGltf, legacyMaterial = legacy))
        assertFalse(resolveDiffuseAlphaEmissiveMask(pbr = explicitGltf, legacyMaterial = legacy, hud = false))
        assertFalse(resolveLegacyNormalUv(pbr = explicitGltf, legacyMaterial = legacy, hud = false))
    }

    @Test
    fun hudFacesWithLegacyMaterialsUseUnlitAlphaRoutingWithoutLegacyNormalOrSpecularMaps() {
        val legacyNorm = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val legacySpec = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")
        val legacyMask = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.MASK,
            alphaMaskCutoff = 128,
            normMap = legacyNorm,
            specMap = legacySpec,
            specExp = 200,
            envIntensity = 128,
        )
        val legacyNone = legacyMask.copy(diffuseAlphaMode = LegacyAlphaMode.NONE)
        val legacyEmissive = legacyMask.copy(diffuseAlphaMode = LegacyAlphaMode.EMISSIVE)

        // Legacy normal and specular maps are skipped on HUD faces, and effective PBR stays matte fallback.
        assertNull(resolveEffectiveNormalTextureId(pbr = null, legacyMaterial = legacyMask, hud = true))
        assertNull(resolveEffectiveMrOrSpecTextureId(pbr = null, legacyMaterial = legacyMask, hud = true))
        assertFalse(resolveLegacySpecularMode(pbr = null, legacyMaterial = legacyMask, hud = true))
        assertFalse(resolveDiffuseAlphaEmissiveMask(pbr = null, legacyMaterial = legacyEmissive, hud = true))
        assertFalse(resolveLegacyNormalUv(pbr = null, legacyMaterial = legacyMask, hud = true))
        assertEquals(
            LitMaterial.LEGACY_PRIM_PBR,
            resolveEffectiveFacePbr(pbr = null, legacyMaterial = legacyMask, hud = true),
        )

        // Legacy HUD alpha modes route strictly to Filament's unlit HUD shader permutations.
        val opaqueResolved = AlphaResolver.resolve(
            hud = true,
            faceAlpha = 1f,
            textureHasAlpha = true,
            legacyAlphaMode = legacyNone.diffuseAlphaMode,
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = opaqueResolved,
                fullbright = false,
                glow = 0f,
                hud = true,
                allowLitBlend = true,
                allowLit = true,
            ),
        )

        val maskResolved = AlphaResolver.resolve(
            hud = true,
            faceAlpha = 1f,
            textureHasAlpha = true,
            legacyAlphaMode = legacyMask.diffuseAlphaMode,
            legacyAlphaCutoff = legacyMask.normalizedAlphaCutoff,
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = maskResolved,
                fullbright = false,
                glow = 0f,
                hud = true,
                allowLitBlend = true,
                allowLit = true,
            ),
        )
        assertEquals(128f / 255f, maskResolved.alphaCutoff, 1e-6f)

        val emissiveResolved = AlphaResolver.resolve(
            hud = true,
            faceAlpha = 1f,
            textureHasAlpha = true,
            legacyAlphaMode = legacyEmissive.diffuseAlphaMode,
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.selectFilamentFaceShader(
                resolvedAlpha = emissiveResolved,
                fullbright = false,
                glow = 0f,
                hud = true,
                allowLitBlend = true,
                allowLit = true,
            ),
        )
    }

    @Test
    fun resolveFaceDoubleSidedAlwaysEnablesDoubleSidedForHudAndPreservesPbrFlagForWorldFaces() {
        assertTrue(resolveFaceDoubleSided(hud = true, effectivePbrDoubleSided = false))
        assertTrue(resolveFaceDoubleSided(hud = true, effectivePbrDoubleSided = true))
        assertFalse(resolveFaceDoubleSided(hud = false, effectivePbrDoubleSided = false))
        assertTrue(resolveFaceDoubleSided(hud = false, effectivePbrDoubleSided = true))
    }

    @Test
    fun litMaterialKeysSeparateEmissiveMaskInstancesAcrossOpaqueMaskedAndBlend() {
        val face = app()
        val pbr = LitMaterial.LEGACY_PRIM_PBR
        val xform = TextureTransform()

        val opaqueOff = LitMaterialKey.ofOpaque(face, 1L, pbr, xform, 0L, xform, 0L, xform, 0L, xform, emissiveMask = false)
        val opaqueOn = LitMaterialKey.ofOpaque(face, 1L, pbr, xform, 0L, xform, 0L, xform, 0L, xform, emissiveMask = true)
        assertNotEquals(opaqueOff, opaqueOn)

        val maskedOff = LitMaterialKey.ofMasked(face, 1L, pbr, xform, 0L, xform, 0L, xform, 0L, xform, cutoff = 0.5f, emissiveMask = false)
        val maskedOn = LitMaterialKey.ofMasked(face, 1L, pbr, xform, 0L, xform, 0L, xform, 0L, xform, cutoff = 0.5f, emissiveMask = true)
        assertNotEquals(maskedOff, maskedOn)

        val blendOff = LitMaterialKey.ofBlend(face, 1L, pbr, xform, 0L, xform, 0L, xform, 0L, xform, emissiveMask = false)
        val blendOn = LitMaterialKey.ofBlend(face, 1L, pbr, xform, 0L, xform, 0L, xform, 0L, xform, emissiveMask = true)
        assertNotEquals(blendOff, blendOn)
    }

    @Test
    fun litMaterialKeysSeparateLegacyNormalUvInstancesAcrossOpaqueMaskedAndBlend() {
        val face = app()
        val pbr = LitMaterial.LEGACY_PRIM_PBR
        val xform = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)

        val opaqueGltf = LitMaterialKey.ofOpaque(face, 1L, pbr, xform, 2L, xform, 0L, xform, 0L, xform, legacyNormalUv = false)
        val opaqueLegacy = LitMaterialKey.ofOpaque(face, 1L, pbr, xform, 2L, xform, 0L, xform, 0L, xform, legacyNormalUv = true)
        assertNotEquals(opaqueGltf, opaqueLegacy)

        val maskedGltf = LitMaterialKey.ofMasked(face, 1L, pbr, xform, 2L, xform, 0L, xform, 0L, xform, cutoff = 0.5f, legacyNormalUv = false)
        val maskedLegacy = LitMaterialKey.ofMasked(face, 1L, pbr, xform, 2L, xform, 0L, xform, 0L, xform, cutoff = 0.5f, legacyNormalUv = true)
        assertNotEquals(maskedGltf, maskedLegacy)

        val blendGltf = LitMaterialKey.ofBlend(face, 1L, pbr, xform, 2L, xform, 0L, xform, 0L, xform, legacyNormalUv = false)
        val blendLegacy = LitMaterialKey.ofBlend(face, 1L, pbr, xform, 2L, xform, 0L, xform, 0L, xform, legacyNormalUv = true)
        assertNotEquals(blendGltf, blendLegacy)
    }

    @Test
    fun litShadersDeclareEmissiveMaskAndAddDiffuseAlphaEmissiveBeforeAssignment() {
        for (name in listOf("prim_lit.mat", "prim_lit_mask.mat", "prim_lit_blend.mat")) {
            val src = mat(name)
            assertTrue("$name: uEmissiveMask parameter", src.contains("{ type : float,  name : uEmissiveMask }"))
            val guardIdx = src.indexOf("if (materialParams.uEmissiveMask > 0.5)")
            val addIdx = src.indexOf("emissive += c.rgb * tex.a;")
            val assignIdx = src.indexOf("material.emissive = vec4(emissive, 1.0);")
            assertTrue("$name: uEmissiveMask guard present", guardIdx >= 0)
            assertTrue("$name: emissive += c.rgb * tex.a present after guard", addIdx > guardIdx)
            assertTrue("$name: emissive mask additive precedes material.emissive assignment", addIdx < assignIdx)
        }
    }

    @Test
    fun litMaterialKeysSeparateDistinctNormalOcclusionAndEmissiveScalars() {
        val face = app()
        val xform = TextureTransform()
        val basePbr = ResolvedPbr.resolve(null, null)
        val scaledNormal = basePbr.copy(normalScale = 0.25f)
        val scaledOcclusion = basePbr.copy(occlusionStrength = 0.4f)
        val scaledEmissive = basePbr.copy(emissiveStrength = 3.0f)

        assertNotEquals(
            LitMaterialKey.ofOpaque(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform),
            LitMaterialKey.ofOpaque(face, 1L, scaledNormal, xform, 2L, xform, 3L, xform, 4L, xform),
        )
        assertNotEquals(
            LitMaterialKey.ofOpaque(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform),
            LitMaterialKey.ofOpaque(face, 1L, scaledOcclusion, xform, 2L, xform, 3L, xform, 4L, xform),
        )
        assertNotEquals(
            LitMaterialKey.ofOpaque(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform),
            LitMaterialKey.ofOpaque(face, 1L, scaledEmissive, xform, 2L, xform, 3L, xform, 4L, xform),
        )

        assertNotEquals(
            LitMaterialKey.ofMasked(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform, cutoff = 0.5f),
            LitMaterialKey.ofMasked(face, 1L, scaledNormal, xform, 2L, xform, 3L, xform, 4L, xform, cutoff = 0.5f),
        )
        assertNotEquals(
            LitMaterialKey.ofMasked(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform, cutoff = 0.5f),
            LitMaterialKey.ofMasked(face, 1L, scaledOcclusion, xform, 2L, xform, 3L, xform, 4L, xform, cutoff = 0.5f),
        )
        assertNotEquals(
            LitMaterialKey.ofMasked(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform, cutoff = 0.5f),
            LitMaterialKey.ofMasked(face, 1L, scaledEmissive, xform, 2L, xform, 3L, xform, 4L, xform, cutoff = 0.5f),
        )

        assertNotEquals(
            LitMaterialKey.ofBlend(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform),
            LitMaterialKey.ofBlend(face, 1L, scaledNormal, xform, 2L, xform, 3L, xform, 4L, xform),
        )
        assertNotEquals(
            LitMaterialKey.ofBlend(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform),
            LitMaterialKey.ofBlend(face, 1L, scaledOcclusion, xform, 2L, xform, 3L, xform, 4L, xform),
        )
        assertNotEquals(
            LitMaterialKey.ofBlend(face, 1L, basePbr, xform, 2L, xform, 3L, xform, 4L, xform),
            LitMaterialKey.ofBlend(face, 1L, scaledEmissive, xform, 2L, xform, 3L, xform, 4L, xform),
        )
    }

    @Test
    fun resolveLitEmissiveAppliesHdrEmissiveStrengthOnCpu() {
        val pbr = ResolvedPbr.resolve(null, null).copy(
            emissive = floatArrayOf(0.5f, 0.25f, 1.0f),
            emissiveStrength = 4.0f,
        )
        val uEmissive = LitMaterial.resolveLitEmissive(pbr)
        assertEquals(2.0f, uEmissive[0], 1e-6f)
        assertEquals(1.0f, uEmissive[1], 1e-6f)
        assertEquals(4.0f, uEmissive[2], 1e-6f)

        val negativeStrength = pbr.copy(emissiveStrength = -2.0f)
        val clamped = LitMaterial.resolveLitEmissive(negativeStrength)
        assertEquals(0f, clamped[0], 1e-6f)
        assertEquals(0f, clamped[1], 1e-6f)
        assertEquals(0f, clamped[2], 1e-6f)
    }

    @Test
    fun litShadersApplyNormalScaleBeforeNormalizeAndMixOcclusionStrength() {
        for (name in listOf("prim_lit.mat", "prim_lit_mask.mat", "prim_lit_blend.mat")) {
            val src = mat(name)
            assertTrue("$name: uNormalScale parameter", src.contains("{ type : float,  name : uNormalScale }"))
            assertTrue("$name: uOcclusionStrength parameter", src.contains("{ type : float,  name : uOcclusionStrength }"))
            val scaleIdx = src.indexOf("n.xy *= materialParams.uNormalScale;")
            val normIdx = src.indexOf("material.normal = normalize(n);")
            assertTrue("$name: normal XY scaling present", scaleIdx >= 0)
            assertTrue("$name: normal XY scaling precedes normalize(n)", normIdx > scaleIdx)
            assertTrue(
                "$name: occlusion mixes with uOcclusionStrength",
                src.contains("material.ambientOcclusion = mix(1.0, packedOcc, materialParams.uOcclusionStrength);") &&
                    src.contains("material.ambientOcclusion = mix(1.0, occSample, materialParams.uOcclusionStrength);"),
            )
        }
    }

    @Test
    fun legacySpecularRoutingRespectsGltfPrecedenceAndHudExclusion() {
        val legacySpecUuid = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val gltfMrUuid = UUID.fromString("bbbbbbbb-5555-6666-7777-888888888888")
        val specXform = TextureTransform(offsetU = 0.2f, offsetV = -0.1f, scaleU = 3f, scaleV = 2f, rotation = 0.5f)
        val legacy = LegacyMaterial(
            specMap = legacySpecUuid,
            specTransform = specXform,
            specColorR = 0.8f,
            specColorG = 0.5f,
            specColorB = 0.2f,
            specExp = 180,
            envIntensity = 96,
        )

        // Non-HUD legacy face routes SpecMap into the MR slot and enables legacy specular mode.
        assertEquals(legacySpecUuid, resolveEffectiveMrOrSpecTextureId(pbr = null, legacyMaterial = legacy, hud = false))
        assertTrue(resolveLegacySpecularMode(pbr = null, legacyMaterial = legacy, hud = false))
        val fromLegacy = resolveEffectiveFacePbr(pbr = null, legacyMaterial = legacy, hud = false)
        assertEquals(legacySpecUuid, fromLegacy.legacySpecular?.specMap)
        assertEquals(specXform, fromLegacy.legacySpecular?.specTransform)

        // HUD faces skip legacy specular resolution entirely.
        assertNull(resolveEffectiveMrOrSpecTextureId(pbr = null, legacyMaterial = legacy, hud = true))
        assertFalse(resolveLegacySpecularMode(pbr = null, legacyMaterial = legacy, hud = true))
        assertNull(resolveEffectiveFacePbr(pbr = null, legacyMaterial = legacy, hud = true).legacySpecular)

        // Explicit glTF PBR (with or without MR texture) strictly overrides legacy SpecMap.
        val gltfNoMr = ResolvedPbr.resolve(null, null)
        assertNull(resolveEffectiveMrOrSpecTextureId(pbr = gltfNoMr, legacyMaterial = legacy, hud = false))
        assertFalse(resolveLegacySpecularMode(pbr = gltfNoMr, legacyMaterial = legacy, hud = false))
        assertNull(resolveEffectiveFacePbr(pbr = gltfNoMr, legacyMaterial = legacy, hud = false).legacySpecular)

        val gltfWithMr = gltfNoMr.copy(textures = mapOf(TextureSlot.METALLIC_ROUGHNESS to gltfMrUuid))
        assertEquals(gltfMrUuid, resolveEffectiveMrOrSpecTextureId(pbr = gltfWithMr, legacyMaterial = legacy, hud = false))
        assertFalse(resolveLegacySpecularMode(pbr = gltfWithMr, legacyMaterial = legacy, hud = false))
    }

    @Test
    fun litMaterialKeysSeparateLegacySpecularInstancesAcrossOpaqueMaskedAndBlend() {
        val face = app()
        val xform = TextureTransform(offsetU = 0.1f, scaleU = 2f, scaleV = 2f)
        val gltfPbr = LitMaterial.LEGACY_PRIM_PBR
        val legacyBase = LegacyMaterial(
            specColorR = 1.0f,
            specColorG = 0.8f,
            specColorB = 0.6f,
            specExp = 128,
            envIntensity = 64,
        )
        val legacyPbr = legacyBase.toDielectricPbr()
        val legacyDiffColor = legacyBase.copy(specColorB = 0.2f).toDielectricPbr()
        val legacyDiffExp = legacyBase.copy(specExp = 220).toDielectricPbr()
        val legacyDiffEnv = legacyBase.copy(envIntensity = 200).toDielectricPbr()

        // Opaque cache separation
        val opaqueGltf = LitMaterialKey.ofOpaque(face, 1L, gltfPbr, xform, 0L, xform, 5L, xform, 0L, xform)
        val opaqueLegacy = LitMaterialKey.ofOpaque(face, 1L, legacyPbr, xform, 0L, xform, 5L, xform, 0L, xform)
        assertNotEquals(opaqueGltf, opaqueLegacy)
        assertNotEquals(opaqueLegacy, LitMaterialKey.ofOpaque(face, 1L, legacyDiffColor, xform, 0L, xform, 5L, xform, 0L, xform))
        assertNotEquals(opaqueLegacy, LitMaterialKey.ofOpaque(face, 1L, legacyDiffExp, xform, 0L, xform, 5L, xform, 0L, xform))
        assertNotEquals(opaqueLegacy, LitMaterialKey.ofOpaque(face, 1L, legacyDiffEnv, xform, 0L, xform, 5L, xform, 0L, xform))

        // Masked cache separation
        val maskedGltf = LitMaterialKey.ofMasked(face, 1L, gltfPbr, xform, 0L, xform, 5L, xform, 0L, xform, cutoff = 0.5f)
        val maskedLegacy = LitMaterialKey.ofMasked(face, 1L, legacyPbr, xform, 0L, xform, 5L, xform, 0L, xform, cutoff = 0.5f)
        assertNotEquals(maskedGltf, maskedLegacy)
        assertNotEquals(maskedLegacy, LitMaterialKey.ofMasked(face, 1L, legacyDiffColor, xform, 0L, xform, 5L, xform, 0L, xform, cutoff = 0.5f))
        assertNotEquals(maskedLegacy, LitMaterialKey.ofMasked(face, 1L, legacyDiffExp, xform, 0L, xform, 5L, xform, 0L, xform, cutoff = 0.5f))
        assertNotEquals(maskedLegacy, LitMaterialKey.ofMasked(face, 1L, legacyDiffEnv, xform, 0L, xform, 5L, xform, 0L, xform, cutoff = 0.5f))

        // Blend cache separation
        val blendGltf = LitMaterialKey.ofBlend(face, 1L, gltfPbr, xform, 0L, xform, 5L, xform, 0L, xform)
        val blendLegacy = LitMaterialKey.ofBlend(face, 1L, legacyPbr, xform, 0L, xform, 5L, xform, 0L, xform)
        assertNotEquals(blendGltf, blendLegacy)
        assertNotEquals(blendLegacy, LitMaterialKey.ofBlend(face, 1L, legacyDiffColor, xform, 0L, xform, 5L, xform, 0L, xform))
        assertNotEquals(blendLegacy, LitMaterialKey.ofBlend(face, 1L, legacyDiffExp, xform, 0L, xform, 5L, xform, 0L, xform))
        assertNotEquals(blendLegacy, LitMaterialKey.ofBlend(face, 1L, legacyDiffEnv, xform, 0L, xform, 5L, xform, 0L, xform))
    }

    @Test
    fun litMaterialKeyFactoriesDifferOnlyInMaskedBlendedAndCutoff() {
        val face = FaceAppearance(
            textureId = UUID(1, 2),
            color = floatArrayOf(0.2f, 0.4f, 0.6f, 0.8f),
            repeatU = 2.5f,
            repeatV = 3.5f,
            glow = 0.35f,
            offsetU = 0.15f,
            offsetV = -0.25f,
            rotation = 0.75f,
        )
        val legacySpec = LegacyMaterial(
            specColorR = 0.9f,
            specColorG = 0.7f,
            specColorB = 0.5f,
            specExp = 192,
            envIntensity = 80,
        )
        val pbr = ResolvedPbr.resolve(null, null).copy(
            roughness = 0.33f,
            metallic = 0.77f,
            baseColor = floatArrayOf(0.11f, 0.22f, 0.33f, 0.44f),
            emissive = floatArrayOf(0.55f, 0.66f, 0.77f),
            doubleSided = true,
            normalScale = 0.6f,
            occlusionStrength = 0.45f,
            emissiveStrength = 2.5f,
            legacySpecular = legacySpec.toDielectricPbr().legacySpecular,
        )
        val khrBase = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 1.5f, scaleV = 2.5f, rotation = 0.3f)
        val khrNormal = TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 2.0f, scaleV = 3.0f, rotation = 0.6f)
        val khrMr = TextureTransform(offsetU = 0.5f, offsetV = 0.6f, scaleU = 2.5f, scaleV = 3.5f, rotation = 0.9f)
        val khrEmissive = TextureTransform(offsetU = 0.7f, offsetV = 0.8f, scaleU = 3.0f, scaleV = 4.0f, rotation = 1.2f)
        val khrOcclusion = TextureTransform(offsetU = 0.2f, offsetV = 0.3f, scaleU = 1.2f, scaleV = 1.8f, rotation = 0.4f)

        val opaque = LitMaterialKey.ofOpaque(
            app = face,
            textureNative = 11L,
            resolved = pbr,
            khrBase = khrBase,
            normalNative = 22L,
            khrNormal = khrNormal,
            mrNative = 33L,
            khrMr = khrMr,
            emissiveNative = 44L,
            khrEmissive = khrEmissive,
            emissiveMask = true,
            legacyNormalUv = true,
            normalMapIsRg8 = true,
            baseTextureRequiresShaderSrgbDecode = true,
            emissiveTextureRequiresShaderSrgbDecode = true,
            isolationKey = 99L,
            occlusionNative = 55L,
            khrOcclusion = khrOcclusion,
        )
        val masked = LitMaterialKey.ofMasked(
            app = face,
            textureNative = 11L,
            resolved = pbr,
            khrBase = khrBase,
            normalNative = 22L,
            khrNormal = khrNormal,
            mrNative = 33L,
            khrMr = khrMr,
            emissiveNative = 44L,
            khrEmissive = khrEmissive,
            cutoff = 0.42f,
            emissiveMask = true,
            legacyNormalUv = true,
            normalMapIsRg8 = true,
            baseTextureRequiresShaderSrgbDecode = true,
            emissiveTextureRequiresShaderSrgbDecode = true,
            isolationKey = 99L,
            occlusionNative = 55L,
            khrOcclusion = khrOcclusion,
        )
        val blend = LitMaterialKey.ofBlend(
            app = face,
            textureNative = 11L,
            resolved = pbr,
            khrBase = khrBase,
            normalNative = 22L,
            khrNormal = khrNormal,
            mrNative = 33L,
            khrMr = khrMr,
            emissiveNative = 44L,
            khrEmissive = khrEmissive,
            emissiveMask = true,
            legacyNormalUv = true,
            normalMapIsRg8 = true,
            baseTextureRequiresShaderSrgbDecode = true,
            emissiveTextureRequiresShaderSrgbDecode = true,
            isolationKey = 99L,
            occlusionNative = 55L,
            khrOcclusion = khrOcclusion,
        )

        assertFalse(opaque.masked)
        assertFalse(opaque.blended)
        assertEquals(0f, opaque.cutoff, 0f)
        assertTrue(opaque.legacySpecularMode)
        assertTrue(opaque.baseTextureRequiresShaderSrgbDecode)
        assertTrue(opaque.emissiveTextureRequiresShaderSrgbDecode)
        assertEquals(55L, opaque.occlusionNative)
        assertEquals(khrOcclusion, opaque.khrOcclusion)

        assertTrue(masked.masked)
        assertFalse(masked.blended)
        assertEquals(0.42f, masked.cutoff, 0f)

        assertFalse(blend.masked)
        assertTrue(blend.blended)
        assertEquals(0f, blend.cutoff, 0f)

        assertEquals(opaque, masked.copy(masked = false, cutoff = 0f))
        assertEquals(opaque, blend.copy(blended = false))

        // Short arrays and null legacySpecular fallbacks remain identical across all three factories.
        val shortFace = app(color = floatArrayOf(0.25f))
        val shortPbr = ResolvedPbr.resolve(null, null).copy(
            baseColor = floatArrayOf(),
            emissive = floatArrayOf(0.5f),
            legacySpecular = null,
        )
        val xform = TextureTransform()
        val shortOpaque = LitMaterialKey.ofOpaque(shortFace, 1L, shortPbr, xform, 2L, xform, 3L, xform, 4L, xform)
        val shortMasked = LitMaterialKey.ofMasked(shortFace, 1L, shortPbr, xform, 2L, xform, 3L, xform, 4L, xform, cutoff = 0.6f)
        val shortBlend = LitMaterialKey.ofBlend(shortFace, 1L, shortPbr, xform, 2L, xform, 3L, xform, 4L, xform)

        assertEquals(0.25f, shortOpaque.colorR, 0f)
        assertEquals(1f, shortOpaque.colorG, 0f)
        assertEquals(1f, shortOpaque.baseColorR, 0f)
        assertEquals(0.5f, shortOpaque.emissiveR, 0f)
        assertEquals(0f, shortOpaque.emissiveG, 0f)
        assertFalse(shortOpaque.legacySpecularMode)
        assertEquals(1f, shortOpaque.specColorR, 0f)
        assertEquals(0f, shortOpaque.specExp, 0f)
        assertEquals(0f, shortOpaque.envIntensity, 0f)
        assertEquals(shortOpaque, shortMasked.copy(masked = false, cutoff = 0f))
        assertEquals(shortOpaque, shortBlend.copy(blended = false))
    }

    @Test
    fun litShadersReuseMetallicRoughnessSlotForLegacySpecularWithinSevenSamplerBudget() {
        val samplerRegex = Regex("""type\s*:\s*sampler2d\b""")
        for (name in listOf("prim_lit.mat", "prim_lit_mask.mat", "prim_lit_blend.mat")) {
            val src = mat(name)
            val samplerCount = samplerRegex.findAll(src).count()
            assertTrue("$name must stay within <= 10 sampler2d FL1 budget (found $samplerCount)", samplerCount <= 10)
            assertEquals("$name expected exactly 8 sampler2d parameters (9 total user samplers with uLocalProbeMap)", 8, samplerCount)

            assertTrue("$name: uLegacySpecularMode uniform", src.contains("{ type : float,  name : uLegacySpecularMode }"))
            assertTrue("$name: uSpecColor uniform", src.contains("{ type : float3, name : uSpecColor }"))
            assertTrue("$name: uSpecExp uniform", src.contains("{ type : float,  name : uSpecExp }"))
            assertTrue("$name: uEnvIntensity uniform", src.contains("{ type : float,  name : uEnvIntensity }"))

            // Normal-map alpha glossiness must be captured before prepareMaterial(material).
            val normalAlphaIdx = src.indexOf("normalAlpha = normalSample.a;")
            val prepareIdx = src.indexOf("prepareMaterial(material);")
            assertTrue("$name: normalAlpha captured from normalSample.a", normalAlphaIdx >= 0)
            assertTrue("$name: normalAlpha captured before prepareMaterial", normalAlphaIdx < prepareIdx)

            // Legacy specular branch must reuse uMetallicRoughnessMap with teUv and clamp roughness >= 0.08.
            assertTrue("$name: uLegacySpecularMode branch present", src.contains("if (materialParams.uLegacySpecularMode > 0.5)"))
            assertTrue(
                "$name: legacy spec UV uses teUv with uKhrMrXform/uKhrMrRotation",
                src.contains("vec2 specUv = teUv(rawUv, materialParams.uKhrMrXform.zw, materialParams.uKhrMrXform.xy, materialParams.uKhrMrRotation);"),
            )
            assertTrue(
                "$name: legacy gloss decoupled from specPeak",
                src.contains("float gloss = clamp(materialParams.uSpecExp * normalAlpha, 0.0, 1.0);"),
            )
            assertFalse(
                "$name: legacy gloss must not multiply by specPeak",
                src.contains("materialParams.uSpecExp * normalAlpha * specPeak"),
            )
            assertTrue(
                "$name: legacy roughness clamps at MIN_DIELECTRIC_ROUGHNESS (0.08)",
                src.contains("material.roughness = clamp((1.0 - gloss) * (1.0 - 0.5 * env), 0.08, 1.0);"),
            )
            assertTrue(
                "$name: legacy reflectance computed from specPeak and env",
                src.contains("material.reflectance = clamp(0.5 * specPeak + 0.5 * env, 0.0, 1.0);"),
            )
            assertTrue(
                "$name: legacy specular chromaticity normalized from specTint and specPeak",
                src.contains("vec3 specChroma = (specPeak > 0.001) ? (specTint / specPeak) : vec3(1.0);"),
            )
            assertTrue(
                "$name: legacy specularColorFactor applies linearized specChroma",
                src.contains("material.specularColorFactor = srgbToLinear(clamp(specChroma, 0.0, 1.0));"),
            )
            assertFalse(
                "$name: legacy specularColorFactor must not be hardcoded to white",
                src.contains("material.specularColorFactor = vec3(1.0);"),
            )
        }

        // Extended Filament PBR materials (pbr_lit_ext_channels.glsl) must also decouple legacy gloss from specPeak
        // and preserve legacy specular chromaticity.
        for (extName in listOf("prim_lit_ext.mat", "prim_lit_ext_mask.mat", "prim_lit_ext_blend.mat")) {
            val extSrc = mat(extName)
            assertTrue(
                "$extName: legacy gloss decoupled from specPeak",
                extSrc.contains("float gloss = clamp(materialParams.uSpecExp * normalAlpha, 0.0, 1.0);"),
            )
            assertFalse(
                "$extName: legacy gloss must not multiply by specPeak",
                extSrc.contains("materialParams.uSpecExp * normalAlpha * specPeak"),
            )
            assertTrue(
                "$extName: legacy reflectance computed from specPeak and env",
                extSrc.contains("material.reflectance = clamp(0.5 * specPeak + 0.5 * env, 0.0, 1.0);"),
            )
            assertTrue(
                "$extName: legacy specular chromaticity normalized from specTint and specPeak",
                extSrc.contains("vec3 specChroma = (specPeak > 0.001) ? (specTint / specPeak) : vec3(1.0);"),
            )
            assertTrue(
                "$extName: legacy specularColorFactor applies linearized specChroma",
                extSrc.contains("material.specularColorFactor = srgbToLinear(clamp(specChroma, 0.0, 1.0));"),
            )
            assertFalse(
                "$extName: legacy specularColorFactor must not be hardcoded to white",
                extSrc.contains("material.specularColorFactor = vec3(1.0);"),
            )
        }

        // Translucent underwater fog must scale computed reflectance instead of overwriting it.
        val blendSrc = mat("prim_lit_blend.mat")
        assertTrue("prim_lit_blend.mat: underwater fog multiplies material.reflectance by sqrt(D)", blendSrc.contains("material.reflectance *= sqrt(D);"))
        assertFalse("prim_lit_blend.mat: underwater fog must not overwrite material.reflectance", blendSrc.contains("material.reflectance = 0.5 * sqrt(D);"))
    }

    @Test
    fun resolveOcclusionModeSelectsNonePackedOrmOrSeparate() {
        val id = TextureTransform()
        val scaled = TextureTransform(scaleU = 2f, scaleV = 2f)

        // No occlusion texture -> NONE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_NONE,
            LitMaterial.resolveOcclusionMode(
                hasLegacySpecular = false,
                occlusionStrength = 1f,
                mrNative = 10L,
                khrMr = id,
                occlusionNative = 0L,
                khrOcclusion = id,
            ),
            0f,
        )

        // Zero strength -> NONE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_NONE,
            LitMaterial.resolveOcclusionMode(
                hasLegacySpecular = false,
                occlusionStrength = 0f,
                mrNative = 10L,
                khrMr = id,
                occlusionNative = 10L,
                khrOcclusion = id,
            ),
            0f,
        )

        // Legacy specular disables glTF occlusion -> NONE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_NONE,
            LitMaterial.resolveOcclusionMode(
                hasLegacySpecular = true,
                occlusionStrength = 1f,
                mrNative = 10L,
                khrMr = id,
                occlusionNative = 10L,
                khrOcclusion = id,
            ),
            0f,
        )

        // Packed ORM (same texture handle and transform) -> PACKED_ORM.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_PACKED_ORM,
            LitMaterial.resolveOcclusionMode(
                hasLegacySpecular = false,
                occlusionStrength = 0.8f,
                mrNative = 10L,
                khrMr = scaled,
                occlusionNative = 10L,
                khrOcclusion = scaled,
            ),
            0f,
        )

        // Same texture handle but different transform -> SEPARATE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_SEPARATE,
            LitMaterial.resolveOcclusionMode(
                hasLegacySpecular = false,
                occlusionStrength = 0.8f,
                mrNative = 10L,
                khrMr = id,
                occlusionNative = 10L,
                khrOcclusion = scaled,
            ),
            0f,
        )

        // Distinct occlusion texture handle -> SEPARATE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_SEPARATE,
            LitMaterial.resolveOcclusionMode(
                hasLegacySpecular = false,
                occlusionStrength = 1f,
                mrNative = 10L,
                khrMr = id,
                occlusionNative = 20L,
                khrOcclusion = id,
            ),
            0f,
        )

        // Standalone occlusion texture (mrNative == 0L) -> SEPARATE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_SEPARATE,
            LitMaterial.resolveOcclusionMode(
                hasLegacySpecular = false,
                occlusionStrength = 1f,
                mrNative = 0L,
                khrMr = id,
                occlusionNative = 20L,
                khrOcclusion = id,
            ),
            0f,
        )
    }

    @Test
    fun litMaterialKeysSeparateOcclusionTextureAndTransformAcrossVariants() {
        val face = app()
        val id = TextureTransform()
        val altXf = TextureTransform(offsetU = 0.25f, scaleU = 2f, scaleV = 2f)
        val pbr = ResolvedPbr.resolve(null, null).copy(occlusionStrength = 0.9f)

        val oBase = LitMaterialKey.ofOpaque(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 5L, khrOcclusion = id)
        assertNotEquals(oBase, LitMaterialKey.ofOpaque(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 6L, khrOcclusion = id))
        assertNotEquals(oBase, LitMaterialKey.ofOpaque(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 5L, khrOcclusion = altXf))

        val mBase = LitMaterialKey.ofMasked(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 5L, khrOcclusion = id, cutoff = 0.5f)
        assertNotEquals(mBase, LitMaterialKey.ofMasked(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 6L, khrOcclusion = id, cutoff = 0.5f))
        assertNotEquals(mBase, LitMaterialKey.ofMasked(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 5L, khrOcclusion = altXf, cutoff = 0.5f))

        val bBase = LitMaterialKey.ofBlend(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 5L, khrOcclusion = id)
        assertNotEquals(bBase, LitMaterialKey.ofBlend(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 6L, khrOcclusion = id))
        assertNotEquals(bBase, LitMaterialKey.ofBlend(face, 1L, pbr, id, 2L, id, 3L, id, 4L, id, occlusionNative = 5L, khrOcclusion = altXf))
    }

    @Test
    fun allLitMaterialsEnableSpecularAaBentNormalAoAndPreservePostLightingBlending() {
        val depthWritingPostLightingBlending = mapOf(
            "prim_lit.mat" to "transparent",
            "prim_lit_instanced.mat" to "transparent",
            "prim_lit_mask.mat" to "transparent",
            "prim_lit_mask_instanced.mat" to "transparent",
            "prim_lit_ext.mat" to "transparent",
            "prim_lit_ext_instanced.mat" to "transparent",
            "prim_lit_ext_mask.mat" to "transparent",
            "prim_lit_ext_mask_instanced.mat" to "transparent",
            "prim_lit_ext_probe.mat" to "transparent",
            "prim_lit_ext_probe_instanced.mat" to "transparent",
            "prim_lit_ext_probe_mask.mat" to "transparent",
            "prim_lit_ext_probe_mask_instanced.mat" to "transparent",
            "prim_lit_ext_proj.mat" to "transparent",
            "prim_lit_ext_proj_instanced.mat" to "transparent",
            "prim_lit_ext_proj_mask.mat" to "transparent",
            "prim_lit_ext_proj_mask_instanced.mat" to "transparent",
            "prim_lit_ext_fl3.mat" to "transparent",
            "prim_lit_ext_fl3_instanced.mat" to "transparent",
            "prim_lit_ext_fl3_mask.mat" to "transparent",
            "prim_lit_ext_fl3_mask_instanced.mat" to "transparent",
            "terrain.mat" to "transparent",
            "prim_mirror.mat" to "transparent",
        )
        val transparentLitPolicies = mapOf(
            "prim_lit_blend.mat" to ("add" to "default"),
            "prim_lit_blend_2pass.mat" to ("add" to "default"),
            "prim_lit_ext_blend.mat" to ("add" to "default"),
            "prim_lit_ext_blend_2pass.mat" to ("add" to "default"),
            "prim_lit_ext_probe_blend.mat" to ("add" to "default"),
            "prim_lit_ext_probe_blend_2pass.mat" to ("add" to "default"),
            "prim_lit_ext_proj_blend.mat" to ("add" to "default"),
            "prim_lit_ext_proj_blend_2pass.mat" to ("add" to "default"),
            "prim_lit_ext_fl2_blend.mat" to ("add" to "default"),
            "prim_lit_ext_fl2_blend_2pass.mat" to ("add" to "default"),
            "prim_lit_ext_fl3_blend.mat" to ("add" to "default"),
            "prim_lit_ext_fl3_blend_2pass.mat" to ("add" to "default"),
            "water_lit.mat" to (null to "default"),
        )

        for ((name, expectedPostBlend) in depthWritingPostLightingBlending) {
            val parsed = MatFileParser.parse(mat(name))
            assertEquals("$name must use lit shadingModel", "lit", parsed.shadingModel)
            assertNotEquals("$name must write depth", false, parsed.depthWrite)
            val expectedReflections = if (name == "terrain.mat") "default" else "screenspace"
            assertEquals("$name reflections policy must match", expectedReflections, parsed.reflections)
            assertTrue("$name must enable specularAntiAliasing", parsed.specularAntiAliasing)
            assertEquals("$name must use canonical bentNormals specularAmbientOcclusion", "bentNormals", parsed.specularAmbientOcclusion)
            assertTrue("$name must enable multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
            assertEquals("$name must preserve postLightingBlending", expectedPostBlend, parsed.postLightingBlending)
        }

        for ((name, policy) in transparentLitPolicies) {
            val (expectedPostBlend, expectedReflections) = policy
            val parsed = MatFileParser.parse(mat(name))
            assertEquals("$name must use lit shadingModel", "lit", parsed.shadingModel)
            assertEquals("$name must disable depthWrite", false, parsed.depthWrite)
            assertEquals("$name reflections policy must match", expectedReflections, parsed.reflections)
            assertTrue("$name must enable specularAntiAliasing", parsed.specularAntiAliasing)
            assertNull("$name (depthWrite : false) must omit specularAmbientOcclusion", parsed.specularAmbientOcclusion)
            assertFalse("$name (depthWrite : false) must disable multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
            assertEquals("$name must preserve postLightingBlending", expectedPostBlend, parsed.postLightingBlending)
        }

        val lowTierConstrainedLitPostLightingBlending = mapOf(
            "prim_lit_low.mat" to "transparent",
            "prim_lit_low_instanced.mat" to "transparent",
            "prim_lit_mask_low.mat" to "transparent",
            "prim_lit_mask_low_instanced.mat" to "transparent",
            "terrain_low.mat" to "transparent",
        )

        for ((name, expectedPostBlend) in lowTierConstrainedLitPostLightingBlending) {
            val parsed = MatFileParser.parse(mat(name))
            assertEquals("$name must use lit shadingModel", "lit", parsed.shadingModel)
            assertNotEquals("$name must write depth", false, parsed.depthWrite)
            assertEquals("$name (CONSTRAINED low-tier) must omit screenspace reflections", "default", parsed.reflections)
            assertFalse("$name (CONSTRAINED low-tier) must omit specularAntiAliasing", parsed.specularAntiAliasing)
            assertNull("$name (CONSTRAINED low-tier) must omit specularAmbientOcclusion", parsed.specularAmbientOcclusion)
            assertFalse("$name (CONSTRAINED low-tier) must disable multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
            assertEquals("$name must preserve postLightingBlending", expectedPostBlend, parsed.postLightingBlending)
            assertFalse("$name must never list ssr in variantFilter", "ssr" in parsed.variantFilter)
        }

        val refractiveLitMaterials = mapOf(
            "prim_lit_refract.mat" to "solid",
            "prim_lit_refract_thin.mat" to "thin",
            "prim_lit_refract_fl2.mat" to "solid",
            "prim_lit_refract_thin_fl2.mat" to "thin",
        )
        for ((name, expectedRefractionType) in refractiveLitMaterials) {
            val parsed = MatFileParser.parse(mat(name))
            assertEquals("$name must use lit shadingModel", "lit", parsed.shadingModel)
            assertEquals("$name must use opaque blending", "opaque", parsed.blending)
            assertEquals("$name must enable screenspace refraction", "screenspace", parsed.refractionMode)
            assertEquals("$name must use $expectedRefractionType refractionType", expectedRefractionType, parsed.refractionType)
            assertEquals("$name must omit screenspace reflections", "default", parsed.reflections)
            assertTrue("$name must enable specularAntiAliasing", parsed.specularAntiAliasing)
            assertEquals("$name must preserve transparent postLightingBlending", "transparent", parsed.postLightingBlending)
        }

        val subsurfaceLitMaterials = mapOf(
            "avatar_skin_sss.mat" to "opaque",
            "avatar_skin_sss_mask.mat" to "masked",
        )
        for ((name, expectedBlending) in subsurfaceLitMaterials) {
            val parsed = MatFileParser.parse(mat(name))
            assertEquals("$name must use subsurface shadingModel", "subsurface", parsed.shadingModel)
            assertEquals("$name must use $expectedBlending blending", expectedBlending, parsed.blending)
            assertEquals("$name must use default reflections", "default", parsed.reflections)
            assertTrue("$name must enable specularAntiAliasing", parsed.specularAntiAliasing)
            assertEquals("$name must enable bentNormals specularAmbientOcclusion", "bentNormals", parsed.specularAmbientOcclusion)
            assertTrue("$name must enable multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
            assertEquals("$name must preserve transparent postLightingBlending", "transparent", parsed.postLightingBlending)
            assertFalse("$name must never list ssr in variantFilter", "ssr" in parsed.variantFilter)
        }

        // FL2 extended lit: depth-writing like the FL1 ext set, but default
        // reflections (probe/projector carry the reflection load at FL2).
        val featureLevel2LitMaterials = mapOf(
            "prim_lit_ext_fl2.mat" to "transparent",
            "prim_lit_ext_fl2_instanced.mat" to "transparent",
            "prim_lit_ext_fl2_mask.mat" to "transparent",
            "prim_lit_ext_fl2_mask_instanced.mat" to "transparent",
        )
        for ((name, expectedPostBlend) in featureLevel2LitMaterials) {
            val parsed = MatFileParser.parse(mat(name))
            assertEquals("$name must use lit shadingModel", "lit", parsed.shadingModel)
            assertNotEquals("$name must write depth", false, parsed.depthWrite)
            assertEquals("$name (FL2) must use default reflections", "default", parsed.reflections)
            assertTrue("$name must enable specularAntiAliasing", parsed.specularAntiAliasing)
            assertEquals("$name must use canonical bentNormals specularAmbientOcclusion", "bentNormals", parsed.specularAmbientOcclusion)
            assertTrue("$name must enable multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
            assertEquals("$name must preserve postLightingBlending", expectedPostBlend, parsed.postLightingBlending)
        }

        val allLitNames = depthWritingPostLightingBlending.keys +
            transparentLitPolicies.keys +
            featureLevel2LitMaterials.keys +
            lowTierConstrainedLitPostLightingBlending.keys +
            refractiveLitMaterials.keys +
            subsurfaceLitMaterials.keys
        val allMatFiles = materialsDir().listFiles { f -> f.isFile && f.extension == "mat" }.orEmpty()
        assertTrue("Expected at least ${allLitNames.size} lit materials in materials/", allMatFiles.size >= allLitNames.size)
        for (file in allMatFiles) {
            if (file.name in allLitNames) continue
            val parsed = MatFileParser.parse(mat(file.name))
            assertNotEquals("${file.name} should not be an unlisted lit material", "lit", parsed.shadingModel)
            assertFalse("${file.name} (unlit) must not enable specularAntiAliasing", parsed.specularAntiAliasing)
            assertNull("${file.name} (unlit) must not declare specularAmbientOcclusion", parsed.specularAmbientOcclusion)
            assertFalse("${file.name} (unlit) must not enable multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
        }
    }

    @Test
    fun litMaterialKeysSeparateKhrIorSpecularScalarsTextureTransformAndSrgbDecodeAcrossVariants() {
        val face = app()
        val id = TextureTransform()
        val altXf = TextureTransform(offsetU = 0.2f, offsetV = -0.1f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val basePbr = ResolvedPbr.resolve(null, null)
        val diffIor = basePbr.copy(ior = 2.0f)
        val diffSpecFactor = basePbr.copy(specularFactor = 0.45f)
        val diffSpecColor = basePbr.copy(specularColorFactor = floatArrayOf(0.9f, 0.5f, 0.25f))

        fun assertAllVariantsSeparated(
            pbrA: ResolvedPbr = basePbr,
            pbrB: ResolvedPbr = basePbr,
            specNativeA: Long = 7L,
            specNativeB: Long = 7L,
            specXfA: TextureTransform = id,
            specXfB: TextureTransform = id,
            srgbA: Boolean = false,
            srgbB: Boolean = false,
        ) {
            assertNotEquals(
                LitMaterialKey.ofOpaque(
                    face, 1L, pbrA, id, 2L, id, 3L, id, 4L, id,
                    specularNative = specNativeA, khrSpecular = specXfA, specularTextureRequiresShaderSrgbDecode = srgbA,
                ),
                LitMaterialKey.ofOpaque(
                    face, 1L, pbrB, id, 2L, id, 3L, id, 4L, id,
                    specularNative = specNativeB, khrSpecular = specXfB, specularTextureRequiresShaderSrgbDecode = srgbB,
                ),
            )
            assertNotEquals(
                LitMaterialKey.ofMasked(
                    face, 1L, pbrA, id, 2L, id, 3L, id, 4L, id,
                    specularNative = specNativeA, khrSpecular = specXfA, specularTextureRequiresShaderSrgbDecode = srgbA,
                    cutoff = 0.5f,
                ),
                LitMaterialKey.ofMasked(
                    face, 1L, pbrB, id, 2L, id, 3L, id, 4L, id,
                    specularNative = specNativeB, khrSpecular = specXfB, specularTextureRequiresShaderSrgbDecode = srgbB,
                    cutoff = 0.5f,
                ),
            )
            assertNotEquals(
                LitMaterialKey.ofBlend(
                    face, 1L, pbrA, id, 2L, id, 3L, id, 4L, id,
                    specularNative = specNativeA, khrSpecular = specXfA, specularTextureRequiresShaderSrgbDecode = srgbA,
                ),
                LitMaterialKey.ofBlend(
                    face, 1L, pbrB, id, 2L, id, 3L, id, 4L, id,
                    specularNative = specNativeB, khrSpecular = specXfB, specularTextureRequiresShaderSrgbDecode = srgbB,
                ),
            )
        }

        assertAllVariantsSeparated(pbrB = diffIor)
        assertAllVariantsSeparated(pbrB = diffSpecFactor)
        assertAllVariantsSeparated(pbrB = diffSpecColor)
        assertAllVariantsSeparated(specNativeB = 8L)
        assertAllVariantsSeparated(specXfB = altXf)
        assertAllVariantsSeparated(srgbB = true)
    }

    @Test
    fun glesResolvedFaceMaterialPropagatesKhrIorAndSpecularScalars() {
        val pbr = ResolvedPbr.resolve(null, null).copy(
            ior = 1.85f,
            specularFactor = 0.6f,
            specularColorFactor = floatArrayOf(0.9f, 0.7f, 0.4f),
        )
        val resolved = app.linkpoint.viewer.world.gles.resolveGlesFaceMaterial(
            pbr = pbr,
            legacyMaterial = null,
            isJelly = false,
        )
        assertEquals(1.85f, resolved.ior, 1e-6f)
        assertEquals(0.6f, resolved.specularFactor, 1e-6f)
        assertEquals(0.9f, resolved.specularColorR, 1e-6f)
        assertEquals(0.7f, resolved.specularColorG, 1e-6f)
        assertEquals(0.4f, resolved.specularColorB, 1e-6f)

        val fallback = app.linkpoint.viewer.world.gles.resolveGlesFaceMaterial(
            pbr = null,
            legacyMaterial = null,
            isJelly = false,
        )
        assertEquals(app.linkpoint.core.scene.GltfMaterial.DEFAULT_IOR, fallback.ior, 1e-6f)
        assertEquals(1f, fallback.specularFactor, 1e-6f)
        assertEquals(1f, fallback.specularColorR, 1e-6f)
        assertEquals(1f, fallback.specularColorG, 1e-6f)
        assertEquals(1f, fallback.specularColorB, 1e-6f)
    }

    @Test
    fun litPrimAndMirrorMaterialsSuppressIblViaAmbientOcclusionAndRestoreDiffuseSh() {
        val depthWritingProbeAndMirrorMaterials = setOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_mirror.mat",
        )
        val probeAndMirrorMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_mirror.mat",
        )
        for (name in probeAndMirrorMaterials) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            if (name in depthWritingProbeAndMirrorMaterials) {
                assertEquals("$name must keep bentNormals specularAmbientOcclusion", "bentNormals", parsed.specularAmbientOcclusion)
                assertTrue("$name must keep multiBounceAmbientOcclusion enabled", parsed.multiBounceAmbientOcclusion)
            } else {
                assertNull("$name (depthWrite : false) must omit specularAmbientOcclusion", parsed.specularAmbientOcclusion)
                assertFalse("$name (depthWrite : false) must disable multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
            }
            assertTrue("$name must declare uIblDiffuseSh0", src.contains("name : uIblDiffuseSh0"))
            assertTrue("$name must declare uIblDiffuseSh1", src.contains("name : uIblDiffuseSh1"))
            assertTrue("$name must declare uIblDiffuseSh2", src.contains("name : uIblDiffuseSh2"))
            assertTrue("$name must declare uIblDiffuseSh3", src.contains("name : uIblDiffuseSh3"))
            assertTrue("$name must evaluate non-negative 2-band diffuse SH", src.contains("evalShDiffuse(worldNormal)"))
            assertTrue("$name must apply Lagarde specular AO", src.contains("pbrSpecularAo("))
            assertTrue("$name must apply Jimenez multi-bounce AO", src.contains("pbrGtaoMultiBounce("))
            assertFalse(
                "$name must not attenuate material.reflectance in local box probe path",
                src.contains("material.reflectance *= sqrt(max(1.0 - probeBlend, 0.0));"),
            )
            assertFalse(
                "$name must not attenuate material.reflectance in planar mirror path",
                src.contains("material.reflectance *= sqrt(max(1.0 - mirrorBlend, 0.0));"),
            )
        }

        // Terrain must continue to opt out of local box probe evaluation.
        val rawTerrain = File(materialsDir(), "terrain.mat").readText()
        assertTrue("terrain.mat must preserve TERRAIN_SKIP_LOCAL_BOX_PROBE opt-out", rawTerrain.contains("#define TERRAIN_SKIP_LOCAL_BOX_PROBE 1"))
    }

    @Test
    fun litMaterialKeySeparatesSpecularChannelMaskAndRebindClearsSpecularFlag() {
        val face = app()
        val pbr = ResolvedPbr.resolve(null, null)
        val id = TextureTransform()
        val masks = listOf(0f, 1f, 2f, 3f)
        for (i in masks.indices) {
            for (j in i + 1 until masks.size) {
                assertNotEquals(
                    LitMaterialKey.ofOpaque(
                        face, 1L, pbr, id, 2L, id, 3L, id, 4L, id,
                        specularNative = 7L, khrSpecular = id, specularChannelMask = masks[i],
                    ),
                    LitMaterialKey.ofOpaque(
                        face, 1L, pbr, id, 2L, id, 3L, id, 4L, id,
                        specularNative = 7L, khrSpecular = id, specularChannelMask = masks[j],
                    ),
                )
                assertNotEquals(
                    LitMaterialKey.ofMasked(
                        face, 1L, pbr, id, 2L, id, 3L, id, 4L, id,
                        specularNative = 7L, khrSpecular = id, specularChannelMask = masks[i],
                        cutoff = 0.5f,
                    ),
                    LitMaterialKey.ofMasked(
                        face, 1L, pbr, id, 2L, id, 3L, id, 4L, id,
                        specularNative = 7L, khrSpecular = id, specularChannelMask = masks[j],
                        cutoff = 0.5f,
                    ),
                )
                assertNotEquals(
                    LitMaterialKey.ofBlend(
                        face, 1L, pbr, id, 2L, id, 3L, id, 4L, id,
                        specularNative = 7L, khrSpecular = id, specularChannelMask = masks[i],
                    ),
                    LitMaterialKey.ofBlend(
                        face, 1L, pbr, id, 2L, id, 3L, id, 4L, id,
                        specularNative = 7L, khrSpecular = id, specularChannelMask = masks[j],
                    ),
                )
            }
        }
        assertEquals(
            0f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = false,
                isLitMaterial = true,
                useFlagParam = "uUseSpecularMap",
                replacementRequiresShaderSrgbDecode = false,
            )!!,
            1e-6f,
        )
        assertEquals(
            1f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseSpecularMap",
                replacementRequiresShaderSrgbDecode = false,
            )!!,
            1e-6f,
        )
        assertEquals(
            2f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseSpecularMap",
                replacementRequiresShaderSrgbDecode = true,
            )!!,
            1e-6f,
        )
    }

    @Test
    fun litMaterialsDeclareSpecularChannelMaskWithoutAddingSamplers() {
        val litMats = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
        )
        val samplerRegex = Regex("""type\s*:\s*sampler(2d|Cubemap|2dArray)""")
        for (name in litMats) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            assertTrue("$name must declare uSpecularChannelMask", src.contains("name : uSpecularChannelMask"))
            assertTrue("$name must gate specular sampling on uSpecularChannelMask > 0.5", src.contains("uSpecularChannelMask > 0.5"))
            assertTrue("$name must gate specular alpha on bit 0", src.contains("mod(specMask, 2.0) > 0.5"))
            assertTrue("$name must gate specular RGB on bit 1", src.contains("specMask >= 1.5"))
            val samplerCount = samplerRegex.findAll(src).count()
            assertTrue("$name must stay within Filament FL1 9-sampler ceiling (found $samplerCount)", samplerCount <= 9)
            assertEquals("$name must keep variantFilter = [stereo, fog] without ssr", listOf("stereo", "fog"), parsed.variantFilter)
        }
    }

    @Test
    fun litShadersDeclareClearcoatAndSheenUniformsWithinSamplerBudgetAndZeroInLegacySpecular() {
        val litPrimMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
        )
        for (name in litPrimMaterials) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            val byName = parsed.parameters.associateBy { it.name }
            assertEquals("$name: uClearCoat must be float", "float", byName["uClearCoat"]?.type)
            assertEquals("$name: uClearCoatRoughness must be float", "float", byName["uClearCoatRoughness"]?.type)
            assertEquals("$name: uSheenColor must be float3", "float3", byName["uSheenColor"]?.type)
            assertEquals("$name: uSheenRoughness must be float", "float", byName["uSheenRoughness"]?.type)

            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue("$name: sampler count $samplerCount must stay at or below Filament FL1 limit (9)", samplerCount <= 9)

            val legacyIdx = src.indexOf("if (materialParams.uLegacySpecularMode > 0.5)")
            val elseIdx = src.indexOf("} else {", legacyIdx)
            assertTrue("$name: legacy specular branch present", legacyIdx >= 0 && elseIdx > legacyIdx)
            val legacyBranch = src.substring(legacyIdx, elseIdx)
            assertTrue("$name: legacy branch must zero material.clearCoat", legacyBranch.contains("material.clearCoat = 0.0;"))
            assertTrue("$name: legacy branch must zero material.clearCoatRoughness", legacyBranch.contains("material.clearCoatRoughness = 0.0;"))
            assertTrue("$name: legacy branch must zero material.sheenColor", legacyBranch.contains("material.sheenColor = vec3(0.0);"))
            assertTrue("$name: legacy branch must zero material.sheenRoughness", legacyBranch.contains("material.sheenRoughness = 0.0;"))

            val pbrBranch = src.substring(elseIdx)
            assertTrue("$name: PBR branch must assign material.clearCoat", pbrBranch.contains("material.clearCoat = clamp(materialParams.uClearCoat, 0.0, 1.0);"))
            assertTrue(
                "$name: PBR branch must assign material.clearCoatRoughness",
                pbrBranch.contains("material.clearCoatRoughness = clamp(materialParams.uClearCoatRoughness, 0.0, 1.0);"),
            )
            assertTrue(
                "$name: PBR branch must assign material.sheenColor",
                pbrBranch.contains("material.sheenColor = clamp(materialParams.uSheenColor, vec3(0.0), vec3(1.0));"),
            )
            assertTrue(
                "$name: PBR branch must assign material.sheenRoughness",
                pbrBranch.contains("material.sheenRoughness = clamp(materialParams.uSheenRoughness, 0.0, 1.0);"),
            )
        }
    }

    @Test
    fun litMaterialKeysSeparateClearcoatAndSheenScalarsAcrossVariants() {
        val face = app()
        val id = TextureTransform()
        val basePbr = ResolvedPbr.resolve(null, null)
        val diffClearcoat = basePbr.copy(clearcoatFactor = 0.75f)
        val diffClearcoatRough = basePbr.copy(clearcoatRoughnessFactor = 0.25f)
        val diffSheenColor = basePbr.copy(sheenColorFactor = floatArrayOf(0.8f, 0.4f, 0.2f))
        val diffSheenRough = basePbr.copy(sheenRoughnessFactor = 0.6f)

        for (other in listOf(diffClearcoat, diffClearcoatRough, diffSheenColor, diffSheenRough)) {
            assertNotEquals(
                LitMaterialKey.ofOpaque(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id),
                LitMaterialKey.ofOpaque(face, 1L, other, id, 2L, id, 3L, id, 4L, id),
            )
            assertNotEquals(
                LitMaterialKey.ofMasked(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id, cutoff = 0.5f),
                LitMaterialKey.ofMasked(face, 1L, other, id, 2L, id, 3L, id, 4L, id, cutoff = 0.5f),
            )
            assertNotEquals(
                LitMaterialKey.ofBlend(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id),
                LitMaterialKey.ofBlend(face, 1L, other, id, 2L, id, 3L, id, 4L, id),
            )
        }
    }

    @Test
    fun allLitShadersDeclareScalarAnisotropyWithinSamplerBudgetAndZeroInLegacySpecular() {
        val litPrimMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_lit_low.mat",
            "prim_lit_mask_low.mat",
            "prim_lit_ext.mat",
            "prim_lit_ext_mask.mat",
            "prim_lit_ext_blend.mat",
            "prim_lit_ext_blend_2pass.mat",
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_mask.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
        )
        for (name in litPrimMaterials) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            val byName = parsed.parameters.associateBy { it.name }
            assertEquals("$name: uAnisotropy must be float", "float", byName["uAnisotropy"]?.type)
            assertEquals("$name: uAnisotropyDirection must be float3", "float3", byName["uAnisotropyDirection"]?.type)

            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue("$name: sampler count $samplerCount must stay at or below Filament FL1 limit (9)", samplerCount <= 9)

            val legacyIdx = src.indexOf("if (materialParams.uLegacySpecularMode > 0.5)")
            val elseIdx = src.indexOf("} else {", legacyIdx)
            assertTrue("$name: legacy specular branch present", legacyIdx >= 0 && elseIdx > legacyIdx)
            val legacyBranch = src.substring(legacyIdx, elseIdx)
            assertTrue("$name: legacy branch must zero material.anisotropy", legacyBranch.contains("material.anisotropy = 0.0;"))
        }
    }

    @Test
    fun extendedPbrVariantsStayWithin9SamplersKeepStereoOnlyFilterAndSetClearcoatNormalBeforePrepareMaterial() {
        val extMats = listOf(
            "prim_lit_ext.mat",
            "prim_lit_ext_mask.mat",
            "prim_lit_ext_blend.mat",
            "prim_lit_ext_blend_2pass.mat",
        )
        for (name in extMats) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            val byName = parsed.parameters.associateBy { it.name }
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertEquals("$name must declare exactly 9 samplers", 9, samplerCount)
            assertEquals("$name must keep variantFilter = [stereo, fog] without ssr or vsm", listOf("stereo", "fog"), parsed.variantFilter)
            assertEquals("$name: uClearcoatMap must be sampler2d", "sampler2d", byName["uClearcoatMap"]?.type)
            assertEquals("$name: uClearcoatNormalMap must be sampler2d", "sampler2d", byName["uClearcoatNormalMap"]?.type)
            assertEquals("$name: uSheenMap must be sampler2d", "sampler2d", byName["uSheenMap"]?.type)
            assertEquals("$name: uAnisotropyMap must be sampler2d", "sampler2d", byName["uAnisotropyMap"]?.type)

            val materialFnStart = src.indexOf("void material(inout MaterialInputs material)")
            assertTrue("$name: material() entry point must exist", materialFnStart >= 0)
            val body = src.substring(materialFnStart)
            val ccNormalIdx = body.indexOf("material.clearCoatNormal =")
            val prepareIdx = body.indexOf("prepareMaterial(material);")
            assertTrue("$name: material.clearCoatNormal must be assigned strictly before prepareMaterial(material)", ccNormalIdx in 0 until prepareIdx)
        }

        val extProbeMats = listOf(
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_mask.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
        )
        for (name in extProbeMats) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            val byName = parsed.parameters.associateBy { it.name }
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertEquals("$name must declare exactly 9 samplers", 9, samplerCount)
            assertEquals("$name must keep variantFilter = [stereo, fog] without ssr or vsm", listOf("stereo", "fog"), parsed.variantFilter)
            assertEquals("$name: uClearcoatMap must be sampler2d", "sampler2d", byName["uClearcoatMap"]?.type)
            assertEquals("$name: uClearcoatNormalMap must be sampler2d", "sampler2d", byName["uClearcoatNormalMap"]?.type)
            assertEquals("$name: uSheenMap must be sampler2d", "sampler2d", byName["uSheenMap"]?.type)
            assertEquals("$name: uLocalProbeMap must be samplerCubemap", "samplerCubemap", byName["uLocalProbeMap"]?.type)
            assertNull("$name must replace uAnisotropyMap with uLocalProbeMap to stay within 9 samplers", byName["uAnisotropyMap"])
        }
    }

    @Test
    fun litMaterialKeysSeparateAnisotropyAndExtendedPbrTexturesAndTransforms() {
        val face = app()
        val id = TextureTransform()
        val xf = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 2f, scaleV = 2f, rotation = 0.5f)
        val basePbr = ResolvedPbr.resolve(null, null)

        val baseOpaque = LitMaterialKey.ofOpaque(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id)
        assertNotEquals(baseOpaque, LitMaterialKey.ofOpaque(face, 1L, basePbr.copy(anisotropyStrength = 0.5f), id, 2L, id, 3L, id, 4L, id))
        assertNotEquals(baseOpaque, LitMaterialKey.ofOpaque(face, 1L, basePbr.copy(anisotropyRotation = 0.7f), id, 2L, id, 3L, id, 4L, id))
        assertNotEquals(baseOpaque, LitMaterialKey.ofOpaque(face, 1L, basePbr.copy(clearcoatNormalScale = 0.5f), id, 2L, id, 3L, id, 4L, id))
        assertNotEquals(baseOpaque, LitMaterialKey.ofOpaque(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id, useExtendedPbr = true))
        assertNotEquals(baseOpaque, LitMaterialKey.ofOpaque(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id, localProbeId = 101L))
        assertNotEquals(
            LitMaterialKey.ofOpaque(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id, localProbeId = 101L),
            LitMaterialKey.ofOpaque(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id, localProbeId = 202L),
        )
        assertNotEquals(
            LitMaterialKey.ofOpaque(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id, useExtendedPbr = true, useExtendedPbrProbe = false),
            LitMaterialKey.ofOpaque(face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id, useExtendedPbr = true, useExtendedPbrProbe = true),
        )

        val extBase = LitMaterialKey.ofOpaque(
            face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id,
            useExtendedPbr = true,
            clearcoatNative = 10L, khrClearcoat = id, clearcoatChannelMask = 3f,
            clearcoatNormalNative = 11L, khrClearcoatNormal = id, clearcoatNormalMapIsRg8 = false,
            sheenNative = 12L, khrSheen = id, sheenChannelMask = 3f, sheenTextureRequiresShaderSrgbDecode = false,
            anisotropyNative = 13L, khrAnisotropy = id,
        )
        assertNotEquals(extBase, extBase.copy(clearcoatNative = 20L))
        assertNotEquals(extBase, extBase.copy(khrClearcoat = xf))
        assertNotEquals(extBase, extBase.copy(clearcoatChannelMask = 1f))
        assertNotEquals(extBase, extBase.copy(clearcoatNormalNative = 21L))
        assertNotEquals(extBase, extBase.copy(khrClearcoatNormal = xf))
        assertNotEquals(extBase, extBase.copy(clearcoatNormalMapIsRg8 = true))
        assertNotEquals(extBase, extBase.copy(sheenNative = 22L))
        assertNotEquals(extBase, extBase.copy(khrSheen = xf))
        assertNotEquals(extBase, extBase.copy(sheenChannelMask = 1f))
        assertNotEquals(extBase, extBase.copy(sheenTextureRequiresShaderSrgbDecode = true))
        assertNotEquals(extBase, extBase.copy(anisotropyNative = 23L))
        assertNotEquals(extBase, extBase.copy(khrAnisotropy = xf))

        // TextureRebindLogic handles uUseSheenMap (sRGB 1f/2f) and uUseClearcoatNormalMap (RG8 1f/2f)
        assertEquals(0f, TextureRebindLogic.resolveRebindUseFlag(false, true, "uUseSheenMap", false)!!, 1e-6f)
        assertEquals(1f, TextureRebindLogic.resolveRebindUseFlag(true, true, "uUseSheenMap", false)!!, 1e-6f)
        assertEquals(2f, TextureRebindLogic.resolveRebindUseFlag(true, true, "uUseSheenMap", true)!!, 1e-6f)
        assertEquals(0f, TextureRebindLogic.resolveRebindUseFlag(false, true, "uUseClearcoatNormalMap", false, false)!!, 1e-6f)
        assertEquals(1f, TextureRebindLogic.resolveRebindUseFlag(true, true, "uUseClearcoatNormalMap", false, false)!!, 1e-6f)
        assertEquals(2f, TextureRebindLogic.resolveRebindUseFlag(true, true, "uUseClearcoatNormalMap", false, true)!!, 1e-6f)
    }

    @Test
    fun renderTierPolicyGatesExtendedPbrVariantsAndRouterFallsBackWhenNotReady() {
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val standard = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val high = RenderTierPolicy.forTier(DeviceTier.HIGH_END)

        for (matName in listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
        )) {
            assertFalse("CONSTRAINED must disable $matName", constrained.isMaterialEnabled(matName))
            assertTrue("STANDARD must enable $matName", standard.isMaterialEnabled(matName))
            assertTrue("HIGH_END must enable $matName", high.isMaterialEnabled(matName))
            assertTrue(
                "Attaching $matName must trigger forceSync",
                WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(matName),
            )
        }

        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit_mask",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit_blend",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
            ),
        )
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND))

        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
            WorldRenderOptimization.selectLitExtShaderPath("prim_lit", hasExtendedTexture = true, extMaterialReady = true),
        )
        assertEquals(
            "prim_lit",
            WorldRenderOptimization.selectLitExtShaderPath("prim_lit", hasExtendedTexture = true, extMaterialReady = false),
        )
        assertEquals(
            "prim_lit",
            WorldRenderOptimization.selectLitExtShaderPath("prim_lit", hasExtendedTexture = false, extMaterialReady = true),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK,
            WorldRenderOptimization.selectLitExtShaderPath("prim_lit_mask", hasExtendedTexture = true, extMaterialReady = true),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath("prim_lit_blend", hasExtendedTexture = true, extMaterialReady = true),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath("prim_lit_blend_2pass", hasExtendedTexture = true, extMaterialReady = true),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit_blend_2pass",
                hasExtendedTexture = true,
                extMaterialReady = true,
                extTwoPassMaterialReady = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit_blend_2pass",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit_blend_2pass",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit_blend_2pass",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                "prim_lit_blend_2pass",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = false,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = true,
                supportsFeatureLevel3 = true,
                hasProjectorShadows = true,
                extFl3MaterialReady = true,
                extFl3TwoPassMaterialReady = true,
            ),
        )
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND))
        for (optionalExtMat in listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL3_BLEND_2PASS,
        )) {
            assertTrue(
                "Attaching $optionalExtMat must trigger forceSync",
                WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(optionalExtMat),
            )
        }
    }

    @Test
    fun featureLevelThreeExtendedPbrShadersDeclareShadowMapAndSsrWhileFl2RemainsUnchanged() {
        val fl3DepthWriting = setOf(
            "prim_lit_ext_fl3.mat",
            "prim_lit_ext_fl3_instanced.mat",
            "prim_lit_ext_fl3_mask.mat",
            "prim_lit_ext_fl3_mask_instanced.mat",
        )
        for (name in listOf(
            "prim_lit_ext_fl3.mat",
            "prim_lit_ext_fl3_instanced.mat",
            "prim_lit_ext_fl3_mask.mat",
            "prim_lit_ext_fl3_mask_instanced.mat",
            "prim_lit_ext_fl3_blend.mat",
            "prim_lit_ext_fl3_blend_2pass.mat",
        )) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            val byName = parsed.parameters.associateBy { it.name }
            val samplers = parsed.parameters.filter { it.type.startsWith("sampler") }.map { it.name }
            assertEquals("$name must declare featureLevel : 3", 3, parsed.featureLevel)
            assertEquals(
                "$name reflections must match FL3 policy",
                if (name in fl3DepthWriting) "screenspace" else "default",
                parsed.reflections,
            )
            assertEquals("$name must declare 12 user samplers", 12, samplers.size)
            assertEquals("sampler2d", byName["uAnisotropyMap"]?.type)
            assertEquals("samplerCubemap", byName["uLocalProbeMap"]?.type)
            assertEquals("sampler2d", byName["uProjMap"]?.type)
            assertEquals("sampler2d", byName["uProjShadowMap"]?.type)
            assertEquals("float", byName["uUseProjShadowMap"]?.type)
            assertEquals("float4", byName["uProjShadowTexelSize"]?.type)
            assertEquals("mat4", byName["uProjLightSpaceMatrix"]?.type)
            assertEquals("mat4", byName["uProjLightSpaceMatrix1"]?.type)
            assertTrue(
                "$name must wire slot 0 projector shadow sampling",
                src.contains("materialParams.uUseProjShadowMap > 0.5") &&
                    src.contains("materialParams.uProjLightSpaceMatrix,"),
            )
            assertTrue(
                "$name must wire slot 1 projector shadow sampling",
                src.contains("materialParams.uUseProjShadowMap > 1.5") &&
                    src.contains("materialParams.uProjLightSpaceMatrix1,"),
            )
        }

        // Verify FL2 variants remain strictly unchanged (11 samplers, default reflections, no shadow map).
        for (name in listOf(
            "prim_lit_ext_fl2.mat",
            "prim_lit_ext_fl2_instanced.mat",
            "prim_lit_ext_fl2_mask.mat",
            "prim_lit_ext_fl2_mask_instanced.mat",
            "prim_lit_ext_fl2_blend.mat",
            "prim_lit_ext_fl2_blend_2pass.mat",
        )) {
            val parsed = MatFileParser.parse(mat(name))
            val samplers = parsed.parameters.filter { it.type.startsWith("sampler") }.map { it.name }
            assertEquals("$name must remain featureLevel : 2", 2, parsed.featureLevel)
            assertEquals("$name must keep default reflections", "default", parsed.reflections)
            assertEquals("$name must keep 11 user samplers", 11, samplers.size)
            assertFalse("$name must not declare uProjShadowMap", "uProjShadowMap" in samplers)
        }
    }

    @Test
    fun extendedPbrAndRefractShadersIncludeAerialFogAboveWater() {
        val transparentExtMats = listOf("prim_lit_ext.mat", "prim_lit_ext_mask.mat", "prim_lit_refract.mat", "prim_lit_refract_thin.mat")
        val additiveMats = listOf("prim_lit_ext_blend.mat")
        for (name in transparentExtMats + additiveMats) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            val byName = parsed.parameters.associateBy { it.name }
            assertEquals("$name must include [stereo, fog] in variantFilter", listOf("stereo", "fog"), parsed.variantFilter)
            assertEquals("$name: uAerialFogParams must be float4", "float4", byName["uAerialFogParams"]?.type)
            assertEquals("$name: uAerialFogColor must be float3", "float3", byName["uAerialFogColor"]?.type)
            assertEquals("$name: uAerialFogInscatterColor must be float3", "float3", byName["uAerialFogInscatterColor"]?.type)
            assertEquals("$name: uAerialFogLightDirPower must be float4", "float4", byName["uAerialFogLightDirPower"]?.type)
            assertTrue(
                "$name must evaluate aerial fog above water",
                src.contains("materialParams.uAerialFogParams") && src.contains("if (fragPos.z > materialParams.uWaterHeight)"),
            )
        }
        for (name in transparentExtMats) {
            val src = mat(name)
            val parsed = MatFileParser.parse(src)
            assertEquals("$name must use transparent postLightingBlending", "transparent", parsed.postLightingBlending)
            assertTrue(
                "$name must composite aerial fog via postLightingColor transparent blend",
                src.contains("material.postLightingColor = vec4((postAdd * (1.0 - fogFactor) + fogColor * fogFactor) * exposure, fogFactor);"),
            )
        }
        val extBlendSrc = mat("prim_lit_ext_blend.mat")
        assertTrue(
            "prim_lit_ext_blend.mat must scale baseColor, emissive, reflectance, and postAdd by aerialTrans",
            extBlendSrc.contains("material.baseColor.rgb *= aerialTrans;") &&
                extBlendSrc.contains("material.emissive.rgb *= aerialTrans;") &&
                extBlendSrc.contains("material.reflectance *= sqrt(aerialTrans);") &&
                extBlendSrc.contains("postAdd *= aerialTrans;") &&
                extBlendSrc.contains("waterFogAdd = fogColor * fogFactor * c.a;"),
        )
        for (refractName in listOf("prim_lit_refract.mat", "prim_lit_refract_thin.mat")) {
            val refractSrc = mat(refractName)
            assertTrue(
                "$refractName must composite underwater fog via postLightingColor transparent blend",
                refractSrc.contains("(postAdd * D + srgbToLinear(materialParams.uWaterFogColor) * L) * exposure,") &&
                    refractSrc.contains("clamp(1.0 - D, 0.0, 1.0)"),
            )
            assertFalse(
                "$refractName must not double-attenuate baseColor or emissive in aerial or water fog",
                refractSrc.contains("material.baseColor.rgb *= aerialTrans;") ||
                    refractSrc.contains("material.emissive.rgb *= aerialTrans;") ||
                    refractSrc.contains("material.baseColor.rgb *= D;") ||
                    refractSrc.contains("material.emissive.rgb *= D;"),
            )
            assertFalse(
                "$refractName must not scale material.reflectance in fog (Filament rejects reflectance with ior)",
                refractSrc.contains("material.reflectance *="),
            )
        }
    }

    @Test
    fun refractShaderDeclaresPackedTransmissionThicknessAt9SamplersWithoutLocalProbe() {
        for (refractName in listOf("prim_lit_refract.mat", "prim_lit_refract_thin.mat")) {
            val src = mat(refractName)
            val parsed = MatFileParser.parse(src)
            val byName = parsed.parameters.associateBy { it.name }
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertEquals("$refractName must declare exactly 9 samplers (FL1 cap)", 9, samplerCount)
            assertEquals("$refractName: uTransmissionThicknessMap must be sampler2d", "sampler2d", byName["uTransmissionThicknessMap"]?.type)
            assertEquals("$refractName: uProjMap must remain present", "sampler2d", byName["uProjMap"]?.type)
            assertEquals("$refractName: uProjShadowMap must remain present", "sampler2d", byName["uProjShadowMap"]?.type)
            assertEquals("$refractName: uOcclusionMap must remain present", "sampler2d", byName["uOcclusionMap"]?.type)
            assertNull("$refractName: uLocalProbeMap must be omitted via PBR_LIT_SKIP_LOCAL_BOX_PROBE", byName["uLocalProbeMap"])

            assertEquals("float", byName["uUseTransmissionThicknessMap"]?.type)
            assertEquals("float", byName["uTransmissionThicknessChannelMask"]?.type)
            assertEquals("float4", byName["uKhrTransmissionXform"]?.type)
            assertEquals("float2", byName["uKhrTransmissionRotation"]?.type)
            assertEquals("float4", byName["uKhrThicknessXform"]?.type)
            assertEquals("float2", byName["uKhrThicknessRotation"]?.type)

            assertTrue(
                "$refractName must modulate material.transmission from R channel",
                src.contains("transmission *= ttTex.r;") && src.contains("material.transmission = clamp(transmission, 0.0, 1.0);"),
            )
            assertTrue(
                "$refractName must modulate material.thickness from G channel",
                src.contains("thickness *= ttTex.g;") && src.contains("material.thickness = max(thickness, 0.0);"),
            )
        }
    }

    @Test
    fun fl2RefractShadersEnableLocalProbeAndDiffuseShAt10Samplers() {
        for ((refractName, expectedType) in listOf(
            "prim_lit_refract_fl2.mat" to "solid",
            "prim_lit_refract_thin_fl2.mat" to "thin",
        )) {
            val src = mat(refractName)
            val parsed = MatFileParser.parse(src)
            val byName = parsed.parameters.associateBy { it.name }
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertEquals("$refractName must declare featureLevel : 2", 2, parsed.featureLevel)
            assertEquals("$refractName must declare exactly 10 user samplers (9 refractive + uLocalProbeMap)", 10, samplerCount)
            assertEquals("$refractName: uTransmissionThicknessMap must be sampler2d", "sampler2d", byName["uTransmissionThicknessMap"]?.type)
            assertEquals("$refractName: uLocalProbeMap must be samplerCubemap", "samplerCubemap", byName["uLocalProbeMap"]?.type)
            assertEquals("$refractName: uLocalProbeWeight must be float", "float", byName["uLocalProbeWeight"]?.type)
            assertEquals("$refractName: uIblDiffuseSh0 must be float3", "float3", byName["uIblDiffuseSh0"]?.type)
            assertEquals("$refractName: uIblDiffuseSh1 must be float3", "float3", byName["uIblDiffuseSh1"]?.type)
            assertEquals("$refractName: uIblDiffuseSh2 must be float3", "float3", byName["uIblDiffuseSh2"]?.type)
            assertEquals("$refractName: uIblDiffuseSh3 must be float3", "float3", byName["uIblDiffuseSh3"]?.type)
            assertTrue("$refractName must declare refractionType : $expectedType", src.contains("refractionType : $expectedType"))
            assertFalse("$refractName must not skip local box probe", src.contains("#define PBR_LIT_SKIP_LOCAL_BOX_PROBE 1"))
            assertTrue(
                "$refractName must include evalShDiffuse and local probe refractive IOR F0 path",
                src.contains("vec3 evalShDiffuse(") &&
                    src.contains("#ifdef PBR_LIT_REFRACTIVE") &&
                    src.contains("float probeIor = max(materialParams.uIor, 1.0);"),
            )
            if (expectedType == "thin") {
                assertFalse("$refractName must omit material.dispersion", src.contains("material.dispersion"))
            } else {
                assertTrue("$refractName must write material.dispersion", src.contains("material.dispersion = max(materialParams.uDispersion, 0.0);"))
            }
        }
    }

    @Test
    fun litMaterialKeyRefractSeparatesTransmissionThicknessAndRebindResetsUseFlag() {
        val face = app()
        val id = TextureTransform()
        val xf = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 2f, scaleV = 2f, rotation = 0.4f)
        val basePbr = ResolvedPbr.resolve(null, null).copy(transmissionFactor = 0.85f, thicknessFactor = 0.5f)

        val baseRefract = LitMaterialKey.ofRefract(
            face, 1L, basePbr, id, 2L, id, 3L, id, 4L, id,
            transmissionThicknessNative = 30L,
            khrTransmission = id,
            khrThickness = id,
            transmissionThicknessChannelMask = TransmissionThicknessChannelMask.TRANSMISSION_AND_THICKNESS,
        )
        assertNotEquals(baseRefract, baseRefract.copy(transmissionThicknessNative = 31L))
        assertNotEquals(baseRefract, baseRefract.copy(khrTransmission = xf))
        assertNotEquals(baseRefract, baseRefract.copy(khrThickness = xf))
        assertNotEquals(
            baseRefract,
            baseRefract.copy(transmissionThicknessChannelMask = TransmissionThicknessChannelMask.TRANSMISSION),
        )
        assertNotEquals(
            baseRefract,
            baseRefract.copy(transmissionThicknessChannelMask = TransmissionThicknessChannelMask.THICKNESS),
        )

        assertEquals(0f, TextureRebindLogic.resolveRebindUseFlag(false, true, "uUseTransmissionThicknessMap", false)!!, 1e-6f)
        assertEquals(1f, TextureRebindLogic.resolveRebindUseFlag(true, true, "uUseTransmissionThicknessMap", false)!!, 1e-6f)
    }

    @Test
    fun resolveLitEmissiveClampsHdrEmissiveUnderVisualComfortGlareCeiling() {
        val hdrPbr = ResolvedPbr.resolve(null, null).copy(
            emissive = floatArrayOf(1f, 0.8f, 0.6f),
            emissiveStrength = 10f,
        )
        val off = LitMaterial.resolveLitEmissive(hdrPbr, VisualComfortSettings.OFF)
        val comfort = LitMaterial.resolveLitEmissive(hdrPbr, VisualComfortSettings.COMFORT)
        val strict = LitMaterial.resolveLitEmissive(hdrPbr, VisualComfortSettings.STRICT)

        assertEquals(10f, off[0], 1e-4f)
        assertEquals(VisualComfortSettings.COMFORT.maxEmissiveStrength, comfort[0], 1e-4f)
        assertEquals(VisualComfortSettings.STRICT.maxEmissiveStrength, strict[0], 1e-4f)
        assertTrue(comfort[0] < off[0])
        assertTrue(strict[0] < comfort[0])
    }

    @Test
    fun allSixteenLocalProbeLitVariantsGateNativeIblAndEvaluateSecondaryClearcoatAndSheenLobes() {
        val coreLitProbeVariants = listOf(
            "prim_lit.mat",
            "prim_lit_instanced.mat",
            "prim_lit_mask.mat",
            "prim_lit_mask_instanced.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
        )
        val subsurfaceProbeVariants = listOf(
            "avatar_skin_sss.mat",
            "avatar_skin_sss_mask.mat",
        )
        val extProbeVariants = listOf(
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_instanced.mat",
            "prim_lit_ext_probe_mask.mat",
            "prim_lit_ext_probe_mask_instanced.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
        )
        val allFourteen = coreLitProbeVariants + subsurfaceProbeVariants + extProbeVariants
        assertEquals("Expected 14 FL1 lit local-probe variants", 14, allFourteen.size)

        for (fileName in allFourteen) {
            val expanded = mat(fileName)
            val parsed = MatFileParser.parse(expanded)
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue(
                "$fileName must stay within 9-sampler Filament FL1 budget (got $samplerCount)",
                samplerCount <= 9,
            )
            assertTrue(
                "$fileName must gate local probe replacement on uLocalProbeParams.w <= 0.5",
                expanded.contains("if (materialParams.uLocalProbeWeight > 0.001 && materialParams.uLocalProbeParams.w <= 0.5)"),
            )
            if (fileName in subsurfaceProbeVariants) {
                assertTrue(
                    "$fileName must guard clearcoat/sheen lobes with #ifndef PBR_LIT_SUBSURFACE",
                    expanded.contains("#define PBR_LIT_SUBSURFACE 1") && expanded.contains("#ifndef PBR_LIT_SUBSURFACE"),
                )
            } else {
                assertTrue(
                    "$fileName must evaluate analytic secondary-probe sheen IBL lobe via pbrSheenDfg",
                    expanded.contains("float probeSheenDfg = pbrSheenDfg(probeNdotV, probeSheenRoughness);") &&
                        expanded.contains("probeSheenScaling = clamp(1.0 - probeSheenMax * probeSheenDfg, 0.0, 1.0);"),
                )
                assertTrue(
                    "$fileName must evaluate analytic secondary-probe clearcoat IBL lobe with Fresnel attenuation (1.0 - Fc)",
                    expanded.contains("float probeCcFc = pbrClearCoatFresnel(probeCcNoV, probeCcStrength);") &&
                        expanded.contains("probeCcAttenuation = 1.0 - probeCcFc;") &&
                        expanded.contains("float probeBaseEnergyScale = probeSheenScaling * probeCcAttenuation;") &&
                        expanded.contains("probeContribution *= probeBaseEnergyScale;") &&
                        expanded.contains("probeDiffuseSh *= probeBaseEnergyScale;") &&
                        expanded.contains("postAdd += probeSheenContribution * probeCcAttenuation + probeCcContribution;"),
                )
                if (fileName in extProbeVariants) {
                    assertTrue(
                        "$fileName must transform material.clearCoatNormal via getWorldTangentFrame()",
                        expanded.contains("vec3 probeCcNormal = normalize(getWorldTangentFrame() * material.clearCoatNormal);"),
                    )
                } else {
                    assertTrue(
                        "$fileName must evaluate core clearcoat lobe with geometric world normal",
                        expanded.contains("vec3 probeCcNormal = getWorldGeometricNormalVector();"),
                    )
                }
            }
        }
    }

    @Test
    fun coreAndExtendedLocalProbeShadersShareSphericalAndBoxParallaxInclude() {
        val includeDir = File(materialsDir(), "include")
        val corePost = File(includeDir, "pbr_lit_normal_and_post.glsl").readText()
        val extPost = File(includeDir, "pbr_lit_ext_post.glsl").readText()
        assertTrue(
            "pbr_lit_normal_and_post.glsl must include shared pbr_local_probe_post.glsl",
            corePost.contains("//!include pbr_local_probe_post.glsl"),
        )
        assertTrue(
            "pbr_lit_ext_post.glsl must include shared pbr_local_probe_post.glsl",
            extPost.contains("//!include pbr_local_probe_post.glsl"),
        )

        val probeMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_mask.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
        )
        for (fileName in probeMaterials) {
            val expanded = mat(fileName)
            val parsed = MatFileParser.parse(expanded)
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue("$fileName must stay within 9 Filament FL1 samplers (got $samplerCount)", samplerCount <= 9)
            assertTrue(
                "$fileName must branch on materialParams.uLocalProbeParams.z > 0.5",
                expanded.contains("materialParams.uLocalProbeParams.z > 0.5"),
            )
            assertTrue(
                "$fileName must support radial ellipsoid smoothstep falloff and preserve box Chebyshev-norm falloff",
                expanded.contains("length(probeSignedNormPos)") &&
                    expanded.contains("max(abs(probeSignedNormPos.x), max(abs(probeSignedNormPos.y), abs(probeSignedNormPos.z)))") &&
                    expanded.contains("1.0 - smoothstep(0.85, 1.0, probeDistNorm)"),
            )
            assertTrue(
                "$fileName must implement quadratic ray-ellipsoid intersection and preserve box AABB slab intersection",
                expanded.contains("float probeDisc = probeB * probeB - probeA * probeC;") &&
                    expanded.contains("probeTHit = max((-probeB + sqrt(probeDisc)) / probeA, 0.0);") &&
                    expanded.contains("vec3 probeTLargest = max(probeTMax, probeTMin);"),
            )
            assertTrue(
                "$fileName must preserve analytic DFG BRDF, diffuse SH, and ambientOcclusion suppression",
                expanded.contains("vec3 probeContribution = probeBoxRadiance * probeBrdf * probeIblIntensity * probeSpecOcclusion * probeBlend;") &&
                    expanded.contains("vec3 probeDiffuseSh = (probeDiffuseColor / 3.14159265) * evalShDiffuse(worldNormal) * pbrGtaoMultiBounce(surfaceAo, probeDiffuseColor) * probeBlend;") &&
                    expanded.contains("material.ambientOcclusion *= max(1.0 - probeBlend, 0.0);"),
            )
        }
    }

    @Test
    fun postLightingDiffuseTermsAttenuateByTransmissionAcrossLitVariants() {
        val coreAndRefractive = listOf(
            "prim_lit.mat",
            "prim_lit_blend.mat",
            "prim_lit_refract.mat",
            "prim_lit_refract_fl2.mat",
            "prim_lit_refract_thin.mat",
            "prim_lit_refract_thin_fl2.mat",
            "terrain.mat",
            "terrain_low.mat",
            "avatar_skin_sss.mat",
            "avatar_skin_sss_mask.mat",
        )
        for (fileName in coreAndRefractive) {
            val expanded = mat(fileName)
            assertTrue(
                "$fileName must compute postDiffuseTransmissionScale with terrain/subsurface and refractive guards",
                expanded.contains("float postDiffuseTransmissionScale = 1.0;") &&
                    expanded.contains("#if !defined(TERRAIN_SKIP_LOCAL_BOX_PROBE) && !defined(PBR_LIT_SUBSURFACE)\n        postDiffuseTransmissionScale *= (1.0 - material.diffuseTransmission);\n#endif") &&
                    expanded.contains("#ifdef PBR_LIT_REFRACTIVE\n        postDiffuseTransmissionScale *= (1.0 - material.transmission);\n#endif"),
            )
            assertEquals(
                "$fileName must scale baseColor.rgb by postDiffuseTransmissionScale in both evalProjectorSlot calls",
                2,
                Regex("""material\.baseColor\.rgb \* postDiffuseTransmissionScale,""").findAll(expanded).count(),
            )
            assertTrue(
                "$fileName must scale amblitTerm by postDiffuseTransmissionScale",
                expanded.contains("* (material.baseColor.rgb / 3.14159265) * postDiffuseTransmissionScale"),
            )
        }

        val extendedVariants = listOf(
            "prim_lit_ext.mat",
            "prim_lit_ext_blend.mat",
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_proj.mat",
            "prim_lit_ext_fl2.mat",
            "prim_lit_ext_fl3.mat",
        )
        for (fileName in extendedVariants) {
            val expanded = mat(fileName)
            assertTrue(
                "$fileName must compute postDiffuseTransmissionScale from material.diffuseTransmission",
                expanded.contains("float postDiffuseTransmissionScale = 1.0 - material.diffuseTransmission;"),
            )
            assertEquals(
                "$fileName must scale baseColor.rgb by postDiffuseTransmissionScale in both evalProjectorSlot calls",
                2,
                Regex("""material\.baseColor\.rgb \* postDiffuseTransmissionScale,""").findAll(expanded).count(),
            )
            assertTrue(
                "$fileName must scale amblitTerm by postDiffuseTransmissionScale",
                expanded.contains("* (material.baseColor.rgb / 3.14159265) * postDiffuseTransmissionScale"),
            )
        }

        for (fileName in listOf(
            "prim_lit.mat",
            "prim_lit_blend.mat",
            "prim_lit_refract_fl2.mat",
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_blend.mat",
            "avatar_skin_sss.mat",
        )) {
            val expanded = mat(fileName)
            assertTrue(
                "$fileName must scale probeDiffuseColor by postDiffuseTransmissionScale before probeDiffuseSh",
                expanded.contains("vec3 probeDiffuseColor = c.rgb * (1.0 - material.metallic) * postDiffuseTransmissionScale;") &&
                    expanded.contains("vec3 probeDiffuseColor = material.baseColor.rgb * (1.0 - material.metallic) * postDiffuseTransmissionScale;") &&
                    expanded.contains("vec3 probeDiffuseSh = (probeDiffuseColor / 3.14159265) * evalShDiffuse(worldNormal) * pbrGtaoMultiBounce(surfaceAo, probeDiffuseColor) * probeBlend;"),
            )
        }
    }

    @Test
    fun bindUvRotationPrecomputesCosSinWithIdentityFastPathForZero() {
        val captured = mutableMapOf<String, Pair<Float, Float>>()
        val sink: (String, Float, Float) -> Unit = { name, x, y -> captured[name] = x to y }

        bindUvRotation("zero", 0f, sink)
        bindUvRotation("negZero", -0.0f, sink)
        bindUvRotation("quarterTurn", (Math.PI / 2.0).toFloat(), sink)
        bindUvRotation("halfTurn", Math.PI.toFloat(), sink)
        bindUvRotation("arbitrary", 0.73f, sink)

        // Exact identity (1f, 0f) without negative zero on fast path.
        assertEquals(1f.toBits(), captured["zero"]!!.first.toBits())
        assertEquals(0f.toBits(), captured["zero"]!!.second.toBits())
        assertEquals(1f.toBits(), captured["negZero"]!!.first.toBits())
        assertEquals(0f.toBits(), captured["negZero"]!!.second.toBits())

        assertEquals(0f, captured["quarterTurn"]!!.first, 1e-6f)
        assertEquals(1f, captured["quarterTurn"]!!.second, 1e-6f)

        assertEquals(-1f, captured["halfTurn"]!!.first, 1e-6f)
        assertEquals(0f, captured["halfTurn"]!!.second, 1e-6f)

        assertEquals(kotlin.math.cos(0.73).toFloat(), captured["arbitrary"]!!.first, 1e-6f)
        assertEquals(kotlin.math.sin(0.73).toFloat(), captured["arbitrary"]!!.second, 1e-6f)
    }
}
