package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.resolveGlesFaceMaterial
import app.linkpoint.viewer.world.gles.resolveGlesMrOrSpecTextureId
import app.linkpoint.viewer.world.gles.resolveGlesNormalTextureId
import app.linkpoint.viewer.world.gles.resolveGlesOcclusionMode
import app.linkpoint.viewer.world.gles.resolveGlesOcclusionTextureId
import app.linkpoint.viewer.world.gles.resolveGlesSpecularTextureId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin behavioral unit tests for unifying legacy Second Life `RenderMaterials` onto the
 * OpenGL ES dielectric PBR pipeline:
 * - [resolveGlesFaceMaterial] conversion via [LegacyMaterial.toDielectricPbr], strict glTF 2.0 PBR
 *   precedence, and ARC JellyDoll exclusion
 * - [resolveGlesMrOrSpecTextureId] specMap routing, BoM resolution, ES 2.0 and JellyDoll guards
 * - [GlesDrawListPlanner.requiresLitFullbright] routing for `emissiveMask`
 * - [AlphaResolver] keeping `PRIM_ALPHA_MODE_EMISSIVE` opaque
 * - ES 3.0 and ES 2.0 GLSL shader catalog assertions for `vRawUv`, `teUv`, legacy specular
 *   uniforms, and `uEmissiveMask`
 */
class GlesLegacyMaterialTest {
    @Test
    fun resolveGlesFaceMaterialConvertsLegacyMaterialToDielectricPbr() {
        val normId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val specId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val normXform = TextureTransform(offsetU = 0.1f, offsetV = -0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.5f)
        val specXform = TextureTransform(offsetU = -0.3f, offsetV = 0.4f, scaleU = 4f, scaleV = 1.5f, rotation = 1.2f)
        val legacy =
            LegacyMaterial(
                diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
                normMap = normId,
                normTransform = normXform,
                specMap = specId,
                specTransform = specXform,
                specColorR = 0.9f,
                specColorG = 0.7f,
                specColorB = 0.3f,
                specExp = 153,
                envIntensity = 102,
            )

        val expectedDielectric = legacy.toDielectricPbr()
        val resolved = resolveGlesFaceMaterial(pbr = null, legacyMaterial = legacy, isJelly = false)

        assertTrue(resolved.isPbr)
        assertEquals(0f, resolved.metallic, 1e-6f)
        assertEquals(expectedDielectric.roughness, resolved.roughness, 1e-6f)
        assertEquals(normXform, resolved.normalKhr)
        assertEquals(specXform, resolved.mrKhr)
        assertNull(resolved.baseKhr)
        assertNull(resolved.emissiveKhr)
        assertTrue(resolved.legacySpecularMode)
        assertTrue(resolved.legacyNormalUv)
        assertTrue(resolved.emissiveMask)
        assertEquals(0.9f, resolved.specColorR, 1e-6f)
        assertEquals(0.7f, resolved.specColorG, 1e-6f)
        assertEquals(0.3f, resolved.specColorB, 1e-6f)
        assertEquals(153f / 255f, resolved.specExp, 1e-6f)
        assertEquals(102f / 255f, resolved.envIntensity, 1e-6f)

        // PRIM_ALPHA_MODE_EMISSIVE remains opaque in AlphaResolver.
        val alphaDecision =
            AlphaResolver.resolve(
                hud = false,
                isInvisibleTexture = false,
                faceAlpha = 1f,
                isBom = false,
                textureHasAlpha = true,
                textureFullyTransparent = false,
                pbrAlphaMode = null,
                legacyAlphaMode = legacy.diffuseAlphaMode,
                legacyAlphaCutoff = legacy.normalizedAlphaCutoff,
            )
        assertTrue(alphaDecision.isOpaque)
        assertFalse(alphaDecision.isBlended)
    }

    @Test
    fun resolveGlesFaceMaterialEnforcesStrictGltfPbrPrecedenceAndJellyDollExclusion() {
        val normId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val specId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val pbrNormXform = TextureTransform(offsetU = 0.25f, scaleU = 2f, scaleV = 2f)
        val pbrMrXform = TextureTransform(offsetV = 0.5f, scaleU = 3f, scaleV = 3f)
        val pbr =
            ResolvedPbr.resolve(null, null).copy(
                metallic = 0.8f,
                roughness = 0.35f,
                emissive = floatArrayOf(0.4f, 0.2f, 0.1f),
                doubleSided = true,
                transforms =
                mapOf(
                    TextureSlot.NORMAL to pbrNormXform,
                    TextureSlot.METALLIC_ROUGHNESS to pbrMrXform,
                ),
            )
        val legacy =
            LegacyMaterial(
                diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
                normMap = normId,
                normTransform = TextureTransform(offsetU = 0.9f),
                specMap = specId,
                specTransform = TextureTransform(offsetV = 0.9f),
                specColorR = 0.2f,
                specColorG = 0.3f,
                specColorB = 0.4f,
                specExp = 200,
                envIntensity = 180,
            )

        // 1. Explicit glTF PBR ignores all legacy RenderMaterials fields.
        val pbrResolved = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = legacy, isJelly = false)
        assertTrue(pbrResolved.isPbr)
        assertEquals(0.8f, pbrResolved.metallic, 1e-6f)
        assertEquals(0.35f, pbrResolved.roughness, 1e-6f)
        assertEquals(0.4f, pbrResolved.emissiveR, 1e-6f)
        assertEquals(1f, pbrResolved.normalScale, 1e-6f)
        assertEquals(0f, pbrResolved.occlusionStrength, 1e-6f)
        assertTrue(pbrResolved.doubleSided)
        assertEquals(pbrNormXform, pbrResolved.normalKhr)
        assertEquals(pbrMrXform, pbrResolved.mrKhr)
        assertFalse(pbrResolved.legacySpecularMode)
        assertFalse(pbrResolved.legacyNormalUv)
        assertFalse(pbrResolved.emissiveMask)
        assertEquals(1f, pbrResolved.specColorR, 1e-6f)
        assertEquals(0f, pbrResolved.specExp, 1e-6f)
        assertEquals(0f, pbrResolved.envIntensity, 1e-6f)

