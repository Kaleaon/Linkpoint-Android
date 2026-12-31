package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.EffectsQualityTier
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.WaterPrimEffectsPolicy
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesWaterPrimRenderer
import app.linkpoint.viewer.world.gles.GlesWaterUniformPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID

/**
 * Pure-JVM behavioral tests verifying shared policy gating and live power/thermal transitions
 * for Filament ([WaterPrimEffectsUniformState]) and OpenGL ES ([GlesWaterUniformPolicy] +
 * [GlesWaterPrimRenderer]) water prims, plus ES 3.0 fragment shader caustic zero-guards.
 */
class WaterPrimEffectsGatingTest {
    @get:Rule
    val timeout: Timeout = Timeout.seconds(30)

    private fun fakeUpload(
        face: MeshFace,
        isEs3: Boolean,
        @Suppress("UNUSED_PARAMETER") pool: NativeBufferPool?,
    ): GlesMeshBuffer = GlesMeshBuffer(
        vbo = 1,
        ibo = 2,
        indexCount = face.indices.size,
        indexType = if (isEs3 && face.vertexCount > 65535) 0x1405 else 0x1403,
        vertexCount = face.vertexCount,
        faceIndex = face.faceIndex,
        isRigged = false,
        boundsCenter = Vec3(0f, 0f, 0f),
        boundsHalfExtents = Vec3(1f, 1f, 1f),
        vao = if (isEs3) 3 else 0,
    )

