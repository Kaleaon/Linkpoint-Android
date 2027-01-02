package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.shared.ClearcoatIridescenceChannelMask
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.canPackClearcoatIridescenceTransforms
import app.linkpoint.viewer.world.shared.packClearcoatIridescence
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoatIridescence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertEquals(500f, resolveIridescenceThickness(withTex, hasBoundThicknessTexture = true), 1e-6f)
        assertEquals(150f, resolveIridescenceThicknessMin(withTex), 1e-6f)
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

        val extMat = parseExpanded("prim_lit_ext.mat")
        assertTrue(extMat.parameters.any { it.name == "uIridescenceThicknessMin" && it.type == "float" })
        assertTrue(extMat.parameters.any { it.name == "uIridescenceChannelMask" && it.type == "float" })
        assertTrue(extMat.parameters.any { it.name == "uKhrIridescenceXform" && it.type == "float4" })
        assertTrue(extMat.parameters.any { it.name == "uKhrIridescenceRotation" && it.type == "float2" })
        assertEquals(9, extMat.parameters.count { it.type.startsWith("sampler") })

        val helpersGlsl = File(materialsDir, "include/pbr_lit_helpers.glsl").readText()
        assertFalse(
            "pbr_lit_helpers.glsl must remove custom evalThinFilmIridescenceFresnel",
            helpersGlsl.contains("evalThinFilmIridescenceFresnel"),
        )
        assertFalse(
            "pbr_lit_helpers.glsl must remove unused evalIridescenceSensitivity",
            helpersGlsl.contains("evalIridescenceSensitivity"),
        )

        for (includeName in listOf("pbr_lit_channels.glsl", "pbr_lit_ext_channels.glsl")) {
            val glsl = File(materialsDir, "include/$includeName").readText()
            assertTrue("$includeName must assign material.iridescence", glsl.contains("material.iridescence ="))
            assertTrue("$includeName must assign material.iridescenceIor", glsl.contains("material.iridescenceIor ="))
            assertTrue("$includeName must assign material.iridescenceThickness", glsl.contains("material.iridescenceThickness ="))
            assertTrue("$includeName must zero material.iridescence in legacy specular mode", glsl.contains("material.iridescence = 0.0;"))
            assertFalse("$includeName must not call evalThinFilmIridescenceFresnel", glsl.contains("evalThinFilmIridescenceFresnel"))
        }
    }

    @Test
    fun `ResolvedPbr hasExtendedPbrTextures and BuildStudioResourceBudget include iridescence slots`() {
        val iridId = UUID.fromString("aaaaaaaa-0002-4000-8000-000000000001")
        val thickId = UUID.fromString("aaaaaaaa-0002-4000-8000-000000000002")

        val iridOnly = ResolvedPbr.resolve(
            GltfMaterial(
                iridescenceFactor = 0.7f,
                textures = mapOf(TextureSlot.IRIDESCENCE to iridId),
            ),
            null,
        )
        assertTrue(iridOnly.hasExtendedPbrTextures)

        val thickOnly = ResolvedPbr.resolve(
            GltfMaterial(
                iridescenceFactor = 0.7f,
                textures = mapOf(TextureSlot.IRIDESCENCE_THICKNESS to thickId),
            ),
            null,
        )
        assertTrue(thickOnly.hasExtendedPbrTextures)

        assertEquals(
            TextureColorSpace.LINEAR,
            buildStudioColorSpaceForPbrSlot(TextureSlot.IRIDESCENCE, DeviceTier.STANDARD),
        )
        assertEquals(
            TextureColorSpace.LINEAR,
            buildStudioColorSpaceForPbrSlot(TextureSlot.IRIDESCENCE_THICKNESS, DeviceTier.HIGH_END),
        )
        assertNull(
            buildStudioColorSpaceForPbrSlot(TextureSlot.IRIDESCENCE, DeviceTier.CONSTRAINED),
        )
        assertNull(
            buildStudioColorSpaceForPbrSlot(TextureSlot.IRIDESCENCE_THICKNESS, DeviceTier.CONSTRAINED),
        )

        val bothPbr = ResolvedPbr.resolve(
            GltfMaterial(
                iridescenceFactor = 0.8f,
                textures = mapOf(
                    TextureSlot.IRIDESCENCE to iridId,
                    TextureSlot.IRIDESCENCE_THICKNESS to thickId,
                ),
            ),
            null,
        )
        val plan = resolveBuildStudioExtendedPbrPlan(bothPbr, allowExtendedPbr = true)
        assertEquals(iridId, plan.iridescenceId)
        assertEquals(thickId, plan.iridescenceThicknessId)
        assertTrue(plan.hasAnyId)

        val constrainedPlan = resolveBuildStudioExtendedPbrPlan(bothPbr, allowExtendedPbr = false)
        assertNull(constrainedPlan.iridescenceId)
        assertNull(constrainedPlan.iridescenceThicknessId)
        assertFalse(constrainedPlan.hasAnyId)
    }

    @Test
    fun `LitMaterialKey distinguishes iridescence texture masks transforms and min thickness`() {
        val thickId = UUID.fromString("aaaaaaaa-0003-4000-8000-000000000001")
        val pbrA = ResolvedPbr.resolve(
            GltfMaterial(
                iridescenceFactor = 0.8f,
                iridescenceThicknessMinimum = 120f,
                iridescenceThicknessMaximum = 480f,
                textures = mapOf(TextureSlot.IRIDESCENCE_THICKNESS to thickId),
            ),
            null,
        )
        val pbrMinChanged = ResolvedPbr.resolve(
            GltfMaterial(
                iridescenceFactor = 0.8f,
                iridescenceThicknessMinimum = 220f,
                iridescenceThicknessMaximum = 480f,
                textures = mapOf(TextureSlot.IRIDESCENCE_THICKNESS to thickId),
            ),
            null,
        )
        val keyScalar = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = pbrA,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            clearcoatNative = 0L,
            iridescenceChannelMask = ClearcoatIridescenceChannelMask.NONE,
        )
        val keyBoundThick = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = pbrA,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            useExtendedPbr = true,
            clearcoatNative = 42L,
            iridescenceChannelMask = ClearcoatIridescenceChannelMask.THICKNESS_RG,
        )
        val keyDifferentMin = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = pbrMinChanged,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            useExtendedPbr = true,
            clearcoatNative = 42L,
            iridescenceChannelMask = ClearcoatIridescenceChannelMask.THICKNESS_RG,
        )
        val keyDifferentXform = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = pbrA,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            useExtendedPbr = true,
            clearcoatNative = 42L,
            khrIridescence = TextureTransform(scaleU = 2f, scaleV = 2f),
            iridescenceChannelMask = ClearcoatIridescenceChannelMask.THICKNESS_RG,
        )
        assertEquals(300f, keyScalar.iridescenceThickness, 1e-6f)
        assertEquals(480f, keyBoundThick.iridescenceThickness, 1e-6f)
        assertEquals(120f, keyBoundThick.iridescenceThicknessMin, 1e-6f)
        assertNotEquals(keyScalar, keyBoundThick)
        assertNotEquals(keyBoundThick, keyDifferentMin)
        assertNotEquals(keyBoundThick, keyDifferentXform)
    }

    @Test
    fun `ClearcoatIridescencePacker packs RG8 split iridescence and RGBA8 combined clearcoat iridescence with 4-channel mips`() {
        // 2x2 RGBA test images
        val ccTex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(
                byteArrayOf(
                    100, 40, 0, -1, 140.toByte(), 80, 0, -1,
                    100, 40, 0, -1, 140.toByte(), 80, 0, -1,
                ),
            ),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )
        val iridTex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(
                byteArrayOf(
                    80, 0, 0, -1, 120, 0, 0, -1,
                    80, 0, 0, -1, 120, 0, 0, -1,
                ),
            ),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )
        val thickTex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(
                byteArrayOf(
                    0, 20, 0, -1, 0, 60, 0, -1,
                    0, 20, 0, -1, 0, 60, 0, -1,
                ),
            ),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )

        // Split RG8 (iridescence factor + thickness, no clearcoat)
        val rgPacked = packClearcoatIridescence(
            clearcoatData = null,
            iridescenceData = iridTex,
            iridescenceThicknessData = thickTex,
            maxDimension = 16,
        )
        assertNotNull(rgPacked)
        val rgData = rgPacked!!.data
        assertEquals(TexturePixelFormat.RG8, rgData.pixelFormat)
        assertEquals(2, rgData.width)
        assertEquals(2, rgData.height)
        assertEquals(80, rgData.levels[0][0].toInt() and 0xFF)
        assertEquals(20, rgData.levels[0][1].toInt() and 0xFF)
        assertEquals(120, rgData.levels[0][2].toInt() and 0xFF)
        assertEquals(60, rgData.levels[0][3].toInt() and 0xFF)
        // Mip 1 (1x1) averages R=(80+120+80+120)/4=100, G=(20+60+20+60)/4=40
        assertEquals(2, rgData.levels.size)
        assertEquals(100, rgData.levels[1][0].toInt() and 0xFF)
        assertEquals(40, rgData.levels[1][1].toInt() and 0xFF)

        // Combined RGBA8 (clearcoat + iridescence factor + iridescence thickness)
        val rgbaPacked = packClearcoatIridescence(
            clearcoatData = ccTex,
            iridescenceData = iridTex,
            iridescenceThicknessData = thickTex,
            maxDimension = 16,
        )
        assertNotNull(rgbaPacked)
        val rgbaData = rgbaPacked!!.data
        assertEquals(TexturePixelFormat.RGBA8, rgbaData.pixelFormat)
        // Pixel 0: R=100 (cc), G=40 (ccRough), B=80 (irid), A=20 (iridThick)
        assertEquals(100, rgbaData.levels[0][0].toInt() and 0xFF)
        assertEquals(40, rgbaData.levels[0][1].toInt() and 0xFF)
        assertEquals(80, rgbaData.levels[0][2].toInt() and 0xFF)
        assertEquals(20, rgbaData.levels[0][3].toInt() and 0xFF)
        // Mip 1 (1x1) averages ALL 4 channels: R=120, G=60, B=100, A=40
        assertEquals(2, rgbaData.levels.size)
        assertEquals(120, rgbaData.levels[1][0].toInt() and 0xFF)
        assertEquals(60, rgbaData.levels[1][1].toInt() and 0xFF)
        assertEquals(100, rgbaData.levels[1][2].toInt() and 0xFF)
        assertEquals(40, rgbaData.levels[1][3].toInt() and 0xFF)
    }

    @Test
    fun `resolveProgressiveClearcoatIridescence handles direct shared split combined and incompatible fallback`() {
        val ccId = UUID.fromString("aaaaaaaa-0005-4000-8000-000000000001")
        val iridId = UUID.fromString("aaaaaaaa-0005-4000-8000-000000000002")
        val thickId = UUID.fromString("aaaaaaaa-0005-4000-8000-000000000003")
        val rotated = TextureTransform(rotation = 0.5f)
        val scaled = TextureTransform(scaleU = 2f, scaleV = 2f)

        // Direct single factor map
        val directFactor = resolveProgressiveClearcoatIridescence(
            clearcoatId = null,
            clearcoatTransform = identity,
            clearcoatChannelMask = 0f,
            clearcoatTexture = null,
            iridescenceId = iridId,
            iridescenceTransform = scaled,
            iridescenceTexture = "irid",
            iridescenceThicknessId = null,
            iridescenceThicknessTransform = identity,
            iridescenceThicknessTexture = null,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("irid", directFactor.texture)
        assertEquals(0f, directFactor.clearcoatChannelMask, 0f)
        assertEquals(ClearcoatIridescenceChannelMask.FACTOR_RG, directFactor.iridescenceChannelMask, 0f)
        assertEquals(scaled, directFactor.iridescenceTransform)
        assertFalse(directFactor.usingPackedTexture)

        // Shared factor + thickness map with identical transform
        val sharedDirect = resolveProgressiveClearcoatIridescence(
            clearcoatId = null,
            clearcoatTransform = identity,
            clearcoatChannelMask = 0f,
            clearcoatTexture = null,
            iridescenceId = iridId,
            iridescenceTransform = scaled,
            iridescenceTexture = "iridShared",
            iridescenceThicknessId = iridId,
            iridescenceThicknessTransform = scaled,
            iridescenceThicknessTexture = "iridShared",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("iridShared", sharedDirect.texture)
        assertEquals(ClearcoatIridescenceChannelMask.FACTOR_AND_THICKNESS_RG, sharedDirect.iridescenceChannelMask, 0f)
        assertFalse(sharedDirect.usingPackedTexture)

        // Incompatible transforms with clearcoat present -> preserves clearcoat UVs and falls back to scalar iridescence
        assertFalse(
            canPackClearcoatIridescenceTransforms(
                clearcoatId = ccId,
                clearcoatTransform = identity,
                iridescenceId = iridId,
                iridescenceTransform = rotated,
                iridescenceThicknessId = null,
                iridescenceThicknessTransform = identity,
            ),
        )
        val incompatibleWithCc = resolveProgressiveClearcoatIridescence(
            clearcoatId = ccId,
            clearcoatTransform = scaled,
            clearcoatChannelMask = 3f,
            clearcoatTexture = "cc",
            iridescenceId = iridId,
            iridescenceTransform = rotated,
            iridescenceTexture = "irid",
            iridescenceThicknessId = thickId,
            iridescenceThicknessTransform = rotated,
            iridescenceThicknessTexture = "thick",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("cc", incompatibleWithCc.texture)
        assertEquals(scaled, incompatibleWithCc.clearcoatTransform)
        assertEquals(3f, incompatibleWithCc.clearcoatChannelMask, 0f)
        assertEquals(ClearcoatIridescenceChannelMask.NONE, incompatibleWithCc.iridescenceChannelMask, 0f)
        assertFalse(incompatibleWithCc.usingPackedTexture)

        // Build Studio binding respects tier gating
        val plan = ExtendedPbrPlan(
            iridescenceId = iridId,
            iridescenceKhr = scaled,
        )
        val standardBinding = resolveBuildStudioExtendedPbrBinding(
            plan = plan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.STANDARD,
            colorTexture = { null },
            linearTexture = { id -> if (id == iridId) "iridGpu" else null },
        )
        assertEquals("iridGpu", standardBinding.clearcoatTexture)
        assertEquals(ClearcoatIridescenceChannelMask.FACTOR_RG, standardBinding.iridescenceChannelMask, 0f)
        assertEquals(scaled, standardBinding.iridescenceKhr)

        val constrainedBinding = resolveBuildStudioExtendedPbrBinding(
            plan = plan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.CONSTRAINED,
            colorTexture = { null },
            linearTexture = { "iridGpu" },
        )
        assertNull(constrainedBinding.clearcoatTexture)
        assertEquals(ClearcoatIridescenceChannelMask.NONE, constrainedBinding.iridescenceChannelMask, 0f)
    }
}
