package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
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
        assertEquals(15, GlesShaderProgramId.entries.size)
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

            for ((label, pair, isEs3) in listOf(
                Triple("${id.name} ES3", es3, true),
                Triple("${id.name} ES2", es2, false),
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

                if (isEs3) {
                    assertTrue("$label FS must declare uKhrBaseXform", "uKhrBaseXform" in pair.fragmentSource)
                    assertTrue("$label FS must declare uKhrBaseRot", "uKhrBaseRot" in pair.fragmentSource)
                    assertTrue("$label FS must apply khrUv", "khrUv(" in pair.fragmentSource)
                } else {
                    assertFalse("$label FS must not declare uKhrBaseXform", "uKhrBaseXform" in pair.fragmentSource)
                    assertFalse("$label FS must not declare uKhrBaseRot", "uKhrBaseRot" in pair.fragmentSource)
                }
            }
        }

        // Rigged masked shadow shader preserves ES3/ES2 bone budgets and stays within ES3 uniform limits.
        val es3RiggedVs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SHADOW_RIGGED_MASKED, useEs3 = true).vertexSource
        val es2RiggedVs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.SHADOW_RIGGED_MASKED, useEs3 = false).vertexSource
        assertTrue("BoneUniforms" in es3RiggedVs)
        assertTrue("uBones[${GlesShaderCatalog.MAX_GPU_BONES_ES3}]" in es3RiggedVs)
        assertTrue("aJoints.x + 0.5" in es3RiggedVs)
        assertTrue("uLightViewProj * (uModel * vec4(skinnedPos, 1.0))" in es3RiggedVs)
        assertTrue("uBones[${GlesShaderCatalog.MAX_GPU_BONES_ES2}]" in es2RiggedVs)

        val es3VertexUniformVectors = GlesShaderCatalog.MAX_GPU_BONES_ES3 * 4 + 10
        assertTrue(es3VertexUniformVectors <= 256)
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
}
