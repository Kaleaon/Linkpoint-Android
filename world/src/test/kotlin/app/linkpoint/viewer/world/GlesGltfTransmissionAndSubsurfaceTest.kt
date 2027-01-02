package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesParticleDepthSource
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesResolvedTextureBinding
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSkyIblManager
import app.linkpoint.viewer.world.gles.GlesTextureSlot
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.ensureGlesRefractionSnapshot
import app.linkpoint.viewer.world.gles.isGlesAvatarSkinSubsurfaceAllowed
import app.linkpoint.viewer.world.gles.isGlesRefractionDepthCaptured
import app.linkpoint.viewer.world.gles.isGlesTransmissiveDrawItem
import app.linkpoint.viewer.world.gles.resolveGlesDiffuseTransmissionSubsurfaceUniforms
import app.linkpoint.viewer.world.gles.resolveGlesFaceMaterial
import app.linkpoint.viewer.world.gles.resolveGlesGodRaysDepthPlan
import app.linkpoint.viewer.world.gles.resolveGlesParticleDepthPlan
import app.linkpoint.viewer.world.gles.resolveGlesTransmissivePassState
import app.linkpoint.viewer.world.gles.shouldUseGlesWaterRefraction
import app.linkpoint.viewer.world.gles.uploadGlesSubsurfaceUniforms
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import app.linkpoint.viewer.world.shared.TransmissionThicknessChannelMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Pure-JVM unit tests for GLES glTF transmission (`KHR_materials_transmission`), volume
 * (`KHR_materials_volume`), and diffuse transmission (`KHR_materials_diffuse_transmission`)
 * subsurface shading:
 * - [resolveGlesFaceMaterial] transmission, thickness, Beer-Lambert absorption, and subsurface resolution
 * - [uploadGlesSubsurfaceUniforms] for PBR diffuse transmission and avatar skin with tier/thermal/battery gates
 * - ES 3.0 STANDARD vs CONSTRAINED (`gles30_low`) vs ES 2.0 (`gles20`) shader contracts and <= 16 sampler budget
 * - [ensureGlesRefractionSnapshot] shared pre-water / on-demand refraction snapshot policy
 * - [GlesDrawListPlanner], [RetainedGlesDrawCache], [GlesProgram], and [GlesDrawShadowState] integration
 */
