package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

class GltfDispersionIridescenceSubsurfaceTest {
    private val defaultApp = FaceAppearance(
        textureId = UUID(0L, 0L),
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )
    private val identity = TextureTransform()

    @Test
    fun `resolveDispersion clamps negative and non-finite values to zero`() {
        assertEquals(0f, resolveDispersion(ResolvedPbr.resolve(GltfMaterial(), null)), 0f)
        assertEquals(0.65f, resolveDispersion(ResolvedPbr.resolve(GltfMaterial(dispersion = 0.65f), null)), 1e-6f)
        assertEquals(0f, resolveDispersion(ResolvedPbr.resolve(GltfMaterial(dispersion = -2f), null)), 0f)
        assertEquals(0f, resolveDispersion(ResolvedPbr.resolve(GltfMaterial(dispersion = Float.NaN), null)), 0f)
    }

    @Test
    fun `resolveIridescenceThickness uses maximum when no thickness texture is present and midpoint otherwise`() {
        val noTex = ResolvedPbr.resolve(
            GltfMaterial(
                iridescenceFactor = 0.8f,
                iridescenceIor = 1.45f,
                iridescenceThicknessMinimum = 150f,
                iridescenceThicknessMaximum = 500f,
            ),
            null,
        )
        assertEquals(0.8f, resolveIridescenceFactor(noTex), 1e-6f)
        assertEquals(1.45f, resolveIridescenceIor(noTex), 1e-6f)
        assertEquals(500f, resolveIridescenceThickness(noTex), 1e-6f)

        val withTex = ResolvedPbr.resolve(
            GltfMaterial(
                textures = mapOf(TextureSlot.IRIDESCENCE_THICKNESS to UUID.fromString("aaaaaaaa-0001-4000-8000-000000000001")),
                iridescenceFactor = 0.8f,
                iridescenceThicknessMinimum = 150f,
                iridescenceThicknessMaximum = 500f,
            ),
            null,
        )
        assertEquals(325f, resolveIridescenceThickness(withTex), 1e-6f)
    }

