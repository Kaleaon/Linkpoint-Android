package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.SpecularChannelMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesResolvedTextureBinding
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesShaderWarmupPolicy
import app.linkpoint.viewer.world.gles.GlesSplitClearcoatCache
import app.linkpoint.viewer.world.gles.GlesSplitSheenCache
import app.linkpoint.viewer.world.gles.GlesTextureSlot
import app.linkpoint.viewer.world.gles.applyUploadedTexturesToDrawItems
import app.linkpoint.viewer.world.gles.rebindOrClearDrawItemsTexture
import app.linkpoint.viewer.world.gles.resolveGlesExtUnit12Binding
import app.linkpoint.viewer.world.gles.resolveGlesExtendedPbrTextures
import app.linkpoint.viewer.world.gles.resolveGlesFaceMaterial
import app.linkpoint.viewer.world.shared.ClearcoatChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.SheenChannelMask
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitClearcoatPackCache
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.SplitSheenPackCache
import app.linkpoint.viewer.world.shared.packSplitClearcoatRg
import app.linkpoint.viewer.world.shared.packSplitSheenRgba
import app.linkpoint.viewer.world.shared.resolveProgressiveClearcoat
import app.linkpoint.viewer.world.shared.resolveProgressiveSheen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class GlesExtendedPbrTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val identityMatrix = FloatArray(16).apply {
        this[0] = 1f
        this[5] = 1f
        this[10] = 1f
        this[15] = 1f
    }

    private fun basePbr(
        textures: Map<TextureSlot, UUID> = emptyMap(),
        transforms: Map<TextureSlot, TextureTransform> = emptyMap(),
        clearcoatFactor: Float = 0f,
        clearcoatRoughnessFactor: Float = 0f,
        clearcoatNormalScale: Float = 1f,
        sheenColorFactor: FloatArray = floatArrayOf(0f, 0f, 0f),
        sheenRoughnessFactor: Float = 0f,
        anisotropyStrength: Float = 0f,
        anisotropyRotation: Float = 0f,
        iridescenceFactor: Float = 0f,
        iridescenceIor: Float = 1.3f,
        iridescenceThicknessMaximum: Float = 400f,
        transmissionFactor: Float = 0f,
        unlit: Boolean = false,
    ): ResolvedPbr = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0.2f,
        roughness = 0.4f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = textures,
        transforms = transforms,
        clearcoatFactor = clearcoatFactor,
        clearcoatRoughnessFactor = clearcoatRoughnessFactor,
        clearcoatNormalScale = clearcoatNormalScale,
        sheenColorFactor = sheenColorFactor,
        sheenRoughnessFactor = sheenRoughnessFactor,
        anisotropyStrength = anisotropyStrength,
        anisotropyRotation = anisotropyRotation,
        iridescenceFactor = iridescenceFactor,
        iridescenceIor = iridescenceIor,
        iridescenceThicknessMaximum = iridescenceThicknessMaximum,
        transmissionFactor = transmissionFactor,
        unlit = unlit,
    )

    private fun drawItem(
        localId: Long = 1L,
        mesh: String = "meshA",
        isPbr: Boolean = true,
        isRigged: Boolean = false,
        isTransparent: Boolean = false,
        fullbright: Boolean = false,
        legacySpecularMode: Boolean = false,
        transmissionFactor: Float = 0f,
        clearcoatFactor: Float = 0f,
        clearcoatNormalScale: Float = 1f,
        anisotropyStrength: Float = 0f,
        anisotropyRotation: Float = 0f,
        iridescenceFactor: Float = 0f,
        iridescenceIor: Float = 1.3f,
        iridescenceThickness: Float = 0f,
        hasSpecularMap: Boolean = false,
        specularTexGlId: Int = 0,
        specularChannelMask: Float = if (hasSpecularMap) SpecularChannelMode.MASK_RGBA else SpecularChannelMode.MASK_NONE,
        hasClearcoatMap: Boolean = false,
        clearcoatTexGlId: Int = 0,
        clearcoatChannelMask: Float = ClearcoatChannelMask.NONE,
        hasClearcoatNormalMap: Boolean = false,
        clearcoatNormalTexGlId: Int = 0,
        hasSheenMap: Boolean = false,
        sheenTexGlId: Int = 0,
        sheenChannelMask: Float = SheenChannelMask.NONE,
        diffuseTransmissionChannelMask: Float = DiffuseTransmissionChannelMask.NONE,
        hasAnisotropyMap: Boolean = false,
        anisotropyTexGlId: Int = 0,
        clearcoatTextureId: UUID? = null,
        clearcoatNormalTextureId: UUID? = null,
        sheenTextureId: UUID? = null,
        anisotropyTextureId: UUID? = null,
        pendingClearcoatChannelMask: Float = ClearcoatChannelMask.NONE,
        pendingSheenChannelMask: Float = SheenChannelMask.NONE,
        pendingDiffuseTransmissionChannelMask: Float = DiffuseTransmissionChannelMask.NONE,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = mesh,
        modelMatrix = identityMatrix.copyOf(),
        textureGlId = 10,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        isPbr = isPbr,
        isRigged = isRigged,
        isTransparent = isTransparent,
        boneMatrices = if (isRigged) FloatArray(16) else null,
        boneCount = if (isRigged) 1 else 0,
        fullbright = fullbright,
        legacySpecularMode = legacySpecularMode,
        transmissionFactor = transmissionFactor,
        clearcoatFactor = clearcoatFactor,
        clearcoatNormalScale = clearcoatNormalScale,
        anisotropyStrength = anisotropyStrength,
        anisotropyRotation = anisotropyRotation,
        iridescenceFactor = iridescenceFactor,
        iridescenceIor = iridescenceIor,
        iridescenceThickness = iridescenceThickness,
        hasSpecularMap = hasSpecularMap,
        specularTexGlId = specularTexGlId,
        specularChannelMask = specularChannelMask,
        hasClearcoatMap = hasClearcoatMap,
        clearcoatTexGlId = clearcoatTexGlId,
        clearcoatChannelMask = clearcoatChannelMask,
        pendingClearcoatChannelMask = pendingClearcoatChannelMask,
        hasClearcoatNormalMap = hasClearcoatNormalMap,
        clearcoatNormalTexGlId = clearcoatNormalTexGlId,
        hasSheenMap = hasSheenMap,
        sheenTexGlId = sheenTexGlId,
        sheenChannelMask = sheenChannelMask,
        pendingSheenChannelMask = pendingSheenChannelMask,
        diffuseTransmissionChannelMask = diffuseTransmissionChannelMask,
        pendingDiffuseTransmissionChannelMask = pendingDiffuseTransmissionChannelMask,
        hasAnisotropyMap = hasAnisotropyMap,
        anisotropyTexGlId = anisotropyTexGlId,
        clearcoatTextureId = clearcoatTextureId,
        clearcoatNormalTextureId = clearcoatNormalTextureId,
        sheenTextureId = sheenTextureId,
        anisotropyTextureId = anisotropyTextureId,
    )

    private fun solidTexture(
        width: Int,
        height: Int,
        r: Int,
        g: Int,
        b: Int,
        a: Int,
    ): TextureData {
        val pixels = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            val base = i * 4
            pixels[base] = r.toByte()
            pixels[base + 1] = g.toByte()
            pixels[base + 2] = b.toByte()
            pixels[base + 3] = a.toByte()
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = a < 255,
            levels = listOf(pixels),
        )
    }

    @Test
    fun resolveGlesFaceMaterialAndExtendedTexturesPopulateAndSuppressProperly() {
        val ccId = UUID.randomUUID()
        val ccRoughId = UUID.randomUUID()
        val ccNormId = UUID.randomUUID()
        val sheenColId = UUID.randomUUID()
        val sheenRoughId = UUID.randomUUID()
        val anisoId = UUID.randomUUID()
        val ccXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val anisoXform = TextureTransform(offsetU = 0.25f, offsetV = 0.0f, scaleU = 1.5f, scaleV = 1.5f, rotation = 0.2f)

        val pbr = basePbr(
            textures = mapOf(
                TextureSlot.CLEARCOAT to ccId,
                TextureSlot.CLEARCOAT_ROUGHNESS to ccRoughId,
                TextureSlot.CLEARCOAT_NORMAL to ccNormId,
                TextureSlot.SHEEN_COLOR to sheenColId,
                TextureSlot.SHEEN_ROUGHNESS to sheenRoughId,
                TextureSlot.ANISOTROPY to anisoId,
            ),
            transforms = mapOf(
                TextureSlot.CLEARCOAT to ccXform,
                TextureSlot.ANISOTROPY to anisoXform,
            ),
            clearcoatFactor = 0.8f,
            clearcoatRoughnessFactor = 0.15f,
            clearcoatNormalScale = 0.65f,
            sheenColorFactor = floatArrayOf(0.9f, 0.7f, 0.5f),
            sheenRoughnessFactor = 0.45f,
            anisotropyStrength = 0.75f,
            anisotropyRotation = 1.2f,
            iridescenceFactor = 0.6f,
            iridescenceIor = 1.45f,
            iridescenceThicknessMaximum = 520f,
        )

        val resolved = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false, allowClearcoatSheen = true)
        assertEquals(0.65f, resolved.clearcoatNormalScale, 1e-5f)
        assertEquals(0.75f, resolved.anisotropyStrength, 1e-5f)
        assertEquals(1.2f, resolved.anisotropyRotation, 1e-5f)
        assertEquals(0.6f, resolved.iridescenceFactor, 1e-5f)
        assertEquals(1.45f, resolved.iridescenceIor, 1e-5f)
        assertEquals(520f, resolved.iridescenceThickness, 1e-5f)
        assertEquals(ccXform, resolved.clearcoatKhr)
        assertEquals(anisoXform, resolved.anisotropyKhr)

        val extTex = resolveGlesExtendedPbrTextures(isEs3 = true, isJelly = false, pbr = pbr, allowClearcoatSheen = true)
        assertEquals(ccId, extTex.clearcoatTextureId)
        assertEquals(ccRoughId, extTex.clearcoatRoughnessTextureId)
        assertEquals(ccNormId, extTex.clearcoatNormalTextureId)
        assertEquals(sheenColId, extTex.sheenColorTextureId)
        assertEquals(sheenRoughId, extTex.sheenRoughnessTextureId)
        assertEquals(anisoId, extTex.anisotropyTextureId)

        // Suppressed when allowClearcoatSheen = false, isJelly = true, unlit = true, or ES 2.0.
        val disallowed = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false, allowClearcoatSheen = false)
        assertEquals(0f, disallowed.anisotropyStrength, 1e-5f)
        assertEquals(0f, disallowed.iridescenceFactor, 1e-5f)
        assertNull(disallowed.clearcoatKhr)

        val jelly = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = true, allowClearcoatSheen = true)
        assertEquals(0f, jelly.anisotropyStrength, 1e-5f)
        assertEquals(0f, jelly.iridescenceFactor, 1e-5f)

        val es2Tex = resolveGlesExtendedPbrTextures(isEs3 = false, isJelly = false, pbr = pbr, allowClearcoatSheen = true)
        assertNull(es2Tex.clearcoatTextureId)
        assertNull(es2Tex.sheenColorTextureId)
        assertNull(es2Tex.anisotropyTextureId)

        val unlitTex = resolveGlesExtendedPbrTextures(isEs3 = true, isJelly = false, pbr = pbr.copy(unlit = true))
        assertNull(unlitTex.clearcoatTextureId)

        val legacyMat = LegacyMaterial()
        val legacyResolved = resolveGlesFaceMaterial(pbr = null, legacyMaterial = legacyMat, isJelly = false)
        assertEquals(0f, legacyResolved.anisotropyStrength, 1e-5f)
        assertEquals(0f, legacyResolved.iridescenceFactor, 1e-5f)
    }

    @Test
    fun extendedPbrShadersStayWithin16FragmentSamplersAndDelegateOnEs2AndConstrained() {
        val samplerRegex = Regex("""uniform\s+(?:lowp|mediump|highp\s+)?sampler(?:2D|Cube|2DShadow|2DArray)\s+(\w+)\s*;""")
        for (id in listOf(GlesShaderProgramId.PRIM_LIT_EXT, GlesShaderProgramId.RIGGED_MESH_EXT)) {
            val es3Std = GlesShaderCatalog.shaderPair(id, useEs3 = true, profile = GlesShaderProfile.STANDARD)
            val samplers = samplerRegex.findAll(es3Std.fragmentSource).map { it.groupValues[1] }.toList()
            assertTrue(
                "${id.name} must declare <= 16 fragment samplers (found ${samplers.size}: $samplers)",
                samplers.size <= 16,
            )
            assertTrue("uClearcoatMap" in samplers)
            assertTrue("uClearcoatNormalMap" in samplers)
            assertTrue("uSheenMap" in samplers)
            assertTrue("uAnisotropyMap" in samplers)
            assertFalse("uSpecularMap" in samplers)
            assertFalse("uTransmissionThicknessMap" in samplers)
            assertFalse("uRefractColorMap" in samplers)
            assertFalse("uMirrorMap" in samplers)
            assertTrue(es3Std.fragmentSource.contains("distributionGgxAnisotropic"))
            assertTrue(es3Std.fragmentSource.contains("visibilitySmithGgxAnisotropic"))
            assertTrue(es3Std.fragmentSource.contains("evalPbrLightAnisoF0"))
            assertTrue(es3Std.fragmentSource.contains("evalThinFilmIridescenceFresnel"))
            assertTrue(es3Std.fragmentSource.contains("tangentFrame(geomN, geomT, normTbnRot)"))
            assertTrue(es3Std.fragmentSource.contains("tangentFrame(geomN, geomT, uKhrClearcoatNormalRot)"))
            assertTrue(es3Std.fragmentSource.contains("tangentFrame(n, geomT, uKhrBaseRot)"))
            assertFalse(es3Std.fragmentSource.contains("cotangentFrame"))
            assertFalse(es3Std.fragmentSource.contains("dFdx("))
            assertFalse(es3Std.fragmentSource.contains("dFdy("))
            assertTrue(es3Std.fragmentSource.contains("uniform vec2 uClearCoatParams;"))
            assertTrue(es3Std.fragmentSource.contains("uniform vec4 uSpecularMapParams;"))
            assertTrue(es3Std.fragmentSource.contains("uniform vec4 uKhrSpecularXform;"))
            assertTrue(es3Std.fragmentSource.contains("uniform vec2 uKhrSpecularRot;"))
            assertTrue(es3Std.fragmentSource.contains("uExtMapFlags.y <= 0.5 && uSpecularMapParams.x > 0.5 && uSpecularMapParams.w > 0.5"))
            assertTrue(es3Std.fragmentSource.contains("specTex = texture(uClearcoatNormalMap, specSampleUv);"))
            val specModIdx = es3Std.fragmentSource.indexOf("specularColorFactor *= specTex.rgb;")
            val iridBlendIdx = es3Std.fragmentSource.indexOf("specularColorFactor = mix(specularColorFactor, iridF0Scale, iridFactor);")
            assertTrue("Specular color modulation must exist", specModIdx >= 0)
            assertTrue("Thin-film iridescence blend must exist", iridBlendIdx >= 0)
            assertTrue("Specular color modulation must run before thin-film iridescence blending", specModIdx < iridBlendIdx)

            // ES 2.0 and ES 3.0 CONSTRAINED delegate to base lit shader byte-for-byte.
            val baseId = if (id == GlesShaderProgramId.PRIM_LIT_EXT) {
                GlesShaderProgramId.PRIM_LIT
            } else {
                GlesShaderProgramId.RIGGED_MESH
            }
            assertEquals(
                GlesShaderCatalog.shaderPair(baseId, useEs3 = false, profile = GlesShaderProfile.STANDARD),
                GlesShaderCatalog.shaderPair(id, useEs3 = false, profile = GlesShaderProfile.STANDARD),
            )
            assertEquals(
                GlesShaderCatalog.shaderPair(baseId, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
                GlesShaderCatalog.shaderPair(id, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
            )
        }

        // Instanced PRIM_LIT_EXT is supported and stays within 16 samplers.
        val instExt = requireNotNull(
            GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT_EXT, profile = GlesShaderProfile.STANDARD),
        )
        val instSamplers = samplerRegex.findAll(instExt.fragmentSource).map { it.groupValues[1] }.toList()
        assertTrue(instSamplers.size <= 16)
        assertTrue("uAnisotropyMap" in instSamplers)
        assertFalse("uSpecularMap" in instSamplers)
        assertTrue(instExt.fragmentSource.contains("uniform vec4 uSpecularMapParams;"))
        assertTrue(instExt.fragmentSource.contains("uniform vec4 uKhrSpecularXform;"))
        assertTrue(instExt.fragmentSource.contains("uniform vec2 uKhrSpecularRot;"))
        assertTrue("layout(std140) uniform InstanceUniforms" in instExt.vertexSource)
        assertNull(GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.RIGGED_MESH_EXT))

        // Deferred warmup policy: never in CORE_PROGRAMS, gated off on CONSTRAINED and ES 2.0.
        assertFalse(GlesShaderProgramId.PRIM_LIT_EXT in GlesShaderLibrary.CORE_PROGRAMS)
        assertFalse(GlesShaderProgramId.RIGGED_MESH_EXT in GlesShaderLibrary.CORE_PROGRAMS)
        assertTrue(GlesShaderProgramId.PRIM_LIT_EXT in GlesShaderLibrary.DEFERRED_PROGRAMS)
        assertTrue(GlesShaderProgramId.RIGGED_MESH_EXT in GlesShaderLibrary.DEFERRED_PROGRAMS)

        val stdPolicy = GlesShaderWarmupPolicy.resolve(preferEs3 = true, deviceTier = DeviceTier.STANDARD, shadowDetail = 1)
        assertTrue(stdPolicy.extendedPbrEligible)
        assertFalse(stdPolicy.isEligibleForWarmup(GlesShaderProgramId.PRIM_LIT_EXT))
        assertFalse(stdPolicy.isEligibleForWarmup(GlesShaderProgramId.RIGGED_MESH_EXT))

        val constrainedPolicy = GlesShaderWarmupPolicy.resolve(preferEs3 = true, deviceTier = DeviceTier.CONSTRAINED, shadowDetail = 0)
        assertFalse(constrainedPolicy.extendedPbrEligible)
        assertFalse(constrainedPolicy.isEligibleForWarmup(GlesShaderProgramId.PRIM_LIT_EXT))
        assertFalse(constrainedPolicy.isEligibleForWarmup(GlesShaderProgramId.RIGGED_MESH_EXT))

        val es2Policy = GlesShaderWarmupPolicy.resolve(preferEs3 = false, deviceTier = DeviceTier.STANDARD, shadowDetail = 0)
        assertFalse(es2Policy.extendedPbrEligible)
        assertFalse(es2Policy.isEligibleForWarmup(GlesShaderProgramId.PRIM_LIT_EXT))
        assertFalse(es2Policy.isEligibleForWarmup(GlesShaderProgramId.RIGGED_MESH_EXT))
    }

    @Test
    fun plannerRoutesExtendedPbrItemsPreservesRefractionPrecedenceAndSupportsInstancing() {
        val plainPbr = drawItem(localId = 1L, clearcoatFactor = 0.8f)
        assertFalse(GlesDrawListPlanner.isExtendedPbrDrawItem(plainPbr))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(plainPbr))

        val anisoItem = drawItem(localId = 2L, anisotropyStrength = 0.5f)
        assertTrue(GlesDrawListPlanner.isExtendedPbrDrawItem(anisoItem))
        assertEquals(GlesShaderProgramId.PRIM_LIT_EXT, GlesDrawListPlanner.resolveProgramId(anisoItem, allowExtendedPbr = true))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(anisoItem, allowExtendedPbr = false))

        val riggedIridItem = drawItem(localId = 3L, isRigged = true, iridescenceFactor = 0.7f, iridescenceThickness = 400f)
        assertTrue(GlesDrawListPlanner.isExtendedPbrDrawItem(riggedIridItem))
        assertEquals(GlesShaderProgramId.RIGGED_MESH_EXT, GlesDrawListPlanner.resolveProgramId(riggedIridItem, allowExtendedPbr = true))
        assertEquals(GlesShaderProgramId.RIGGED_MESH, GlesDrawListPlanner.resolveProgramId(riggedIridItem, allowExtendedPbr = false))

        // Transmission/refraction takes precedence and stays on base PRIM_LIT.
        val transAnisoItem = drawItem(localId = 4L, transmissionFactor = 0.6f, anisotropyStrength = 0.5f)
        assertFalse(GlesDrawListPlanner.isExtendedPbrDrawItem(transAnisoItem))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(transAnisoItem, allowExtendedPbr = true))

        // Fallback mapping.
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveFallbackProgramId(GlesShaderProgramId.PRIM_LIT_EXT))
        assertEquals(GlesShaderProgramId.RIGGED_MESH, GlesDrawListPlanner.resolveFallbackProgramId(GlesShaderProgramId.RIGGED_MESH_EXT))

        // Static instancing batches matching PRIM_LIT_EXT items and splits mismatched extended params.
        val extA1 = drawItem(localId = 10L, mesh = "car", hasClearcoatMap = true, clearcoatTexGlId = 41, clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS)
        val extA2 = drawItem(localId = 11L, mesh = "car", hasClearcoatMap = true, clearcoatTexGlId = 41, clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS)
        val extB = drawItem(localId = 12L, mesh = "car", hasClearcoatMap = true, clearcoatTexGlId = 42, clearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS)
        assertTrue(GlesDrawListPlanner.isEligibleForStaticInstancing(extA1))

        val batches = GlesDrawListPlanner.planOpaqueInstanceBatches(listOf(extA1, extA2, extB))
        assertEquals(2, batches.size)
        val instBatch = batches.first { it.isInstanced }
        assertEquals(GlesShaderProgramId.PRIM_LIT_EXT, instBatch.programId)
        assertEquals(2, instBatch.instanceCount)
    }

    @Test
    fun splitClearcoatAndSheenPackersProgressiveSelectionAndBoundedLruCachesWork() {
        val ccSrc = solidTexture(4, 4, r = 200, g = 0, b = 0, a = 255)
        val ccRoughSrc = solidTexture(4, 4, r = 0, g = 100, b = 0, a = 255)
        val packedCc = requireNotNull(
            packSplitClearcoatRg(
                clearcoatData = ccSrc,
                clearcoatRoughnessData = ccRoughSrc,
                clearcoatTransform = TextureTransform(),
                clearcoatRoughnessTransform = TextureTransform(),
                maxDimension = 4,
            ),
        )
        assertEquals(4, packedCc.data.width)
        assertEquals(4, packedCc.data.height)
        assertEquals(200, packedCc.data.levels[0][0].toInt() and 0xFF)
        assertEquals(100, packedCc.data.levels[0][1].toInt() and 0xFF)
        assertTrue(packedCc.data.levels.size >= 2)

        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val ccProgressivePending = resolveProgressiveClearcoat(
            clearcoatTextureId = id1,
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = id2,
            clearcoatRoughnessTransform = TextureTransform(),
            clearcoatTexture = "ccTex",
            clearcoatRoughnessTexture = "ccRoughTex",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("ccTex", ccProgressivePending.texture)
        assertEquals(ClearcoatChannelMask.CLEARCOAT, ccProgressivePending.channelMask)
        assertFalse(ccProgressivePending.usingPackedRg)

        val ccProgressivePacked = resolveProgressiveClearcoat(
            clearcoatTextureId = id1,
            clearcoatTransform = TextureTransform(),
            clearcoatRoughnessTextureId = id2,
            clearcoatRoughnessTransform = TextureTransform(),
            clearcoatTexture = "ccTex",
            clearcoatRoughnessTexture = "ccRoughTex",
            packedTexture = "packedRg",
            packedTransform = TextureTransform(),
        )
        assertEquals("packedRg", ccProgressivePacked.texture)
        assertEquals(ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS, ccProgressivePacked.channelMask)
        assertTrue(ccProgressivePacked.usingPackedRg)

        val sheenColSrc = solidTexture(4, 4, r = 180, g = 120, b = 60, a = 255)
        val sheenRoughSrc = solidTexture(4, 4, r = 0, g = 0, b = 0, a = 90)
        val packedSheen = requireNotNull(
            packSplitSheenRgba(
                sheenColorData = sheenColSrc,
                sheenRoughnessData = sheenRoughSrc,
                sheenColorTransform = TextureTransform(),
                sheenRoughnessTransform = TextureTransform(),
                maxDimension = 4,
            ),
        )
        assertEquals(180, packedSheen.data.levels[0][0].toInt() and 0xFF)
        assertEquals(120, packedSheen.data.levels[0][1].toInt() and 0xFF)
        assertEquals(60, packedSheen.data.levels[0][2].toInt() and 0xFF)
        assertEquals(90, packedSheen.data.levels[0][3].toInt() and 0xFF)

        val shProgressivePacked = resolveProgressiveSheen(
            sheenColorTextureId = id1,
            sheenColorTransform = TextureTransform(),
            sheenRoughnessTextureId = id2,
            sheenRoughnessTransform = TextureTransform(),
            sheenColorTexture = "shCol",
            sheenRoughnessTexture = "shRough",
            packedTexture = "packedRgba",
            packedTransform = TextureTransform(),
        )
        assertEquals("packedRgba", shProgressivePacked.texture)
        assertEquals(SheenChannelMask.COLOR_AND_ROUGHNESS, shProgressivePacked.channelMask)
        assertTrue(shProgressivePacked.usingPackedRgba)

        // Bounded LRU GPU caches invoke onBeforeDestroyTexture on eviction.
        val destroyedCcIds = mutableListOf<Int>()
        var nextGlId = 100
        val ccGpuCache = GlesSplitClearcoatCache(
            maxEntries = 1,
            maxBytes = 1024 * 1024,
            uploadTexture = { packed ->
                GlesSplitClearcoatCache.Entry(
                    glId = nextGlId++,
                    isTopDown = packed.data.isTopDown,
                    outputTransform = packed.outputTransform,
                    gpuBytes = packed.estimatedBytes,
                )
            },
            deleteGlTexture = { /* no-op in JVM test */ },
        ).apply {
            onBeforeDestroyTexture = { destroyedCcIds += it }
        }
        val keyA = SplitClearcoatKey(id1, TextureTransform(), id2, TextureTransform(), 4)
        val keyB = SplitClearcoatKey(id2, TextureTransform(), id1, TextureTransform(), 4)
        val e1 = ccGpuCache.getOrUpload(keyA, packedCc)
        val e2 = ccGpuCache.getOrUpload(keyB, packedCc)
        assertNotNull(e1)
        assertNotNull(e2)
        assertEquals(1, ccGpuCache.size)
        assertEquals(listOf(100), destroyedCcIds)
        ccGpuCache.destroy()
        assertEquals(0, ccGpuCache.size)

        val destroyedSheenIds = mutableListOf<Int>()
        val sheenGpuCache = GlesSplitSheenCache(
            maxEntries = 1,
            maxBytes = 1024 * 1024,
            uploadTexture = { packed, isSrgb ->
                GlesSplitSheenCache.Entry(
                    glId = nextGlId++,
                    isTopDown = packed.data.isTopDown,
                    isSrgb = isSrgb,
                    outputTransform = packed.outputTransform,
                    gpuBytes = packed.estimatedBytes,
                )
            },
            deleteGlTexture = { /* no-op in JVM test */ },
        ).apply {
            onBeforeDestroyTexture = { destroyedSheenIds += it }
        }
        val shKeyA = SplitSheenKey(id1, TextureTransform(), id2, TextureTransform(), 4)
        val shKeyB = SplitSheenKey(id2, TextureTransform(), id1, TextureTransform(), 4)
        assertNotNull(sheenGpuCache.getOrUpload(shKeyA, packedSheen, useSrgbInternalFormat = true))
        assertNotNull(sheenGpuCache.getOrUpload(shKeyB, packedSheen, useSrgbInternalFormat = true))
        assertEquals(1, sheenGpuCache.size)
        assertEquals(1, destroyedSheenIds.size)
        sheenGpuCache.resetAfterContextLoss()
        assertEquals(0, sheenGpuCache.size)

        // CPU pack caches trim & close cleanly.
        val ccPackCache = SplitClearcoatPackCache(maxEntries = 2, maxBytes = 64 * 1024)
        val shPackCache = SplitSheenPackCache(maxEntries = 2, maxBytes = 64 * 1024)
        ccPackCache.trimMemory(aggressive = true)
        shPackCache.trimMemory(aggressive = true)
        ccPackCache.close()
        shPackCache.close()
    }

    @Test
    fun drawListTexturesRebindsAndScrubsExtendedPbrSlotsInPlace() {
        val ccId = UUID.randomUUID()
        val ccNormId = UUID.randomUUID()
        val sheenId = UUID.randomUUID()
        val anisoId = UUID.randomUUID()
        val item = drawItem(
            localId = 55L,
            clearcoatTextureId = ccId,
            clearcoatNormalTextureId = ccNormId,
            sheenTextureId = sheenId,
            anisotropyTextureId = anisoId,
            pendingClearcoatChannelMask = ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS,
            pendingSheenChannelMask = SheenChannelMask.COLOR_AND_ROUGHNESS,
        )

        val items = mutableListOf(item)
        val applyResult = applyUploadedTexturesToDrawItems(
            items = items,
            uploadedIds = setOf(ccId, ccNormId, sheenId, anisoId),
            whiteTextureId = 1,
            resolveBinding = { id, slot ->
                when (slot) {
                    GlesTextureSlot.CLEARCOAT -> if (id == ccId) GlesResolvedTextureBinding(glId = 501, isTopDown = true) else null
                    GlesTextureSlot.CLEARCOAT_NORMAL -> if (id == ccNormId) GlesResolvedTextureBinding(glId = 502, isTopDown = false) else null
                    GlesTextureSlot.SHEEN -> if (id == sheenId) GlesResolvedTextureBinding(glId = 503, isTopDown = true, isSrgb = true) else null
                    GlesTextureSlot.ANISOTROPY -> if (id == anisoId) GlesResolvedTextureBinding(glId = 504, isTopDown = false) else null
                    else -> null
                }
            },
        )
        assertTrue(applyResult.updatedCount > 0)
        assertTrue(applyResult.opaqueSortKeyChanged)
        val bound = items[0]
        assertTrue(bound.hasClearcoatMap)
        assertEquals(501, bound.clearcoatTexGlId)
        assertEquals(ClearcoatChannelMask.CLEARCOAT_AND_ROUGHNESS, bound.clearcoatChannelMask)
        assertTrue(bound.hasClearcoatNormalMap)
        assertEquals(502, bound.clearcoatNormalTexGlId)
        assertTrue(bound.hasSheenMap)
        assertEquals(503, bound.sheenTexGlId)
        assertTrue(bound.sheenTexIsSrgb)
        assertEquals(SheenChannelMask.COLOR_AND_ROUGHNESS, bound.sheenChannelMask)
        assertTrue(bound.hasAnisotropyMap)
        assertEquals(504, bound.anisotropyTexGlId)

        // Eviction scrubs GL IDs and resets flags/channel masks.
        assertTrue(rebindOrClearDrawItemsTexture(items, oldGlId = 501, replacementGlId = null, whiteTextureId = 1))
        val afterEvict = items[0]
        assertFalse(afterEvict.hasClearcoatMap)
        assertEquals(0, afterEvict.clearcoatTexGlId)
        assertEquals(ClearcoatChannelMask.NONE, afterEvict.clearcoatChannelMask)

        assertTrue(rebindOrClearDrawItemsTexture(items, oldGlId = 503, replacementGlId = 603, whiteTextureId = 1, replacementFlipY = false, replacementIsSrgb = false))
        val afterRebind = items[0]
        assertTrue(afterRebind.hasSheenMap)
        assertEquals(603, afterRebind.sheenTexGlId)
        assertFalse(afterRebind.sheenTexIsSrgb)
    }

    @Test
    fun diffuseTransmissionMaterialsRoutingShadersAndDrawListRebindWork() {
        val dtFactorId = UUID.randomUUID()
        val dtColorId = UUID.randomUUID()
        val dtFactorXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 2f)
        val dtColorXform = TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 1.5f, scaleV = 1.5f)
        val pbr = basePbr(
            textures = mapOf(
                TextureSlot.DIFFUSE_TRANSMISSION to dtFactorId,
                TextureSlot.DIFFUSE_TRANSMISSION_COLOR to dtColorId,
            ),
            transforms = mapOf(
                TextureSlot.DIFFUSE_TRANSMISSION to dtFactorXform,
                TextureSlot.DIFFUSE_TRANSMISSION_COLOR to dtColorXform,
            ),
        )

        val resolved = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false, allowClearcoatSheen = true)
        assertEquals(dtFactorXform, resolved.diffuseTransmissionKhr)
        assertEquals(dtColorXform, resolved.diffuseTransmissionColorKhr)

        val extTex = resolveGlesExtendedPbrTextures(isEs3 = true, isJelly = false, pbr = pbr, allowClearcoatSheen = true)
        assertEquals(dtFactorId, extTex.diffuseTransmissionTextureId)
        assertEquals(dtColorId, extTex.diffuseTransmissionColorTextureId)

        // Suppressed on ES 2.0, jelly, unlit, or allowClearcoatSheen = false.
        assertNull(resolveGlesExtendedPbrTextures(isEs3 = false, isJelly = false, pbr = pbr).diffuseTransmissionTextureId)
        assertNull(resolveGlesExtendedPbrTextures(isEs3 = true, isJelly = true, pbr = pbr).diffuseTransmissionColorTextureId)
        assertNull(resolveGlesExtendedPbrTextures(isEs3 = true, isJelly = false, pbr = pbr.copy(unlit = true)).diffuseTransmissionTextureId)
        assertNull(resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false, allowClearcoatSheen = false).diffuseTransmissionKhr)

        // Planner routes opaque/masked & rigged diffuse transmission faces to PRIM_LIT_EXT / RIGGED_MESH_EXT on ES 3.0 STANDARD.
        val opaqueDt = drawItem(
            localId = 101L,
            mesh = "leaf",
            hasSheenMap = true,
            sheenTexGlId = 71,
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR,
        )
        assertTrue(GlesDrawListPlanner.isExtendedPbrDrawItem(opaqueDt))
        assertEquals(GlesShaderProgramId.PRIM_LIT_EXT, GlesDrawListPlanner.resolveProgramId(opaqueDt, allowExtendedPbr = true))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(opaqueDt, allowExtendedPbr = false))

        val riggedDt = drawItem(
            localId = 102L,
            mesh = "avatarCloth",
            isRigged = true,
            hasSheenMap = true,
            sheenTexGlId = 72,
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR,
        )
        assertTrue(GlesDrawListPlanner.isExtendedPbrDrawItem(riggedDt))
        assertEquals(GlesShaderProgramId.RIGGED_MESH_EXT, GlesDrawListPlanner.resolveProgramId(riggedDt, allowExtendedPbr = true))
        assertEquals(GlesShaderProgramId.RIGGED_MESH, GlesDrawListPlanner.resolveProgramId(riggedDt, allowExtendedPbr = false))

        // Transparent faces never route to PRIM_LIT_EXT for diffuse transmission alone.
        val transparentDt = drawItem(
            localId = 103L,
            isTransparent = true,
            hasSheenMap = true,
            sheenTexGlId = 73,
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.COLOR,
        )
        assertFalse(GlesDrawListPlanner.isExtendedPbrDrawItem(transparentDt))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(transparentDt, allowExtendedPbr = true))

        // Static instancing batches identical diffuseTransmissionChannelMask and splits mismatched masks.
        val dtBatch1 = drawItem(localId = 110L, mesh = "foliage", hasSheenMap = true, sheenTexGlId = 74, diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR)
        val dtBatch2 = drawItem(localId = 111L, mesh = "foliage", hasSheenMap = true, sheenTexGlId = 74, diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR)
        val dtBatchDiff = drawItem(localId = 112L, mesh = "foliage", hasSheenMap = true, sheenTexGlId = 74, diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR)
        val batches = GlesDrawListPlanner.planOpaqueInstanceBatches(listOf(dtBatch1, dtBatch2, dtBatchDiff))
        assertEquals(2, batches.size)
        val instBatch = batches.first { it.isInstanced }
        assertEquals(GlesShaderProgramId.PRIM_LIT_EXT, instBatch.programId)
        assertEquals(2, instBatch.instanceCount)

        // GlesLitExtShaders samples uSheenMap for diffuse transmission masks 1, 2, 3 when uExtChannelParams.w > 0.5 && uExtChannelParams.y <= 0.5,
        // modulates linear transmission with inverted sssThickness polarity, and unifies hasSss guards across sun, point, and spot-projector paths.
        val extShaders = listOf(
            GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT_EXT, useEs3 = true, profile = GlesShaderProfile.STANDARD),
            GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH_EXT, useEs3 = true, profile = GlesShaderProfile.STANDARD),
        )
        for (extShader in extShaders) {
            val frag = extShader.fragmentSource
            assertTrue(frag.contains("uExtChannelParams.y <= 0.5 && uExtChannelParams.w > 0.5"))
            assertTrue(frag.contains("float dtMask = floor(uExtChannelParams.w + 0.5);"))
            assertTrue(frag.contains("if (mod(dtMask, 2.0) > 0.5)"))
            assertTrue(frag.contains("if (dtMask >= 1.5)"))
            assertTrue(frag.contains("bool hasSss = sssThickness > 0.001 || uSubsurfaceParams.y > 0.001;"))
            assertTrue(frag.contains("float effectiveTransmission = (1.0 - sssThickness) * clamp(dtTex.a, 0.0, 1.0);"))
            assertTrue(frag.contains("sssThickness = clamp(1.0 - effectiveTransmission, 0.0, 1.0);"))
            assertTrue(frag.contains("hasSss = hasSss && effectiveTransmission > 0.001;"))
            assertFalse(frag.contains("sssThickness *= clamp(dtTex.a, 0.0, 1.0);"))
            assertFalse(frag.contains("uSubsurfaceParams.y > 0.001 && uExtChannelParams.w <= 0.5"))
            assertTrue(frag.contains("sssColor *= dtRgb;"))
            assertTrue(frag.contains("uExtChannelParams.y > 0.5"))

            // Spot-projector helper receives hasSss and guards subsurface with if (hasSss) instead of sssThickness > 0.001.
            val spotStart = frag.indexOf("vec3 evalSpotProjectorsPbrExt(")
            val mainStart = frag.indexOf("void main()")
            assertTrue(spotStart >= 0 && mainStart > spotStart)
            val spotHelper = frag.substring(spotStart, mainStart)
            val mainBody = frag.substring(mainStart)
            assertTrue(spotHelper.contains("bool hasSss,"))
            assertTrue(spotHelper.contains("if (hasSss)"))
            assertFalse(spotHelper.contains("if (sssThickness > 0.001)"))
            assertTrue(mainBody.contains("evalSpotProjectorsPbrExt("))
            assertTrue(Regex("""sheenMax,\s+hasSss,\s+sssThickness,""").containsMatchIn(mainBody))
            // Sun and point-light loops both guard evalSkinSubsurface with if (hasSss).
            val mainHasSssMatches = Regex("""if\s*\(\s*hasSss\s*\)""").findAll(mainBody).count()
            assertEquals(2, mainHasSssMatches)
        }

        // DrawListTextures binds pendingDiffuseTransmissionChannelMask on shared sheen slot and scrubs on eviction.
        val pendingDtItem = drawItem(
            localId = 200L,
            sheenTextureId = dtColorId,
            pendingDiffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.COLOR,
        )
        val dtItems = mutableListOf(pendingDtItem)
        val dtApply = applyUploadedTexturesToDrawItems(
            items = dtItems,
            uploadedIds = setOf(dtColorId),
            whiteTextureId = 1,
            resolveBinding = { id, slot ->
                if (slot == GlesTextureSlot.SHEEN && id == dtColorId) {
                    GlesResolvedTextureBinding(glId = 811, isTopDown = true, isSrgb = true)
                } else {
                    null
                }
            },
        )
        assertEquals(1, dtApply.updatedCount)
        assertTrue(dtItems[0].hasSheenMap)
        assertEquals(811, dtItems[0].sheenTexGlId)
        assertEquals(DiffuseTransmissionChannelMask.COLOR, dtItems[0].diffuseTransmissionChannelMask)
        assertEquals(SheenChannelMask.NONE, dtItems[0].sheenChannelMask)

        assertTrue(rebindOrClearDrawItemsTexture(dtItems, oldGlId = 811, replacementGlId = null, whiteTextureId = 1))
        assertFalse(dtItems[0].hasSheenMap)
        assertEquals(0, dtItems[0].sheenTexGlId)
        assertEquals(DiffuseTransmissionChannelMask.NONE, dtItems[0].diffuseTransmissionChannelMask)
    }

    @Test
    fun extendedPbrUnit12MultiplexingEnforcesMutualExclusionAndSplitsInstancedSpecularBatches() {
        val whiteTexId = 1

        // Specular map only -> binds specular texture, clearcoat normal inactive.
        val specOnly = drawItem(
            localId = 301L,
            anisotropyStrength = 0.5f,
            hasSpecularMap = true,
            specularTexGlId = 901,
        )
        val specOnlyBinding = resolveGlesExtUnit12Binding(specOnly, allowLayeredPbr = true, whiteTextureId = whiteTexId)
        assertTrue(specOnlyBinding.useSpecularMap)
        assertFalse(specOnlyBinding.useClearcoatNormalMap)
        assertEquals(901, specOnlyBinding.textureGlId)

        // Clearcoat normal map only -> binds clearcoat normal texture, specular inactive.
        val ccNormOnly = drawItem(
            localId = 302L,
            hasClearcoatNormalMap = true,
            clearcoatNormalTexGlId = 902,
        )
        val ccNormOnlyBinding = resolveGlesExtUnit12Binding(ccNormOnly, allowLayeredPbr = true, whiteTextureId = whiteTexId)
        assertFalse(ccNormOnlyBinding.useSpecularMap)
        assertTrue(ccNormOnlyBinding.useClearcoatNormalMap)
        assertEquals(902, ccNormOnlyBinding.textureGlId)

        // Both maps present -> specular takes precedence on unit 12 and disables clearcoat normal.
        val bothMaps = drawItem(
            localId = 303L,
            hasSpecularMap = true,
            specularTexGlId = 903,
            hasClearcoatNormalMap = true,
            clearcoatNormalTexGlId = 904,
        )
        val bothBinding = resolveGlesExtUnit12Binding(bothMaps, allowLayeredPbr = true, whiteTextureId = whiteTexId)
        assertTrue(bothBinding.useSpecularMap)
        assertFalse(bothBinding.useClearcoatNormalMap)
        assertEquals(903, bothBinding.textureGlId)

        // Under thermal throttling / battery saver (allowLayeredPbr = false), specular remains active
        // while clearcoat normal is disabled.
        val throttledBothBinding = resolveGlesExtUnit12Binding(bothMaps, allowLayeredPbr = false, whiteTextureId = whiteTexId)
        assertTrue(throttledBothBinding.useSpecularMap)
        assertFalse(throttledBothBinding.useClearcoatNormalMap)
        assertEquals(903, throttledBothBinding.textureGlId)

        val throttledCcNormBinding = resolveGlesExtUnit12Binding(ccNormOnly, allowLayeredPbr = false, whiteTextureId = whiteTexId)
        assertFalse(throttledCcNormBinding.useSpecularMap)
        assertFalse(throttledCcNormBinding.useClearcoatNormalMap)
        assertEquals(whiteTexId, throttledCcNormBinding.textureGlId)

        // Legacy specular mode disables both unit 12 maps and falls back to whiteTextureId.
        val legacyItem = drawItem(
            localId = 304L,
            legacySpecularMode = true,
            hasSpecularMap = true,
            specularTexGlId = 905,
            hasClearcoatNormalMap = true,
            clearcoatNormalTexGlId = 906,
        )
        val legacyBinding = resolveGlesExtUnit12Binding(legacyItem, allowLayeredPbr = true, whiteTextureId = whiteTexId)
        assertFalse(legacyBinding.useSpecularMap)
        assertFalse(legacyBinding.useClearcoatNormalMap)
        assertEquals(whiteTexId, legacyBinding.textureGlId)

        // Static instancing on PRIM_LIT_EXT batches matching specular map bindings and splits when
        // specular texture GL IDs or channel masks differ.
        val specExtA1 = drawItem(
            localId = 310L,
            mesh = "carPanel",
            anisotropyStrength = 0.6f,
            hasSpecularMap = true,
            specularTexGlId = 910,
            specularChannelMask = SpecularChannelMode.MASK_RGBA,
        )
        val specExtA2 = drawItem(
            localId = 311L,
            mesh = "carPanel",
            anisotropyStrength = 0.6f,
            hasSpecularMap = true,
            specularTexGlId = 910,
            specularChannelMask = SpecularChannelMode.MASK_RGBA,
        )
        val specExtDiffTex = drawItem(
            localId = 312L,
            mesh = "carPanel",
            anisotropyStrength = 0.6f,
            hasSpecularMap = true,
            specularTexGlId = 911,
            specularChannelMask = SpecularChannelMode.MASK_RGBA,
        )
        val specExtDiffMask = drawItem(
            localId = 313L,
            mesh = "carPanel",
            anisotropyStrength = 0.6f,
            hasSpecularMap = true,
            specularTexGlId = 910,
            specularChannelMask = SpecularChannelMode.MASK_ALPHA,
        )
        val specBatches = GlesDrawListPlanner.planOpaqueInstanceBatches(
            listOf(specExtA1, specExtA2, specExtDiffTex, specExtDiffMask),
        )
        assertEquals(3, specBatches.size)
        val instancedSpecBatch = specBatches.first { it.isInstanced }
        assertEquals(GlesShaderProgramId.PRIM_LIT_EXT, instancedSpecBatch.programId)
        assertEquals(2, instancedSpecBatch.instanceCount)
    }
}
