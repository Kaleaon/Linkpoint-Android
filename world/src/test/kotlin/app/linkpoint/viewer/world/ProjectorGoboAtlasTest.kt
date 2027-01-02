package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import java.io.File

/**
 * Unit tests for [ProjectorGoboAtlas], [ProjectorParamCaps], extended PBR projector shader
 * selection, and the 9-sampler FL1 shader contracts for `prim_lit_ext_proj*`, `prim_lit_ext*`,
 * `prim_lit_ext_probe*`, and `projector_gobo_blit`.
 */
class ProjectorGoboAtlasTest {

    private class FakeTex(val name: String)

    private val samplerDeclRegex = Regex("""type\s*:\s*sampler(2d|Cubemap|External)""")

    private fun materialsDir(): File {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates = listOfNotNull(
            prop?.let { File(it) },
            File("materials"),
            File("../materials"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("materials dir not found; tried: ${candidates.joinToString()}")
    }

    private fun readMaterialSource(name: String): String {
        val dir = materialsDir()
        val f = File(dir, name)
        assertTrue("$name missing under $dir", f.isFile)
        return MatFileParser.expandIncludes(f.readText()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    @Test fun singleProjectorUsesDirectBindingWithoutAtlas() {
        val state = ProjectorGoboAtlas.State<FakeTex>()
        val tex0 = FakeTex("gobo0")

        val plan = state.resolvePlan(
            hasProjector0 = true,
            tex0 = tex0,
            srgb0 = false,
            hasProjector1 = false,
            tex1 = null,
            srgb1 = false,
        )

        assertFalse(plan.usesAtlas)
        assertFalse(plan.needsComposite)
        assertSame(tex0, plan.boundTexture)
        assertEquals(ProjectorGoboAtlas.FULL_UV_RECT, plan.uvRect0)
        assertEquals(ProjectorGoboAtlas.FULL_UV_RECT, plan.uvRect1)
        assertEquals(1f, plan.useFlag0, 0f)
        assertEquals(0f, plan.useFlag1, 0f)
        assertEquals(Float.POSITIVE_INFINITY, plan.maxLodCap0, 0f)
        assertNull(state.pendingCompositeRequest)
    }

    @Test fun singleProjectorSrgbUsesSoftwareDecodeFlag() {
        val state = ProjectorGoboAtlas.State<FakeTex>()
        val tex0 = FakeTex("gobo0_astc")

        val plan = state.resolvePlan(
            hasProjector0 = true,
            tex0 = tex0,
            srgb0 = true,
            hasProjector1 = false,
            tex1 = null,
            srgb1 = false,
        )

        assertFalse(plan.usesAtlas)
        assertFalse(plan.needsComposite)
        assertEquals(2f, plan.useFlag0, 0f)
        assertEquals(0f, plan.useFlag1, 0f)
    }

    @Test fun sharedGoboTextureUsesDirectBindingForBothSlots() {
        val state = ProjectorGoboAtlas.State<FakeTex>()
        val shared = FakeTex("shared_gobo")

        val plan = state.resolvePlan(
            hasProjector0 = true,
            tex0 = shared,
            srgb0 = true,
            hasProjector1 = true,
            tex1 = shared,
            srgb1 = true,
        )

        assertFalse(plan.usesAtlas)
        assertFalse(plan.needsComposite)
        assertSame(shared, plan.boundTexture)
        assertEquals(ProjectorGoboAtlas.FULL_UV_RECT, plan.uvRect0)
        assertEquals(ProjectorGoboAtlas.FULL_UV_RECT, plan.uvRect1)
        assertEquals(2f, plan.useFlag0, 0f)
        assertEquals(2f, plan.useFlag1, 0f)
        assertNull(state.pendingCompositeRequest)
    }

    @Test fun twoDistinctGobosRequestCompositeThenBindAtlas() {
        val state = ProjectorGoboAtlas.State<FakeTex>()
        val tex0 = FakeTex("gobo0")
        val tex1 = FakeTex("gobo1")
        val atlas = FakeTex("atlas")

        // Before GPU composite completes: slot 0 binds directly, slot 1 falls back to untextured cone (3f).
        val pendingPlan = state.resolvePlan(
            hasProjector0 = true,
            tex0 = tex0,
            srgb0 = false,
            hasProjector1 = true,
            tex1 = tex1,
            srgb1 = true,
        )
        assertFalse(pendingPlan.usesAtlas)
        assertTrue(pendingPlan.needsComposite)
        assertSame(tex0, pendingPlan.boundTexture)
        assertEquals(ProjectorGoboAtlas.FULL_UV_RECT, pendingPlan.uvRect0)
        assertEquals(ProjectorGoboAtlas.FULL_UV_RECT, pendingPlan.uvRect1)
        assertEquals(1f, pendingPlan.useFlag0, 0f)
        assertEquals(3f, pendingPlan.useFlag1, 0f)

        val req = state.pendingCompositeRequest
        assertNotNull(req)
        assertSame(tex0, req!!.tex0)
        assertFalse(req.decodeSrgb0)
        assertSame(tex1, req.tex1)
        assertTrue(req.decodeSrgb1)

        // After GPU composite completes: both slots sample their clamped UV sub-rects from the atlas.
        state.markComposited(
            atlasTexture = atlas,
            tex0 = tex0,
            srgb0 = false,
            tex1 = tex1,
            srgb1 = true,
        )
        assertNull(state.pendingCompositeRequest)
        assertSame(atlas, state.currentAtlasTexture)

        val atlasPlan = state.resolvePlan(
            hasProjector0 = true,
            tex0 = tex0,
            srgb0 = false,
            hasProjector1 = true,
            tex1 = tex1,
            srgb1 = true,
        )
        assertTrue(atlasPlan.usesAtlas)
        assertFalse(atlasPlan.needsComposite)
        assertSame(atlas, atlasPlan.boundTexture)
        assertEquals(ProjectorGoboAtlas.SLOT0_UV_RECT, atlasPlan.uvRect0)
        assertEquals(ProjectorGoboAtlas.SLOT1_UV_RECT, atlasPlan.uvRect1)
        assertEquals(2f, atlasPlan.useFlag0, 0f)
        assertEquals(2f, atlasPlan.useFlag1, 0f)
        assertEquals(ProjectorGoboAtlas.ATLAS_MAX_SAFE_LOD, atlasPlan.maxLodCap0, 0f)
        assertEquals(ProjectorGoboAtlas.ATLAS_MAX_SAFE_LOD, atlasPlan.maxLodCap1, 0f)
    }

    @Test fun cacheInvalidatesOnTextureOrSrgbFlagChangeOrDestruction() {
        val state = ProjectorGoboAtlas.State<FakeTex>()
        val tex0 = FakeTex("gobo0")
        val tex1 = FakeTex("gobo1")
        val tex2 = FakeTex("gobo2")
        val unrelated = FakeTex("unrelated")
        val atlas = FakeTex("atlas")

        state.markComposited(atlas, tex0, false, tex1, false)
        assertSame(atlas, state.currentAtlasTexture)

        // Unrelated texture destruction preserves cached atlas hit.
        assertFalse(state.invalidateTexture(unrelated))
        assertTrue(state.resolvePlan(true, tex0, false, true, tex1, false).usesAtlas)

        // Changing sRGB flag invalidates the cached pair and requests a fresh composite.
        val srgbChanged = state.resolvePlan(true, tex0, true, true, tex1, false)
        assertFalse(srgbChanged.usesAtlas)
        assertTrue(srgbChanged.needsComposite)

        // Changing tex1 invalidates the cached pair and requests a fresh composite.
        state.markComposited(atlas, tex0, false, tex1, false)
        val swappedSlot1 = state.resolvePlan(true, tex0, false, true, tex2, false)
        assertFalse(swappedSlot1.usesAtlas)
        assertTrue(swappedSlot1.needsComposite)

        // Destroying tex0 invalidates both cached atlas and any pending request referencing tex0.
        state.markComposited(atlas, tex0, false, tex1, false)
        assertTrue(state.invalidateTexture(tex0))
        assertFalse(state.resolvePlan(true, tex0, false, true, tex1, false).usesAtlas)

        // Destroying tex1 invalidates cached atlas.
        state.markComposited(atlas, tex0, false, tex1, false)
        assertTrue(state.invalidateTexture(tex1))
        assertFalse(state.resolvePlan(true, tex0, false, true, tex1, false).usesAtlas)

        // Destroying the atlas texture itself invalidates cached atlas and clears currentAtlasTexture.
        state.markComposited(atlas, tex0, false, tex1, false)
        assertTrue(state.invalidateTexture(atlas))
        assertNull(state.currentAtlasTexture)
        assertFalse(state.resolvePlan(true, tex0, false, true, tex1, false).usesAtlas)
    }

    @Test fun uvSubRectsHaveNonOverlappingPaddedGuttersClampingAndLodCap() {
        val slot0 = ProjectorGoboAtlas.SLOT0_UV_RECT
        val slot1 = ProjectorGoboAtlas.SLOT1_UV_RECT

        val gutterU = ProjectorGoboAtlas.GUTTER_PX.toFloat() / ProjectorGoboAtlas.ATLAS_WIDTH.toFloat()
        val gutterV = ProjectorGoboAtlas.GUTTER_PX.toFloat() / ProjectorGoboAtlas.ATLAS_HEIGHT.toFloat()

        assertEquals(gutterU, slot0.uMin, 1e-6f)
        assertEquals(0.5f - gutterU, slot0.uMax, 1e-6f)
        assertEquals(gutterV, slot0.vMin, 1e-6f)
        assertEquals(1f - gutterV, slot0.vMax, 1e-6f)

        assertEquals(0.5f + gutterU, slot1.uMin, 1e-6f)
        assertEquals(1f - gutterU, slot1.uMax, 1e-6f)
        assertEquals(gutterV, slot1.vMin, 1e-6f)
        assertEquals(1f - gutterV, slot1.vMax, 1e-6f)

        // Two full gutters separate slot 0 and slot 1 across the u = 0.5 seam.
        assertTrue("slot 0 must stay strictly left of seam", slot0.uMax < 0.5f)
        assertTrue("slot 1 must stay strictly right of seam", slot1.uMin > 0.5f)
        assertEquals(2f * gutterU, slot1.uMin - slot0.uMax, 1e-6f)

        // Out-of-bounds UVs clamp strictly inside each slot's sub-rect and never bleed across u = 0.5.
        val (s0HighU, s0HighV) = slot0.sampleClamped(1.5f, 1.25f)
        assertEquals(slot0.uMax, s0HighU, 1e-6f)
        assertEquals(slot0.vMax, s0HighV, 1e-6f)
        val (s1LowU, s1LowV) = slot1.sampleClamped(-0.5f, -0.25f)
        assertEquals(slot1.uMin, s1LowU, 1e-6f)
        assertEquals(slot1.vMin, s1LowV, 1e-6f)

        // Effective LOD caps at ATLAS_MAX_SAFE_LOD only when a finite maxLodCap is active.
        assertEquals(
            ProjectorGoboAtlas.ATLAS_MAX_SAFE_LOD,
            ProjectorGoboAtlas.effectiveProjLod(8f, ProjectorGoboAtlas.ATLAS_MAX_SAFE_LOD),
            0f,
        )
        assertEquals(
            2.5f,
            ProjectorGoboAtlas.effectiveProjLod(2.5f, ProjectorGoboAtlas.ATLAS_MAX_SAFE_LOD),
            0f,
        )
        assertEquals(
            8f,
            ProjectorGoboAtlas.effectiveProjLod(8f, Float.POSITIVE_INFINITY),
            0f,
        )
    }

    @Test fun projectorParamCapsClassifiesMaterialCapabilities() {
        val standardLit = ProjectorParamCaps.resolve {
            it in setOf("uUseProjector", "uProjMap", "uProjUvRect0", "uProjUvRect1")
        }
        assertTrue(standardLit.hasProjector)
        assertTrue(standardLit.hasProjMap)
        assertTrue(standardLit.hasProjUvRect)

        val extUntextured = ProjectorParamCaps.resolve { it == "uUseProjector" }
        assertTrue(extUntextured.hasProjector)
        assertFalse(extUntextured.hasProjMap)
        assertFalse(extUntextured.hasProjUvRect)

        val unlit = ProjectorParamCaps.resolve { false }
        assertFalse(unlit.hasProjector)
        assertFalse(unlit.hasProjMap)
        assertFalse(unlit.hasProjUvRect)
    }

    @Test fun selectLitExtShaderPathRoutesToProjVariantsWhenProjectorActiveWithoutAnisotropy() {
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_MASK,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit_mask",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit_blend",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
            ),
        )
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND))

        // Anisotropy texture forces prim_lit_ext* (keeps uAnisotropyMap, untextured projector cones).
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
            ),
        )

        // When no projector is active, keep probe-capable extended PBR variant.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = false,
                extProjMaterialReady = true,
            ),
        )

        // On FL2 devices, projector + local probe or anisotropy + projector routes to prim_lit_ext_fl2*.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = false,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = false,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = false,
            ),
        )
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS))
    }

    @Test fun extendedPbrProjShadersStayWithinNineSamplerFl1Ceiling() {
        val projShaders = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
        )
        for (name in projShaders) {
            val src = readMaterialSource("$name.mat")
            val samplerCount = samplerDeclRegex.findAll(src).count()
            assertEquals("$name must stay at exact 9-sampler FL1 budget", 9, samplerCount)
            assertTrue("$name must declare uProjMap", src.contains("name : uProjMap"))
            assertFalse("$name must trade uAnisotropyMap for uProjMap", src.contains("name : uAnisotropyMap"))
            assertTrue("$name must declare uProjUvRect0", src.contains("name : uProjUvRect0"))
            assertTrue("$name must declare uProjUvRect1", src.contains("name : uProjUvRect1"))
            assertTrue("$name must evaluate evalProjectorSlot", src.contains("evalProjectorSlot("))
        }
        for (blendName in listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
        )) {
            val blendSrc = readMaterialSource("$blendName.mat")
            assertTrue(
                "$blendName must alpha-scale post-lit projector radiance",
                blendSrc.contains("PBR_LIT_ALPHA_SCALE_POST_ADD"),
            )
        }
    }

    @Test fun extendedPbrBaseAndProbeShadersEvaluateUntexturedProjectorsWithinNineSamplers() {
        val untexturedExtShaders = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_MASK,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND,
        )
        for (name in untexturedExtShaders) {
            val src = readMaterialSource("$name.mat")
            val samplerCount = samplerDeclRegex.findAll(src).count()
            assertEquals("$name must stay at exact 9-sampler FL1 budget", 9, samplerCount)
            assertFalse("$name must not add uProjMap", src.contains("name : uProjMap"))
            assertTrue("$name must declare uUseProjector", src.contains("name : uUseProjector"))
            assertTrue("$name must declare uUseProjector1", src.contains("name : uUseProjector1"))
            assertTrue("$name must evaluate evalProjectorSlot", src.contains("evalProjectorSlot("))
        }
    }

    @Test fun projectorGoboBlitShaderHasTwoSamplersAndDeviceUnlitOpaqueConfig() {
        val src = readMaterialSource("${ProjectorGoboAtlas.MATERIAL_PROJECTOR_GOBO_BLIT}.mat")
        assertEquals("projector_gobo_blit must declare exactly 2 samplers", 2, samplerDeclRegex.findAll(src).count())
        assertTrue(src.contains("vertexDomain : device"))
        assertTrue(src.contains("shadingModel : unlit"))
        assertTrue(src.contains("blending : opaque"))
        assertTrue(src.contains("name : uSourceMap0"))
        assertTrue(src.contains("name : uSourceMap1"))
        assertTrue(src.contains("name : uDecodeSrgb0"))
        assertTrue(src.contains("name : uDecodeSrgb1"))
    }

    @Test fun atlasAllocatedBytesMatchesFiveMipLevelsOf1024x512Rgba8() {
        val expected = (1024L * 512L + 512L * 256L + 256L * 128L + 128L * 64L + 64L * 32L) * 4L
        assertEquals(2_793_472L, expected)
        assertEquals(expected, ProjectorGoboAtlas.ATLAS_ALLOCATED_BYTES)
        assertEquals(expected, ProjectorGoboAtlas.estimateAtlasBytes())
        assertEquals(0L, ProjectorGoboAtlas.estimateAtlasBytes(width = 0, height = 512, levels = 5))
    }

    @Test fun atlasTextureUsageIncludesGenMipmappableForMultiLevelAtlas() {
        val usage = ProjectorGoboAtlas.ATLAS_TEXTURE_USAGE
        assertEquals(
            "Atlas texture usage must include COLOR_ATTACHMENT",
            Texture.Usage.COLOR_ATTACHMENT,
            usage and Texture.Usage.COLOR_ATTACHMENT,
        )
        assertEquals(
            "Atlas texture usage must include SAMPLEABLE",
            Texture.Usage.SAMPLEABLE,
            usage and Texture.Usage.SAMPLEABLE,
        )
        if (ProjectorGoboAtlas.ATLAS_MIP_LEVELS > 1) {
            assertEquals(
                "Multi-mip atlas texture usage must include GEN_MIPMAPPABLE for generateMipmaps()",
                Texture.Usage.GEN_MIPMAPPABLE,
                usage and Texture.Usage.GEN_MIPMAPPABLE,
            )
        }
        assertEquals(
            Texture.Usage.COLOR_ATTACHMENT or Texture.Usage.SAMPLEABLE or Texture.Usage.GEN_MIPMAPPABLE,
            usage,
        )
    }

    @Test fun projectorGoboAtlasPassReportsReadyAndExactBytesBeforeAndAfterRelease() {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = unsafeField.get(null) as Unsafe
        val pass = unsafe.allocateInstance(ProjectorGoboAtlasPass::class.java) as ProjectorGoboAtlasPass

        assertFalse("Unallocated pass must not be ready", pass.isReady)
        assertEquals(0L, pass.allocatedTargetBytes)
        // Calling releaseTargets() or destroy() when already unallocated must be a safe no-op.
        pass.releaseTargets()
        pass.destroy()
        assertFalse(pass.isReady)
        assertEquals(0L, pass.allocatedTargetBytes)

        // Simulate allocated PassResources via Unsafe and verify exact byte accounting.
        val resourcesField = ProjectorGoboAtlasPass::class.java.getDeclaredField("resources").apply {
            isAccessible = true
        }
        val passResourcesClass = Class.forName("app.linkpoint.viewer.world.ProjectorGoboAtlasPass\$PassResources")
        val fakeResources = unsafe.allocateInstance(passResourcesClass)
        resourcesField.set(pass, fakeResources)

        assertTrue("Allocated pass must report isReady", pass.isReady)
        assertEquals(2_793_472L, pass.allocatedTargetBytes)

        // Simulate release clearing resources back to null.
        resourcesField.set(pass, null)
        assertFalse("Released pass must not be ready", pass.isReady)
        assertEquals(0L, pass.allocatedTargetBytes)
    }

    @Test fun aggressiveTrimTeardownUnbindsProjectorGoboAtlasBeforeRelease() {
        val events = mutableListOf<String>()
        val state = ProjectorGoboAtlas.State<FakeTex>()
        val tex0 = FakeTex("gobo0")
        val tex1 = FakeTex("gobo1")
        val atlas = FakeTex("atlas")
        var boundProjMap: FakeTex? = atlas
        var passAllocated = true

        state.markComposited(atlas, tex0, false, tex1, false)
        assertTrue(state.hasCachedAtlas)

        runAggressiveOffscreenPassTeardown(
            unbindAndReleaseProjectorShadow = { events += "shadow:unbind+release" },
            unbindAndReleaseProjectorGoboAtlas = {
                // Unbind uProjMap from live instances and clear state strictly BEFORE releasing targets.
                boundProjMap = tex0
                state.clear()
                events += "goboAtlas:unbind"
                passAllocated = false
                events += "goboAtlas:releaseTargets"
            },
            unbindAndReleaseRefraction = { events += "refraction:unbind+release" },
            unbindPlanarMirror = { events += "mirror:unbind" },
            releasePlanarMirrorTarget = { events += "mirror:release" },
            hasActiveLocalProbe = false,
            restoreOutdoorReflections = {},
            hasAllocatedLocalProbeTargets = false,
            releaseLocalProbeTargets = {},
        )

        assertSame(tex0, boundProjMap)
        assertFalse(state.hasCachedAtlas)
        assertNull(state.currentAtlasTexture)
        assertFalse(passAllocated)
        val unbindIdx = events.indexOf("goboAtlas:unbind")
        val releaseIdx = events.indexOf("goboAtlas:releaseTargets")
        assertTrue("goboAtlas:unbind must execute before goboAtlas:releaseTargets", unbindIdx in 0 until releaseIdx)
    }
}