    @Test
    fun `resolveSubsurfaceUniforms exclusively returns skin defaults for classic and BoM skin`() {
        val skinUniforms = resolveSubsurfaceUniforms()
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_THICKNESS, skinUniforms.thickness, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_POWER, skinUniforms.power, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_R, skinUniforms.colorR, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_G, skinUniforms.colorG, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_B, skinUniforms.colorB, 1e-6f)
    }

    @Test
    fun `resolveDiffuseTransmission helpers clamp and sanitize non-finite inputs`() {
        val valid = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.75f,
                diffuseTransmissionColorFactor = floatArrayOf(0.25f, 0.85f, 0.2f),
            ),
            null,
        )
        assertEquals(0.75f, resolveDiffuseTransmissionFactor(valid), 1e-6f)
        assertEquals(0.25f, resolveDiffuseTransmissionColorChannel(valid, 0), 1e-6f)
        assertEquals(0.85f, resolveDiffuseTransmissionColorChannel(valid, 1), 1e-6f)
        assertEquals(0.2f, resolveDiffuseTransmissionColorChannel(valid, 2), 1e-6f)

        val outOfBounds = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 2.5f,
                diffuseTransmissionColorFactor = floatArrayOf(-0.5f, Float.NaN, 3.0f),
            ),
            null,
        )
        assertEquals(1f, resolveDiffuseTransmissionFactor(outOfBounds), 1e-6f)
        assertEquals(0f, resolveDiffuseTransmissionColorChannel(outOfBounds, 0), 1e-6f)
        assertEquals(1f, resolveDiffuseTransmissionColorChannel(outOfBounds, 1), 1e-6f)
        assertEquals(1f, resolveDiffuseTransmissionColorChannel(outOfBounds, 2), 1e-6f)

        val nonFinite = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = Float.NaN,
                diffuseTransmissionColorFactor = floatArrayOf(Float.POSITIVE_INFINITY),
            ),
            null,
        )
        assertEquals(0f, resolveDiffuseTransmissionFactor(nonFinite), 0f)
        assertEquals(1f, resolveDiffuseTransmissionColorChannel(nonFinite, 0), 1e-6f)
        assertEquals(1f, resolveDiffuseTransmissionColorChannel(nonFinite, 1), 1e-6f)
        assertEquals(1f, resolveDiffuseTransmissionColorChannel(nonFinite, 2), 1e-6f)
    }

    @Test
    fun `isNonPbrBomSkinFace excludes explicit PBR diffuse transmission faces while preserving BoM skin`() {
        val dtPbr = ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionFactor = 0.5f), null)
        assertTrue(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.UPPER_BAKED,
                pbr = null,
            ),
        )
        assertFalse(
            isNonPbrBomSkinFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.UPPER_BAKED,
                pbr = dtPbr,
            ),
        )
    }

    @Test
    fun `LitMaterialKey folds dispersion iridescence and diffuse transmission without aliasing`() {
        val refractBase = ResolvedPbr.resolve(GltfMaterial(transmissionFactor = 0.9f, dispersion = 0.1f), null)
        val refractHighDisp = ResolvedPbr.resolve(GltfMaterial(transmissionFactor = 0.9f, dispersion = 0.9f), null)
        val keyRefractA = LitMaterialKey.ofRefract(
            app = defaultApp,
            textureNative = 1L,
            resolved = refractBase,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
        )
        val keyRefractB = LitMaterialKey.ofRefract(
            app = defaultApp,
            textureNative = 1L,
            resolved = refractHighDisp,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
        )
        assertNotEquals(keyRefractA, keyRefractB)
        assertEquals(0.1f, keyRefractA.dispersion, 1e-6f)
        assertEquals(0.9f, keyRefractB.dispersion, 1e-6f)

        val iridA = ResolvedPbr.resolve(
            GltfMaterial(iridescenceFactor = 0.5f, iridescenceIor = 1.3f, iridescenceThicknessMaximum = 300f),
            null,
        )
        val iridB = ResolvedPbr.resolve(
            GltfMaterial(iridescenceFactor = 0.9f, iridescenceIor = 1.3f, iridescenceThicknessMaximum = 300f),
            null,
        )
        val iridC = ResolvedPbr.resolve(
            GltfMaterial(iridescenceFactor = 0.5f, iridescenceIor = 1.6f, iridescenceThicknessMaximum = 300f),
            null,
        )
        val iridD = ResolvedPbr.resolve(
            GltfMaterial(iridescenceFactor = 0.5f, iridescenceIor = 1.3f, iridescenceThicknessMaximum = 500f),
            null,
        )
        fun opaqueKey(r: ResolvedPbr) = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = r,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
        )
        fun maskedKey(r: ResolvedPbr) = LitMaterialKey.ofMasked(
            app = defaultApp,
            textureNative = 1L,
            resolved = r,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            cutoff = 0.5f,
        )
        fun blendKey(r: ResolvedPbr) = LitMaterialKey.ofBlend(
            app = defaultApp,
            textureNative = 1L,
            resolved = r,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
        )
        assertNotEquals(opaqueKey(iridA), opaqueKey(iridB))
        assertNotEquals(opaqueKey(iridA), opaqueKey(iridC))
        assertNotEquals(opaqueKey(iridA), opaqueKey(iridD))

        val dtA = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.4f,
                diffuseTransmissionColorFactor = floatArrayOf(0.2f, 0.8f, 0.3f),
            ),
            null,
        )
        val dtB = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.8f,
                diffuseTransmissionColorFactor = floatArrayOf(0.2f, 0.8f, 0.3f),
            ),
            null,
        )
        val dtC = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.4f,
                diffuseTransmissionColorFactor = floatArrayOf(0.9f, 0.2f, 0.3f),
            ),
            null,
        )

        val opaqueA = opaqueKey(dtA)
        assertEquals(0.4f, opaqueA.diffuseTransmissionFactor, 1e-6f)
        assertEquals(0.2f, opaqueA.diffuseTransmissionColorR, 1e-6f)
        assertEquals(0.8f, opaqueA.diffuseTransmissionColorG, 1e-6f)
        assertEquals(0.3f, opaqueA.diffuseTransmissionColorB, 1e-6f)
        assertNotEquals(opaqueA, opaqueKey(dtB))
        assertNotEquals(opaqueA, opaqueKey(dtC))

        val maskedA = maskedKey(dtA)
        assertEquals(0.4f, maskedA.diffuseTransmissionFactor, 1e-6f)
        assertNotEquals(maskedA, maskedKey(dtB))
        assertNotEquals(maskedA, maskedKey(dtC))

        val blendA = blendKey(dtA)
        assertEquals(0.4f, blendA.diffuseTransmissionFactor, 1e-6f)
        assertNotEquals(blendA, blendKey(dtB))
        assertNotEquals(blendA, blendKey(dtC))
    }

    @Test
    fun `filament material definitions expose dispersion iridescence and diffuse transmission within FL1 9-sampler cap`() {
        val repoRoot = generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .first { File(it, "materials/prim_lit_refract.mat").isFile }
        val materialsDir = File(repoRoot, "materials")

        fun parseExpanded(fileName: String) = MatFileParser.parse(
            MatFileParser.expandIncludes(File(materialsDir, fileName).readText()) { includePath ->
                val direct = File(materialsDir, includePath)
                if (direct.isFile) direct.readText() else File(File(materialsDir, "include"), includePath).readText()
            },
        )

        val refract = parseExpanded("prim_lit_refract.mat")
        assertTrue(refract.parameters.any { it.name == "uDispersion" })
        assertTrue(refract.parameters.any { it.name == "uIridescenceFactor" })
        assertTrue(refract.parameters.any { it.name == "uIridescenceIor" })
        assertTrue(refract.parameters.any { it.name == "uIridescenceThickness" })
        assertTrue(refract.parameters.any { it.name == "uDiffuseTransmissionFactor" })
        assertTrue(refract.parameters.any { it.name == "uDiffuseTransmissionColor" })
        assertTrue(
            "prim_lit_refract must stay within FL1 9-sampler cap",
            refract.parameters.count { it.type.startsWith("sampler") } <= 9,
        )

        for (fileName in listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_low.mat",
            "prim_lit_instanced.mat",
            "prim_lit_ext.mat",
        )) {
            val parsed = parseExpanded(fileName)
            assertTrue("$fileName must expose uIridescenceFactor", parsed.parameters.any { it.name == "uIridescenceFactor" })
            assertTrue("$fileName must expose uIridescenceIor", parsed.parameters.any { it.name == "uIridescenceIor" })
            assertTrue("$fileName must expose uIridescenceThickness", parsed.parameters.any { it.name == "uIridescenceThickness" })
            assertTrue(
                "$fileName must expose uDiffuseTransmissionFactor",
                parsed.parameters.any { it.name == "uDiffuseTransmissionFactor" && it.type == "float" },
            )
            assertTrue(
                "$fileName must expose uDiffuseTransmissionColor",
                parsed.parameters.any { it.name == "uDiffuseTransmissionColor" && it.type == "float3" },
            )
            assertTrue(
                "$fileName must stay within FL1 9-sampler cap",
                parsed.parameters.count { it.type.startsWith("sampler") } <= 9,
            )
        }
    }
}
