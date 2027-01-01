package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.RenderTierPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StaticInstancingShaderTest {
    private val standardPrimMats = listOf(
        "prim_lit.mat",
        "prim.mat",
        "prim_lit_mask.mat",
        "prim_mask.mat",
        "prim_lit_blend.mat",
        "prim_blend.mat",
        "prim_lit_blend_2pass.mat",
        "prim_blend_2pass.mat",
        "prim_lit_low.mat",
        "prim_lit_mask_low.mat",
        "prim_lit_ext.mat",
        "prim_lit_ext_mask.mat",
        "prim_lit_ext_probe.mat",
        "prim_lit_ext_probe_mask.mat",
        "prim_lit_ext_proj.mat",
        "prim_lit_ext_proj_mask.mat",
    )

    private val instancedTintPrimMats = listOf(
        "prim_lit_instanced.mat",
        "prim_instanced.mat",
        "prim_lit_mask_instanced.mat",
        "prim_mask_instanced.mat",
        "prim_lit_low_instanced.mat",
        "prim_lit_mask_low_instanced.mat",
        "prim_lit_ext_instanced.mat",
        "prim_lit_ext_mask_instanced.mat",
        "prim_lit_ext_probe_instanced.mat",
        "prim_lit_ext_probe_mask_instanced.mat",
        "prim_lit_ext_proj_instanced.mat",
        "prim_lit_ext_proj_mask_instanced.mat",
    )

    private val instancedFl2PrimMats = listOf(
        "prim_lit_ext_fl2_instanced.mat",
        "prim_lit_ext_fl2_mask_instanced.mat",
    )

    private val instancedFl3PrimMats = listOf(
        "prim_lit_ext_fl3_instanced.mat",
        "prim_lit_ext_fl3_mask_instanced.mat",
    )

    private fun locateMaterialsDir(): File = listOf(File("materials"), File("../materials")).firstOrNull { it.isDirectory }
        ?: error("Could not locate materials/ directory from ${File(".").absolutePath}")

    private fun expandMatFile(materialsDir: File, fileName: String): String {
        val matFile = File(materialsDir, fileName)
        assertTrue("Expected material file $fileName to exist", matFile.exists())
        return MatFileParser.expandIncludes(matFile.readText()) { includeRel ->
            val direct = File(materialsDir, includeRel)
            val inIncludeDir = File(materialsDir, "include/$includeRel")
            when {
                direct.exists() -> direct.readText()
                inIncludeDir.exists() -> inIncludeDir.readText()
                else -> null
            }
        }
    }

    @Test
    fun `standard core prim shaders omit per-instance tint array while preserving instanced mode and vsm ssr variants`() {
        val materialsDir = locateMaterialsDir()

        for (fileName in standardPrimMats) {
            val expanded = expandMatFile(materialsDir, fileName)
            val parsed = MatFileParser.parse(expanded)
            assertTrue("$fileName must still declare instanced : true", parsed.instanced)
            assertNull(
                "$fileName must not declare uUseInstanceColors (moved to *_instanced.mat)",
                parsed.parameters.firstOrNull { it.name == "uUseInstanceColors" },
            )
            assertNull(
                "$fileName must not declare uInstanceColors (moved to *_instanced.mat)",
                parsed.parameters.firstOrNull { it.name == "uInstanceColors" },
            )
            if (fileName.contains("_low")) {
                assertTrue(
                    "$fileName must filter vsm in variantFilter",
                    parsed.variantFilter.contains("vsm"),
                )
                assertTrue(
                    "$fileName must filter motionVectors in variantFilter",
                    parsed.variantFilter.contains("motionVectors"),
                )
            } else {
                assertFalse(
                    "$fileName must not strip vsm from variantFilter",
                    parsed.variantFilter.contains("vsm"),
                )
            }
            assertFalse(
                "$fileName must not strip ssr from variantFilter",
                parsed.variantFilter.contains("ssr"),
            )
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue(
                "$fileName must stay within FL1 9-sampler budget (found $samplerCount)",
                samplerCount <= 9,
            )
        }
    }

    @Test
    fun `dedicated instanced prim shaders declare instanced mode and uInstanceColors within the 9-sampler budget`() {
        val materialsDir = locateMaterialsDir()

        for (fileName in instancedTintPrimMats) {
            val expanded = expandMatFile(materialsDir, fileName)
            val parsed = MatFileParser.parse(expanded)
            assertTrue("$fileName must declare instanced : true", parsed.instanced)
            val useColorsParam = parsed.parameters.firstOrNull { it.name == "uUseInstanceColors" }
            assertNotNull("$fileName must declare uUseInstanceColors", useColorsParam)
            val colorsParam = parsed.parameters.firstOrNull { it.name == "uInstanceColors" }
            assertNotNull("$fileName must declare uInstanceColors", colorsParam)
            assertEquals("$fileName uInstanceColors must be float4", "float4", colorsParam!!.type)
            assertEquals(
                "$fileName uInstanceColors must match MAX_INSTANCES_PER_BATCH (64)",
                StaticInstancingPolicy.MAX_INSTANCES_PER_BATCH,
                colorsParam.arraySize,
            )
            assertTrue("$fileName must index uInstanceColors by getInstanceIndex()", expanded.contains("getInstanceIndex()"))
            assertTrue(
                "$fileName must filter unused skinning variants from static instanced shaders",
                parsed.variantFilter.contains("skinning"),
            )
            if (fileName.contains("_low")) {
                assertTrue(
                    "$fileName must filter vsm in variantFilter",
                    parsed.variantFilter.contains("vsm"),
                )
                assertTrue(
                    "$fileName must filter motionVectors in variantFilter",
                    parsed.variantFilter.contains("motionVectors"),
                )
            } else {
                assertFalse(
                    "$fileName must not strip vsm from variantFilter",
                    parsed.variantFilter.contains("vsm"),
                )
            }
            assertFalse(
                "$fileName must not strip ssr from variantFilter",
                parsed.variantFilter.contains("ssr"),
            )
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue(
                "$fileName must stay within FL1 9-sampler budget (found $samplerCount)",
                samplerCount <= 9,
            )
        }
    }

    @Test
    fun `all active instanced prim shaders filter skinning while dead blend instanced bundles are removed`() {
        val materialsDir = locateMaterialsDir()
        val allActiveInstanced = instancedTintPrimMats + instancedFl2PrimMats + instancedFl3PrimMats
        assertEquals("Expected 16 active *_instanced.mat files", 16, allActiveInstanced.size)

        for (fileName in allActiveInstanced) {
            val expanded = expandMatFile(materialsDir, fileName)
            val parsed = MatFileParser.parse(expanded)
            assertTrue("$fileName must filter skinning", parsed.variantFilter.contains("skinning"))
            if (fileName.contains("_low")) {
                assertTrue("$fileName must filter vsm", parsed.variantFilter.contains("vsm"))
                assertTrue("$fileName must filter motionVectors", parsed.variantFilter.contains("motionVectors"))
            } else {
                assertFalse("$fileName must not filter vsm", parsed.variantFilter.contains("vsm"))
            }
            assertFalse("$fileName must not filter ssr", parsed.variantFilter.contains("ssr"))
        }

        val removedBlendInstanced = listOf(
            "prim_blend_instanced.mat",
            "prim_blend_2pass_instanced.mat",
            "prim_lit_blend_instanced.mat",
            "prim_lit_blend_2pass_instanced.mat",
        )
        for (fileName in removedBlendInstanced) {
            assertFalse(
                "Dead blend instanced bundle $fileName must be removed",
                File(materialsDir, fileName).exists(),
            )
        }
    }

    @Test
    fun `StaticInstancingPolicy supportsPerInstanceTint enables opaque and masked extended PBR while excluding blended paths`() {
        val supportedExtPaths = listOf(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_MASK,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_MASK,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_MASK,
        )
        for (path in supportedExtPaths) {
            assertTrue("$path must support per-instance tint", StaticInstancingPolicy.supportsPerInstanceTint(path))
            assertTrue(
                "$path must remain eligible for static instancing",
                StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf(path)),
            )
        }

        val blendedPaths = listOf(
            WorldRenderOptimization.SHADER_PATH_PRIM_BLEND,
            WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_2PASS,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND,
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL3_BLEND_2PASS,
        )
        for (path in blendedPaths) {
            assertFalse("$path must not support per-instance tint", StaticInstancingPolicy.supportsPerInstanceTint(path))
            assertFalse(
                "$path must stay excluded from static instancing",
                StaticInstancingPolicy.areShaderPathsEligibleForStaticInstancing(arrayOf(path)),
            )
        }
    }

    @Test
    fun `blended faces are rejected before instanced tint resolution and never load instanced tint materials`() {
        val litBlendAlpha = AlphaResolver.resolve(
            hud = false,
            isInvisibleTexture = false,
            faceAlpha = 0.5f,
            isBom = false,
            textureHasAlpha = false,
            textureFullyTransparent = false,
            pbrAlphaMode = AlphaMode.BLEND,
            pbrAlphaCutoff = 0.5f,
            legacyAlphaMode = null,
            legacyAlphaCutoff = 0f,
        )
        val litBlendShader = WorldRenderOptimization.selectFilamentFaceShader(
            resolvedAlpha = litBlendAlpha,
            fullbright = false,
            hud = false,
            allowLitBlend = true,
            allowLit = true,
        )
        val unlitBlendShader = WorldRenderOptimization.selectFilamentFaceShader(
            resolvedAlpha = litBlendAlpha,
            fullbright = true,
            hud = false,
            allowLitBlend = true,
            allowLit = true,
        )
        assertEquals(WorldRenderOptimization.FilamentFaceShader.BLEND_LIT, litBlendShader)
        assertEquals(WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND, unlitBlendShader)
        assertFalse(StaticInstancingPolicy.isFaceShaderEligibleForStaticInstancing(litBlendShader))
        assertFalse(StaticInstancingPolicy.isFaceShaderEligibleForStaticInstancing(unlitBlendShader))

        for (shader in WorldRenderOptimization.FilamentFaceShader.entries) {
            val expectedEligible = shader != WorldRenderOptimization.FilamentFaceShader.BLEND_LIT &&
                shader != WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND
            assertEquals(
                "Eligibility mismatch for $shader",
                expectedEligible,
                StaticInstancingPolicy.isFaceShaderEligibleForStaticInstancing(shader),
            )
        }

        val loadedAssets = mutableListOf<String>()
        val blendedBaseNames = listOf(
            "prim_blend",
            RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS,
        )
        for (tier in DeviceTier.entries) {
            for (baseName in blendedBaseNames) {
                assertNull(
                    "$baseName must not resolve an instanced tint material on $tier",
                    Materials.resolveInstancedTintMaterialName(baseName, tier),
                )
                val selection = resolveLitInstancedTintSelection(
                    cacheKind = Materials.CacheKind.LIT_BLEND,
                    useExtendedPbr = false,
                    useExtendedPbrProbe = false,
                    useExtendedPbrProj = false,
                    defaultBaseName = baseName,
                    stripTint = true,
                    deviceTier = tier,
                ) { assetName ->
                    loadedAssets += assetName
                    assetName
                }
                assertNull(selection.instancedTintMaterial)
                assertFalse(selection.useInstancedTint)
                assertFalse(selection.effectiveStripTint)
            }
        }
        assertTrue("Blended faces must never trigger instanced tint material loads", loadedAssets.isEmpty())
    }
}