class GlesGltfTransmissionAndSubsurfaceTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val identityMatrix = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun basePbr(
        unlit: Boolean = false,
        transmissionFactor: Float = 0f,
        thicknessFactor: Float = 0f,
        attenuationDistance: Float = Float.POSITIVE_INFINITY,
        attenuationColor: FloatArray = floatArrayOf(1f, 1f, 1f),
        diffuseTransmissionFactor: Float = 0f,
        diffuseTransmissionColorFactor: FloatArray = floatArrayOf(1f, 1f, 1f),
        transmissionTextureTransform: TextureTransform = TextureTransform(),
        thicknessTextureTransform: TextureTransform = TextureTransform(),
    ): ResolvedPbr = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0f,
        roughness = 0.2f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = emptyMap(),
        unlit = unlit,
        transmissionFactor = transmissionFactor,
        thicknessFactor = thicknessFactor,
        attenuationDistance = attenuationDistance,
        attenuationColor = attenuationColor,
        diffuseTransmissionFactor = diffuseTransmissionFactor,
        diffuseTransmissionColorFactor = diffuseTransmissionColorFactor,
        transmissionTextureTransform = transmissionTextureTransform,
        thicknessTextureTransform = thicknessTextureTransform,
    )

    private fun drawItem(
        localId: Long,
        isPbr: Boolean = true,
        isTransparent: Boolean = false,
        transmissionFactor: Float = 0f,
        distSq: Float = 10f,
        pbrDiffuseTransmissionSubsurface: Boolean = false,
        subsurfaceThickness: Float = 0f,
        subsurfacePower: Float = 0f,
        subsurfaceColorR: Float = 0f,
        subsurfaceColorG: Float = 0f,
        subsurfaceColorB: Float = 0f,
        avatarSkinSubsurface: Boolean = false,
        transmissionThicknessTexGlId: Int = 0,
        transmissionThicknessTextureId: UUID? = null,
        pendingTransmissionThicknessChannelMask: Float = TransmissionThicknessChannelMask.NONE,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = "mesh-$localId",
        modelMatrix = identityMatrix,
        textureGlId = 11,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        isPbr = isPbr,
        isTransparent = isTransparent,
        distSq = distSq,
        transmissionFactor = transmissionFactor,
        pbrDiffuseTransmissionSubsurface = pbrDiffuseTransmissionSubsurface,
        subsurfaceThickness = subsurfaceThickness,
        subsurfacePower = subsurfacePower,
        subsurfaceColorR = subsurfaceColorR,
        subsurfaceColorG = subsurfaceColorG,
        subsurfaceColorB = subsurfaceColorB,
        avatarSkinSubsurface = avatarSkinSubsurface,
        transmissionThicknessTexGlId = transmissionThicknessTexGlId,
        hasTransmissionThicknessMap = transmissionThicknessTexGlId != 0,
        transmissionThicknessTextureId = transmissionThicknessTextureId,
        pendingTransmissionThicknessChannelMask = pendingTransmissionThicknessChannelMask,
    )

    @Test
    fun `resolveGlesFaceMaterial resolves transmission thickness Beer-Lambert absorption and diffuse transmission subsurface`() {
        val transXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val thickXform = TextureTransform(offsetU = 0.3f, offsetV = 0.4f, scaleU = 1.5f, scaleV = 0.5f, rotation = 0.25f)
        val pbr = basePbr(
            transmissionFactor = 0.85f,
            thicknessFactor = 0.4f,
            attenuationDistance = 2.0f,
            attenuationColor = floatArrayOf(0.2f, 0.8f, 0.5f),
            diffuseTransmissionFactor = 0.75f,
            diffuseTransmissionColorFactor = floatArrayOf(0.3f, 0.9f, 0.2f),
            transmissionTextureTransform = transXform,
            thicknessTextureTransform = thickXform,
        )

        val resolved = resolveGlesFaceMaterial(
            pbr = pbr,
            legacyMaterial = null,
            isJelly = false,
            shininess = 0,
            bumpiness = 0,
            pbrMaterialsEnabled = true,
        )
        val expectedAbsorption = pbr.computeAbsorption()
        val expectedSss = resolveGlesDiffuseTransmissionSubsurfaceUniforms(pbr)

        assertEquals(0.85f, resolved.transmissionFactor, 1e-6f)
        assertEquals(0.4f, resolved.thicknessFactor, 1e-6f)
        assertEquals(expectedAbsorption[0], resolved.absorptionR, 1e-6f)
        assertEquals(expectedAbsorption[1], resolved.absorptionG, 1e-6f)
        assertEquals(expectedAbsorption[2], resolved.absorptionB, 1e-6f)
        assertEquals(transXform, resolved.transmissionKhr)
        assertEquals(thickXform, resolved.thicknessKhr)

        assertTrue(resolved.diffuseTransmissionSubsurface)
        assertEquals(expectedSss.thickness, resolved.subsurfaceThickness, 1e-6f)
        assertEquals(expectedSss.power, resolved.subsurfacePower, 1e-6f)
        assertEquals(expectedSss.colorR, resolved.subsurfaceColorR, 1e-6f)
        assertEquals(expectedSss.colorG, resolved.subsurfaceColorG, 1e-6f)
        assertEquals(expectedSss.colorB, resolved.subsurfaceColorB, 1e-6f)
    }

    @Test
    fun `resolveGlesFaceMaterial disables transmission and subsurface on jelly and unlit faces`() {
        val pbr = basePbr(
            transmissionFactor = 0.9f,
            thicknessFactor = 1.0f,
            attenuationDistance = 1.0f,
            attenuationColor = floatArrayOf(0.1f, 0.5f, 0.9f),
            diffuseTransmissionFactor = 0.8f,
        )

        val jellyMat = resolveGlesFaceMaterial(
            pbr = pbr,
            legacyMaterial = null,
            isJelly = true,
            shininess = 0,
            bumpiness = 0,
            pbrMaterialsEnabled = true,
        )
        assertEquals(0f, jellyMat.transmissionFactor, 1e-6f)
        assertEquals(0f, jellyMat.thicknessFactor, 1e-6f)
        assertEquals(0f, jellyMat.absorptionR, 1e-6f)
        assertFalse(jellyMat.diffuseTransmissionSubsurface)

        val unlitMat = resolveGlesFaceMaterial(
            pbr = basePbr(unlit = true, transmissionFactor = 0.9f, diffuseTransmissionFactor = 0.8f),
            legacyMaterial = null,
            isJelly = false,
            shininess = 0,
            bumpiness = 0,
            pbrMaterialsEnabled = true,
        )
        assertEquals(0f, unlitMat.transmissionFactor, 1e-6f)
        assertFalse(unlitMat.diffuseTransmissionSubsurface)
    }

    @Test
    fun `uploadGlesSubsurfaceUniforms supports PBR diffuse transmission and avatar skin and honors policy gates`() {
        val leafPbr = basePbr(
            diffuseTransmissionFactor = 1.0f,
            diffuseTransmissionColorFactor = floatArrayOf(0.25f, 0.85f, 0.15f),
            thicknessFactor = 0f,
        )
        val expectedSss = resolveGlesDiffuseTransmissionSubsurfaceUniforms(leafPbr)
        val leafItem = drawItem(
            localId = 1L,
            pbrDiffuseTransmissionSubsurface = true,
            subsurfaceThickness = expectedSss.thickness,
            subsurfacePower = expectedSss.power,
            subsurfaceColorR = expectedSss.colorR,
            subsurfaceColorG = expectedSss.colorG,
            subsurfaceColorB = expectedSss.colorB,
        )

        val state = GlesDrawShadowState()
        val uploadedParams = mutableListOf<Pair<Float, Float>>()
        val uploadedColors = mutableListOf<Triple<Float, Float, Float>>()

        val allowStandard = isGlesAvatarSkinSubsurfaceAllowed(
            deviceTier = DeviceTier.STANDARD,
            batterySaverEnabled = false,
            budgetTier = BudgetTier.FULL,
            thermalThrottling = false,
        )
        assertTrue(allowStandard)

        uploadGlesSubsurfaceUniforms(
            drawShadowState = state,
            subsurfaceParamsLoc = 10,
            subsurfaceColorLoc = 11,
            avatarSkinSubsurface = leafItem.avatarSkinSubsurface,
            pbrDiffuseTransmissionSubsurface = leafItem.pbrDiffuseTransmissionSubsurface,
            subsurfaceThickness = leafItem.subsurfaceThickness,
            subsurfacePower = leafItem.subsurfacePower,
            subsurfaceColorR = leafItem.subsurfaceColorR,
            subsurfaceColorG = leafItem.subsurfaceColorG,
            subsurfaceColorB = leafItem.subsurfaceColorB,
            isTransparent = leafItem.isTransparent,
            allowSubsurface = allowStandard,
            uploadSubsurfaceParams = { _, t, p -> uploadedParams += (t to p) },
            uploadSubsurfaceColor = { _, r, g, b -> uploadedColors += Triple(r, g, b) },
        )

        assertEquals(1, uploadedParams.size)
        assertEquals(expectedSss.thickness, uploadedParams[0].first, 1e-6f)
        assertEquals(expectedSss.power, uploadedParams[0].second, 1e-6f)
        assertEquals(1, uploadedColors.size)
        assertEquals(expectedSss.colorR, uploadedColors[0].first, 1e-6f)
        assertEquals(expectedSss.colorG, uploadedColors[0].second, 1e-6f)
        assertEquals(expectedSss.colorB, uploadedColors[0].third, 1e-6f)

        // Second identical upload is deduplicated by GlesDrawShadowState.
        uploadGlesSubsurfaceUniforms(
            drawShadowState = state,
            subsurfaceParamsLoc = 10,
            subsurfaceColorLoc = 11,
            avatarSkinSubsurface = leafItem.avatarSkinSubsurface,
            pbrDiffuseTransmissionSubsurface = leafItem.pbrDiffuseTransmissionSubsurface,
            subsurfaceThickness = leafItem.subsurfaceThickness,
            subsurfacePower = leafItem.subsurfacePower,
            subsurfaceColorR = leafItem.subsurfaceColorR,
            subsurfaceColorG = leafItem.subsurfaceColorG,
            subsurfaceColorB = leafItem.subsurfaceColorB,
            isTransparent = leafItem.isTransparent,
            allowSubsurface = allowStandard,
            uploadSubsurfaceParams = { _, t, p -> uploadedParams += (t to p) },
            uploadSubsurfaceColor = { _, r, g, b -> uploadedColors += Triple(r, g, b) },
        )
        assertEquals(1, uploadedParams.size)

        // Avatar skin item uploads default skin constants.
        val skinItem = drawItem(localId = 2L, isPbr = false, avatarSkinSubsurface = true)
        uploadGlesSubsurfaceUniforms(
            drawShadowState = state,
            subsurfaceParamsLoc = 10,
            subsurfaceColorLoc = 11,
            avatarSkinSubsurface = skinItem.avatarSkinSubsurface,
            pbrDiffuseTransmissionSubsurface = skinItem.pbrDiffuseTransmissionSubsurface,
            isTransparent = skinItem.isTransparent,
            allowSubsurface = true,
            uploadSubsurfaceParams = { _, t, p -> uploadedParams += (t to p) },
            uploadSubsurfaceColor = { _, r, g, b -> uploadedColors += Triple(r, g, b) },
        )
        assertEquals(2, uploadedParams.size)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_THICKNESS, uploadedParams[1].first, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_POWER, uploadedParams[1].second, 1e-6f)

        // Policy gates disable subsurface (uploading 0, 0).
        val gateCases = listOf(
            Triple(DeviceTier.CONSTRAINED, false, BudgetTier.FULL to false),
            Triple(DeviceTier.HIGH_END, true, BudgetTier.FULL to false),
            Triple(DeviceTier.HIGH_END, false, BudgetTier.CONSERVE to false),
            Triple(DeviceTier.HIGH_END, false, BudgetTier.FULL to true),
        )
        for ((tier, battery, budgetThermal) in gateCases) {
            val allowed = isGlesAvatarSkinSubsurfaceAllowed(
                deviceTier = tier,
                batterySaverEnabled = battery,
                budgetTier = budgetThermal.first,
                thermalThrottling = budgetThermal.second,
            )
            assertFalse("Policy gate $tier/$battery/$budgetThermal must disallow subsurface", allowed)
            val freshState = GlesDrawShadowState()
            var thickness = -1f
            var power = -1f
            uploadGlesSubsurfaceUniforms(
                drawShadowState = freshState,
                subsurfaceParamsLoc = 10,
                subsurfaceColorLoc = 11,
                avatarSkinSubsurface = leafItem.avatarSkinSubsurface,
                pbrDiffuseTransmissionSubsurface = leafItem.pbrDiffuseTransmissionSubsurface,
                subsurfaceThickness = leafItem.subsurfaceThickness,
                subsurfacePower = leafItem.subsurfacePower,
                subsurfaceColorR = leafItem.subsurfaceColorR,
                subsurfaceColorG = leafItem.subsurfaceColorG,
                subsurfaceColorB = leafItem.subsurfaceColorB,
                isTransparent = leafItem.isTransparent,
                allowSubsurface = allowed,
                uploadSubsurfaceParams = { _, t, p ->
                    thickness = t
                    power = p
                },
                uploadSubsurfaceColor = { _, _, _, _ -> },
            )
            assertEquals("Expected 0 thickness for gate $tier/$battery/$budgetThermal", 0f, thickness, 1e-6f)
            assertEquals("Expected 0 power for gate $tier/$battery/$budgetThermal", 0f, power, 1e-6f)
        }
    }

    @Test
    fun `STANDARD ES 3_0 lit shaders declare transmission uniforms within 16 sampler budget with zero unit overlap`() {
        val standardPairs = listOf(
            "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true, profile = GlesShaderProfile.STANDARD),
            "PRIM_LIT_INSTANCED" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT, profile = GlesShaderProfile.STANDARD)!!,
            "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true, profile = GlesShaderProfile.STANDARD),
        )
        val samplerRegex = Regex("""uniform\s+(?:(?:lowp|mediump|highp)\s+)?sampler(?:2D|Cube|2DShadow)\s+(\w+)\s*;""")

        for ((label, pair) in standardPairs) {
            val fs = pair.fragmentSource
            assertTrue("$label must declare uTransmissionParams", fs.contains("uniform vec4 uTransmissionParams;"))
            assertTrue("$label must declare uVolumeAbsorption", fs.contains("uniform vec3 uVolumeAbsorption;"))
            assertTrue("$label must declare uTransmissionMapParams", fs.contains("uniform vec4 uTransmissionMapParams;"))
            assertTrue("$label must declare uRefractColorTex", fs.contains("uniform sampler2D uRefractColorTex;"))
            assertTrue("$label must declare uTransmissionThicknessMap", fs.contains("uniform sampler2D uTransmissionThicknessMap;"))
            assertTrue("$label must evaluate Beer-Lambert exp", fs.contains("exp(-max(uVolumeAbsorption, vec3(0.0)) *"))
            assertTrue("$label must branch on refraction snapshot availability", fs.contains("uTransmissionParams.z > 0.5"))
            assertTrue("$label must support thin diffuse-transmission subsurface", fs.contains("uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001"))

            val diffuseProjIdx = fs.indexOf("vec3 evalSpotProjectorsDiffuse(")
            val pbrProjIdx = fs.indexOf("vec3 evalSpotProjectorsPbr(")
            val mainIdx = fs.indexOf("void main()")
            assertTrue("$label must define evalSpotProjectorsDiffuse", diffuseProjIdx > 0)
            assertTrue("$label must define evalSpotProjectorsPbr", pbrProjIdx > diffuseProjIdx)
            assertTrue("$label must define main", mainIdx > pbrProjIdx)

            val diffuseProjBody = fs.substring(diffuseProjIdx, pbrProjIdx)
            assertTrue(
                "$label evalSpotProjectorsDiffuse must hoist uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001 before loop",
                diffuseProjBody.indexOf("bool hasSss = uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001;") in
                    1 until diffuseProjBody.indexOf("for (int i = 0;"),
            )

            val pbrProjBody = fs.substring(pbrProjIdx, mainIdx)
            assertTrue(
                "$label evalSpotProjectorsPbr must hoist uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001 before loop",
                pbrProjBody.indexOf("bool hasSss = uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001;") in
                    1 until pbrProjBody.indexOf("for (int i = 0;"),
            )

            val samplers = samplerRegex.findAll(fs).map { it.groupValues[1] }.toList()
            assertTrue(
                "$label exceeds GLES 3.0 minimum 16 fragment samplers (found ${samplers.size}: $samplers)",
                samplers.size <= 16,
            )
            assertEquals("$label must have unique sampler names", samplers.size, samplers.toSet().size)
        }

        // Verify texture unit assignments are distinct and do not collide with samplerCube units (10, 13).
        val units = listOf(
            0, // uTex
            1, // uNormalMap
            2, // uMetallicRoughnessMap
            3, // uEmissiveMap
            4, // uShadowMap
            5, // uProjMap0
            6, // uProjMap1
            7, // uProjShadowMap
            8, // uOcclusionMap
            GlesSkyIblManager.LIT_REFRACT_COLOR_TEXTURE_UNIT,
            GlesSkyIblManager.LIT_IBL_ENV_TEXTURE_UNIT,
            GlesSkyIblManager.LIT_BRDF_LUT_TEXTURE_UNIT,
            12, // uSpecularMap
            GlesSkyIblManager.LIT_LOCAL_PROBE_TEXTURE_UNIT,
            GlesSkyIblManager.LIT_PLANAR_MIRROR_TEXTURE_UNIT,
            GlesSkyIblManager.LIT_TRANSMISSION_THICKNESS_TEXTURE_UNIT,
        )
        assertEquals(9, GlesSkyIblManager.LIT_REFRACT_COLOR_TEXTURE_UNIT)
        assertEquals(15, GlesSkyIblManager.LIT_TRANSMISSION_THICKNESS_TEXTURE_UNIT)
        assertEquals("All 16 lit fragment texture units must be unique", 16, units.toSet().size)
    }

    @Test
    fun `CONSTRAINED ES 3_0 and ES 2_0 lit shaders omit transmission uniforms and samplers`() {
        val strippedPairs = listOf(
            "PRIM_LIT_LOW" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
            "PRIM_LIT_INSTANCED_LOW" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT, profile = GlesShaderProfile.CONSTRAINED)!!,
            "RIGGED_MESH_LOW" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
            "PRIM_LIT_ES2" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = false, profile = GlesShaderProfile.STANDARD),
            "RIGGED_MESH_ES2" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = false, profile = GlesShaderProfile.STANDARD),
        )
        for ((label, pair) in strippedPairs) {
            val fs = pair.fragmentSource
            assertFalse("$label must omit uTransmissionParams", fs.contains("uTransmissionParams"))
            assertFalse("$label must omit uVolumeAbsorption", fs.contains("uVolumeAbsorption"))
            assertFalse("$label must omit uRefractColorTex", fs.contains("uRefractColorTex"))
            assertFalse("$label must omit uTransmissionThicknessMap", fs.contains("uTransmissionThicknessMap"))
            assertFalse("$label must omit sampleRefractColorLinear", fs.contains("sampleRefractColorLinear"))
        }
    }

    @Test
    fun `STANDARD ES 3_0 lit shaders decode SDR refraction taps to linear space before blending into envCombined`() {
        val standardPairs = listOf(
            "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true, profile = GlesShaderProfile.STANDARD),
            "PRIM_LIT_INSTANCED" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT, profile = GlesShaderProfile.STANDARD)!!,
            "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true, profile = GlesShaderProfile.STANDARD),
        )
        val helperRegex = Regex(
            """vec3\s+sampleRefractColorLinear\s*\(\s*highp\s+vec2\s+uv\s*\)\s*\{[^}]*texture\(\s*uRefractColorTex\s*,\s*uv\s*\)\.rgb[^}]*\(uToneMapEnabled\s*>\s*0\.5\)\s*\?\s*srgbToLinear\(clamp\(raw,\s*0\.0,\s*1\.0\)\)\s*:\s*max\(raw,\s*vec3\(0\.0\)\)[^}]*\}""",
        )

        for ((label, pair) in standardPairs) {
            val fs = pair.fragmentSource
            assertTrue(
                "$label must define sampleRefractColorLinear gating srgbToLinear on uToneMapEnabled > 0.5 with linear HDR clamp",
                helperRegex.containsMatchIn(fs),
            )

            val mainIdx = fs.indexOf("void main()")
            assertTrue("$label must define main", mainIdx > 0)
            val mainBody = fs.substring(mainIdx)
            assertFalse(
                "$label main() must not sample uRefractColorTex directly without linear decode",
                mainBody.contains("texture(uRefractColorTex"),
            )

            val refractBranchIdx = mainBody.indexOf("if (uTransmissionParams.z > 0.5)")
            val envCombinedIdx = mainBody.indexOf("envCombined = max(", refractBranchIdx)
            assertTrue("$label must contain uTransmissionParams.z > 0.5 branch", refractBranchIdx > 0)
            assertTrue("$label must blend transmittedColor into envCombined after refraction", envCombinedIdx > refractBranchIdx)

            val refractBlock = mainBody.substring(refractBranchIdx, envCombinedIdx)
            val tapCalls = Regex("""sampleRefractColorLinear\(""").findAll(refractBlock).count()
            assertEquals(
                "$label must decode center fetch and all four roughness-blur taps via sampleRefractColorLinear",
                5,
                tapCalls,
            )
        }
    }

    @Test
    fun `ensureGlesRefractionSnapshot reuses pre-water snapshot and captures on demand at most once`() {
        var captureCount = 0

        // Case 1: Water already captured snapshot this frame -> reuse without recapturing.
        val reused = ensureGlesRefractionSnapshot(
            alreadyCapturedThisFrame = true,
            refractionReady = true,
            captureSnapshot = {
                captureCount++
                true
            },
        )
        assertTrue(reused)
        assertEquals(0, captureCount)

        // Case 2: Water disabled/skipped -> capture on demand once.
        val captured = ensureGlesRefractionSnapshot(
            alreadyCapturedThisFrame = false,
            refractionReady = true,
            captureSnapshot = {
                captureCount++
                true
            },
        )
        assertTrue(captured)
        assertEquals(1, captureCount)

        // Case 3: Offscreen reflection pass or refraction not ready -> skip capture without invoking lambda.
        val skippedOffscreen = ensureGlesRefractionSnapshot(
            alreadyCapturedThisFrame = false,
            refractionReady = true,
            offscreenReflectionPassActive = true,
            captureSnapshot = {
                captureCount++
                true
            },
        )
        assertFalse(skippedOffscreen)
        assertEquals(1, captureCount)

        val skippedNotReady = ensureGlesRefractionSnapshot(
            alreadyCapturedThisFrame = false,
            refractionReady = false,
            captureSnapshot = {
                captureCount++
                true
            },
        )
        assertFalse(skippedNotReady)
        assertEquals(1, captureCount)

        // Case 4: Capture fails -> returns false so renderer uses IBL + alpha-blend fallback.
        val failed = ensureGlesRefractionSnapshot(
            alreadyCapturedThisFrame = false,
            refractionReady = true,
            captureSnapshot = {
                captureCount++
                false
            },
        )
        assertFalse(failed)
        assertEquals(2, captureCount)
    }

    @Test
    fun `pass 4b transmissive refraction snapshot marks depth ready for soft particles and god rays`() {
        var captureCount = 0
        val transmissiveRefractReady =
            ensureGlesRefractionSnapshot(
                alreadyCapturedThisFrame = false,
                refractionReady = true,
                offscreenReflectionPassActive = false,
            ) {
                captureCount++
                true
            }
        assertTrue(transmissiveRefractReady)
        assertEquals(1, captureCount)

        val depthCaptured =
            isGlesRefractionDepthCaptured(
                refractionCaptured = transmissiveRefractReady,
                waterRefractionDepthTexId = 42,
                isMsaaActive = false,
                offscreenReflectionPassActive = false,
            )
        assertTrue(depthCaptured)

        val particlePlan =
            resolveGlesParticleDepthPlan(
                isEs3 = true,
                allowSoftDepthFade = true,
                hasActiveParticles = true,
                waterDepthCapturedThisFrame = depthCaptured,
                refractDepthTexReady = true,
            )
        assertEquals(GlesParticleDepthSource.REUSE_WATER_REFRACTION, particlePlan.source)
        assertFalse(particlePlan.shouldBlitDepthOnly)

        val godRaysPlan =
            resolveGlesGodRaysDepthPlan(
                isEs3 = true,
                allowDepthOcclusion = true,
                drawGodRays = true,
                depthSnapshotCapturedThisFrame = depthCaptured,
                refractDepthTexReady = true,
            )
        assertEquals(GlesParticleDepthSource.REUSE_WATER_REFRACTION, godRaysPlan.source)
        assertFalse(godRaysPlan.shouldBlitDepthOnly)
    }

    @Test
    fun `isGlesRefractionDepthCaptured stays false for MSAA, missing depth texture, offscreen reflection, or failed capture`() {
        assertFalse(
            "MSAA skips GL_DEPTH_BUFFER_BIT blit inside capturePreWaterSnapshot",
            isGlesRefractionDepthCaptured(
                refractionCaptured = true,
                waterRefractionDepthTexId = 42,
                isMsaaActive = true,
                offscreenReflectionPassActive = false,
            ),
        )
        assertFalse(
            "Missing refraction depth texture must leave depth uncaptured",
            isGlesRefractionDepthCaptured(
                refractionCaptured = true,
                waterRefractionDepthTexId = 0,
                isMsaaActive = false,
                offscreenReflectionPassActive = false,
            ),
        )
        assertFalse(
            "Offscreen reflection pass must leave main-pass depth uncaptured",
            isGlesRefractionDepthCaptured(
                refractionCaptured = true,
                waterRefractionDepthTexId = 42,
                isMsaaActive = false,
                offscreenReflectionPassActive = true,
            ),
        )
        assertFalse(
            "Failed or skipped refraction snapshot must leave depth uncaptured",
            isGlesRefractionDepthCaptured(
                refractionCaptured = false,
                waterRefractionDepthTexId = 42,
                isMsaaActive = false,
                offscreenReflectionPassActive = false,
            ),
        )

        // When depth remains uncaptured (e.g. MSAA active or capture failed), downstream passes still blit depth-only.
        val particlePlan =
            resolveGlesParticleDepthPlan(
                isEs3 = true,
                allowSoftDepthFade = true,
                hasActiveParticles = true,
                waterDepthCapturedThisFrame = false,
                refractDepthTexReady = true,
            )
        assertEquals(GlesParticleDepthSource.CAPTURE_DEPTH_ONLY, particlePlan.source)
        assertTrue(particlePlan.shouldBlitDepthOnly)

        val godRaysPlan =
            resolveGlesGodRaysDepthPlan(
                isEs3 = true,
                allowDepthOcclusion = true,
                drawGodRays = true,
                depthSnapshotCapturedThisFrame = false,
                refractDepthTexReady = true,
            )
        assertEquals(GlesParticleDepthSource.CAPTURE_DEPTH_ONLY, godRaysPlan.source)
        assertTrue(godRaysPlan.shouldBlitDepthOnly)
    }

    @Test
    fun `GlesDrawListPlanner separates opaque transmissive PBR items into back-to-front transmissive bucket`() {
        val opaqueItem = drawItem(localId = 1L, transmissionFactor = 0f, distSq = 5f)
        val transNear = drawItem(localId = 2L, transmissionFactor = 0.8f, distSq = 4f)
        val transFar = drawItem(localId = 3L, transmissionFactor = 0.6f, distSq = 25f)
        val transparentTrans = drawItem(localId = 4L, isTransparent = true, transmissionFactor = 0.7f, distSq = 9f)
        val nonPbrTrans = drawItem(localId = 5L, isPbr = false, transmissionFactor = 0.9f, distSq = 12f)

        assertTrue(isGlesTransmissiveDrawItem(transNear))
        assertFalse(isGlesTransmissiveDrawItem(opaqueItem))
        assertFalse(isGlesTransmissiveDrawItem(transparentTrans))
        assertFalse(isGlesTransmissiveDrawItem(nonPbrTrans))

        val buckets = GlesDrawListPlanner.planDrawLists(
            listOf(opaqueItem, transNear, transFar, transparentTrans, nonPbrTrans),
        )

        assertEquals(listOf(1L, 5L), buckets.opaque.map { it.localId })
        assertEquals(listOf(3L, 2L), buckets.transmissive.map { it.localId })
        assertEquals(listOf(4L), buckets.transparent.map { it.localId })
        assertTrue(
            "Transmissive items must not be batched into opaqueBatches",
            buckets.opaqueBatches.none { batch -> batch.items.any { it.localId == 2L || it.localId == 3L } },
        )
    }

    @Test
    fun `RetainedGlesDrawCache maintains transmissive bucket and transmission texture references`() {
        val texId = UUID.randomUUID()
        val cache = RetainedGlesDrawCache<String>()
        val buckets = cache.getOrRebuild(
            sceneVersion = 1L,
            glowOn = true,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            hasPendingTextures = false,
            builder = {
                listOf(
                    drawItem(localId = 1L, transmissionFactor = 0f, distSq = 5f),
                    drawItem(
                        localId = 2L,
                        transmissionFactor = 0.9f,
                        distSq = 10f,
                        transmissionThicknessTexGlId = 0,
                        transmissionThicknessTextureId = texId,
                        pendingTransmissionThicknessChannelMask = TransmissionThicknessChannelMask.TRANSMISSION,
                    ),
                )
            },
        )
        assertEquals(1, buckets.opaque.size)
        assertEquals(1, buckets.transmissive.size)
        assertTrue(cache.isTextureUuidReferenced(texId))

        // Incrementally bind the transmission texture.
        val rebuildNeeded = cache.rebindPendingResidentTextures(
            whiteTextureId = 1,
            resolveBinding = { id, slot ->
                if (id == texId && slot == GlesTextureSlot.TRANSMISSION_THICKNESS) {
                    GlesResolvedTextureBinding(glId = 505, isTopDown = true)
                } else {
                    null
                }
            },
        )
        assertFalse(rebuildNeeded)
        assertEquals(505, buckets.transmissive[0].transmissionThicknessTexGlId)
        assertTrue(buckets.transmissive[0].hasTransmissionThicknessMap)
        assertEquals(TransmissionThicknessChannelMask.TRANSMISSION, buckets.transmissive[0].transmissionThicknessChannelMask, 1e-6f)
        assertTrue(cache.isTextureReferenced(505))

        // Eviction clears the texture handle and resets channel mask.
        cache.onBeforeDestroyTexture(oldGlId = 505, replacementGlId = null, whiteTextureId = 1)
        assertEquals(0, buckets.transmissive[0].transmissionThicknessTexGlId)
        assertFalse(buckets.transmissive[0].hasTransmissionThicknessMap)
        assertEquals(TransmissionThicknessChannelMask.NONE, buckets.transmissive[0].transmissionThicknessChannelMask, 1e-6f)
    }

    @Test
    fun `GlesProgram caches and resets transmission uniform locations and GlesDrawShadowState deduplicates uploads`() {
        val prog = GlesProgram(
            id = GlesShaderProgramId.PRIM_LIT,
            handle = 0,
            glslVersionLabel = "gles30",
            maxBones = 0,
        )
        prog.resolveDrawLocations(
            uniformLookup = { name ->
                when (name) {
                    "uTransmissionParams" -> 41
                    "uVolumeAbsorption" -> 42
                    "uTransmissionMapParams" -> 43
                    "uKhrTransmissionXform" -> 44
                    "uKhrTransmissionRot" -> 45
                    "uKhrThicknessXform" -> 46
                    "uKhrThicknessRot" -> 47
                    else -> -1
                }
            },
            attribLookup = { -1 },
        )
        assertEquals(41, prog.uTransmissionParamsLoc)
        assertEquals(42, prog.uVolumeAbsorptionLoc)
        assertEquals(43, prog.uTransmissionMapParamsLoc)
        assertEquals(44, prog.uKhrTransmissionXformLoc)
        assertEquals(45, prog.uKhrTransmissionRotLoc)
        assertEquals(46, prog.uKhrThicknessXformLoc)
        assertEquals(47, prog.uKhrThicknessRotLoc)

        prog.destroy()
        assertEquals(-1, prog.uTransmissionParamsLoc)
        assertEquals(-1, prog.uVolumeAbsorptionLoc)
        assertEquals(-1, prog.uTransmissionMapParamsLoc)
        assertEquals(-1, prog.uKhrTransmissionXformLoc)
        assertEquals(-1, prog.uKhrTransmissionRotLoc)
        assertEquals(-1, prog.uKhrThicknessXformLoc)
        assertEquals(-1, prog.uKhrThicknessRotLoc)

        val state = GlesDrawShadowState()
        assertTrue(state.shouldUploadTransmissionParams(41, 0.8f, 0.5f, 1f))
        assertFalse(state.shouldUploadTransmissionParams(41, 0.8f, 0.5f, 1f))
        assertTrue(state.shouldUploadTransmissionParams(41, 0.9f, 0.5f, 1f))

        assertTrue(state.shouldUploadVolumeAbsorption(42, 0.2f, 0.4f, 0.6f))
        assertFalse(state.shouldUploadVolumeAbsorption(42, 0.2f, 0.4f, 0.6f))

        assertTrue(state.shouldUploadTransmissionMapParams(43, hasMap = true, flipY = true, channelMask = 3f))
        assertFalse(state.shouldUploadTransmissionMapParams(43, hasMap = true, flipY = true, channelMask = 3f))
        assertTrue(state.shouldUploadTransmissionMapParams(43, hasMap = true, flipY = false, channelMask = 3f))

        assertTrue(state.shouldUploadKhrXform(GlesDrawShadowState.KHR_SLOT_TRANSMISSION, 44, 0f, 0f, 1f, 1f))
        assertFalse(state.shouldUploadKhrXform(GlesDrawShadowState.KHR_SLOT_TRANSMISSION, 44, 0f, 0f, 1f, 1f))
        assertTrue(state.shouldUploadKhrRot(GlesDrawShadowState.KHR_SLOT_THICKNESS, 47, 0.25f))
        assertFalse(state.shouldUploadKhrRot(GlesDrawShadowState.KHR_SLOT_THICKNESS, 47, 0.25f))
    }

    @Test
    fun `STANDARD ES 3_0 lit shaders hoist transmission sampling before direct lighting and decode SDR refraction`() {
        val standardPairs = listOf(
            "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true, profile = GlesShaderProfile.STANDARD),
            "PRIM_LIT_INSTANCED" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT, profile = GlesShaderProfile.STANDARD)!!,
            "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true, profile = GlesShaderProfile.STANDARD),
        )
        for ((label, pair) in standardPairs) {
            val fs = pair.fragmentSource
            val transmissionSampleIdx = fs.indexOf("uTransmissionThicknessMap")
            val directDiffuseIdx = fs.indexOf("vec3 directDiffuseAlbedo = albedoLin * ((1.0 - transmission) * transmissionFallbackAlpha);")
            val sunEvalIdx = fs.indexOf("vec3 direct = evalPbrLightF0(n, viewDir, lDir, sunRadiance, directDiffuseAlbedo, metallic, roughness, F0);")
            val pointEvalIdx = fs.indexOf("evalPbrLightLayered(")
            val spotEvalIdx = fs.indexOf("direct += evalSpotProjectorsPbr(")
            val transmissionTintIdx = fs.indexOf("vec3 transmissionTint = albedoLin * transmittance;")

            assertTrue("$label must hoist transmission sampling before direct lighting", transmissionSampleIdx in 0 until sunEvalIdx)
            assertTrue("$label must compute directDiffuseAlbedo scaled by (1.0 - transmission)", directDiffuseIdx in 0 until sunEvalIdx)
            assertTrue("$label must pass directDiffuseAlbedo to direct sun evalPbrLightF0", sunEvalIdx > 0)
            assertTrue("$label must pass directDiffuseAlbedo to point lights", pointEvalIdx > 0)
            val pointBlock = fs.substring(pointEvalIdx, spotEvalIdx)
            assertTrue("$label point light must use directDiffuseAlbedo", pointBlock.contains("directDiffuseAlbedo"))
            val spotBlock = fs.substring(spotEvalIdx, transmissionTintIdx)
            assertTrue("$label spot projectors must use directDiffuseAlbedo", spotBlock.contains("directDiffuseAlbedo"))
            assertTrue("$label must preserve unattenuated albedoLin for transmissionTint", transmissionTintIdx > spotEvalIdx)

            // SDR uRefractColorTex samples (center + 4 blur taps) must decode via sampleRefractColorLinear (srgbToLinear when uToneMapEnabled > 0.5).
            val helperIdx = fs.indexOf("vec3 sampleRefractColorLinear(highp vec2 uv)")
            assertTrue("$label must define sampleRefractColorLinear", helperIdx > 0)
            val helperEndIdx = fs.indexOf("}", helperIdx)
            val helperBlock = fs.substring(helperIdx, helperEndIdx)
            assertTrue("$label must gate SDR refraction decode on uToneMapEnabled > 0.5", helperBlock.contains("uToneMapEnabled > 0.5"))
            assertTrue("$label must decode uRefractColorTex sample via srgbToLinear", helperBlock.contains("srgbToLinear(clamp(raw, 0.0, 1.0))"))
            val refractIdx = fs.indexOf("vec3 refractedScene = sampleRefractColorLinear(refractUv);")
            assertTrue("$label must sample uRefractColorTex via sampleRefractColorLinear", refractIdx > 0)
            val refractBlock = fs.substring(refractIdx, fs.indexOf("transmittedColor = refractedScene * transmissionTint;"))
            assertEquals(
                "$label must decode center and 4 blur tap samples via sampleRefractColorLinear",
                5,
                Regex("""sampleRefractColorLinear\(""").findAll(refractBlock).count(),
            )

            // Fallback path scales only diffuse & transmitted terms by transmissionFallbackAlpha, leaving specular unattenuated.
            assertTrue(
                "$label must scale envDiff and transmittedColor by transmissionFallbackAlpha",
                fs.contains("envCombined - envDiff * (1.0 - (1.0 - transmission) * transmissionFallbackAlpha)"),
            )
            assertTrue(
                "$label must scale transmittedColor by transmissionFallbackAlpha",
                fs.contains("transmittedColor * (transmission * transmissionFallbackAlpha) * (vec3(1.0) - Fenv)"),
            )
        }
    }

    @Test
    fun `shouldUseGlesWaterRefraction enables refractFbo for transmissive buckets even without water or when isolated`() {
        assertTrue(
            "Transmissive bucket must allocate refractFbo even when showWater is false",
            shouldUseGlesWaterRefraction(
                isEs3 = true,
                fboBroken = false,
                allowOptionalPost = true,
                deviceTier = DeviceTier.STANDARD,
                allowWaterRefractionBudget = true,
                showWater = false,
                isolatedLocalId = null,
                hasTransmissiveItems = true,
            ),
        )
        assertTrue(
            "Transmissive bucket must allocate refractFbo even when isolatedLocalId is non-null",
            shouldUseGlesWaterRefraction(
                isEs3 = true,
                fboBroken = false,
                allowOptionalPost = true,
                deviceTier = DeviceTier.HIGH_END,
                allowWaterRefractionBudget = true,
                showWater = false,
                isolatedLocalId = 77L,
                hasTransmissiveItems = true,
            ),
        )
        assertFalse(
            "ES 2.0 must keep refractFbo disabled even with transmissive items",
            shouldUseGlesWaterRefraction(
                isEs3 = false,
                fboBroken = false,
                allowOptionalPost = true,
                deviceTier = DeviceTier.STANDARD,
                allowWaterRefractionBudget = true,
                showWater = false,
                isolatedLocalId = null,
                hasTransmissiveItems = true,
            ),
        )
        assertFalse(
            "Broken FBO must keep refractFbo disabled even with transmissive items",
            shouldUseGlesWaterRefraction(
                isEs3 = true,
                fboBroken = true,
                allowOptionalPost = true,
                deviceTier = DeviceTier.STANDARD,
                allowWaterRefractionBudget = true,
                showWater = false,
                isolatedLocalId = null,
                hasTransmissiveItems = true,
            ),
        )
        assertFalse(
            "CONSTRAINED tier must keep refractFbo disabled even with transmissive items",
            shouldUseGlesWaterRefraction(
                isEs3 = true,
                fboBroken = false,
                allowOptionalPost = true,
                deviceTier = DeviceTier.CONSTRAINED,
                allowWaterRefractionBudget = true,
                showWater = false,
                isolatedLocalId = null,
                hasTransmissiveItems = true,
            ),
        )
        assertFalse(
            "Disallowed budget must keep refractFbo disabled even with transmissive items",
            shouldUseGlesWaterRefraction(
                isEs3 = true,
                fboBroken = false,
                allowOptionalPost = true,
                deviceTier = DeviceTier.STANDARD,
                allowWaterRefractionBudget = false,
                showWater = false,
                isolatedLocalId = null,
                hasTransmissiveItems = true,
            ),
        )
    }

    @Test
    fun `resolveGlesTransmissivePassState uses premultiplied alpha blending when refractTexId is 0`() {
        val fallback = resolveGlesTransmissivePassState(refractTexId = 0)
        assertTrue("Fallback must enable blending", fallback.blendEnabled)
        assertEquals("Fallback must use premultiplied GL_ONE source factor", GLES20.GL_ONE, fallback.blendSrcFactor)
        assertEquals("Fallback must use GL_ONE_MINUS_SRC_ALPHA dest factor", GLES20.GL_ONE_MINUS_SRC_ALPHA, fallback.blendDstFactor)
        assertFalse("Fallback must disable depth writes", fallback.depthWriteEnabled)

        val refract = resolveGlesTransmissivePassState(refractTexId = 99)
        assertFalse("Refraction FBO path must disable blending", refract.blendEnabled)
        assertTrue("Refraction FBO path must enable depth writes", refract.depthWriteEnabled)
    }
}
