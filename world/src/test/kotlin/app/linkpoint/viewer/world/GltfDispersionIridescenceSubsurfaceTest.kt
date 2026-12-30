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
    fun `resolveSubsurfaceUniforms preserves skin defaults when diffuseTransmissionFactor is zero`() {
        val skinUniforms = resolveSubsurfaceUniforms(LitMaterial.AVATAR_SKIN_PBR)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_THICKNESS, skinUniforms.thickness, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_POWER, skinUniforms.power, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_R, skinUniforms.colorR, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_G, skinUniforms.colorG, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_B, skinUniforms.colorB, 1e-6f)
    }

    @Test
    fun `resolveSubsurfaceUniforms derives thickness power and color from PBR diffuse transmission`() {
        val thinLeaf = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.8f,
                diffuseTransmissionColorFactor = floatArrayOf(0.25f, 0.85f, 0.2f),
                thicknessFactor = 0f,
            ),
            null,
        )
        val thinUniforms = resolveSubsurfaceUniforms(thinLeaf)
        assertEquals(0.2f, thinUniforms.thickness, 1e-5f)
        assertEquals(2.0f, thinUniforms.power, 1e-5f)
        assertEquals(0.25f, thinUniforms.colorR, 1e-5f)
        assertEquals(0.85f, thinUniforms.colorG, 1e-5f)
        assertEquals(0.2f, thinUniforms.colorB, 1e-5f)
        assertNotEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_R, thinUniforms.colorR)

        val thickWax = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.8f,
                diffuseTransmissionColorFactor = floatArrayOf(0.95f, 0.85f, 0.6f),
                thicknessFactor = 1.0f,
            ),
            null,
        )
        val thickUniforms = resolveSubsurfaceUniforms(thickWax)
        assertTrue("Thicker volume must increase uSubsurfaceThickness", thickUniforms.thickness > thinUniforms.thickness)
        assertTrue("Thicker volume must increase uSubsurfacePower", thickUniforms.power > thinUniforms.power)
        assertEquals(0.6f, thickUniforms.thickness, 1e-5f)
        assertEquals(4.5f, thickUniforms.power, 1e-5f)
    }

    @Test
    fun `isPbrDiffuseTransmissionSubsurfaceFace routes opaque and masked PBR diffuse transmission faces`() {
        val dtPbr = ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionFactor = 0.5f), null)
        val zeroDtPbr = ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionFactor = 0f), null)
        val unlitDtPbr = ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionFactor = 0.5f, unlit = true), null)

        assertTrue(isPbrDiffuseTransmissionSubsurfaceFace(pbr = dtPbr, hud = false, fullbright = false))
        assertFalse(isPbrDiffuseTransmissionSubsurfaceFace(pbr = null, hud = false, fullbright = false))
        assertFalse(isPbrDiffuseTransmissionSubsurfaceFace(pbr = zeroDtPbr, hud = false, fullbright = false))
        assertFalse(isPbrDiffuseTransmissionSubsurfaceFace(pbr = unlitDtPbr, hud = false, fullbright = false))
        assertFalse(isPbrDiffuseTransmissionSubsurfaceFace(pbr = dtPbr, hud = true, fullbright = false))
        assertFalse(isPbrDiffuseTransmissionSubsurfaceFace(pbr = dtPbr, hud = false, fullbright = true))
        assertFalse(
            isPbrDiffuseTransmissionSubsurfaceFace(
                pbr = dtPbr,
                hud = false,
                fullbright = false,
                allowExtendedPbrPasses = false,
            ),
        )
    }

    @Test
    fun `isSubsurfaceShaderFace unifies non-PBR BoM skin and PBR diffuse transmission eligibility`() {
        val dtPbr = ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionFactor = 0.6f), null)
        val zeroDtPbr = ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionFactor = 0f), null)
        val unlitDtPbr = ResolvedPbr.resolve(GltfMaterial(diffuseTransmissionFactor = 0.6f, unlit = true), null)

        // PBR diffuse-transmission faces are eligible even when not BoM, unless disabled/HUD/fullbright/unlit/zero.
        assertTrue(
            isSubsurfaceShaderFace(
                isBom = false,
                bomSlot = null,
                pbr = dtPbr,
                hud = false,
                fullbright = false,
                allowExtendedPbrPasses = true,
            ),
        )
        assertFalse(
            isSubsurfaceShaderFace(
                isBom = false,
                bomSlot = null,
                pbr = dtPbr,
                hud = false,
                fullbright = false,
                allowExtendedPbrPasses = false,
            ),
        )
        assertFalse(isSubsurfaceShaderFace(isBom = false, bomSlot = null, pbr = zeroDtPbr))
        assertFalse(isSubsurfaceShaderFace(isBom = false, bomSlot = null, pbr = unlitDtPbr))
        assertFalse(isSubsurfaceShaderFace(isBom = false, bomSlot = null, pbr = dtPbr, hud = true))
        assertFalse(isSubsurfaceShaderFace(isBom = false, bomSlot = null, pbr = dtPbr, fullbright = true))

        // Non-PBR BoM skin faces stay eligible even when extended PBR passes are disabled.
        assertTrue(
            isSubsurfaceShaderFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.UPPER_BAKED,
                pbr = null,
                allowExtendedPbrPasses = false,
            ),
        )
        // Non-skin BoM slots without PBR diffuse transmission stay ineligible.
        assertFalse(
            isSubsurfaceShaderFace(
                isBom = true,
                bomSlot = AvatarTextureSlots.EYES_BAKED,
                pbr = null,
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
        assertNotEquals(opaqueKey(iridA), opaqueKey(iridB))
        assertNotEquals(opaqueKey(iridA), opaqueKey(iridC))
        assertNotEquals(opaqueKey(iridA), opaqueKey(iridD))

        val sssA = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.4f,
                diffuseTransmissionColorFactor = floatArrayOf(0.2f, 0.8f, 0.3f),
                thicknessFactor = 0.2f,
            ),
            null,
        )
        val sssB = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.8f,
                diffuseTransmissionColorFactor = floatArrayOf(0.2f, 0.8f, 0.3f),
                thicknessFactor = 0.2f,
            ),
            null,
        )
        val sssC = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.4f,
                diffuseTransmissionColorFactor = floatArrayOf(0.9f, 0.2f, 0.3f),
                thicknessFactor = 0.2f,
            ),
            null,
        )
        val sssD = ResolvedPbr.resolve(
            GltfMaterial(
                diffuseTransmissionFactor = 0.4f,
                diffuseTransmissionColorFactor = floatArrayOf(0.2f, 0.8f, 0.3f),
                thicknessFactor = 1.5f,
            ),
            null,
        )
        fun sssKey(r: ResolvedPbr) = LitMaterialKey.ofSubsurface(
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
        assertNotEquals(sssKey(sssA), sssKey(sssB))
        assertNotEquals(sssKey(sssA), sssKey(sssC))
        assertNotEquals(sssKey(sssA), sssKey(sssD))
    }

    @Test
    fun `filament material definitions expose dispersion and iridescence within FL1 9-sampler cap`() {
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
        assertTrue(
            "prim_lit_refract must stay within FL1 9-sampler cap",
            refract.parameters.count { it.type.startsWith("sampler") } <= 9,
        )

        val litExt = parseExpanded("prim_lit_ext.mat")
        assertTrue(litExt.parameters.any { it.name == "uIridescenceFactor" })
        assertTrue(litExt.parameters.any { it.name == "uIridescenceIor" })
        assertTrue(litExt.parameters.any { it.name == "uIridescenceThickness" })
        assertTrue(
            "prim_lit_ext must stay within FL1 9-sampler cap",
            litExt.parameters.count { it.type.startsWith("sampler") } <= 9,
        )
    }
}
