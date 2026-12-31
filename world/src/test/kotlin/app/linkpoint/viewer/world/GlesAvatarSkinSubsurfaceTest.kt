package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.isGlesAvatarSkinSubsurfaceAllowed
import app.linkpoint.viewer.world.gles.uploadGlesAvatarSkinSubsurfaceUniforms
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests for tier-gated OpenGL ES 3.0 avatar skin subsurface shading:
 * - ES 3.0 STANDARD vs CONSTRAINED (`gles30_low`) vs ES 2.0 (`gles20`) shader contracts
 * - [GlesProgram] subsurface uniform location caching and reset
 * - Classic system avatar and non-PBR BoM skin face eligibility
 * - [isGlesAvatarSkinSubsurfaceAllowed] tier/battery/budget/thermal gating and uniform clamping
 * - [GlesDrawListPlanner] `ColorBatchKey` separation for `avatarSkinSubsurface`
 * - [GlesDrawShadowState] subsurface uniform deduplication
 */
class GlesAvatarSkinSubsurfaceTest {
    private val identityMatrix = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun drawItem(
        localId: Long,
        avatarSkinSubsurface: Boolean,
        isPbr: Boolean = false,
        isTransparent: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = "skin-mesh",
        modelMatrix = identityMatrix,
        textureGlId = 17,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        isPbr = isPbr,
        isTransparent = isTransparent,
        avatarSkinSubsurface = avatarSkinSubsurface,
    )

