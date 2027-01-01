package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FilamentShadowType
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.Vec3
import com.google.android.filament.Material
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies low-tier lit material bundle compilation definitions (`prim_lit_low`,
 * `prim_lit_mask_low`, `terrain_low`), tier-based bundle selection in [Materials],
 * local-probe / diffuse-SH parameter gating, and SSR-disabled invariants on
 * [DeviceTier.CONSTRAINED].
 */
class LowTierLitMaterialBundleTest {

    private fun materialsDir(): File {
        val candidates = listOf(File("materials"), File("../materials"))
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("materials directory not found; tried: ${candidates.joinToString()}")
    }

    private fun expandMat(fileName: String): String {
        val dir = materialsDir()
        val file = File(dir, fileName)
        assertTrue("$fileName missing under $dir", file.isFile)
        return MatFileParser.expandIncludes(file.readText()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    @Test
    fun `Materials selects low-tier lit bundles on CONSTRAINED and preserves STANDARD and HIGH_END`() {
        assertTrue(Materials.usesLowTierLitMaterials(DeviceTier.CONSTRAINED))
        assertFalse(Materials.usesLowTierLitMaterials(DeviceTier.STANDARD))
        assertFalse(Materials.usesLowTierLitMaterials(DeviceTier.HIGH_END))

        assertEquals(Materials.MATERIAL_PRIM_LIT_LOW, Materials.resolvePrimLitMaterialName(DeviceTier.CONSTRAINED))
        assertEquals(Materials.MATERIAL_PRIM_LIT_MASK_LOW, Materials.resolvePrimLitMaskMaterialName(DeviceTier.CONSTRAINED))
        assertEquals(Materials.MATERIAL_TERRAIN_LOW, Materials.resolveTerrainMaterialName(DeviceTier.CONSTRAINED))

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertEquals(Materials.MATERIAL_PRIM_LIT, Materials.resolvePrimLitMaterialName(tier))
            assertEquals(Materials.MATERIAL_PRIM_LIT_MASK, Materials.resolvePrimLitMaskMaterialName(tier))
            assertEquals(Materials.MATERIAL_TERRAIN, Materials.resolveTerrainMaterialName(tier))
        }

        val constrainedStartup = Materials.selectCoreStartupMaterialNames(DeviceTier.CONSTRAINED)
        assertTrue("CONSTRAINED startup must include prim_lit_low", Materials.MATERIAL_PRIM_LIT_LOW in constrainedStartup)
        assertTrue("CONSTRAINED startup must include prim_lit_mask_low", Materials.MATERIAL_PRIM_LIT_MASK_LOW in constrainedStartup)
        assertTrue("CONSTRAINED startup must include terrain_low", Materials.MATERIAL_TERRAIN_LOW in constrainedStartup)
        assertFalse("CONSTRAINED startup must omit high-tier prim_lit", Materials.MATERIAL_PRIM_LIT in constrainedStartup)
        assertFalse("CONSTRAINED startup must omit high-tier prim_lit_mask", Materials.MATERIAL_PRIM_LIT_MASK in constrainedStartup)
        assertFalse("CONSTRAINED startup must omit high-tier terrain", Materials.MATERIAL_TERRAIN in constrainedStartup)

        val constrainedWarmup = Materials.selectCoreWarmupMaterialNames(DeviceTier.CONSTRAINED)
        assertTrue("CONSTRAINED warmup must target prim_lit_low", Materials.MATERIAL_PRIM_LIT_LOW in constrainedWarmup)
        assertTrue("CONSTRAINED warmup must target prim_lit_mask_low", Materials.MATERIAL_PRIM_LIT_MASK_LOW in constrainedWarmup)
        assertTrue("CONSTRAINED warmup must target terrain_low", Materials.MATERIAL_TERRAIN_LOW in constrainedWarmup)
        assertFalse("CONSTRAINED warmup must omit high-tier prim_lit", Materials.MATERIAL_PRIM_LIT in constrainedWarmup)
        assertFalse("CONSTRAINED warmup must omit high-tier prim_lit_mask", Materials.MATERIAL_PRIM_LIT_MASK in constrainedWarmup)
        assertFalse("CONSTRAINED warmup must omit high-tier terrain", Materials.MATERIAL_TERRAIN in constrainedWarmup)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val startup = Materials.selectCoreStartupMaterialNames(tier)
            assertEquals(Materials.CORE_MATERIAL_NAMES, startup)
            assertFalse(Materials.MATERIAL_PRIM_LIT_LOW in startup)
            assertFalse(Materials.MATERIAL_PRIM_LIT_MASK_LOW in startup)
            assertFalse(Materials.MATERIAL_TERRAIN_LOW in startup)
        }
    }