        // 2. ARC JellyDolls suppress both glTF PBR and legacy material routing.
        val jellyFromLegacy = resolveGlesFaceMaterial(pbr = null, legacyMaterial = legacy, isJelly = true)
        assertFalse(jellyFromLegacy.isPbr)
        assertNull(jellyFromLegacy.effectivePbr)
        assertNull(jellyFromLegacy.normalKhr)
        assertNull(jellyFromLegacy.mrKhr)
        assertFalse(jellyFromLegacy.legacySpecularMode)
        assertFalse(jellyFromLegacy.legacyNormalUv)
        assertFalse(jellyFromLegacy.emissiveMask)

        val jellyFromPbr = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = legacy, isJelly = true)
        assertFalse(jellyFromPbr.isPbr)
        assertNull(jellyFromPbr.effectivePbr)
        assertFalse(jellyFromPbr.legacySpecularMode)
        assertFalse(jellyFromPbr.emissiveMask)

        // 3. Plain non-material face remains non-PBR.
        val plain = resolveGlesFaceMaterial(pbr = null, legacyMaterial = null, isJelly = false)
        assertFalse(plain.isPbr)
        assertNull(plain.effectivePbr)
        assertFalse(plain.legacySpecularMode)
        assertFalse(plain.legacyNormalUv)
        assertFalse(plain.emissiveMask)
    }

    @Test
    fun resolveGlesMrOrSpecTextureIdRespectsPbrPrecedenceBomAndEs2JellyGuards() {
        val pbrMr = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val legacySpec = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val bakedUpper = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val avatarId = UUID.fromString("44444444-4444-4444-4444-444444444444")

        val pbrWithMr = ResolvedPbr.resolve(null, null).copy(textures = mapOf(TextureSlot.METALLIC_ROUGHNESS to pbrMr))
        val pbrWithoutMr = ResolvedPbr.resolve(null, null)
        val legacyWithSpec = LegacyMaterial(specMap = legacySpec)
        val legacyWithBomSpec = LegacyMaterial(specMap = AvatarTextureSlots.BOM_UPPER)

        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val ownerBakedTextures =
            TextureEntry(
                default = FaceAppearance(FaceAppearance.NULL_ID, white, 1f, 1f, 0f),
                faces = mapOf(AvatarTextureSlots.UPPER_BAKED to FaceAppearance(bakedUpper, white, 1f, 1f, 0f)),
            )
        val ownerAppearance =
            AvatarAppearanceState(
                avatarId = avatarId,
                textures = ownerBakedTextures,
                authoritativeTexturesReceived = true,
            )

        // glTF PBR takes strict precedence over legacy SpecMap.
        assertEquals(
            pbrMr,
            resolveGlesMrOrSpecTextureId(isEs3 = true, isJelly = false, pbr = pbrWithMr, legacyMaterial = legacyWithSpec),
        )
        assertNull(
            resolveGlesMrOrSpecTextureId(isEs3 = true, isJelly = false, pbr = pbrWithoutMr, legacyMaterial = legacyWithSpec),
        )

        // Legacy SpecMap binds when pbr == null on ES 3.0.
        assertEquals(
            legacySpec,
            resolveGlesMrOrSpecTextureId(isEs3 = true, isJelly = false, pbr = null, legacyMaterial = legacyWithSpec),
        )

        // Avatar attachment BoM sentinels resolve through AvatarAppearanceResolver.
        assertEquals(
            bakedUpper,
            resolveGlesMrOrSpecTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = null,
                legacyMaterial = legacyWithBomSpec,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
            ),
        )

        // JellyDolls and ES 2.0 suppress unit-2 MR/Spec binding.
        assertNull(
            resolveGlesMrOrSpecTextureId(isEs3 = true, isJelly = true, pbr = null, legacyMaterial = legacyWithSpec),
        )
        assertNull(
            resolveGlesMrOrSpecTextureId(isEs3 = false, isJelly = false, pbr = null, legacyMaterial = legacyWithSpec),
        )
    }

    @Test
    fun requiresLitFullbrightRoutesEmissiveMaskToPrimLit() {
        val item =
            GlesDrawItem(
                localId = 42L,
                mesh = "sign",
                modelMatrix = FloatArray(16),
                textureGlId = 1,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 1f,
                fullbright = true,
                isPbr = false,
                emissiveMask = true,
            )
        assertTrue(GlesDrawListPlanner.requiresLitFullbright(item))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(item))
    }

    @Test
    fun litAndRiggedShadersExposeRawUvTeUvLegacySpecularAndEmissiveMask() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)

            // ES 3.0 vertex shader passes untransformed vRawUv.
            assertTrue("${id.name} ES3 VS must declare vRawUv", es3.vertexSource.contains("out vec2 vRawUv;"))
            assertTrue("${id.name} ES3 VS must assign vRawUv = aUv", es3.vertexSource.contains("vRawUv = aUv;"))

            // ES 3.0 fragment shader declares vRawUv, teUv, legacy specular uniforms, and uEmissiveMask.
            assertTrue("${id.name} ES3 FS must declare vRawUv", es3.fragmentSource.contains("in vec2 vRawUv;"))
            assertTrue("${id.name} ES3 FS must define teUv", es3.fragmentSource.contains("vec2 teUv("))
            assertTrue("${id.name} ES3 FS must declare uLegacyNormalUv", es3.fragmentSource.contains("uniform float uLegacyNormalUv;"))
            assertTrue("${id.name} ES3 FS must declare uLegacySpecularMode", es3.fragmentSource.contains("uniform float uLegacySpecularMode;"))
            assertTrue("${id.name} ES3 FS must declare uSpecColor", es3.fragmentSource.contains("uniform vec3 uSpecColor;"))
            assertTrue("${id.name} ES3 FS must declare uSpecExp", es3.fragmentSource.contains("uniform float uSpecExp;"))
            assertTrue("${id.name} ES3 FS must declare uEnvIntensity", es3.fragmentSource.contains("uniform float uEnvIntensity;"))
            assertTrue("${id.name} ES3 FS must declare uEmissiveMask", es3.fragmentSource.contains("uniform float uEmissiveMask;"))
            assertTrue("${id.name} ES3 FS must declare uNormalScale", es3.fragmentSource.contains("uniform float uNormalScale;"))
            assertTrue("${id.name} ES3 FS must declare uOcclusionStrength", es3.fragmentSource.contains("uniform float uOcclusionStrength;"))
            assertTrue("${id.name} ES3 FS must declare uOcclusionMap", es3.fragmentSource.contains("uniform sampler2D uOcclusionMap;"))
            assertTrue("${id.name} ES3 FS must declare uKhrOcclusionXform", es3.fragmentSource.contains("uniform vec4 uKhrOcclusionXform;"))
            assertTrue("${id.name} ES3 FS must declare uKhrOcclusionRot", es3.fragmentSource.contains("uniform vec2 uKhrOcclusionRot;"))
            assertTrue("${id.name} ES3 FS must scale mapN.xy by uNormalScale", es3.fragmentSource.contains("mapN.xy *= uNormalScale;"))
            assertTrue("${id.name} ES3 FS must capture packedOcc from mr.r", es3.fragmentSource.contains("packedOcc = mr.r;"))
            assertTrue(
                "${id.name} ES3 FS must support separate occlusion mode (> 1.5)",
                es3.fragmentSource.contains("if (uPbrMapFlags.w > 1.5)") &&
                    es3.fragmentSource.contains("vec2 occUv = khrUv(vUv, uKhrOcclusionXform, uKhrOcclusionRot);") &&
                    es3.fragmentSource.contains("vec2 occSampleUv = vec2(occUv.x, mix(occUv.y, 1.0 - occUv.y, uPbrMapFlipY.w));") &&
                    es3.fragmentSource.contains("ao = mix(1.0, occSample, uOcclusionStrength);"),
            )
            assertTrue(
                "${id.name} ES3 FS must support packed ORM occlusion mode (> 0.5 && uPbrMapFlags.y > 0.5)",
                es3.fragmentSource.contains("else if (uPbrMapFlags.w > 0.5 && uPbrMapFlags.y > 0.5)") &&
                    es3.fragmentSource.contains("ao = mix(1.0, packedOcc, uOcclusionStrength);"),
            )
            assertTrue("${id.name} ES3 FS must track normalAlpha", es3.fragmentSource.contains("normalAlpha = normalSample.a;"))
            assertTrue(
                "${id.name} ES3 FS must decouple legacy gloss from specPeak",
                es3.fragmentSource.contains("float gloss = clamp(uSpecExp * normalAlpha, 0.0, 1.0);"),
            )
            assertFalse(
                "${id.name} ES3 FS must not multiply legacy gloss by specPeak",
                es3.fragmentSource.contains("uSpecExp * normalAlpha * specPeak"),
            )
            assertTrue(
                "${id.name} ES3 FS must keep specPeak in reflectance, f0Scalar, and specChroma",
                es3.fragmentSource.contains("float reflectance = clamp(0.5 * specPeak + 0.5 * env, 0.0, 1.0);") &&
                    es3.fragmentSource.contains("float f0Scalar = 0.16 * reflectance * reflectance;") &&
                    es3.fragmentSource.contains("vec3 specChroma = (specPeak > 0.001) ? (specTint / specPeak) : vec3(1.0);"),
            )
            assertTrue("${id.name} ES3 FS must emit albedoLin * tex.a", es3.fragmentSource.contains("emissive += albedoLin * tex.a;"))

            // ES 2.0 shaders omit vRawUv and ES 3.0-only PBR/legacy uniforms, while supporting uEmissiveMask.
            assertFalse("${id.name} ES2 VS must not declare vRawUv", es2.vertexSource.contains("vRawUv"))
            assertFalse("${id.name} ES2 FS must not declare vRawUv", es2.fragmentSource.contains("vRawUv"))
            assertFalse("${id.name} ES2 FS must not declare uLegacySpecularMode", es2.fragmentSource.contains("uLegacySpecularMode"))
            assertFalse("${id.name} ES2 FS must not declare uNormalScale", es2.fragmentSource.contains("uNormalScale"))
            assertFalse("${id.name} ES2 FS must not declare uOcclusionStrength", es2.fragmentSource.contains("uOcclusionStrength"))
            assertFalse("${id.name} ES2 FS must not declare uOcclusionMap", es2.fragmentSource.contains("uOcclusionMap"))
            assertFalse("${id.name} ES2 FS must not declare uKhrOcclusionXform", es2.fragmentSource.contains("uKhrOcclusionXform"))
            assertFalse("${id.name} ES2 FS must not declare uKhrOcclusionRot", es2.fragmentSource.contains("uKhrOcclusionRot"))
            assertTrue("${id.name} ES2 FS must declare uEmissiveMask", es2.fragmentSource.contains("uniform float uEmissiveMask;"))
            assertTrue("${id.name} ES2 FS must emit base.rgb * tex.a", es2.fragmentSource.contains("emissive += base.rgb * tex.a;"))
        }
    }

    @Test
    fun resolveGlesFaceMaterialAppliesPbrScalarFactorsAndSuppressesForJellyDolls() {
        val pbr =
            ResolvedPbr.resolve(null, null).copy(
                emissive = floatArrayOf(0.5f, 0.25f, 0.1f),
                normalScale = 0.45f,
                occlusionStrength = 0.75f,
                emissiveStrength = 4.0f,
            )
        val expectedEmissive = LitMaterial.resolveLitEmissive(pbr)

        val resolved = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false)
        assertTrue(resolved.isPbr)
        assertEquals(0.45f, resolved.normalScale, 1e-6f)
        assertEquals(0.75f, resolved.occlusionStrength, 1e-6f)
        assertEquals(expectedEmissive[0], resolved.emissiveR, 1e-6f)
        assertEquals(expectedEmissive[1], resolved.emissiveG, 1e-6f)
        assertEquals(expectedEmissive[2], resolved.emissiveB, 1e-6f)
        assertEquals(2.0f, resolved.emissiveR, 1e-6f)

        val jelly = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = true)
        assertFalse(jelly.isPbr)
        assertEquals(1f, jelly.normalScale, 1e-6f)
        assertEquals(0f, jelly.occlusionStrength, 1e-6f)
        assertEquals(0f, jelly.emissiveR, 1e-6f)
        assertEquals(0f, jelly.emissiveG, 1e-6f)
        assertEquals(0f, jelly.emissiveB, 1e-6f)
    }

    @Test
    fun resolveGlesNormalAndMrOrSpecFilterAllBomSentinelsForUnownedObjectsAndResolveForOwnedAttachments() {
        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val avatarId = UUID.randomUUID()
        val bakedBySlot = AvatarTextureSlots.BOM_CHANNELS.associate { it.bakedSlot to UUID.randomUUID() }
        val ownerAppearance =
            AvatarAppearanceState(
                avatarId = avatarId,
                textures =
                TextureEntry(
                    default = FaceAppearance(FaceAppearance.NULL_ID, white, 1f, 1f, 0f),
                    faces = bakedBySlot.mapValues { (_, texId) -> FaceAppearance(texId, white, 1f, 1f, 0f) },
                ),
                authoritativeTexturesReceived = true,
            )

        for (channel in AvatarTextureSlots.BOM_CHANNELS) {
            val pbrWithBomNormal =
                ResolvedPbr.resolve(null, null).copy(
                    textures = mapOf(TextureSlot.NORMAL to channel.sentinelUuid),
                )
            val pbrWithBomMr =
                ResolvedPbr.resolve(null, null).copy(
                    textures = mapOf(TextureSlot.METALLIC_ROUGHNESS to channel.sentinelUuid),
                )
            val legacyWithBomMaps =
                LegacyMaterial(
                    normMap = channel.sentinelUuid,
                    specMap = channel.sentinelUuid,
                )

            // Unowned objects filter all 11 BoM sentinels to null for both glTF PBR and legacy maps.
            assertNull(
                "Unowned PBR normal ${channel.label} sentinel must filter to null",
                resolveGlesNormalTextureId(
                    isEs3 = true,
                    isJelly = false,
                    pbr = pbrWithBomNormal,
                    legacyMaterial = null,
                    hasOwnerAvatar = false,
                ),
            )
            assertNull(
                "Unowned legacy normal ${channel.label} sentinel must filter to null",
                resolveGlesNormalTextureId(
                    isEs3 = true,
                    isJelly = false,
                    pbr = null,
                    legacyMaterial = legacyWithBomMaps,
                    hasOwnerAvatar = false,
                ),
            )
            assertNull(
                "Unowned PBR MR ${channel.label} sentinel must filter to null",
                resolveGlesMrOrSpecTextureId(
                    isEs3 = true,
                    isJelly = false,
                    pbr = pbrWithBomMr,
                    legacyMaterial = null,
                    hasOwnerAvatar = false,
                ),
            )
            assertNull(
                "Unowned legacy spec ${channel.label} sentinel must filter to null",
                resolveGlesMrOrSpecTextureId(
                    isEs3 = true,
                    isJelly = false,
                    pbr = null,
                    legacyMaterial = legacyWithBomMaps,
                    hasOwnerAvatar = false,
                ),
            )

            // Owned avatar attachments still resolve all 11 BoM sentinels to the owner's baked texture.
            val expectedBaked = bakedBySlot[channel.bakedSlot]
            assertEquals(
                expectedBaked,
                resolveGlesNormalTextureId(
                    isEs3 = true,
                    isJelly = false,
                    pbr = pbrWithBomNormal,
                    legacyMaterial = null,
                    hasOwnerAvatar = true,
                    ownerAppearance = ownerAppearance,
                ),
            )
            assertEquals(
                expectedBaked,
                resolveGlesMrOrSpecTextureId(
                    isEs3 = true,
                    isJelly = false,
                    pbr = pbrWithBomMr,
                    legacyMaterial = null,
                    hasOwnerAvatar = true,
                    ownerAppearance = ownerAppearance,
                ),
            )
        }
    }

    @Test
    fun resolveGlesFaceMaterialPreservesOcclusionTransformAndResolvesThreeModeOcclusion() {
        val mrXform = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 2f)
        val occXform = TextureTransform(offsetU = 0.35f, offsetV = -0.15f, scaleU = 3f, scaleV = 1.5f, rotation = 0.4f)
        val occId = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val pbr =
            ResolvedPbr.resolve(null, null).copy(
                occlusionStrength = 0.85f,
                textures = mapOf(TextureSlot.OCCLUSION to occId),
                transforms =
                mapOf(
                    TextureSlot.METALLIC_ROUGHNESS to mrXform,
                    TextureSlot.OCCLUSION to occXform,
                ),
            )

        val resolved = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false)
        assertEquals(occXform, resolved.occlusionKhr)
        assertEquals(0.85f, resolved.occlusionStrength, 1e-6f)
        assertNull(resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = true).occlusionKhr)

        // resolveGlesOcclusionTextureId respects ES 3.0, JellyDoll, and PBR presence.
        assertEquals(occId, resolveGlesOcclusionTextureId(isEs3 = true, isJelly = false, pbr = pbr))
        assertNull(resolveGlesOcclusionTextureId(isEs3 = false, isJelly = false, pbr = pbr))
        assertNull(resolveGlesOcclusionTextureId(isEs3 = true, isJelly = true, pbr = pbr))
        assertNull(resolveGlesOcclusionTextureId(isEs3 = true, isJelly = false, pbr = null))

        fun baseDrawItem(
            hasMrMap: Boolean = false,
            mrTexGlId: Int = 0,
            mrKhr: TextureTransform? = null,
            hasOcclusionMap: Boolean = false,
            occlusionTexGlId: Int = 0,
            occlusionKhr: TextureTransform? = null,
            occlusionStrength: Float = 0.85f,
            legacySpecularMode: Boolean = false,
        ) = GlesDrawItem(
            localId = 1L,
            mesh = "box",
            modelMatrix = FloatArray(16),
            textureGlId = 1,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            isPbr = true,
            occlusionStrength = occlusionStrength,
            mrTexGlId = mrTexGlId,
            occlusionTexGlId = occlusionTexGlId,
            hasMrMap = hasMrMap,
            hasOcclusionMap = hasOcclusionMap,
            mrKhr = mrKhr,
            occlusionKhr = occlusionKhr,
            legacySpecularMode = legacySpecularMode,
        )

        // Standalone occlusion map (no MR map) -> SEPARATE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_SEPARATE,
            resolveGlesOcclusionMode(
                baseDrawItem(
                    hasMrMap = false,
                    mrTexGlId = 0,
                    hasOcclusionMap = true,
                    occlusionTexGlId = 20,
                    occlusionKhr = occXform,
                ),
            ),
            0f,
        )

        // Packed ORM (same GL ID and matching KHR transform) -> PACKED_ORM.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_PACKED_ORM,
            resolveGlesOcclusionMode(
                baseDrawItem(
                    hasMrMap = true,
                    mrTexGlId = 10,
                    mrKhr = mrXform,
                    hasOcclusionMap = true,
                    occlusionTexGlId = 10,
                    occlusionKhr = mrXform,
                ),
            ),
            0f,
        )

        // Packed ORM with null vs identity TextureTransform -> PACKED_ORM.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_PACKED_ORM,
            resolveGlesOcclusionMode(
                baseDrawItem(
                    hasMrMap = true,
                    mrTexGlId = 10,
                    mrKhr = null,
                    hasOcclusionMap = true,
                    occlusionTexGlId = 10,
                    occlusionKhr = TextureTransform(),
                ),
            ),
            0f,
        )

        // Same GL ID but distinct KHR transform -> SEPARATE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_SEPARATE,
            resolveGlesOcclusionMode(
                baseDrawItem(
                    hasMrMap = true,
                    mrTexGlId = 10,
                    mrKhr = mrXform,
                    hasOcclusionMap = true,
                    occlusionTexGlId = 10,
                    occlusionKhr = occXform,
                ),
            ),
            0f,
        )

        // Distinct occlusion GL ID -> SEPARATE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_SEPARATE,
            resolveGlesOcclusionMode(
                baseDrawItem(
                    hasMrMap = true,
                    mrTexGlId = 10,
                    mrKhr = mrXform,
                    hasOcclusionMap = true,
                    occlusionTexGlId = 20,
                    occlusionKhr = mrXform,
                ),
            ),
            0f,
        )

        // Legacy specular mode disables glTF occlusion -> NONE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_NONE,
            resolveGlesOcclusionMode(
                baseDrawItem(
                    hasMrMap = true,
                    mrTexGlId = 10,
                    hasOcclusionMap = true,
                    occlusionTexGlId = 20,
                    legacySpecularMode = true,
                ),
            ),
            0f,
        )

        // Zero occlusion strength or missing occlusion texture -> NONE.
        assertEquals(
            LitMaterial.OCCLUSION_MODE_NONE,
            resolveGlesOcclusionMode(
                baseDrawItem(
                    hasOcclusionMap = true,
                    occlusionTexGlId = 20,
                    occlusionStrength = 0f,
                ),
            ),
            0f,
        )
        assertEquals(
            LitMaterial.OCCLUSION_MODE_NONE,
            resolveGlesOcclusionMode(
                baseDrawItem(
                    hasMrMap = true,
                    mrTexGlId = 10,
                    hasOcclusionMap = false,
                    occlusionTexGlId = 0,
                ),
            ),
            0f,
        )
    }

    @Test
    fun resolveGlesFaceMaterialAndSpecularTextureIdHandleTransformBomAndGuards() {
        val specId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val specXform = TextureTransform(offsetU = 0.2f, offsetV = -0.3f, scaleU = 2.5f, scaleV = 1.5f, rotation = 0.6f)
        val pbr =
            ResolvedPbr.resolve(null, null).copy(
                ior = 1.6f,
                specularFactor = 0.8f,
                specularColorFactor = floatArrayOf(0.9f, 0.7f, 0.5f),
                textures = mapOf(TextureSlot.SPECULAR to specId),
                transforms = mapOf(TextureSlot.SPECULAR to specXform),
            )

        val resolved = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false)
        assertTrue(resolved.isPbr)
        assertEquals(1.6f, resolved.ior, 1e-6f)
        assertEquals(0.8f, resolved.specularFactor, 1e-6f)
        assertEquals(0.9f, resolved.specularColorR, 1e-6f)
        assertEquals(0.7f, resolved.specularColorG, 1e-6f)
        assertEquals(0.5f, resolved.specularColorB, 1e-6f)
        assertEquals(specXform, resolved.specularKhr)
        assertNull(resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = true).specularKhr)

        // resolveGlesSpecularTextureId respects ES 3.0, JellyDoll, and PBR presence.
        assertEquals(specId, resolveGlesSpecularTextureId(isEs3 = true, isJelly = false, pbr = pbr))
        assertNull(resolveGlesSpecularTextureId(isEs3 = false, isJelly = false, pbr = pbr))
        assertNull(resolveGlesSpecularTextureId(isEs3 = true, isJelly = true, pbr = pbr))
        assertNull(resolveGlesSpecularTextureId(isEs3 = true, isJelly = false, pbr = null))

        // BoM sentinel in TextureSlot.SPECULAR filters to null for unowned objects and resolves for owned attachments.
        val bakedUpper = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val avatarId = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val ownerAppearance =
            AvatarAppearanceState(
                avatarId = avatarId,
                textures =
                TextureEntry(
                    default = FaceAppearance(FaceAppearance.NULL_ID, white, 1f, 1f, 0f),
                    faces = mapOf(AvatarTextureSlots.UPPER_BAKED to FaceAppearance(bakedUpper, white, 1f, 1f, 0f)),
                ),
                authoritativeTexturesReceived = true,
            )
        val pbrWithBomSpec =
            ResolvedPbr.resolve(null, null).copy(
                textures = mapOf(TextureSlot.SPECULAR to AvatarTextureSlots.BOM_UPPER),
            )
        assertNull(
            resolveGlesSpecularTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrWithBomSpec,
                hasOwnerAvatar = false,
            ),
        )
        assertEquals(
            bakedUpper,
            resolveGlesSpecularTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrWithBomSpec,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
            ),
        )
    }

    @Test
    fun litInstancedAndRiggedEs3ShadersSampleGltfSpecularMapAndKeepEs2Unchanged() {
        val es3Pairs =
            listOf(
                "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true),
                "PRIM_LIT_INSTANCED" to checkNotNull(GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT)),
                "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true),
            )
        for ((name, pair) in es3Pairs) {
            val fs = pair.fragmentSource
            assertTrue("$name ES3 FS must declare uSpecularMap", fs.contains("uniform sampler2D uSpecularMap;"))
            assertTrue("$name ES3 FS must declare uSpecularMapParams", fs.contains("uniform vec4 uSpecularMapParams;"))
            assertTrue("$name ES3 FS must declare uKhrSpecularXform", fs.contains("uniform vec4 uKhrSpecularXform;"))
            assertTrue("$name ES3 FS must declare uKhrSpecularRot", fs.contains("uniform vec2 uKhrSpecularRot;"))
            assertTrue(
                "$name ES3 FS must guard specular sampling with uPbrParams.z, uLegacySpecularMode, uSpecularMapParams.x, and uSpecularMapParams.w",
                fs.contains("if (uPbrParams.z > 0.5 && uLegacySpecularMode <= 0.5 && uSpecularMapParams.x > 0.5 && uSpecularMapParams.w > 0.5)"),
            )
            assertTrue(
                "$name ES3 FS must transform specular UVs with khrUv and flip-Y",
                fs.contains("vec2 specUv = khrUv(vUv, uKhrSpecularXform, uKhrSpecularRot);") &&
                    fs.contains("vec2 specSampleUv = vec2(specUv.x, mix(specUv.y, 1.0 - specUv.y, uSpecularMapParams.y));") &&
                    fs.contains("specTex = texture(uSpecularMap, specSampleUv);"),
            )
            assertTrue(
                "$name ES3 FS must gate alpha and RGB channels by uSpecularMapParams.w",
                fs.contains("float specMask = floor(uSpecularMapParams.w + 0.5);") &&
                    fs.contains("if (mod(specMask, 2.0) > 0.5)") &&
                    fs.contains("specularFactor *= specTex.a;") &&
                    fs.contains("if (specMask >= 1.5)") &&
                    fs.contains("if (uSpecularMapParams.z > 0.5 && floor(uSpecularMapParams.w + 0.5) >= 1.5)") &&
                    fs.contains("specTex.rgb = srgbToLinear(clamp(specTex.rgb, 0.0, 1.0));") &&
                    fs.contains("specularColorFactor *= specTex.rgb;") &&
                    fs.contains("vec3 dielectricF0 = min(vec3(iorRatio * iorRatio) * specularColorFactor, vec3(1.0)) * specularFactor;"),
            )
        }

        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertFalse("${id.name} ES2 FS must not declare uSpecularMap", es2Fs.contains("uSpecularMap"))
            assertFalse("${id.name} ES2 FS must not declare uKhrSpecularXform", es2Fs.contains("uKhrSpecularXform"))
            assertFalse("${id.name} ES2 FS must not declare uKhrSpecularRot", es2Fs.contains("uKhrSpecularRot"))
        }
    }

    @Test
    fun resolveGlesSecondaryTextureHelpersForwardLocalBomOverrideAndFallbackWhenNull() {
        val white = floatArrayOf(1f, 1f, 1f, 1f)
        val avatarId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val bakedUpper = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val overrideUpper = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
        val ownerAppearance =
            AvatarAppearanceState(
                avatarId = avatarId,
                textures =
                TextureEntry(
                    default = FaceAppearance(FaceAppearance.NULL_ID, white, 1f, 1f, 0f),
                    faces = mapOf(AvatarTextureSlots.UPPER_BAKED to FaceAppearance(bakedUpper, white, 1f, 1f, 0f)),
                ),
                authoritativeTexturesReceived = true,
            )
        val overrideForUpper: (Int) -> UUID? = { slot ->
            if (slot == AvatarTextureSlots.UPPER_BAKED) overrideUpper else null
        }
        val nullReturningOverride: (Int) -> UUID? = { null }

        val pbrBomNormal =
            ResolvedPbr.resolve(null, null).copy(
                textures = mapOf(TextureSlot.NORMAL to AvatarTextureSlots.BOM_UPPER),
            )
        val pbrBomMr =
            ResolvedPbr.resolve(null, null).copy(
                textures = mapOf(TextureSlot.METALLIC_ROUGHNESS to AvatarTextureSlots.BOM_UPPER),
            )
        val pbrBomOcclusion =
            ResolvedPbr.resolve(null, null).copy(
                textures = mapOf(TextureSlot.OCCLUSION to AvatarTextureSlots.BOM_UPPER),
            )
        val pbrBomSpecular =
            ResolvedPbr.resolve(null, null).copy(
                textures = mapOf(TextureSlot.SPECULAR to AvatarTextureSlots.BOM_UPPER),
            )
        val legacyBomMaps =
            LegacyMaterial(
                normMap = AvatarTextureSlots.BOM_UPPER,
                specMap = AvatarTextureSlots.BOM_UPPER,
            )

        // Local BoM override takes precedence over server-baked textures across all secondary helpers.
        assertEquals(
            overrideUpper,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomNormal,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = overrideForUpper,
            ),
        )
        assertEquals(
            overrideUpper,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = null,
                legacyMaterial = legacyBomMaps,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = overrideForUpper,
            ),
        )
        assertEquals(
            overrideUpper,
            resolveGlesMrOrSpecTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomMr,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = overrideForUpper,
            ),
        )
        assertEquals(
            overrideUpper,
            resolveGlesMrOrSpecTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = null,
                legacyMaterial = legacyBomMaps,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = overrideForUpper,
            ),
        )
        assertEquals(
            overrideUpper,
            resolveGlesOcclusionTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomOcclusion,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = overrideForUpper,
            ),
        )
        assertEquals(
            overrideUpper,
            resolveGlesSpecularTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomSpecular,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = overrideForUpper,
            ),
        )

        // Null localBomOverride or a callback returning null falls back to the server-baked texture.
        assertEquals(
            bakedUpper,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomNormal,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = null,
            ),
        )
        assertEquals(
            bakedUpper,
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomNormal,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = nullReturningOverride,
            ),
        )
        assertEquals(
            bakedUpper,
            resolveGlesMrOrSpecTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomMr,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = null,
            ),
        )
        assertEquals(
            bakedUpper,
            resolveGlesMrOrSpecTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = null,
                legacyMaterial = legacyBomMaps,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = nullReturningOverride,
            ),
        )
        assertEquals(
            bakedUpper,
            resolveGlesOcclusionTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomOcclusion,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = null,
            ),
        )
        assertEquals(
            bakedUpper,
            resolveGlesOcclusionTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomOcclusion,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = nullReturningOverride,
            ),
        )
        assertEquals(
            bakedUpper,
            resolveGlesSpecularTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomSpecular,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = null,
            ),
        )
        assertEquals(
            bakedUpper,
            resolveGlesSpecularTextureId(
                isEs3 = true,
                isJelly = false,
                pbr = pbrBomSpecular,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = nullReturningOverride,
            ),
        )

        // ES 2.0 and ARC JellyDoll guards return null before invoking localBomOverride.
        var overrideInvocations = 0
        val countingOverride: (Int) -> UUID? = {
            overrideInvocations++
            overrideUpper
        }
        assertNull(
            resolveGlesNormalTextureId(
                isEs3 = false,
                isJelly = false,
                pbr = pbrBomNormal,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = countingOverride,
            ),
        )
        assertNull(
            resolveGlesNormalTextureId(
                isEs3 = true,
                isJelly = true,
                pbr = pbrBomNormal,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = countingOverride,
            ),
        )
        assertNull(
            resolveGlesMrOrSpecTextureId(
                isEs3 = false,
                isJelly = false,
                pbr = pbrBomMr,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = countingOverride,
            ),
        )
        assertNull(
            resolveGlesMrOrSpecTextureId(
                isEs3 = true,
                isJelly = true,
                pbr = pbrBomMr,
                legacyMaterial = null,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = countingOverride,
            ),
        )
        assertNull(
            resolveGlesOcclusionTextureId(
                isEs3 = false,
                isJelly = false,
                pbr = pbrBomOcclusion,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = countingOverride,
            ),
        )
        assertNull(
            resolveGlesOcclusionTextureId(
                isEs3 = true,
                isJelly = true,
                pbr = pbrBomOcclusion,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = countingOverride,
            ),
        )
        assertNull(
            resolveGlesSpecularTextureId(
                isEs3 = false,
                isJelly = false,
                pbr = pbrBomSpecular,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = countingOverride,
            ),
        )
        assertNull(
            resolveGlesSpecularTextureId(
                isEs3 = true,
                isJelly = true,
                pbr = pbrBomSpecular,
                hasOwnerAvatar = true,
                ownerAppearance = ownerAppearance,
                localBomOverride = countingOverride,
            ),
        )
        assertEquals(0, overrideInvocations)
    }
}
