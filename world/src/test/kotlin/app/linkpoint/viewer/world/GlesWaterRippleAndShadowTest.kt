package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesWaterRippleField
import app.linkpoint.viewer.world.gles.GlesWaterRippleGlOps
import app.linkpoint.viewer.world.gles.resolveGlesWaterRippleConfig
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/**
 * Pure-Kotlin behavioral unit tests for [GlesWaterRippleField], [resolveGlesWaterRippleConfig],
 * and the ES 2.0 / ES 3.0 `WATER` shader contracts for interactive ripples and directional shadows.
 */
class GlesWaterRippleAndShadowTest {
    private class FakeRippleGlOps(
        private val failNextCreate: Boolean = false,
    ) : GlesWaterRippleGlOps {
        var nextId: Int = 100
        var shouldFailCreate: Boolean = failNextCreate
        val createdDims = mutableListOf<Int>()
        val createdBuffers = mutableListOf<ByteBuffer>()
        val uploadedTextureIds = mutableListOf<Int>()
        val uploadedDims = mutableListOf<Int>()
        val uploadedBuffers = mutableListOf<ByteBuffer>()
        val deletedTextureIds = mutableListOf<Int>()

        override fun createTexture(dim: Int, initialRgba: ByteBuffer): Int {
            if (shouldFailCreate) return 0
            val id = nextId++
            createdDims.add(dim)
            createdBuffers.add(initialRgba)
            return id
        }

        override fun uploadSubImage(textureId: Int, dim: Int, rgba: ByteBuffer) {
            uploadedTextureIds.add(textureId)
            uploadedDims.add(dim)
            uploadedBuffers.add(rgba)
        }

        override fun deleteTexture(textureId: Int) {
            deletedTextureIds.add(textureId)
        }
    }