    @Test
    fun `low-tier mat definitions strip SSR, specular AA, bentNormals AO, multi-bounce AO, and box-probe uniforms`() {
        val strippedLocalProbeParams = listOf(
            LocalBoxProbeBindingLogic.PARAM_WEIGHT,
            LocalBoxProbeBindingLogic.PARAM_CENTER,
            LocalBoxProbeBindingLogic.PARAM_AXIS_X,
            LocalBoxProbeBindingLogic.PARAM_AXIS_Y,
            LocalBoxProbeBindingLogic.PARAM_AXIS_Z,
            LocalBoxProbeBindingLogic.PARAM_HALF_EXTENTS,
            LocalBoxProbeBindingLogic.PARAM_PARAMS,
            LocalBoxProbeBindingLogic.PARAM_MAP,
            IblDiffuseShBindingLogic.PARAM_SH0,
            IblDiffuseShBindingLogic.PARAM_SH1,
            IblDiffuseShBindingLogic.PARAM_SH2,
            IblDiffuseShBindingLogic.PARAM_SH3,
        )

        for (fileName in listOf(
            "prim_lit_low.mat",
            "prim_lit_low_instanced.mat",
            "prim_lit_mask_low.mat",
            "prim_lit_mask_low_instanced.mat",
            "terrain_low.mat",
        )) {
            val expanded = expandMat(fileName)
            val parsed = MatFileParser.parse(expanded)
            assertEquals("$fileName must declare quality : low", "low", parsed.quality)
            assertEquals("$fileName must omit reflections : screenspace", "default", parsed.reflections)
            assertFalse("$fileName must omit specularAntiAliasing", parsed.specularAntiAliasing)
            assertNull("$fileName must omit specularAmbientOcclusion : bentNormals", parsed.specularAmbientOcclusion)
            assertFalse("$fileName must omit multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
            assertFalse("$fileName must never list ssr in variantFilter", "ssr" in parsed.variantFilter)
            assertTrue("$fileName must list vsm in variantFilter", "vsm" in parsed.variantFilter)
            assertTrue("$fileName must list motionVectors in variantFilter", "motionVectors" in parsed.variantFilter)
            assertEquals("$fileName must keep lit shadingModel", "lit", parsed.shadingModel)
            assertEquals("$fileName must keep postLightingBlending : transparent", "transparent", parsed.postLightingBlending)
        }

        val terrainLowParsed = MatFileParser.parse(expandMat("terrain_low.mat"))
        assertEquals(
            "terrain_low.mat must keep precision : high on uComposition under quality : low",
            "high",
            terrainLowParsed.parameters.firstOrNull { it.name == "uComposition" }?.precision,
        )

        for (fileName in listOf("prim_lit_low.mat", "prim_lit_mask_low.mat")) {
            val expanded = expandMat(fileName)
            val parsed = MatFileParser.parse(expanded)
            val paramNames = parsed.parameters.map { it.name }.toSet()

            for (stripped in strippedLocalProbeParams) {
                assertFalse("$fileName must omit stripped parameter $stripped", stripped in paramNames)
            }
            assertFalse("$fileName must not declare any samplerCubemap", parsed.parameters.any { it.type == "samplerCubemap" })
            assertTrue("$fileName must define PBR_LIT_SKIP_LOCAL_BOX_PROBE in fragment", parsed.fragmentCode.contains("#define PBR_LIT_SKIP_LOCAL_BOX_PROBE 1"))
            assertFalse("$fileName must omit evalShDiffuse helper", parsed.fragmentCode.contains("vec3 evalShDiffuse("))
            assertFalse("$fileName must preserve GPU skinning (not filtered out)", "skinning" in parsed.variantFilter)
            // Core SL PBR parity preserved: base sample, PBR channels, spot projectors, amblit, water fog.
            for (requiredParam in listOf("uColor", "uNormalMap", "uMetallicRoughnessMap", "uOcclusionMap", "uEmissiveMap", "uUseProjector", "uAmblitWeight", "uWaterHeight")) {
                assertTrue("$fileName must preserve core parameter $requiredParam", requiredParam in paramNames)
            }
        }

        // High-tier shaders remain intact with all high-tier features (terrain uses default reflections).
        for (fileName in listOf("prim_lit.mat", "prim_lit_mask.mat", "terrain.mat")) {
            val parsed = MatFileParser.parse(expandMat(fileName))
            assertEquals("$fileName must keep default material quality", "default", parsed.quality)
            val expectedReflections = if (fileName == "terrain.mat") "default" else "screenspace"
            assertEquals("$fileName must keep reflections : $expectedReflections", expectedReflections, parsed.reflections)
            assertTrue("$fileName must keep specularAntiAliasing", parsed.specularAntiAliasing)
            assertEquals("$fileName must keep bentNormals specular AO", "bentNormals", parsed.specularAmbientOcclusion)
            assertTrue("$fileName must keep multiBounceAmbientOcclusion", parsed.multiBounceAmbientOcclusion)
        }
    }

    @Test
    fun `local box-probe and diffuse SH bindings skip all parameter writes for low-tier lit materials`() {
        val uniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(10f, 20f, 30f),
            rotation = Quat.IDENTITY,
            halfExtents = Vec3(5f, 5f, 5f),
            maxMipLevel = 4f,
            iblIntensity = 1f,
            weight = 1f,
        )
        val sh12 = FloatArray(IblDiffuseShBindingLogic.COEFF_COUNT) { 0.5f }

        for (fileName in listOf("prim_lit_low.mat", "prim_lit_mask_low.mat")) {
            val paramNames = MatFileParser.parse(expandMat(fileName)).parameters.map { it.name }.toSet()

            val probeCaps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { it in paramNames }
            assertFalse("$fileName must report hasBoxProbeParams == false", probeCaps.hasBoxProbeParams)

            val probeWrites = mutableListOf<String>()
            LocalBoxProbeBindingLogic.applyBoxProbeParams(
                probeTexture = "probe_tex",
                fallbackCubemap = "white_cubemap",
                uniforms = uniforms,
                caps = probeCaps,
                delta = LocalBoxProbeBindingLogic.BoxProbeUpdateDelta.FULL,
                setFloat = { name, _ -> probeWrites += name },
                setFloat3 = { name, _, _, _ -> probeWrites += name },
                setFloat4 = { name, _, _, _, _ -> probeWrites += name },
                setCubemap = { name, _ -> probeWrites += name },
            )
            assertTrue("$fileName must skip all local-probe parameter writes, got $probeWrites", probeWrites.isEmpty())

            val shCaps = IblDiffuseShBindingLogic.IblDiffuseShParamCaps.resolve { it in paramNames }
            assertFalse("$fileName must report hasDiffuseShParams == false", shCaps.hasDiffuseShParams)

            val shWrites = mutableListOf<String>()
            IblDiffuseShBindingLogic.applyIblDiffuseShParams(
                coeffs = sh12,
                caps = shCaps,
                setFloat3 = { name, _, _, _ -> shWrites += name },
            )
            assertTrue("$fileName must skip all diffuse-SH parameter writes, got $shWrites", shWrites.isEmpty())
        }
    }

