package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.world.gles.GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_BALANCED_HALF_EXTENT
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_CONSTRAINED_BALANCED_HALF_EXTENT
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_CONSTRAINED_HALF_EXTENT
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_FAR
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_HALF_EXTENT
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_LIGHT_DIST
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_MAX_CASTERS_BALANCED
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED_BALANCED
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_MAX_CASTERS_FULL
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_NEAR
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesSunShadowCasterPolicy
import app.linkpoint.viewer.world.gles.buildGlesSunShadowLightView
import app.linkpoint.viewer.world.gles.collectGlesSunShadowCasters
import app.linkpoint.viewer.world.gles.isDrawItemEligibleGlesSunShadowCaster
import app.linkpoint.viewer.world.gles.isDrawItemInGlesSunShadowVolume
import app.linkpoint.viewer.world.gles.isSphereInGlesSunShadowVolume
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowCasterPolicy
import app.linkpoint.viewer.world.gles.shouldRedrawGlesSunShadowMap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin JVM unit tests for OpenGL ES alpha-masked sun shadow shaders,
 * shadow program selection, opaque draw-list masked grouping, and cached uniform resolution.
 */
class GlesAlphaMaskedShadowTest {
    private fun drawItem(
        mesh: String,
        alphaCutoff: Float = 0f,
        isTransparent: Boolean = false,
        isRigged: Boolean = false,
        boneMatrices: FloatArray? = null,
        boneCount: Int = 0,
        skeletonGroupKey: Long = 0L,
        distSq: Float = 10f,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = 1L,
        mesh = mesh,
        modelMatrix = FloatArray(16),
        textureGlId = 7,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = 1f,
        alphaCutoff = alphaCutoff,
        isTransparent = isTransparent,
        isRigged = isRigged,
        boneMatrices = boneMatrices,
        boneCount = boneCount,
        skeletonGroupKey = skeletonGroupKey,
        distSq = distSq,
    )

    @Test
    fun maskedShadowProgramsAreRegisteredAndDeferred() {
        assertEquals(19, GlesShaderProgramId.entries.size)
        assertEquals("gles_shadow_depth_masked", GlesShaderProgramId.SHADOW_DEPTH_MASKED.programName)
        assertEquals("gles_shadow_rigged_masked", GlesShaderProgramId.SHADOW_RIGGED_MASKED.programName)
        assertTrue(GlesShaderProgramId.SHADOW_DEPTH_MASKED in GlesShaderLibrary.DEFERRED_PROGRAMS)
        assertTrue(GlesShaderProgramId.SHADOW_RIGGED_MASKED in GlesShaderLibrary.DEFERRED_PROGRAMS)
        assertFalse(GlesShaderProgramId.SHADOW_DEPTH_MASKED in GlesShaderLibrary.CORE_PROGRAMS)
        assertFalse(GlesShaderProgramId.SHADOW_RIGGED_MASKED in GlesShaderLibrary.CORE_PROGRAMS)
        assertEquals(GlesShaderCatalog.ATTR_UV, GlesShaderCatalog.canonicalAttribLocation("aUv"))
    }

    @Test
    fun unmaskedShadowShadersRemainDepthOnlyWithoutTextureOrDiscard() {
        for (id in listOf(GlesShaderProgramId.SHADOW_DEPTH, GlesShaderProgramId.SHADOW_RIGGED)) {
            for (useEs3 in listOf(true, false)) {
                val pair = GlesShaderCatalog.shaderPair(id, useEs3 = useEs3)
                val combined = pair.vertexSource + "\n" + pair.fragmentSource
                val label = "${id.name} (${pair.glslVersionLabel})"
                assertFalse("$label must not declare aUv", "aUv" in combined)
                assertFalse("$label must not declare uTex", "uTex" in combined)
                assertFalse("$label must not declare uAlphaCutoff", "uAlphaCutoff" in combined)
                assertFalse("$label must not execute discard", "discard" in combined)
            }
        }
    }

    @Test
    fun maskedShadowShadersDeclareUvSamplingKhrTransformFlipYAndDiscard() {
        for (id in listOf(GlesShaderProgramId.SHADOW_DEPTH_MASKED, GlesShaderProgramId.SHADOW_RIGGED_MASKED)) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)