    @Test
    fun policyGatingMatchesFilamentTierEffectsBudgetBatteryThermalConserveAndFilterRules() {
        assertEquals(
            WaterRippleTierConfig.STANDARD,
            resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.STANDARD,
                presetLevel = 0,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.MEDIUM,
            ),
        )
        assertEquals(
            WaterRippleTierConfig.HIGH,
            resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 0,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
        )
        assertEquals(
            WaterRippleTierConfig.STANDARD,
            resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 6,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.HIGH,
            ),
        )
        assertEquals(
            resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 0,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
            resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 6,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
        )

        val disabledCases = listOf(
            "Constrained tier" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.CONSTRAINED,
                presetLevel = 6,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
            "Low effects budget on Low preset" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 0,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.LOW,
            ),
            "Low effects budget on Ultra preset" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 6,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.LOW,
            ),
            "Battery Saver" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 5,
                batterySaverEnabled = true,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
            "Power monitor thermal throttling" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 5,
                batterySaverEnabled = false,
                thermalThrottling = true,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
            "ThermalHeadroomTier PRE_THROTTLE" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 5,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.PRE_THROTTLE,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
            "Governor CONSERVE budget" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 5,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
            "Water hidden in debug filter" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 5,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                showWater = false,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
            "Isolated object inspection" to resolveGlesWaterRippleConfig(
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = 5,
                batterySaverEnabled = false,
                thermalThrottling = false,
                appliedThermalTier = ThermalHeadroomTier.NORMAL,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                isolatedLocalId = 77L,
                effectsBudgetTier = EffectsBudgetTier.ULTRA,
            ),
        )
        for ((label, resolved) in disabledCases) {
            assertEquals("$label must disable ripples", WaterRippleTierConfig.DISABLED, resolved)
        }
    }

    @Test
    fun disabledConfigAllocatesZeroGpuMemoryAndZeroUploads() {
        val glOps = FakeRippleGlOps()
        val field = GlesWaterRippleField(glOps)

        val splash = field.update(
            avatarX = 128f,
            avatarY = 128f,
            avatarZ = 19.5f,
            waterHeight = 20f,
            dtSeconds = 0.05f,
            config = WaterRippleTierConfig.DISABLED,
        )

        assertEquals(null, splash)
        assertFalse(field.isActive)
        assertEquals(0, field.activeTextureId)
        assertEquals(0L, field.allocatedBytes)
        assertTrue(glOps.createdDims.isEmpty())
        assertTrue(glOps.uploadedTextureIds.isEmpty())
        assertTrue(glOps.deletedTextureIds.isEmpty())
    }

    @Test
    fun uploadsOnlyWhenActiveReusesDirectBufferAndSleepsWithZeroUploads() {
        val glOps = FakeRippleGlOps()
        val field = GlesWaterRippleField(glOps)

        // Frame 0: avatar above water -> allocates 32x32 texture with neutral slope, remains asleep.
        val _ = field.update(128f, 128f, 25f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        assertEquals(listOf(32), glOps.createdDims)
        assertEquals(32L * 32L * 4L, field.allocatedBytes)
        assertFalse(field.isActive)
        assertEquals(0, field.activeTextureId)
        assertTrue("Still water must not issue glTexSubImage2D uploads", glOps.uploadedTextureIds.isEmpty())

        // Frame 1: avatar plunges into water -> triggers splash and uploads via glTexSubImage2D.
        val splash = field.update(128f, 128f, 19.8f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        assertNotNull("Water entry must emit splash event", splash)
        assertTrue(field.isActive)
        assertEquals(100, field.activeTextureId)
        assertEquals(1, glOps.uploadedTextureIds.size)
        assertSame(
            "Must reuse the same direct ByteBuffer allocated during texture creation",
            glOps.createdBuffers.single(),
            glOps.uploadedBuffers.single(),
        )

        // Step active frames until energy decays below SLEEP_EPSILON.
        var activeSteps = 0
        for (i in 0 until 600) {
            val _ = field.update(128f, 128f, 19.8f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
            if (field.isActive) {
                activeSteps++
            } else {
                break
            }
        }
        assertTrue("Ripple must propagate for multiple frames before sleeping", activeSteps > 5)
        assertFalse("Ripple must decay to sleep on still water", field.isActive)
        assertEquals(0, field.activeTextureId)

        // Once asleep, further still frames must perform zero glTexSubImage2D uploads.
        val uploadsAtSleep = glOps.uploadedTextureIds.size
        for (i in 0 until 20) {
            val _ = field.update(128f, 128f, 19.8f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        }
        assertEquals("Sleeping water must incur zero GPU uploads", uploadsAtSleep, glOps.uploadedTextureIds.size)
        for (buf in glOps.uploadedBuffers) {
            assertSame("Every upload must reuse the single direct ByteBuffer", glOps.createdBuffers.single(), buf)
        }
    }

    @Test
    fun tierResizeDisableDestroyAndContextLostFollowGlLifecycleContracts() {
        val glOps = FakeRippleGlOps()
        val field = GlesWaterRippleField(glOps)

        // Allocate Standard (32x32 -> tex 100).
        val _ = field.update(64f, 64f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        field.injectImpulse(64f, 64f, 1.2f, 0.7f)
        assertTrue(field.isActive)
        assertEquals(100, field.activeTextureId)
        assertEquals(32, field.allocatedGridSize)

        // Upgrade to High-End (64x64 -> deletes tex 100, creates tex 101).
        val _ = field.update(64f, 64f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.HIGH)
        assertEquals(listOf(32, 64), glOps.createdDims)
        assertEquals(listOf(100), glOps.deletedTextureIds)
        assertEquals(64, field.allocatedGridSize)
        assertEquals(64L * 64L * 4L, field.allocatedBytes)

        // Context lost must detach handle WITHOUT calling glDeleteTextures.
        field.handleContextLost()
        assertFalse(field.isActive)
        assertEquals(0, field.activeTextureId)
        assertEquals(0L, field.allocatedBytes)
        assertEquals(
            "handleContextLost must NOT call glDeleteTextures",
            listOf(100),
            glOps.deletedTextureIds,
        )

        // Next active frame after context restore reallocates a fresh texture (tex 102).
        val _ = field.update(64f, 64f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        assertEquals(listOf(32, 64, 32), glOps.createdDims)
        assertEquals(32, field.allocatedGridSize)

        // Disabling deletes tex 102 and frees resources.
        val _ = field.update(64f, 64f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.DISABLED)
        assertEquals(listOf(100, 102), glOps.deletedTextureIds)
        assertEquals(0L, field.allocatedBytes)
        assertFalse(field.isActive)

        // Explicit destroy when already released is a safe no-op (no double delete).
        field.destroy()
        assertEquals(listOf(100, 102), glOps.deletedTextureIds)

        // Failed GL texture creation leaves field inactive and clean.
        glOps.shouldFailCreate = true
        val _ = field.update(64f, 64f, 19.5f, 20f, 0.05f, WaterRippleTierConfig.STANDARD)
        assertFalse(field.isActive)
        assertEquals(0, field.activeTextureId)
        assertEquals(0L, field.allocatedBytes)
    }

    @Test
    fun waterShaderDeclaresRippleUniformsOnBothDialectsAndShadowsOnEs3Only() {
        val es3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = true)
        val es2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = false)

        // Both ES 2.0 and ES 3.0 declare interactive ripple uniforms and radial edge fade.
        for ((label, fs) in listOf("ES 3.0" to es3.fragmentSource, "ES 2.0" to es2.fragmentSource)) {
            assertTrue("$label water shader must declare uRippleMap", fs.contains("uniform sampler2D uRippleMap;"))
            assertTrue("$label water shader must declare uRippleBounds", fs.contains("vec4 uRippleBounds;"))
            assertTrue("$label water shader must declare uUseRippleMap", fs.contains("uniform float uUseRippleMap;"))
            assertTrue(
                "$label water shader must apply radial smoothstep(0.5, 0.34, edgeDist) fade",
                fs.contains("smoothstep(0.5, 0.34, edgeDist)"),
            )
            assertTrue(
                "$label water shader must perturb surface normal before Fresnel/reflections",
                fs.indexOf("uUseRippleMap > 0.5") in 0 until fs.indexOf("float fresnel"),
            )
        }

        // ES 2.0 uses texture2D and omits ES 3.0 directional shadow uniforms/helpers.
        assertTrue(es2.fragmentSource.contains("texture2D(uRippleMap, rippleUv).rg * 2.0 - 1.0"))
        assertFalse(es2.fragmentSource.contains("texture("))
        assertFalse(es2.fragmentSource.contains("uShadowMap"))
        assertFalse(es2.fragmentSource.contains("uLightViewProj"))
        assertFalse(es2.fragmentSource.contains("uShadowParams"))
        assertFalse(es2.fragmentSource.contains("sampleShadowPcf"))

        // ES 3.0 uses texture() for ripples and samples directional sun shadows via sampleShadowPcf.
        assertTrue(es3.fragmentSource.contains("texture(uRippleMap, rippleUv).rg * 2.0 - 1.0"))
        assertTrue(es3.fragmentSource.contains("uniform highp mat4 uLightViewProj;"))
        assertTrue(es3.fragmentSource.contains("uniform highp sampler2D uShadowMap;"))
        assertTrue(es3.fragmentSource.contains("uniform highp vec4 uShadowParams;"))
        assertTrue(es3.fragmentSource.contains("float sampleShadowPcf(highp vec3 worldPos, float ndl)"))
        assertTrue(es3.fragmentSource.contains("float sunShadow = sampleShadowPcf(vWorldPos, max(lDir.z, 0.0));"))
        assertTrue(es3.fragmentSource.contains("sunHalo = pow(max(dot(reflDir, lDir), 0.0), 24.0) * 0.35 * sunShadow;"))
        assertTrue(es3.fragmentSource.contains("uLightColor * (spec * shoreFade * sunShadow)"))
        assertTrue(es3.fragmentSource.contains("uLightColor * (spec * sunShadow)"))
    }
}
