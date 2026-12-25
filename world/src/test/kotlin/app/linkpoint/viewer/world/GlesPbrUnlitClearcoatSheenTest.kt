package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesHudDrawPlanner
import app.linkpoint.viewer.world.gles.GlesHudFaceCandidate
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.resolveGlesFaceFullbright
import app.linkpoint.viewer.world.gles.resolveGlesFaceMaterial
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Behavioral unit tests for ES 3.0 glTF PBR parity:
 * - `KHR_materials_unlit` fullbright routing on `PRIM_LIT`
 * - `KHR_materials_clearcoat` and `KHR_materials_sheen` resolution, batch key separation,
 *   shadow-state deduplication, legacy/JellyDoll zeroing, and ES 3.0 vs ES 2.0 shader contracts
 * - `KHR_materials_emissive_strength` scaling in GLES HUD command assembly
 */
class GlesPbrUnlitClearcoatSheenTest {
    private val identityMatrix = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun samplePbr(
        unlit: Boolean = false,
        clearcoatFactor: Float = 0f,
        clearcoatRoughnessFactor: Float = 0f,
        sheenColorFactor: FloatArray = floatArrayOf(0f, 0f, 0f),
        sheenRoughnessFactor: Float = 0f,
        emissive: FloatArray = floatArrayOf(0f, 0f, 0f),
        emissiveStrength: Float = 1f,
        transforms: Map<TextureSlot, TextureTransform> = emptyMap(),
    ): ResolvedPbr = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0.2f,
        roughness = 0.6f,
        emissive = emissive,
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = transforms,
        emissiveStrength = emissiveStrength,
        clearcoatFactor = clearcoatFactor,
        clearcoatRoughnessFactor = clearcoatRoughnessFactor,
        sheenColorFactor = sheenColorFactor,
        sheenRoughnessFactor = sheenRoughnessFactor,
        unlit = unlit,
    )

    private fun drawItem(
        localId: Long,
        fullbright: Boolean = false,
        isPbr: Boolean = true,
        clearcoatFactor: Float = 0f,
        clearcoatRoughnessFactor: Float = 0f,
        sheenColorR: Float = 0f,
        sheenColorG: Float = 0f,
        sheenColorB: Float = 0f,
        sheenRoughnessFactor: Float = 0f,
        legacySpecularMode: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = "shared-mesh",
        modelMatrix = identityMatrix,
        textureGlId = 10,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        fullbright = fullbright,
        isPbr = isPbr,
        clearcoatFactor = clearcoatFactor,
        clearcoatRoughnessFactor = clearcoatRoughnessFactor,
        sheenColorR = sheenColorR,
        sheenColorG = sheenColorG,
        sheenColorB = sheenColorB,
        sheenRoughnessFactor = sheenRoughnessFactor,
        legacySpecularMode = legacySpecularMode,
    )

    @Test
    fun resolveGlesFaceFullbrightRoutesUnlitPbrToFullbrightOnPrimLit() {
        val unlitPbr = samplePbr(
            unlit = true,
            emissive = floatArrayOf(0.4f, 0.2f, 0.1f),
            transforms = mapOf(TextureSlot.BASE_COLOR to TextureTransform(scaleU = 2f, scaleV = 2f)),
        )
        val litPbr = samplePbr(unlit = false)

        assertTrue(resolveGlesFaceFullbright(appFullbright = false, pbr = unlitPbr, isJelly = false))
        assertFalse(resolveGlesFaceFullbright(appFullbright = false, pbr = litPbr, isJelly = false))
        assertTrue(resolveGlesFaceFullbright(appFullbright = true, pbr = litPbr, isJelly = false))
        assertFalse(resolveGlesFaceFullbright(appFullbright = false, pbr = unlitPbr, isJelly = true))
        assertTrue(resolveGlesFaceFullbright(appFullbright = true, pbr = unlitPbr, isJelly = true))

        val resolvedMat = resolveGlesFaceMaterial(pbr = unlitPbr, legacyMaterial = null, isJelly = false)
        val item = GlesDrawItem(
            localId = 1L,
            mesh = "unlit-sign",
            modelMatrix = identityMatrix,
            textureGlId = 42,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            fullbright = resolveGlesFaceFullbright(appFullbright = false, pbr = unlitPbr, isJelly = false),
            isPbr = resolvedMat.isPbr,
            emissiveR = resolvedMat.emissiveR,
            emissiveG = resolvedMat.emissiveG,
            emissiveB = resolvedMat.emissiveB,
            baseKhr = resolvedMat.baseKhr,
        )
        assertTrue(item.fullbright)
        assertTrue(GlesDrawListPlanner.requiresLitFullbright(item))
        assertEquals(GlesShaderProgramId.PRIM_LIT, GlesDrawListPlanner.resolveProgramId(item))
    }

    @Test
    fun resolveGlesFaceMaterialPreservesClearcoatSheenAndZeroesOnLegacyAndJelly() {
        val coatedClothPbr = samplePbr(
            clearcoatFactor = 0.85f,
            clearcoatRoughnessFactor = 0.12f,
            sheenColorFactor = floatArrayOf(0.9f, 0.35f, 0.55f),
            sheenRoughnessFactor = 0.42f,
        )
        val resolved = resolveGlesFaceMaterial(pbr = coatedClothPbr, legacyMaterial = null, isJelly = false)
        assertTrue(resolved.isPbr)
        assertEquals(0.85f, resolved.clearcoatFactor, 1e-6f)
        assertEquals(0.12f, resolved.clearcoatRoughnessFactor, 1e-6f)
        assertEquals(0.9f, resolved.sheenColorR, 1e-6f)
        assertEquals(0.35f, resolved.sheenColorG, 1e-6f)
        assertEquals(0.55f, resolved.sheenColorB, 1e-6f)
        assertEquals(0.42f, resolved.sheenRoughnessFactor, 1e-6f)

        // ARC JellyDolls zero clearcoat and sheen.
        val jellyResolved = resolveGlesFaceMaterial(pbr = coatedClothPbr, legacyMaterial = null, isJelly = true)
        assertFalse(jellyResolved.isPbr)
        assertEquals(0f, jellyResolved.clearcoatFactor, 1e-6f)
        assertEquals(0f, jellyResolved.clearcoatRoughnessFactor, 1e-6f)
        assertEquals(0f, jellyResolved.sheenColorR, 1e-6f)
        assertEquals(0f, jellyResolved.sheenColorG, 1e-6f)
        assertEquals(0f, jellyResolved.sheenColorB, 1e-6f)
        assertEquals(0f, jellyResolved.sheenRoughnessFactor, 1e-6f)

        // Legacy RenderMaterials zero clearcoat and sheen.
        val legacyMat = LegacyMaterial(
            diffuseAlphaMode = LegacyAlphaMode.NONE,
            alphaMaskCutoff = 0,
            normMap = null,
            specMap = null,
            specColorR = 1f,
            specColorG = 1f,
            specColorB = 1f,
            specColorA = 1f,
            specExp = 64,
            envIntensity = 128,
        )
        val legacyResolved = resolveGlesFaceMaterial(pbr = null, legacyMaterial = legacyMat, isJelly = false)
        assertTrue(legacyResolved.legacySpecularMode)
        assertEquals(0f, legacyResolved.clearcoatFactor, 1e-6f)
        assertEquals(0f, legacyResolved.clearcoatRoughnessFactor, 1e-6f)
        assertEquals(0f, legacyResolved.sheenColorR, 1e-6f)
        assertEquals(0f, legacyResolved.sheenColorG, 1e-6f)
        assertEquals(0f, legacyResolved.sheenColorB, 1e-6f)
        assertEquals(0f, legacyResolved.sheenRoughnessFactor, 1e-6f)
    }

    @Test
    fun colorBatchKeySeparatesDistinctClearcoatAndSheenValuesWhileMergingIdenticalOnes() {
        val coatA1 = drawItem(localId = 1L, clearcoatFactor = 0.8f, clearcoatRoughnessFactor = 0.1f)
        val coatA2 = drawItem(localId = 2L, clearcoatFactor = 0.8f, clearcoatRoughnessFactor = 0.1f)
        val coatB = drawItem(localId = 3L, clearcoatFactor = 0.4f, clearcoatRoughnessFactor = 0.1f)
        val coatC = drawItem(localId = 4L, clearcoatFactor = 0.8f, clearcoatRoughnessFactor = 0.3f)
        val sheenA = drawItem(localId = 5L, sheenColorR = 0.6f, sheenColorG = 0.2f, sheenColorB = 0.4f, sheenRoughnessFactor = 0.5f)
        val sheenB = drawItem(localId = 6L, sheenColorR = 0.6f, sheenColorG = 0.2f, sheenColorB = 0.4f, sheenRoughnessFactor = 0.7f)
        val sheenC = drawItem(localId = 7L, sheenColorR = 0.8f, sheenColorG = 0.2f, sheenColorB = 0.4f, sheenRoughnessFactor = 0.5f)

        val buckets = GlesDrawListPlanner.planDrawLists(listOf(coatA1, coatA2, coatB, coatC, sheenA, sheenB, sheenC))
        // coatA1 & coatA2 merge into one 2-instance batch; the remaining 5 distinct materials stay separate.
        assertEquals(6, buckets.opaqueBatches.size)
        val mergedBatch = buckets.opaqueBatches.first { it.items.size == 2 }
        assertEquals(setOf(1L, 2L), mergedBatch.items.map { it.localId }.toSet())
    }

    @Test
    fun shadowStateDeduplicatesClearcoatAndSheenUniformsAndResetsCleanly() {
        val state = GlesDrawShadowState()

        // Negative location never uploads or mutates cache.
        assertFalse(state.shouldUploadClearCoatParams(-1, 0.8f, 0.1f))
        assertFalse(state.shouldUploadSheenParams(-1, 0.5f, 0.4f, 0.3f, 0.6f))

        // First upload succeeds; identical repeat is skipped.
        assertTrue(state.shouldUploadClearCoatParams(10, 0.8f, 0.1f))
        assertFalse(state.shouldUploadClearCoatParams(10, 0.8f, 0.1f))
        assertTrue(state.shouldUploadClearCoatParams(10, 0.8f, 0.25f))
        assertTrue(state.shouldUploadClearCoatParams(10, 0.5f, 0.25f))

        assertTrue(state.shouldUploadSheenParams(11, 0.5f, 0.4f, 0.3f, 0.6f))
        assertFalse(state.shouldUploadSheenParams(11, 0.5f, 0.4f, 0.3f, 0.6f))
        assertTrue(state.shouldUploadSheenParams(11, 0.5f, 0.4f, 0.3f, 0.8f))
        assertTrue(state.shouldUploadSheenParams(11, 0.9f, 0.4f, 0.3f, 0.8f))

        // reset() forces re-upload of identical values on next program switch.
        state.reset()
        assertTrue(state.shouldUploadClearCoatParams(10, 0.5f, 0.25f))
        assertTrue(state.shouldUploadSheenParams(11, 0.9f, 0.4f, 0.3f, 0.8f))
    }

    @Test
    fun hudDrawPlannerScalesEmissiveWithEmissiveStrengthViaLitMaterial() {
        val texId = UUID.randomUUID()
        val app = FaceAppearance(
            textureId = texId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val pbr = samplePbr(
            emissive = floatArrayOf(0.5f, 0.25f, 0.1f),
            emissiveStrength = 4.0f,
        )
        val expected = LitMaterial.resolveLitEmissive(pbr)

        val plan = GlesHudDrawPlanner.plan(
            candidates = listOf(
                GlesHudFaceCandidate(
                    orderIndex = 0,
                    viewZ = 0f,
                    modelMatrix = identityMatrix,
                    mesh = "hdr-hud-indicator",
                    appearance = app,
                    pbr = pbr,
                ),
            ),
            whiteTextureId = 1,
            resolveTexture = { GlesTexture(glId = 12, hasAlpha = false, width = 32, height = 32) },
        )

        assertEquals(1, plan.opaque.size)
        val cmd = plan.opaque[0]
        assertEquals(expected[0], cmd.emissiveR, 1e-6f)
        assertEquals(expected[1], cmd.emissiveG, 1e-6f)
        assertEquals(expected[2], cmd.emissiveB, 1e-6f)
        assertEquals(2.0f, cmd.emissiveR, 1e-6f)
        assertEquals(1.0f, cmd.emissiveG, 1e-6f)
        assertEquals(0.4f, cmd.emissiveB, 1e-6f)
    }

    @Test
    fun es3LitInstancedAndRiggedShadersDeclareGatedClearcoatAndSheenWhileEs2OmitsThem() {
        val primLitEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true)
        val primLitInstanced = GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT)
        val riggedEs3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true)
        assertNotNull(primLitInstanced)

        for ((label, pair) in listOf(
            "PRIM_LIT ES3" to primLitEs3,
            "PRIM_LIT instanced" to primLitInstanced!!,
            "RIGGED_MESH ES3" to riggedEs3,
        )) {
            val fs = pair.fragmentSource
            assertTrue("$label missing uClearCoatParams", fs.contains("uniform vec2 uClearCoatParams;"))
            assertTrue("$label missing uSheenParams", fs.contains("uniform vec4 uSheenParams;"))
            assertTrue("$label missing clearcoat gate", fs.contains("clearcoat > 0.001"))
            assertTrue("$label missing sheen gate", fs.contains("sheenMax > 0.001"))
            assertTrue("$label missing clearcoat F0=0.04 Fresnel", fs.contains("0.04 + 0.96"))
            assertTrue("$label missing Charlie sheen lobe", fs.contains("evalSheenLight"))
            assertTrue("$label missing clearcoat IBL lookup", fs.contains("ccPrefiltered"))
            assertTrue("$label missing legacy specular zeroing", fs.contains("float clearcoat = (uLegacySpecularMode > 0.5) ? 0.0"))
        }

        val primLitEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = false)
        val riggedEs2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = false)
        for ((label, pair) in listOf("PRIM_LIT ES2" to primLitEs2, "RIGGED_MESH ES2" to riggedEs2)) {
            val combined = pair.vertexSource + "\n" + pair.fragmentSource
            assertFalse("$label must not declare uClearCoatParams", combined.contains("uClearCoatParams"))
            assertFalse("$label must not declare uSheenParams", combined.contains("uSheenParams"))
            assertTrue("$label must still support uFullbright", combined.contains("uFullbright"))
        }
    }
}