    private fun samplePbr(): ResolvedPbr = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0f,
        roughness = 0.65f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = emptyMap(),
    )

    @Test
    fun `STANDARD ES 3_0 lit shaders declare zero-sampler subsurface shading in PBR and non-PBR branches`() {
        val standardPairs = listOf(
            "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true, profile = GlesShaderProfile.STANDARD),
            "PRIM_LIT_INSTANCED" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT, profile = GlesShaderProfile.STANDARD)!!,
            "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true, profile = GlesShaderProfile.STANDARD),
        )

        for ((label, pair) in standardPairs) {
            val fs = pair.fragmentSource
            assertEquals("$label must emit gles30 label", "gles30", pair.glslVersionLabel)
            assertTrue("$label must declare uSubsurfaceParams", fs.contains("uniform vec2 uSubsurfaceParams;"))
            assertTrue("$label must declare uSubsurfaceColor", fs.contains("uniform vec3 uSubsurfaceColor;"))
            assertTrue("$label must define evalSkinSubsurface helper", fs.contains("vec3 evalSkinSubsurface("))

            val diffuseProjIdx = fs.indexOf("vec3 evalSpotProjectorsDiffuse(")
            val pbrProjIdx = fs.indexOf("vec3 evalSpotProjectorsPbr(")
            val mainIdx = fs.indexOf("void main()")
            assertTrue("$label must define evalSpotProjectorsDiffuse", diffuseProjIdx > 0)
            assertTrue("$label must define evalSpotProjectorsPbr", pbrProjIdx > diffuseProjIdx)
            assertTrue("$label must define main", mainIdx > pbrProjIdx)

            val diffuseProjBody = fs.substring(diffuseProjIdx, pbrProjIdx)
            assertTrue(
                "$label evalSpotProjectorsDiffuse must accept viewDir",
                diffuseProjBody.contains("vec3 evalSpotProjectorsDiffuse(highp vec3 worldPos, vec3 n, vec3 albedoLin, vec3 viewDir)"),
            )
            assertTrue(
                "$label evalSpotProjectorsDiffuse must hoist uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001 before loop",
                diffuseProjBody.indexOf("bool hasSss = uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001;") in
                    1 until diffuseProjBody.indexOf("for (int i = 0;"),
            )
            assertTrue(
                "$label evalSpotProjectorsDiffuse must invoke evalSkinSubsurface",
                diffuseProjBody.contains("evalSkinSubsurface(") &&
                    diffuseProjBody.contains("dlit * (3.25 * distAtten / 3.14159265)"),
            )
            assertTrue(
                "$label evalSpotProjectorsDiffuse must modulate subsurface by projVis",
                diffuseProjBody.contains(") * projVis;"),
            )

            val pbrProjBody = fs.substring(pbrProjIdx, mainIdx)
            assertTrue(
                "$label evalSpotProjectorsPbr must hoist uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001 before loop",
                pbrProjBody.indexOf("bool hasSss = uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001;") in
                    1 until pbrProjBody.indexOf("for (int i = 0;"),
            )
            assertTrue(
                "$label evalSpotProjectorsPbr must invoke evalSkinSubsurface scaled by (1.0 - metallic) and projVis",
                pbrProjBody.contains("evalSkinSubsurface(") &&
                    pbrProjBody.contains("projRadiance,") &&
                    pbrProjBody.contains(") * ((1.0 - metallic) * projVis);"),
            )

            val pbrBranchIdx = fs.indexOf("if (uPbrParams.z > 0.5)")
            val nonPbrBranchIdx = fs.indexOf("gFogInscatterAlpha = 1.0;", startIndex = pbrBranchIdx)
            assertTrue("$label must have PBR branch", pbrBranchIdx > 0)
            assertTrue("$label must have non-PBR branch", nonPbrBranchIdx > pbrBranchIdx)

            val pbrBranch = fs.substring(pbrBranchIdx, nonPbrBranchIdx)
            val nonPbrBranch = fs.substring(nonPbrBranchIdx)
            assertTrue("$label PBR branch must invoke evalSkinSubsurface", pbrBranch.contains("evalSkinSubsurface("))
            assertTrue("$label non-PBR branch must invoke evalSkinSubsurface", nonPbrBranch.contains("evalSkinSubsurface("))

            val nonPbrLoopIdx = nonPbrBranch.indexOf("for (int i = 0;")
            val nonPbrShadedIdx = nonPbrBranch.indexOf("vec3 shaded = base.rgb * accum + evalSpotProjectorsDiffuse(vWorldPos, n, base.rgb, viewDir);")
            assertTrue("$label non-PBR branch must have point-light loop", nonPbrLoopIdx > 0)
            assertTrue("$label non-PBR branch must pass viewDir to evalSpotProjectorsDiffuse", nonPbrShadedIdx > nonPbrLoopIdx)
            assertTrue(
                "$label non-PBR point-light subsurface must hoist uSubsurfaceParams.x > 0.001 before loop",
                nonPbrBranch.indexOf("uSubsurfaceParams.x > 0.001") in 1 until nonPbrLoopIdx,
            )
            val nonPbrPointLoop = nonPbrBranch.substring(nonPbrLoopIdx, nonPbrShadedIdx)
            assertTrue(
                "$label non-PBR point-light loop must invoke evalSkinSubsurface with point-light radiance and base.rgb",
                nonPbrPointLoop.contains("pointLightSss += evalSkinSubsurface(") &&
                    nonPbrPointLoop.contains("uLightColorInt[i].rgb * att,") &&
                    nonPbrPointLoop.contains("base.rgb,"),
            )
            val nonPbrPostShaded = nonPbrBranch.substring(nonPbrShadedIdx)
            assertTrue(
                "$label non-PBR branch must add accumulated pointLightSss to shaded",
                nonPbrPostShaded.contains(") + pointLightSss;"),
            )

            // Zero extra samplers: no subsurface sampler uniform may be declared.
            assertFalse("$label must not declare subsurface sampler", fs.contains("uSubsurfaceMap"))
            assertFalse("$label must not declare thickness sampler", fs.contains("uThicknessMap"))
        }
    }

    @Test
    fun `CONSTRAINED ES 3_0, ES 2_0, and terrain shaders omit subsurface uniforms and helper`() {
        val strippedPairs = listOf(
            "PRIM_LIT_LOW" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
            "PRIM_LIT_INSTANCED_LOW" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT, profile = GlesShaderProfile.CONSTRAINED)!!,
            "RIGGED_MESH_LOW" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
            "PRIM_LIT_ES2" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = false, profile = GlesShaderProfile.STANDARD),
            "RIGGED_MESH_ES2" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = false, profile = GlesShaderProfile.STANDARD),
            "TERRAIN_ES3" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = true, profile = GlesShaderProfile.STANDARD),
            "TERRAIN_ES3_LOW" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
            "TERRAIN_ES2" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = false, profile = GlesShaderProfile.STANDARD),
        )

        for ((label, pair) in strippedPairs) {
            val fs = pair.fragmentSource
            assertFalse("$label must omit uSubsurfaceParams", fs.contains("uSubsurfaceParams"))
            assertFalse("$label must omit uSubsurfaceColor", fs.contains("uSubsurfaceColor"))
            assertFalse("$label must omit evalSkinSubsurface", fs.contains("evalSkinSubsurface"))
        }
    }

    @Test
    fun `GlesProgram caches subsurface uniform locations and resets them on destroy`() {
        val prog = GlesProgram(
            id = GlesShaderProgramId.RIGGED_MESH,
            handle = 0,
            glslVersionLabel = "gles30",
            maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES3,
        )
        assertEquals(-1, prog.uSubsurfaceParamsLoc)
        assertEquals(-1, prog.uSubsurfaceColorLoc)

        prog.resolveDrawLocations(
            uniformLookup = { name ->
                when (name) {
                    "uSubsurfaceParams" -> 31
                    "uSubsurfaceColor" -> 32
                    else -> -1
                }
            },
            attribLookup = { -1 },
        )
        assertEquals(31, prog.uSubsurfaceParamsLoc)
        assertEquals(32, prog.uSubsurfaceColorLoc)

        prog.destroy()
        assertEquals(-1, prog.uSubsurfaceParamsLoc)
        assertEquals(-1, prog.uSubsurfaceColorLoc)
    }

    @Test
    fun `classic and non-PBR BoM skin face eligibility matches Filament rules`() {
        assertTrue(isClassicAvatarSkinFace(AvatarBodyMesh.FACE_HEAD))
        assertTrue(isClassicAvatarSkinFace(AvatarBodyMesh.FACE_UPPER))
        assertTrue(isClassicAvatarSkinFace(AvatarBodyMesh.FACE_LOWER))
        assertFalse(isClassicAvatarSkinFace(AvatarBodyMesh.FACE_EYES))
        assertFalse(isClassicAvatarSkinFace(-1))

        val skinSlots = listOf(
            AvatarTextureSlots.HEAD_BAKED,
            AvatarTextureSlots.UPPER_BAKED,
            AvatarTextureSlots.LOWER_BAKED,
            AvatarTextureSlots.LEFTARM_BAKED,
            AvatarTextureSlots.LEFTLEG_BAKED,
        )
        for (slot in skinSlots) {
            assertTrue(
                "BoM slot $slot should qualify for skin subsurface",
                isNonPbrBomSkinFace(
                    isBom = true,
                    bomSlot = slot,
                    pbr = null,
                    hud = false,
                    fullbright = false,
                ),
            )
        }

        // Non-skin bake slots, non-BoM, HUD, fullbright, and explicit PBR are excluded.
        assertFalse(isNonPbrBomSkinFace(isBom = true, bomSlot = AvatarTextureSlots.EYES_BAKED, pbr = null))
        assertFalse(isNonPbrBomSkinFace(isBom = true, bomSlot = AvatarTextureSlots.HAIR_BAKED, pbr = null))
        assertFalse(isNonPbrBomSkinFace(isBom = true, bomSlot = AvatarTextureSlots.SKIRT_BAKED, pbr = null))
        assertFalse(isNonPbrBomSkinFace(isBom = true, bomSlot = null, pbr = null))
        assertFalse(isNonPbrBomSkinFace(isBom = false, bomSlot = AvatarTextureSlots.UPPER_BAKED, pbr = null))
        assertFalse(isNonPbrBomSkinFace(isBom = true, bomSlot = AvatarTextureSlots.UPPER_BAKED, pbr = null, hud = true))
        assertFalse(isNonPbrBomSkinFace(isBom = true, bomSlot = AvatarTextureSlots.UPPER_BAKED, pbr = null, fullbright = true))
        assertFalse(isNonPbrBomSkinFace(isBom = true, bomSlot = AvatarTextureSlots.UPPER_BAKED, pbr = samplePbr()))
    }

    @Test
    fun `isGlesAvatarSkinSubsurfaceAllowed gates off constrained battery saver conserve and thermal throttling`() {
        assertFalse(isGlesAvatarSkinSubsurfaceAllowed(deviceTier = DeviceTier.CONSTRAINED))
        assertTrue(isGlesAvatarSkinSubsurfaceAllowed(deviceTier = DeviceTier.STANDARD))
        assertTrue(isGlesAvatarSkinSubsurfaceAllowed(deviceTier = DeviceTier.HIGH_END))

        assertFalse(isGlesAvatarSkinSubsurfaceAllowed(deviceTier = DeviceTier.HIGH_END, batterySaverEnabled = true))
        assertFalse(isGlesAvatarSkinSubsurfaceAllowed(deviceTier = DeviceTier.HIGH_END, budgetTier = BudgetTier.CONSERVE))
        assertFalse(isGlesAvatarSkinSubsurfaceAllowed(deviceTier = DeviceTier.HIGH_END, thermalThrottling = true))
        assertTrue(isGlesAvatarSkinSubsurfaceAllowed(deviceTier = DeviceTier.STANDARD, budgetTier = BudgetTier.BALANCED))
    }

    @Test
    fun `uploadGlesAvatarSkinSubsurfaceUniforms uploads defaults when active clamps to zero when gated and skips negative locs`() {
        val state = GlesDrawShadowState()
        val paramsUploads = mutableListOf<Pair<Float, Float>>()
        val colorUploads = mutableListOf<Triple<Float, Float, Float>>()

        // Negative locations (ES 2.0 or gles30_low) skip all GL writes.
        uploadGlesAvatarSkinSubsurfaceUniforms(
            drawShadowState = state,
            subsurfaceParamsLoc = -1,
            subsurfaceColorLoc = -1,
            avatarSkinSubsurface = true,
            isTransparent = false,
            allowAvatarSkinSubsurface = true,
            uploadSubsurfaceParams = { _, t, p -> paramsUploads += t to p },
            uploadSubsurfaceColor = { _, r, g, b -> colorUploads += Triple(r, g, b) },
        )
        assertTrue(paramsUploads.isEmpty())
        assertTrue(colorUploads.isEmpty())

        // Active opaque/masked skin face uploads Filament default skin constants once; repeat is deduplicated.
        repeat(2) {
            uploadGlesAvatarSkinSubsurfaceUniforms(
                drawShadowState = state,
                subsurfaceParamsLoc = 40,
                subsurfaceColorLoc = 41,
                avatarSkinSubsurface = true,
                isTransparent = false,
                allowAvatarSkinSubsurface = true,
                uploadSubsurfaceParams = { _, t, p -> paramsUploads += t to p },
                uploadSubsurfaceColor = { _, r, g, b -> colorUploads += Triple(r, g, b) },
            )
        }
        assertEquals(1, paramsUploads.size)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_THICKNESS, paramsUploads[0].first, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_POWER, paramsUploads[0].second, 1e-6f)
        assertEquals(1, colorUploads.size)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_R, colorUploads[0].first, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_G, colorUploads[0].second, 1e-6f)
        assertEquals(Materials.DEFAULT_SKIN_SUBSURFACE_COLOR_B, colorUploads[0].third, 1e-6f)

        // Transparent face clamps to zero even if avatarSkinSubsurface is set.
        uploadGlesAvatarSkinSubsurfaceUniforms(
            drawShadowState = state,
            subsurfaceParamsLoc = 40,
            subsurfaceColorLoc = 41,
            avatarSkinSubsurface = true,
            isTransparent = true,
            allowAvatarSkinSubsurface = true,
            uploadSubsurfaceParams = { _, t, p -> paramsUploads += t to p },
            uploadSubsurfaceColor = { _, r, g, b -> colorUploads += Triple(r, g, b) },
        )
        assertEquals(2, paramsUploads.size)
        assertEquals(0f to 0f, paramsUploads[1])
        assertEquals(2, colorUploads.size)
        assertEquals(Triple(0f, 0f, 0f), colorUploads[1])

        // Disallowed tier/policy also clamps to zero (deduplicated against the already-zeroed shadow state).
        uploadGlesAvatarSkinSubsurfaceUniforms(
            drawShadowState = state,
            subsurfaceParamsLoc = 40,
            subsurfaceColorLoc = 41,
            avatarSkinSubsurface = true,
            isTransparent = false,
            allowAvatarSkinSubsurface = false,
            uploadSubsurfaceParams = { _, t, p -> paramsUploads += t to p },
            uploadSubsurfaceColor = { _, r, g, b -> colorUploads += Triple(r, g, b) },
        )
        assertEquals(2, paramsUploads.size)
        assertEquals(2, colorUploads.size)
    }

    @Test
    fun `colorBatchKey separates avatarSkinSubsurface faces while merging identical ones`() {
        val skin1 = drawItem(localId = 1L, avatarSkinSubsurface = true)
        val skin2 = drawItem(localId = 2L, avatarSkinSubsurface = true)
        val nonSkin1 = drawItem(localId = 3L, avatarSkinSubsurface = false)
        val nonSkin2 = drawItem(localId = 4L, avatarSkinSubsurface = false)

        val buckets = GlesDrawListPlanner.planDrawLists(listOf(skin1, skin2, nonSkin1, nonSkin2))
        assertEquals(2, buckets.opaqueBatches.size)
        val batchLocalIds = buckets.opaqueBatches.map { batch -> batch.items.map { it.localId }.toSet() }.toSet()
        assertEquals(setOf(setOf(1L, 2L), setOf(3L, 4L)), batchLocalIds)
    }

    @Test
    fun `shadowState deduplicates subsurface uniforms and resets cleanly`() {
        val state = GlesDrawShadowState()

        assertFalse(state.shouldUploadSubsurfaceParams(-1, 0.35f, 12.234f))
        assertFalse(state.shouldUploadSubsurfaceColor(-1, 0.85f, 0.28f, 0.18f))

        assertTrue(state.shouldUploadSubsurfaceParams(20, 0.35f, 12.234f))
        assertFalse(state.shouldUploadSubsurfaceParams(20, 0.35f, 12.234f))
        assertTrue(state.shouldUploadSubsurfaceParams(20, 0f, 0f))

        assertTrue(state.shouldUploadSubsurfaceColor(21, 0.85f, 0.28f, 0.18f))
        assertFalse(state.shouldUploadSubsurfaceColor(21, 0.85f, 0.28f, 0.18f))
        assertTrue(state.shouldUploadSubsurfaceColor(21, 0f, 0f, 0f))

        state.reset()
        assertTrue(state.shouldUploadSubsurfaceParams(20, 0f, 0f))
        assertTrue(state.shouldUploadSubsurfaceColor(21, 0f, 0f, 0f))
    }
}