    @Test
    fun `SSR stays disabled on CONSTRAINED and whenever low-tier lit materials are active`() {
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        assertFalse("CONSTRAINED must disable allowHeavyPostAndAa", constrainedPolicy.allowHeavyPostAndAa)
        assertFalse("CONSTRAINED must disable allowLocalProbeCapture", constrainedPolicy.allowLocalProbeCapture)

        for (presetLevel in 0..GraphicsPreset.ULTRA.level) {
            val ssrPlan = FilamentRenderPolicy.resolveSsrQuality(
                presetLevel = presetLevel,
                ssrRequested = true,
                dynamicSkyIbl = true,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertFalse("SSR must be disabled on CONSTRAINED for preset $presetLevel", ssrPlan.enabled)

            val postProfile = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = AntiAliasingMode.TAA,
                ssaoQuality = SsaoQuality.HIGH,
                ssrEnabled = true,
                dynamicSkyIbl = true,
                postProcessingActive = true,
                deviceTier = DeviceTier.CONSTRAINED,
                presetLevel = presetLevel,
            )
            assertFalse("QualityPostOptionsProfile.ssrEnabled must be false on CONSTRAINED for preset $presetLevel", postProfile.ssrEnabled)
        }

        // View-level guards must enforce SSR off, PCF shadows, and motionVectors off whenever low-tier materials are active.
        assertFalse(WorldRenderOptimization.resolveEffectiveViewSsrEnabled(profileSsrEnabled = true, usesLowTierLitMaterials = true))
        assertFalse(WorldRenderOptimization.resolveEffectiveViewSsrEnabled(profileSsrEnabled = false, usesLowTierLitMaterials = true))
        assertTrue(WorldRenderOptimization.resolveEffectiveViewSsrEnabled(profileSsrEnabled = true, usesLowTierLitMaterials = false))
        assertFalse(WorldRenderOptimization.resolveEffectiveViewSsrEnabled(profileSsrEnabled = false, usesLowTierLitMaterials = false))

        assertEquals(
            FilamentShadowType.PCF,
            WorldRenderOptimization.resolveEffectiveViewShadowType(
                planShadowType = FilamentShadowType.PCSS,
                shadowsSupported = true,
                usesLowTierLitMaterials = true,
            ),
        )
        assertEquals(
            FilamentShadowType.PCSS,
            WorldRenderOptimization.resolveEffectiveViewShadowType(
                planShadowType = FilamentShadowType.PCSS,
                shadowsSupported = true,
                usesLowTierLitMaterials = false,
            ),
        )
        assertEquals(
            FilamentShadowType.PCF,
            WorldRenderOptimization.resolveEffectiveViewShadowType(
                planShadowType = FilamentShadowType.PCSS,
                shadowsSupported = false,
                usesLowTierLitMaterials = false,
            ),
        )
        assertFalse(
            WorldRenderOptimization.resolveEffectiveViewMotionVectorsEnabled(
                taaMotionVectorsEnabled = true,
                usesLowTierLitMaterials = true,
            ),
        )
        assertTrue(
            WorldRenderOptimization.resolveEffectiveViewMotionVectorsEnabled(
                taaMotionVectorsEnabled = true,
                usesLowTierLitMaterials = false,
            ),
        )
        assertFalse(
            WorldRenderOptimization.resolveEffectiveViewMotionVectorsEnabled(
                taaMotionVectorsEnabled = true,
                usesLowTierLitMaterials = false,
                temporalSuspended = true,
            ),
        )

        // Warmup variant masks for low-tier materials must never set the SSR or VSM variant bits.
        for (lowName in listOf(
            Materials.MATERIAL_PRIM_LIT_LOW,
            Materials.MATERIAL_PRIM_LIT_LOW_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_MASK_LOW,
            Materials.MATERIAL_PRIM_LIT_MASK_LOW_INSTANCED,
            Materials.MATERIAL_TERRAIN_LOW,
        )) {
            val mask = MaterialVariantWarmupCoordinator.variantMaskFor(
                name = lowName,
                ssrEnabled = true,
                vsmEnabled = true,
                allowShadows = true,
                allowSkinning = true,
            )
            assertEquals(
                "$lowName warmup mask must never include UserVariantFilterBit.SSR",
                0,
                mask and Material.UserVariantFilterBit.SSR,
            )
            assertEquals(
                "$lowName warmup mask must never include UserVariantFilterBit.VSM",
                0,
                mask and Material.UserVariantFilterBit.VSM,
            )
        }
    }
}