            for ((label, pair) in listOf(
                "${id.name} ES3" to es3,
                "${id.name} ES2" to es2,
            )) {
                assertTrue("$label VS must declare aUv", "aUv" in pair.vertexSource)
                assertTrue("$label VS must declare uUvTransform", "uUvTransform" in pair.vertexSource)
                assertTrue("$label VS must declare uUvRot", "uUvRot" in pair.vertexSource)
                assertTrue("$label VS must pass vUv", "vUv" in pair.vertexSource)
                assertTrue("$label FS must sample uTex", "uTex" in pair.fragmentSource)
                assertTrue("$label FS must apply uTexFlipY", "uTexFlipY" in pair.fragmentSource)
                assertTrue("$label FS must multiply by uColor.a", "uColor.a" in pair.fragmentSource)
                assertTrue("$label FS must test uAlphaCutoff", "uAlphaCutoff" in pair.fragmentSource)
                assertTrue("$label FS must execute discard", "discard" in pair.fragmentSource)
                assertTrue("$label FS must declare uKhrBaseXform", "uKhrBaseXform" in pair.fragmentSource)
                assertTrue("$label FS must declare uKhrBaseRot", "uKhrBaseRot" in pair.fragmentSource)
                assertTrue("$label FS must apply khrUv", "khrUv(" in pair.fragmentSource)
                val khrCallIdx = pair.fragmentSource.indexOf("vec2 baseUv = khrUv(vUv, uKhrBaseXform, uKhrBaseRot);")
                val flipYIdx = pair.fragmentSource.indexOf("mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY)")
                assertTrue("$label FS must compute baseUv via khrUv", khrCallIdx >= 0)
                assertTrue("$label FS must apply uTexFlipY after khrUv", flipYIdx > khrCallIdx)
            }
        }

        // Rigged masked shadow shader preserves ES3/ES2 bone budgets and stays within ES3 UBO & ES2 default-block limits.
        val es3RiggedVs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SHADOW_RIGGED_MASKED, useEs3 = true).vertexSource
        val es2RiggedVs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SHADOW_RIGGED_MASKED, useEs3 = false).vertexSource
        assertTrue("BoneUniforms" in es3RiggedVs)
        assertTrue("uBones[${GlesShaderCatalog.MAX_GPU_BONES_ES3}]" in es3RiggedVs)
        assertTrue("aJoints.x + 0.5" in es3RiggedVs)
        assertTrue("uLightViewProj * (uModel * vec4(skinnedPos, 1.0))" in es3RiggedVs)
        assertTrue("uBones[${GlesShaderCatalog.MAX_GPU_BONES_ES2}]" in es2RiggedVs)

        val es3BoneUboBytes = GlesShaderCatalog.MAX_GPU_BONES_ES3 * 64
        assertTrue(
            "ES 3.0 std140 BoneUniforms ($es3BoneUboBytes B) must fit within mandatory 16,384-byte GL_MAX_UNIFORM_BLOCK_SIZE",
            es3BoneUboBytes <= 16_384,
        )
        val es2VertexUniformVectors = GlesShaderCatalog.MAX_GPU_BONES_ES2 * 4 + 10
        assertTrue(
            "ES 2.0 default-block vertex uniforms ($es2VertexUniformVectors vec4s) must fit within 128-vector minimum",
            es2VertexUniformVectors <= 128,
        )
    }

    @Test
    fun es2LitAndRiggedFragmentShadersDeclareAndApplyKhrBaseUvTransformBeforeFlipY() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)
            val fs = es2.fragmentSource
            val label = "${id.name} ES2 FS"
            assertTrue("$label must declare #version 100", fs.startsWith("#version 100"))
            assertTrue("$label must use ES 2.0 varying vUv", "varying vec2 vUv;" in fs)
            assertTrue("$label must sample via texture2D", "texture2D(uTex, sampleUv)" in fs)
            assertTrue("$label must declare uKhrBaseXform", "uniform vec4 uKhrBaseXform;" in fs)
            assertTrue("$label must declare uKhrBaseRot", "uniform vec2 uKhrBaseRot;" in fs)
            assertTrue("$label must define khrUv helper", "vec2 khrUv(vec2 uv, vec4 xform, vec2 rot)" in fs)
            val khrCallIdx = fs.indexOf("vec2 baseUv = khrUv(vUv, uKhrBaseXform, uKhrBaseRot);")
            val flipYIdx = fs.indexOf("vec2 sampleUv = vec2(baseUv.x, mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY));")
            assertTrue("$label must compute baseUv via khrUv", khrCallIdx >= 0)
            assertTrue("$label must apply uTexFlipY after khrUv", flipYIdx > khrCallIdx)
        }
    }

    @Test
    fun glesProgramCachesAllMaskedShadowUniformAndAttributeLocations() {
        val uniformIds =
            mapOf(
                "uModel" to 1,
                "uColor" to 2,
                "uUvTransform" to 3,
                "uUvRot" to 4,
                "uTexFlipY" to 5,
                "uAlphaCutoff" to 6,
                "uKhrBaseXform" to 7,
                "uKhrBaseRot" to 8,
                "uBones" to 9,
            )
        val attribIds =
            mapOf(
                "aPosition" to GlesShaderCatalog.ATTR_POSITION,
                "aUv" to GlesShaderCatalog.ATTR_UV,
                "aJoints" to GlesShaderCatalog.ATTR_JOINTS,
                "aWeights" to GlesShaderCatalog.ATTR_WEIGHTS,
            )
        val program =
            GlesProgram(
                id = GlesShaderProgramId.SHADOW_RIGGED_MASKED,
                handle = 42,
                glslVersionLabel = "gles30",
                maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES3,
            )
        program.resolveDrawLocations(
            uniformLookup = { uniformIds[it] ?: -1 },
            attribLookup = { attribIds[it] ?: -1 },
        )

        assertEquals(1, program.uModelLoc)
        assertEquals(2, program.uColorLoc)
        assertEquals(3, program.uUvTransformLoc)
        assertEquals(4, program.uUvRotLoc)
        assertEquals(5, program.uTexFlipYLoc)
        assertEquals(6, program.uAlphaCutoffLoc)
        assertEquals(7, program.uKhrBaseXformLoc)
        assertEquals(8, program.uKhrBaseRotLoc)
        assertEquals(9, program.uBonesLoc)
        assertEquals(GlesShaderCatalog.ATTR_UV, program.aUvLoc)
    }

    @Test
    fun resolveShadowProgramIdHandlesAllCasterTypesAndEdgeCases() {
        val bones = FloatArray(16)
        assertEquals(
            GlesShaderProgramId.SHADOW_DEPTH,
            GlesDrawListPlanner.resolveShadowProgramId(drawItem("opaque", alphaCutoff = 0f)),
        )
        assertEquals(
            GlesShaderProgramId.SHADOW_DEPTH,
            GlesDrawListPlanner.resolveShadowProgramId(drawItem("nan_cutoff", alphaCutoff = Float.NaN)),
        )
        assertEquals(
            GlesShaderProgramId.SHADOW_DEPTH_MASKED,
            GlesDrawListPlanner.resolveShadowProgramId(drawItem("foliage", alphaCutoff = 0.5f)),
        )
        assertEquals(
            GlesShaderProgramId.SHADOW_RIGGED,
            GlesDrawListPlanner.resolveShadowProgramId(
                drawItem("avatar_solid", isRigged = true, boneMatrices = bones, boneCount = 1),
            ),
        )
        assertEquals(
            GlesShaderProgramId.SHADOW_RIGGED_MASKED,
            GlesDrawListPlanner.resolveShadowProgramId(
                drawItem("avatar_hair", alphaCutoff = 0.5f, isRigged = true, boneMatrices = bones, boneCount = 1),
            ),
        )
        // Zero bones falls back to static masked path rather than trying to skin without matrices.
        assertEquals(
            GlesShaderProgramId.SHADOW_DEPTH_MASKED,
            GlesDrawListPlanner.resolveShadowProgramId(
                drawItem("zero_bones", alphaCutoff = 0.5f, isRigged = true, boneMatrices = bones, boneCount = 0),
            ),
        )
    }

    @Test
    fun planDrawListsGroupsMaskedItemsAfterSolidWithinOpaqueBucketAndExcludesTransparent() {
        val bones = FloatArray(16)
        val items =
            listOf(
                drawItem("static_masked_near", alphaCutoff = 0.5f, distSq = 2f),
                drawItem("static_solid_far", alphaCutoff = 0f, distSq = 50f),
                drawItem("static_solid_near", alphaCutoff = 0f, distSq = 5f),
                drawItem("static_masked_far", alphaCutoff = 0.3f, distSq = 20f),
                drawItem("rigged_masked", alphaCutoff = 0.5f, isRigged = true, boneMatrices = bones, boneCount = 1, skeletonGroupKey = 10L, distSq = 3f),
                drawItem("rigged_solid", alphaCutoff = 0f, isRigged = true, boneMatrices = bones, boneCount = 1, skeletonGroupKey = 10L, distSq = 15f),
                drawItem("blended_glass", alphaCutoff = 0f, isTransparent = true, distSq = 12f),
            )

        val buckets = GlesDrawListPlanner.planDrawLists(items)
        assertEquals(
            listOf(
                "static_solid_near",
                "static_solid_far",
                "static_masked_near",
                "static_masked_far",
                "rigged_solid",
                "rigged_masked",
            ),
            buckets.opaque.map { it.mesh },
        )
        assertEquals(listOf("blended_glass"), buckets.transparent.map { it.mesh })
    }

    @Test
    fun sunShadowUniformAndBoneDeduplicationResetsAcrossProgramSwitches() {
        val state = GlesDrawShadowState()
        state.beginPass()

        val bonesA = FloatArray(32) { it.toFloat() }
        val bonesB = FloatArray(32) { (it + 1).toFloat() }

        // First rigged face in SHADOW_RIGGED uploads non-UBO bones; second face sharing the same skeleton skips.
        assertTrue(state.shouldUploadBones(loc = 9, boneMatrices = bonesA, count = 2))
        assertFalse(state.shouldUploadBones(loc = 9, boneMatrices = bonesA, count = 2))
        // Different bone count or different skeleton reference triggers upload.
        assertTrue(state.shouldUploadBones(loc = 9, boneMatrices = bonesA, count = 1))
        assertTrue(state.shouldUploadBones(loc = 9, boneMatrices = bonesB, count = 1))

        // Switching to SHADOW_RIGGED_MASKED resets per-program shadow state so the same bones must re-upload.
        state.reset()
        assertTrue(state.shouldUploadBones(loc = 9, boneMatrices = bonesB, count = 1))
        assertFalse(state.shouldUploadBones(loc = 9, boneMatrices = bonesB, count = 1))

        // First alpha-masked item uploads all 7 masked uniforms.
        val khr = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 2f, scaleV = 2f, rotation = 0.5f)
        assertTrue(state.shouldUploadUvTransform(loc = 3, repeatU = 1f, repeatV = 1f, offsetU = 0f, offsetV = 0f))
        assertTrue(state.shouldUploadUvRot(loc = 4, cosRot = 1f, sinRot = 0f))
        assertTrue(
            state.shouldUploadKhrXform(
                GlesDrawShadowState.KHR_SLOT_BASE,
                loc = 7,
                offsetU = khr.offsetU,
                offsetV = khr.offsetV,
                scaleU = khr.scaleU,
                scaleV = khr.scaleV,
            ),
        )
        assertTrue(state.shouldUploadKhrRot(GlesDrawShadowState.KHR_SLOT_BASE, loc = 8, rotation = khr.rotation))
        assertTrue(state.shouldUploadTexFlipY(loc = 5, flipY = true))
        assertTrue(state.shouldUploadColor(loc = 2, r = 1f, g = 1f, b = 1f, a = 1f))
        assertTrue(state.shouldUploadAlphaCutoff(loc = 6, alphaCutoff = 0.5f))

        // Consecutive masked item with identical state skips all 7 uploads.
        assertFalse(state.shouldUploadUvTransform(loc = 3, repeatU = 1f, repeatV = 1f, offsetU = 0f, offsetV = 0f))
        assertFalse(state.shouldUploadUvRot(loc = 4, cosRot = 1f, sinRot = 0f))
        assertFalse(
            state.shouldUploadKhrXform(
                GlesDrawShadowState.KHR_SLOT_BASE,
                loc = 7,
                offsetU = khr.offsetU,
                offsetV = khr.offsetV,
                scaleU = khr.scaleU,
                scaleV = khr.scaleV,
            ),
        )
        assertFalse(state.shouldUploadKhrRot(GlesDrawShadowState.KHR_SLOT_BASE, loc = 8, rotation = khr.rotation))
        assertFalse(state.shouldUploadTexFlipY(loc = 5, flipY = true))
        assertFalse(state.shouldUploadColor(loc = 2, r = 1f, g = 1f, b = 1f, a = 1f))
        assertFalse(state.shouldUploadAlphaCutoff(loc = 6, alphaCutoff = 0.5f))

        // Animated UV update invalidates previous static UV, so a subsequent static item re-uploads.
        assertTrue(state.shouldUploadUvTransform(loc = 3, repeatU = 1f, repeatV = 1f, offsetU = 0.25f, offsetV = 0f))
        assertTrue(state.shouldUploadUvTransform(loc = 3, repeatU = 1f, repeatV = 1f, offsetU = 0f, offsetV = 0f))

        // Switching to SHADOW_DEPTH_MASKED resets all masked uniforms so the new program gets fresh uploads.
        state.reset()
        assertTrue(state.shouldUploadUvTransform(loc = 3, repeatU = 1f, repeatV = 1f, offsetU = 0f, offsetV = 0f))
        assertTrue(state.shouldUploadUvRot(loc = 4, cosRot = 1f, sinRot = 0f))
        assertTrue(
            state.shouldUploadKhrXform(
                GlesDrawShadowState.KHR_SLOT_BASE,
                loc = 7,
                offsetU = khr.offsetU,
                offsetV = khr.offsetV,
                scaleU = khr.scaleU,
                scaleV = khr.scaleV,
            ),
        )
        assertTrue(state.shouldUploadKhrRot(GlesDrawShadowState.KHR_SLOT_BASE, loc = 8, rotation = khr.rotation))
        assertTrue(state.shouldUploadTexFlipY(loc = 5, flipY = true))
        assertTrue(state.shouldUploadColor(loc = 2, r = 1f, g = 1f, b = 1f, a = 1f))
        assertTrue(state.shouldUploadAlphaCutoff(loc = 6, alphaCutoff = 0.5f))
    }

    @Test
    fun sunShadowVolumeCullsOutsideSpheresPreservesStraddlingAndPadsRiggedCasters() {
        val lightView = FloatArray(16)
        // Overhead sun (dir = 0, 0, 1) centered at (128, 128, 25) with 1024px shadow map.
        buildGlesSunShadowLightView(
            focusX = 128f,
            focusY = 128f,
            focusZ = 25f,
            dirX = 0f,
            dirY = 0f,
            dirZ = 1f,
            shadowSize = 1024,
            outLightView = lightView,
        )

        fun itemAt(
            x: Float,
            y: Float,
            z: Float,
            radius: Float,
            isRigged: Boolean = false,
            modelMatrix: FloatArray =
                FloatArray(16).apply {
                    this[0] = 1f
                    this[5] = 1f
                    this[10] = 1f
                    this[15] = 1f
                    this[12] = x
                    this[13] = y
                    this[14] = z
                },
        ): GlesDrawItem<String> = GlesDrawItem(
            localId = 1L,
            mesh = "box",
            modelMatrix = modelMatrix,
            textureGlId = 7,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            isRigged = isRigged,
            worldBoundingRadius = radius,
        )

        // Centered caster inside the 96 m box is included.
        assertTrue(isDrawItemInGlesSunShadowVolume(itemAt(128f, 128f, 25f, 1.0f), lightView))

        // Distant casters outside X, Y, near, and far planes are culled.
        assertFalse(isDrawItemInGlesSunShadowVolume(itemAt(128f + GLES_SUN_SHADOW_HALF_EXTENT + 5f, 128f, 25f, 1.0f), lightView))
        assertFalse(isDrawItemInGlesSunShadowVolume(itemAt(128f - GLES_SUN_SHADOW_HALF_EXTENT - 5f, 128f, 25f, 1.0f), lightView))
        assertFalse(isDrawItemInGlesSunShadowVolume(itemAt(128f, 128f + GLES_SUN_SHADOW_HALF_EXTENT + 5f, 25f, 1.0f), lightView))
        assertFalse(isDrawItemInGlesSunShadowVolume(itemAt(128f, 128f, 25f + GLES_SUN_SHADOW_LIGHT_DIST + 2f, 1.0f), lightView))
        assertFalse(
            isDrawItemInGlesSunShadowVolume(
                itemAt(128f, 128f, 25f + GLES_SUN_SHADOW_LIGHT_DIST - GLES_SUN_SHADOW_FAR - 5f, 1.0f),
                lightView,
            ),
        )

        // Caster straddling the X boundary remains included (no shadow clipping).
        assertTrue(isDrawItemInGlesSunShadowVolume(itemAt(128f + GLES_SUN_SHADOW_HALF_EXTENT + 1.5f, 128f, 25f, 2.0f), lightView))
        // Caster straddling the near plane (light eye at Z = 121, near = 2 -> Z = 119) remains included.
        assertTrue(
            isDrawItemInGlesSunShadowVolume(
                itemAt(128f, 128f, 25f + GLES_SUN_SHADOW_LIGHT_DIST - GLES_SUN_SHADOW_NEAR + 0.5f, 1.0f),
                lightView,
            ),
        )

        // Rigged caster just outside static radius receives conservative padding so limbs/attachments are not clipped.
        val edgeX = 128f + GLES_SUN_SHADOW_HALF_EXTENT + 1.0f + GLES_RIGGED_SHADOW_RADIUS_PADDING_METERS * 0.5f
        assertFalse(isDrawItemInGlesSunShadowVolume(itemAt(edgeX, 128f, 25f, 1.0f, isRigged = false), lightView))
        assertTrue(isDrawItemInGlesSunShadowVolume(itemAt(edgeX, 128f, 25f, 1.0f, isRigged = true), lightView))
        // Distant rigged caster well outside the padded radius is still culled.
        assertFalse(
            isDrawItemInGlesSunShadowVolume(
                itemAt(128f + GLES_SUN_SHADOW_HALF_EXTENT + 10f, 128f, 25f, 1.0f, isRigged = true),
                lightView,
            ),
        )

        // In-place modelMatrix translation updates (retainedDrawCache fast path) immediately
        // include casters entering the 48 m shadow box and cull casters leaving it.
        val movingItem = itemAt(128f + GLES_SUN_SHADOW_HALF_EXTENT + 10f, 128f, 25f, 1.0f)
        assertFalse(isDrawItemInGlesSunShadowVolume(movingItem, lightView))
        movingItem.modelMatrix[12] = 128f + 5f
        movingItem.modelMatrix[13] = 128f - 3f
        movingItem.modelMatrix[14] = 26f
        assertTrue(isDrawItemInGlesSunShadowVolume(movingItem, lightView))
        movingItem.modelMatrix[12] = 128f - GLES_SUN_SHADOW_HALF_EXTENT - 10f
        assertFalse(isDrawItemInGlesSunShadowVolume(movingItem, lightView))

        // Short modelMatrix arrays conservatively remain included so shadows are never clipped.
        assertTrue(isDrawItemInGlesSunShadowVolume(itemAt(0f, 0f, 0f, 1.0f, modelMatrix = FloatArray(0)), lightView))
        assertTrue(isDrawItemInGlesSunShadowVolume(itemAt(0f, 0f, 0f, 1.0f, modelMatrix = FloatArray(12)), lightView))

        // Non-finite translation entries in modelMatrix conservatively remain included.
        assertTrue(isDrawItemInGlesSunShadowVolume(itemAt(Float.NaN, 128f, 25f, 1.0f), lightView))
        assertTrue(isDrawItemInGlesSunShadowVolume(itemAt(128f, Float.POSITIVE_INFINITY, 25f, 1.0f), lightView))

        // Unknown / default bounds conservatively remain included.
        assertTrue(isDrawItemInGlesSunShadowVolume(drawItem("unknown_bounds"), lightView))
        assertTrue(isSphereInGlesSunShadowVolume(lightView, Float.NaN, 0f, 0f, 1f))
        assertTrue(isSphereInGlesSunShadowVolume(lightView, 0f, 0f, 0f, -1f))
    }

    @Test
    fun resolveGlesSunShadowCasterPolicyScalesHalfExtentCutoffsAndCapByTierAndCascadeReduction() {
        val fullHigh = resolveGlesSunShadowCasterPolicy(DeviceTier.HIGH_END, sunCascadeReduction = 0)
        val fullStd = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0)
        assertEquals(GLES_SUN_SHADOW_HALF_EXTENT, fullHigh.halfExtent, 0.001f)
        assertEquals(GLES_SUN_SHADOW_MAX_CASTERS_FULL, fullHigh.maxCasters)
        assertEquals(fullHigh, fullStd)

        val balancedStd = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 1)
        assertEquals(GLES_SUN_SHADOW_BALANCED_HALF_EXTENT, balancedStd.halfExtent, 0.001f)
        assertEquals(GLES_SUN_SHADOW_MAX_CASTERS_BALANCED, balancedStd.maxCasters)
        assertTrue(balancedStd.halfExtent < fullStd.halfExtent)
        assertTrue(balancedStd.maxCasters < fullStd.maxCasters)

        val constrainedFull = resolveGlesSunShadowCasterPolicy(DeviceTier.CONSTRAINED, sunCascadeReduction = 0)
        assertEquals(GLES_SUN_SHADOW_CONSTRAINED_HALF_EXTENT, constrainedFull.halfExtent, 0.001f)
        assertEquals(GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED, constrainedFull.maxCasters)
        assertTrue(constrainedFull.halfExtent < balancedStd.halfExtent)
        assertTrue(constrainedFull.maxCasters < balancedStd.maxCasters)

        val constrainedBalanced = resolveGlesSunShadowCasterPolicy(DeviceTier.CONSTRAINED, sunCascadeReduction = 1)
        assertEquals(GLES_SUN_SHADOW_CONSTRAINED_BALANCED_HALF_EXTENT, constrainedBalanced.halfExtent, 0.001f)
        assertEquals(GLES_SUN_SHADOW_MAX_CASTERS_CONSTRAINED_BALANCED, constrainedBalanced.maxCasters)
        assertTrue(constrainedBalanced.halfExtent < constrainedFull.halfExtent)
        assertTrue(constrainedBalanced.maxCasters < constrainedFull.maxCasters)
    }

    @Test
    fun shouldRedrawGlesSunShadowMapInvalidatesCacheWhenHalfExtentChanges() {
        assertFalse(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = false,
                halfExtentChanged = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesSunShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                shadowSizeChanged = false,
                lightDirChanged = false,
                snappedOriginChanged = false,
                hasDynamicSceneMotion = false,
                halfExtentChanged = true,
            ),
        )
    }

    @Test
    fun glesSunShadowCasterFilterRejectsLowAlphaAndDistantTinyPropsWhilePreservingUnknownBoundsAndRigged() {
        val policy = resolveGlesSunShadowCasterPolicy(DeviceTier.CONSTRAINED, sunCascadeReduction = 0)
        val lightView = FloatArray(16)
        buildGlesSunShadowLightView(
            focusX = 128f,
            focusY = 128f,
            focusZ = 25f,
            dirX = 0f,
            dirY = 0f,
            dirZ = 1f,
            shadowSize = 1024,
            outLightView = lightView,
            halfExtent = policy.halfExtent,
        )

        fun worldItem(
            mesh: String,
            x: Float = 128f,
            y: Float = 128f,
            z: Float = 25f,
            radius: Float = 1.0f,
            distSq: Float = 100f,
            colorA: Float = 1f,
            isRigged: Boolean = false,
        ): GlesDrawItem<String> = GlesDrawItem(
            localId = 1L,
            mesh = mesh,
            modelMatrix = FloatArray(16).apply {
                this[0] = 1f
                this[5] = 1f
                this[10] = 1f
                this[15] = 1f
                this[12] = x
                this[13] = y
                this[14] = z
            },
            textureGlId = 7,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = colorA,
            isRigged = isRigged,
            distSq = distSq,
            worldBoundingRadius = radius,
        )

        // Low-alpha face below SHADOW_MIN_OPAQUE_ALPHA is rejected.
        assertFalse(isDrawItemEligibleGlesSunShadowCaster(worldItem("faint", colorA = 0.2f), lightView, policy))
        assertTrue(isDrawItemEligibleGlesSunShadowCaster(worldItem("solid", colorA = 0.5f), lightView, policy))

        // Distant tiny static prop is rejected, while nearby tiny prop is retained.
        assertFalse(
            isDrawItemEligibleGlesSunShadowCaster(
                worldItem("tiny_far", radius = 0.25f, distSq = 20f * 20f),
                lightView,
                policy,
            ),
        )
        assertTrue(
            isDrawItemEligibleGlesSunShadowCaster(
                worldItem("tiny_near", radius = 0.25f, distSq = 10f * 10f),
                lightView,
                policy,
            ),
        )

        // Unknown / non-finite worldBoundingRadius and rigged casters bypass tiny-object rejection.
        assertTrue(
            isDrawItemEligibleGlesSunShadowCaster(
                worldItem("unknown_radius", radius = Float.POSITIVE_INFINITY, distSq = 25f * 25f),
                lightView,
                policy,
            ),
        )
        assertTrue(
            isDrawItemEligibleGlesSunShadowCaster(
                worldItem("rigged_small", radius = 0.20f, distSq = 25f * 25f, isRigged = true),
                lightView,
                policy,
            ),
        )

        // Tightened CONSTRAINED halfExtent (32m) culls casters at 40m that FULL (48m) would include.
        val midDistanceItem = worldItem("mid_40m", x = 128f + 40f, radius = 1.0f, distSq = 40f * 40f)
        assertFalse(isDrawItemEligibleGlesSunShadowCaster(midDistanceItem, lightView, policy))
        val fullPolicy = resolveGlesSunShadowCasterPolicy(DeviceTier.STANDARD, sunCascadeReduction = 0)
        assertTrue(isDrawItemEligibleGlesSunShadowCaster(midDistanceItem, lightView, fullPolicy))
    }

    @Test
    fun collectGlesSunShadowCastersCapsNearestFirstEvenWhenInputIsShaderSorted() {
        val lightView = FloatArray(16)
        val policy = GlesSunShadowCasterPolicy(
            halfExtent = GLES_SUN_SHADOW_CONSTRAINED_HALF_EXTENT,
            tinyObjectRadiusMeters = 0.45f,
            tinyObjectMaxDistanceMeters = 16f,
            maxCasters = 3,
        )
        buildGlesSunShadowLightView(
            focusX = 128f,
            focusY = 128f,
            focusZ = 25f,
            dirX = 0f,
            dirY = 0f,
            dirZ = 1f,
            shadowSize = 1024,
            outLightView = lightView,
            halfExtent = policy.halfExtent,
        )

        fun centeredItem(mesh: String, distSq: Float, isRigged: Boolean = false): GlesDrawItem<String> = GlesDrawItem(
            localId = 1L,
            mesh = mesh,
            modelMatrix = FloatArray(16).apply {
                this[0] = 1f
                this[5] = 1f
                this[10] = 1f
                this[15] = 1f
                this[12] = 128f
                this[13] = 128f
                this[14] = 25f
            },
            textureGlId = 7,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            isRigged = isRigged,
            distSq = distSq,
            worldBoundingRadius = 1.5f,
        )

        // Mimic OPAQUE_COMPARATOR order: distant static items appear before nearby rigged avatars.
        val opaqueItems = listOf(
            centeredItem("static_far_1", distSq = 400f),
            centeredItem("static_far_2", distSq = 300f),
            centeredItem("static_mid", distSq = 100f),
            centeredItem("rigged_near_1", distSq = 16f, isRigged = true),
            centeredItem("rigged_near_2", distSq = 36f, isRigged = true),
        )
        val out = ArrayList<GlesDrawItem<String>>()
        val count = collectGlesSunShadowCasters(opaqueItems, lightView, policy, out)

        assertEquals(3, count)
        assertEquals(listOf("rigged_near_1", "rigged_near_2", "static_mid"), out.map { it.mesh })
    }
}