    private fun makeGlesPrim(description: String, underwater: Boolean): GlesWaterPrimRenderer.GlesPrimWater {
        val renderer = GlesWaterPrimRenderer(uploadFace = ::fakeUpload, destroyBuffer = {})
        val id = UUID.randomUUID()
        val pos = Vec3(128f, 128f, 30f)
        val scale = Vec3(10f, 10f, 4f)
        val obj = SimObject(
            localId = 42L,
            fullId = id,
            pcode = PCode.PRIM,
            position = pos,
            rotation = Quat(0f, 0f, 0f, 1f),
            scale = scale,
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.15f, 0.45f, 0.72f, 0.65f), 1f, 1f, 0f),
                faces = emptyMap(),
            ),
        )
        val mesh = PrimVolume.build(obj.params)
        val settings = WaterPrim.parseDescription(description)
        val plan = WaterPrimRender.planFor(obj, settings, mesh, Env.DEFAULT_WATER, pos, obj.rotation)
            as WaterPrimRender.Plan.Water
        val entry = GlesWaterPrimRenderer.Entry(
            plan = plan,
            geometry = WaterPrimRender.surfaceFootprint(plan, mesh, pos, obj.rotation, scale),
            rotation = obj.rotation,
            walls = WaterPrimRender.wallGeometry(plan, mesh, pos, obj.rotation, scale),
            underwater = underwater,
        )
        renderer.sync(listOf(entry), isEs3 = true)
        return renderer.activePrims.single()
    }

    @Test
    fun filamentEffectsUniformStateGatesAndRecoversAcrossPolicyTransitions() {
        val state = WaterPrimEffectsUniformState()
        val updates = ArrayList<Pair<Float, Boolean>>()

        // Initial sync on unconstrained Mid preset: authored values pass through.
        val unconstrained = WaterPrimEffectsPolicy.isEnabled(DeviceTier.STANDARD, presetLevel = 2)
        state.recordSync(rawCaustics = 7.5f, rawVolumetricLighting = true, effectsEnabled = unconstrained)
        assertEquals(7.5f, state.appliedCaustics, 1e-6f)
        assertTrue(state.appliedVolumetricLighting)

        // Steady-state frame with unchanged policy does not emit redundant writes.
        state.applyPolicy(effectsEnabled = true) { c, v -> updates += c to v }
        assertTrue("No-op policy check must not trigger uniform writes", updates.isEmpty())

        // Battery Saver turns on mid-scene (while geometry sync is throttled) -> immediate zeroing.
        val batterySaver = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = DeviceTier.STANDARD,
            presetLevel = 2,
            batterySaverEnabled = true,
        )
        state.applyPolicy(effectsEnabled = batterySaver) { c, v -> updates += c to v }
        assertEquals(listOf(0f to false), updates)
        assertEquals(0f, state.appliedCaustics, 0f)
        assertFalse(state.appliedVolumetricLighting)

        // Thermal throttling clears and Battery Saver turns off -> authored values recover.
        val recovered = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = DeviceTier.STANDARD,
            presetLevel = 2,
            batterySaverEnabled = false,
            thermalThrottling = false,
            conserveMode = false,
        )
        state.applyPolicy(effectsEnabled = recovered) { c, v -> updates += c to v }
        assertEquals(listOf(0f to false, 7.5f to true), updates)
        assertEquals(7.5f, state.appliedCaustics, 1e-6f)
        assertTrue(state.appliedVolumetricLighting)

        // BudgetTier.CONSERVE engages -> immediately zeroes again.
        val conserve = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = 6,
            conserveMode = true,
            effectsBudgetTier = EffectsQualityTier.ULTRA,
        )
        state.applyPolicy(effectsEnabled = conserve) { c, v -> updates += c to v }
        assertEquals(listOf(0f to false, 7.5f to true, 0f to false), updates)

        // Conserve clears, then EffectsQualityTier.LOW disables without thrashing on repeated calls.
        val recoveredAfterConserve = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = 6,
            effectsBudgetTier = EffectsQualityTier.ULTRA,
        )
        state.applyPolicy(effectsEnabled = recoveredAfterConserve) { c, v -> updates += c to v }
        val lowEffectsBudget = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = 6,
            effectsBudgetTier = EffectsQualityTier.LOW,
        )
        state.applyPolicy(effectsEnabled = lowEffectsBudget) { c, v -> updates += c to v }
        state.applyPolicy(effectsEnabled = lowEffectsBudget) { c, v -> updates += c to v }
        assertEquals(listOf(0f to false, 7.5f to true, 0f to false, 7.5f to true, 0f to false), updates)

        // Budget recovers, then GPU overload disables and recovers cleanly.
        val recoveredAfterLowBudget = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = 6,
            effectsBudgetTier = EffectsQualityTier.HIGH,
        )
        state.applyPolicy(effectsEnabled = recoveredAfterLowBudget) { c, v -> updates += c to v }
        val gpuOverloaded = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = DeviceTier.HIGH_END,
            presetLevel = 6,
            effectsBudgetTier = EffectsQualityTier.HIGH,
            gpuOverloaded = true,
        )
        state.applyPolicy(effectsEnabled = gpuOverloaded) { c, v -> updates += c to v }
        assertEquals(0f, state.appliedCaustics, 0f)
        assertFalse(state.appliedVolumetricLighting)
        state.applyPolicy(effectsEnabled = recoveredAfterLowBudget) { c, v -> updates += c to v }
        assertEquals(7.5f, state.appliedCaustics, 1e-6f)
        assertTrue(state.appliedVolumetricLighting)
    }

    @Test
    fun glesUniformPolicyZerosAndRecoversCausticsAndVolumetricWhileKeepingFogAndSnellIntact() {
        val prim = makeGlesPrim(description = "C6.5 V1 u0.4", underwater = true)
        assertEquals(6.5f, prim.caustics, 1e-5f)
        assertTrue(prim.volumetricLighting)

        // Unconstrained HIGH_END preset 4 -> authored uniforms pass through.
        val enabled = WaterPrimEffectsPolicy.isEnabled(DeviceTier.HIGH_END, presetLevel = 4)
        val uwEnabled = GlesWaterUniformPolicy.resolvePrimUnderwater(
            prim = prim,
            cameraZ = 31.5f,
            fogKS = 1.2f,
            effectsEnabled = enabled,
        )
        assertEquals(1f, uwEnabled.volumetric, 0f)
        assertEquals(6.5f, GlesWaterUniformPolicy.resolvePrimCaustics(prim, enabled), 1e-5f)

        // Every guardrail disables uVolumetric (uUnderwaterParams.z) and uCaustics (uWaterPassFlags.w)
        // while keeping underwater fog, isUnderwater, and Snell's window intact.
        val disabledPolicies = listOf(
            WaterPrimEffectsPolicy.isEnabled(DeviceTier.CONSTRAINED, presetLevel = 6, effectsBudgetTier = EffectsQualityTier.ULTRA),
            WaterPrimEffectsPolicy.isEnabled(DeviceTier.STANDARD, presetLevel = 6, effectsBudgetTier = EffectsQualityTier.LOW),
            WaterPrimEffectsPolicy.isEnabled(DeviceTier.HIGH_END, presetLevel = 6, effectsBudgetTier = EffectsQualityTier.LOW),
            WaterPrimEffectsPolicy.isEnabled(
                DeviceTier.HIGH_END,
                presetLevel = 5,
                batterySaverEnabled = true,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
            ),
            WaterPrimEffectsPolicy.isEnabled(
                DeviceTier.HIGH_END,
                presetLevel = 5,
                thermalThrottling = true,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
            ),
            WaterPrimEffectsPolicy.isEnabled(
                DeviceTier.HIGH_END,
                presetLevel = 5,
                conserveMode = true,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
            ),
            WaterPrimEffectsPolicy.isEnabled(
                DeviceTier.HIGH_END,
                presetLevel = 5,
                effectsBudgetTier = EffectsQualityTier.ULTRA,
                gpuOverloaded = true,
            ),
        )
        for (policyEnabled in disabledPolicies) {
            assertFalse(policyEnabled)
            val uwDisabled = GlesWaterUniformPolicy.resolvePrimUnderwater(
                prim = prim,
                cameraZ = 31.5f,
                fogKS = 1.2f,
                effectsEnabled = policyEnabled,
            )
            assertEquals(0f, uwDisabled.volumetric, 0f)
            assertEquals(0f, GlesWaterUniformPolicy.resolvePrimCaustics(prim, policyEnabled), 0f)
            assertTrue("Underwater mode remains intact when effects are gated off", uwDisabled.isUnderwater)
            assertEquals(uwEnabled.fogDensity, uwDisabled.fogDensity, 1e-6f)
            assertEquals(uwEnabled.snellStrength, uwDisabled.snellStrength, 1e-6f)
            assertEquals(uwEnabled.meniscusFactor, uwDisabled.meniscusFactor, 1e-6f)
        }

        // Clearing throttling and GPU overload recovers authored values without re-syncing the water prim.
        val recovered = WaterPrimEffectsPolicy.isEnabled(
            deviceTier = DeviceTier.STANDARD,
            presetLevel = 1,
            effectsBudgetTier = EffectsQualityTier.MEDIUM,
            gpuOverloaded = false,
        )
        val uwRecovered = GlesWaterUniformPolicy.resolvePrimUnderwater(
            prim = prim,
            cameraZ = 31.5f,
            fogKS = 1.2f,
            effectsEnabled = recovered,
        )
        assertEquals(1f, uwRecovered.volumetric, 0f)
        assertEquals(6.5f, GlesWaterUniformPolicy.resolvePrimCaustics(prim, recovered), 1e-5f)
    }

    @Test
    fun glesEs3WaterShaderGuardsSurfaceCausticsPowBehindZeroCheck() {
        val fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = true).fragmentSource
        val guardAt = fs.indexOf("if (uWaterPassFlags.w > 0.001) {")
        val powAt = fs.indexOf("float caustic = pow(clamp((1.0 - abs(n.z)) * 4.0, 0.0, 1.0), 2.0);")
        val modAt = fs.indexOf("refracted *= 1.0 + uWaterPassFlags.w * 0.1 * caustic;")
        assertTrue("ES 3.0 water shader must guard caustics with uWaterPassFlags.w > 0.001", guardAt >= 0)
        assertTrue("ES 3.0 water shader must keep caustic pow term", powAt > guardAt)
        assertTrue("ES 3.0 water shader must modulate refracted inside guard", modAt > powAt)
    }
}
