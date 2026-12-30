package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureAnimParams
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.DRAW_UV_COS_ROT
import app.linkpoint.viewer.world.gles.DRAW_UV_OFFSET_U
import app.linkpoint.viewer.world.gles.DRAW_UV_OFFSET_V
import app.linkpoint.viewer.world.gles.DRAW_UV_REPEAT_U
import app.linkpoint.viewer.world.gles.DRAW_UV_REPEAT_V
import app.linkpoint.viewer.world.gles.DRAW_UV_SCRATCH_SIZE
import app.linkpoint.viewer.world.gles.DRAW_UV_SIN_ROT
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawListPlanner
import app.linkpoint.viewer.world.gles.GlesHudDrawPlanner
import app.linkpoint.viewer.world.gles.GlesHudFaceCandidate
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.RetainedGlesDrawCache
import app.linkpoint.viewer.world.gles.computeGlesObjectSignature
import app.linkpoint.viewer.world.gles.evaluateDrawItemUv
import app.linkpoint.viewer.world.gles.resolveFaceTextureAnim
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-JVM behavioral tests for draw-time [TextureAnimParams] evaluation in the OpenGL ES
 * draw-list pipeline:
 * - [GlesDrawItem] carries `textureAnim` only for matching faces (`ALL_SIDES` or exact face index),
 * - [evaluateDrawItemUv] matches [TextureAnimParams.applyTo] across opaque, transparent,
 *   fullbright, PBR, and rigged draw items,
 * - [RetainedGlesDrawCache] keeps incrementing `reuseHits` with zero extra rebuilds for static
 *   scenes containing animated faces,
 * - [computeGlesObjectSignature] excludes `textureAnim` so toggling animation never rebuilds VBOs.
 */
class GlesTextureAnimDrawBucketTest {
    private val identity = FloatArray(16)
    private val dummyBones = FloatArray(16)

    private fun makeItem(
        localId: Long,
        faceIndex: Int,
        anim: TextureAnimParams?,
        repeatU: Float = 2f,
        repeatV: Float = 1.5f,
        offsetU: Float = 0.1f,
        offsetV: Float = -0.2f,
        baseRotation: Float = 0.35f,
        isTransparent: Boolean = false,
        fullbright: Boolean = false,
        isPbr: Boolean = false,
        isRigged: Boolean = false,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = "mesh_${localId}_f$faceIndex",
        modelMatrix = identity,
        textureGlId = 100 + faceIndex,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = if (isTransparent) 0.5f else 1f,
        repeatU = repeatU,
        repeatV = repeatV,
        offsetU = offsetU,
        offsetV = offsetV,
        cosRot = cos(baseRotation),
        sinRot = sin(baseRotation),
        fullbright = fullbright,
        isTransparent = isTransparent,
        isRigged = isRigged,
        boneMatrices = if (isRigged) dummyBones else null,
        boneCount = if (isRigged) 1 else 0,
        isPbr = isPbr,
        textureAnim = resolveFaceTextureAnim(anim, faceIndex),
        faceIndex = faceIndex,
        baseRotation = baseRotation,
    )

    @Test
    fun drawItemCarriesTextureAnimOnlyForMatchingFaces() {
        val singleFaceAnim =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
                face = 2,
                sizeX = 1,
                sizeY = 1,
                start = 0f,
                length = 1f,
                rate = 0.75f,
            )
        val face0 = makeItem(localId = 1L, faceIndex = 0, anim = singleFaceAnim)
        val face2 = makeItem(localId = 1L, faceIndex = 2, anim = singleFaceAnim)
        val face3 = makeItem(localId = 1L, faceIndex = 3, anim = singleFaceAnim)

        assertNull("Non-matching face 0 must have null textureAnim", face0.textureAnim)
        assertEquals(singleFaceAnim, face2.textureAnim)
        assertNull("Non-matching face 3 must have null textureAnim", face3.textureAnim)

        val allSidesAnim = singleFaceAnim.copy(face = TextureAnimParams.ALL_SIDES)
        for (f in 0..5) {
            val item = makeItem(localId = 2L, faceIndex = f, anim = allSidesAnim)
            assertEquals(allSidesAnim, item.textureAnim)
        }

        val disabledAnim = allSidesAnim.copy(mode = TextureAnimParams.LOOP or TextureAnimParams.SMOOTH)
        assertNull("Disabled animation (ANIM_ON == 0) must leave textureAnim null", makeItem(3L, 0, disabledAnim).textureAnim)
        assertNull("Null animation must leave textureAnim null", makeItem(4L, 0, null).textureAnim)
    }

    @Test
    fun evaluateDrawItemUvMatchesFilamentApplyToAcrossAllShaderPaths() {
        val rotateAnim =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH or TextureAnimParams.ROTATE,
                face = TextureAnimParams.ALL_SIDES,
                sizeX = 1,
                sizeY = 1,
                start = 0.1f,
                length = 1f,
                rate = 1.2f,
            )
        val scaleAnim =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.PING_PONG or TextureAnimParams.SCALE,
                face = 1,
                sizeX = 1,
                sizeY = 1,
                start = 0.5f,
                length = 1.5f,
                rate = 0.8f,
            )
        val slideAnim =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.REVERSE or TextureAnimParams.SMOOTH,
                face = TextureAnimParams.ALL_SIDES,
                sizeX = 1,
                sizeY = 1,
                start = 0f,
                length = 1f,
                rate = 0.6f,
            )
        val spriteAnim =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP,
                face = 0,
                sizeX = 4,
                sizeY = 4,
                start = 0f,
                length = 16f,
                rate = 8f,
            )

        val cases =
            listOf(
                Triple("opaque_lit_rotate", makeItem(10L, 0, rotateAnim), GlesShaderProgramId.PRIM_LIT),
                Triple("transparent_scale", makeItem(11L, 1, scaleAnim, isTransparent = true), GlesShaderProgramId.PRIM_LIT),
                Triple("fullbright_unlit_slide", makeItem(12L, 0, slideAnim, fullbright = true), GlesShaderProgramId.PRIM_UNLIT),
                Triple("pbr_fullbright_sprite", makeItem(13L, 0, spriteAnim, fullbright = true, isPbr = true), GlesShaderProgramId.PRIM_LIT),
                Triple("rigged_rotate", makeItem(14L, 0, rotateAnim, isRigged = true), GlesShaderProgramId.RIGGED_MESH),
            )

        val scratch = FloatArray(DRAW_UV_SCRATCH_SIZE)
        val times = floatArrayOf(0f, 0.37f, 1.5f, 4.25f)

        for ((label, item, expectedProgram) in cases) {
            assertEquals("Unexpected shader path for $label", expectedProgram, GlesDrawListPlanner.resolveProgramId(item))
            val anim = item.textureAnim
            assertNotNull("Expected active textureAnim for $label", anim)
            val baseApp =
                FaceAppearance(
                    textureId = UUID(0L, 1L),
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = item.repeatU,
                    repeatV = item.repeatV,
                    offsetU = item.offsetU,
                    offsetV = item.offsetV,
                    rotation = item.baseRotation,
                    glow = 0f,
                )
            for (t in times) {
                val expected = anim!!.applyTo(baseApp, item.faceIndex, t)
                evaluateDrawItemUv(item, t, scratch)
                assertEquals("$label repeatU at t=$t", expected.repeatU, scratch[DRAW_UV_REPEAT_U], 1e-6f)
                assertEquals("$label repeatV at t=$t", expected.repeatV, scratch[DRAW_UV_REPEAT_V], 1e-6f)
                assertEquals("$label offsetU at t=$t", expected.offsetU, scratch[DRAW_UV_OFFSET_U], 1e-6f)
                assertEquals("$label offsetV at t=$t", expected.offsetV, scratch[DRAW_UV_OFFSET_V], 1e-6f)
                assertEquals("$label cosRot at t=$t", cos(expected.rotation), scratch[DRAW_UV_COS_ROT], 1e-6f)
                assertEquals("$label sinRot at t=$t", sin(expected.rotation), scratch[DRAW_UV_SIN_ROT], 1e-6f)
            }
        }

        // Static item preserves exact static scalars regardless of elapsedSeconds.
        val staticItem = makeItem(20L, 0, null, repeatU = 3f, repeatV = 4f, offsetU = 0.25f, offsetV = -0.5f, baseRotation = 0.7f)
        evaluateDrawItemUv(staticItem, elapsedSeconds = 123.45f, outUv = scratch)
        assertEquals(3f, scratch[DRAW_UV_REPEAT_U], 1e-6f)
        assertEquals(4f, scratch[DRAW_UV_REPEAT_V], 1e-6f)
        assertEquals(0.25f, scratch[DRAW_UV_OFFSET_U], 1e-6f)
        assertEquals(-0.5f, scratch[DRAW_UV_OFFSET_V], 1e-6f)
        assertEquals(staticItem.cosRot, scratch[DRAW_UV_COS_ROT], 1e-6f)
        assertEquals(staticItem.sinRot, scratch[DRAW_UV_SIN_ROT], 1e-6f)
    }

    @Test
    fun retainedDrawCacheReusesAnimatedItemsAcrossFramesWithoutExtraRebuilds() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val waterfallAnim =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
                face = TextureAnimParams.ALL_SIDES,
                sizeX = 1,
                sizeY = 1,
                start = 0f,
                length = 1f,
                rate = 0.5f,
            )

        val buckets =
            cache.getOrRebuild(
                sceneVersion = 1L,
                glowOn = true,
                camX = 10f,
                camY = 20f,
                camZ = 30f,
                hasPendingTextures = false,
            ) {
                listOf(
                    makeItem(localId = 1L, faceIndex = 0, anim = waterfallAnim),
                    makeItem(localId = 2L, faceIndex = 0, anim = null),
                )
            }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(0L, cache.reuseHits)
        assertEquals(2, buckets.opaque.size)

        val scratch = FloatArray(DRAW_UV_SCRATCH_SIZE)
        var previousOffsetU = Float.NaN
        for (frame in 1..60) {
            val reused =
                cache.getOrRebuild(
                    sceneVersion = 1L,
                    glowOn = true,
                    camX = 10f,
                    camY = 20f,
                    camZ = 30f,
                    hasPendingTextures = false,
                ) {
                    error("RetainedGlesDrawCache must not rebuild on frame $frame for animated textures")
                }
            val animatedItem = reused.opaque.first { it.localId == 1L }
            evaluateDrawItemUv(animatedItem, elapsedSeconds = frame * (1f / 60f), outUv = scratch)
            if (frame > 1) {
                assertTrue("Animated UV offsetU must advance across cached frames", scratch[DRAW_UV_OFFSET_U] != previousOffsetU)
            }
            previousOffsetU = scratch[DRAW_UV_OFFSET_U]
        }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(60L, cache.reuseHits)

        // When a script disables ANIM_ON, SceneStore increments structuralVersion -> cache rebuilds once.
        val afterDisable =
            cache.getOrRebuild(
                sceneVersion = 2L,
                glowOn = true,
                camX = 10f,
                camY = 20f,
                camZ = 30f,
                hasPendingTextures = false,
            ) {
                listOf(
                    makeItem(localId = 1L, faceIndex = 0, anim = null),
                    makeItem(localId = 2L, faceIndex = 0, anim = null),
                )
            }
        assertEquals(2L, cache.rebuildCount)
        assertNull(afterDisable.opaque.first { it.localId == 1L }.textureAnim)
    }

    @Test
    fun computeGlesObjectSignatureIgnoresTextureAnimChanges() {
        val basePrim =
            SimObject(
                localId = 77L,
                fullId = UUID(7L, 77L),
                parentId = 0L,
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
                textureAnim = null,
            )
        val animatedPrim =
            basePrim.copy(
                textureAnim =
                TextureAnimParams(
                    mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.ROTATE,
                    face = TextureAnimParams.ALL_SIDES,
                    sizeX = 1,
                    sizeY = 1,
                    start = 0f,
                    length = 1f,
                    rate = 2f,
                ),
            )
        assertEquals(
            computeGlesObjectSignature(basePrim, lod = null, ownerKey = 0L),
            computeGlesObjectSignature(animatedPrim, lod = null, ownerKey = 0L),
        )
    }

    @Test
    fun evaluateDrawItemUvUsesPerObjectStartNanosAndClampsNegativeElapsed() {
        val oneShot =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON,
                face = 0,
                sizeX = 4,
                sizeY = 2,
                start = 0f,
                length = 4f,
                rate = 1f,
            )
        val startNanos = 250_000_000_000L
        val item = makeItem(localId = 99L, faceIndex = 0, anim = oneShot).copy(textureAnimStartNanos = startNanos)
        val scratch = FloatArray(DRAW_UV_SCRATCH_SIZE)
        val baseApp =
            FaceAppearance(
                textureId = UUID(0L, 1L),
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = item.repeatU,
                repeatV = item.repeatV,
                offsetU = item.offsetU,
                offsetV = item.offsetV,
                rotation = item.baseRotation,
                glow = 0f,
            )

        // Even with global elapsedSeconds = 250f, nowNanos = start + 1.5s evaluates frame 1.
        evaluateDrawItemUv(item, elapsedSeconds = 250f, outUv = scratch, nowNanos = startNanos + 1_500_000_000L)
        val expectedFrame1 = oneShot.applyTo(baseApp, 0, 1.5f)
        assertEquals(expectedFrame1.offsetU, scratch[DRAW_UV_OFFSET_U], 1e-6f)
        assertEquals(expectedFrame1.offsetV, scratch[DRAW_UV_OFFSET_V], 1e-6f)

        // nowNanos < startNanos clamps elapsed time to 0f (frame 0).
        evaluateDrawItemUv(item, elapsedSeconds = 250f, outUv = scratch, nowNanos = startNanos - 500_000_000L)
        val expectedFrame0 = oneShot.applyTo(baseApp, 0, 0f)
        assertEquals(expectedFrame0.offsetU, scratch[DRAW_UV_OFFSET_U], 1e-6f)
        assertEquals(expectedFrame0.offsetV, scratch[DRAW_UV_OFFSET_V], 1e-6f)
    }

    @Test
    fun evaluateDrawItemUvBindsStaticBaseUvsBeyondMaxDistanceAndAccountsForBoundingRadius() {
        val smoothRotate =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH or TextureAnimParams.ROTATE,
                face = TextureAnimParams.ALL_SIDES,
                sizeX = 1,
                sizeY = 1,
                start = 0f,
                length = 6.2831855f,
                rate = 1f,
            )
        val farMatrix = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[12] = 60f
            this[15] = 1f
        }
        val farSmall = makeItem(
            localId = 101L,
            faceIndex = 0,
            anim = smoothRotate,
            repeatU = 2f,
            repeatV = 3f,
            offsetU = 0.25f,
            offsetV = -0.1f,
            baseRotation = 0.4f,
        ).copy(modelMatrix = farMatrix, worldBoundingRadius = 1f)
        val farLarge = farSmall.copy(localId = 102L, worldBoundingRadius = 25f)
        val scratch = FloatArray(DRAW_UV_SCRATCH_SIZE)

        // Small prim at 60m > 40m + 1m falls back to static base UVs.
        evaluateDrawItemUv(
            item = farSmall,
            elapsedSeconds = 1.25f,
            outUv = scratch,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            frameIndex = 0L,
            stepDivisor = 1,
            maxDistanceMeters = 40f,
        )
        assertEquals(farSmall.repeatU, scratch[DRAW_UV_REPEAT_U], 1e-6f)
        assertEquals(farSmall.repeatV, scratch[DRAW_UV_REPEAT_V], 1e-6f)
        assertEquals(farSmall.offsetU, scratch[DRAW_UV_OFFSET_U], 1e-6f)
        assertEquals(farSmall.offsetV, scratch[DRAW_UV_OFFSET_V], 1e-6f)
        assertEquals(farSmall.cosRot, scratch[DRAW_UV_COS_ROT], 1e-6f)
        assertEquals(farSmall.sinRot, scratch[DRAW_UV_SIN_ROT], 1e-6f)

        // Large prim at 60m <= 40m + 25m stays animated.
        evaluateDrawItemUv(
            item = farLarge,
            elapsedSeconds = 1.25f,
            outUv = scratch,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            frameIndex = 0L,
            stepDivisor = 1,
            maxDistanceMeters = 40f,
        )
        assertEquals(cos(0.4f + 1.25f), scratch[DRAW_UV_COS_ROT], 1e-5f)
        assertEquals(sin(0.4f + 1.25f), scratch[DRAW_UV_SIN_ROT], 1e-5f)
    }

    @Test
    fun evaluateDrawItemUvReusesCachedAnimatedUvsOnSkippedCadenceFramesWithoutFlicker() {
        val slideAnim =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
                face = TextureAnimParams.ALL_SIDES,
                sizeX = 1,
                sizeY = 1,
                start = 0f,
                length = 1f,
                rate = 0.2f,
            )
        // localId = 3 -> slot 0 under stepDivisor = 3 (steps on frames 0, 3, 6, ...).
        val item = makeItem(localId = 3L, faceIndex = 0, anim = slideAnim, offsetU = 0.1f)
        val scratch = FloatArray(DRAW_UV_SCRATCH_SIZE)

        // Frame 0: active cadence slot -> evaluates t = 1.0s (offsetU = 0.1 + 0.2 = 0.3).
        evaluateDrawItemUv(
            item = item,
            elapsedSeconds = 1.0f,
            outUv = scratch,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            frameIndex = 0L,
            stepDivisor = 3,
            maxDistanceMeters = 48f,
        )
        assertEquals(0.3f, scratch[DRAW_UV_OFFSET_U], 1e-5f)

        // Frames 1 and 2: off-cadence -> must reuse cached 0.3f rather than flickering back to base 0.1f or advancing.
        for (skippedFrame in 1L..2L) {
            evaluateDrawItemUv(
                item = item,
                elapsedSeconds = 1.0f + skippedFrame * 0.5f,
                outUv = scratch,
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                frameIndex = skippedFrame,
                stepDivisor = 3,
                maxDistanceMeters = 48f,
            )
            assertEquals("Skipped frame $skippedFrame must reuse cached animated UV", 0.3f, scratch[DRAW_UV_OFFSET_U], 1e-5f)
        }

        // Frame 3: active cadence slot again -> advances to t = 2.5s (offsetU = 0.1 + 0.5 = 0.6).
        evaluateDrawItemUv(
            item = item,
            elapsedSeconds = 2.5f,
            outUv = scratch,
            camX = 0f,
            camY = 0f,
            camZ = 0f,
            frameIndex = 3L,
            stepDivisor = 3,
            maxDistanceMeters = 48f,
        )
        assertEquals(0.6f, scratch[DRAW_UV_OFFSET_U], 1e-5f)
    }

    @Test
    fun glesHudDrawPlannerRefreshAnimatedUvsStaggersByDivisorWithZeroAllocations() {
        val slideAnim =
            TextureAnimParams(
                mode = TextureAnimParams.ANIM_ON or TextureAnimParams.LOOP or TextureAnimParams.SMOOTH,
                face = 0,
                sizeX = 1,
                sizeY = 1,
                start = 0f,
                length = 1f,
                rate = 0.25f,
            )
        val baseApp =
            FaceAppearance(
                textureId = UUID(0L, 42L),
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                offsetU = 0f,
                offsetV = 0f,
                rotation = 0f,
                glow = 0f,
            )
        val identity = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
        }
        val scratch = FloatArray(TextureAnimParams.UV_SCRATCH_SIZE)
        val plan =
            GlesHudDrawPlanner.plan(
                candidates = listOf(
                    GlesHudFaceCandidate(
                        orderIndex = 0,
                        viewZ = 0f,
                        modelMatrix = identity,
                        mesh = "hud-slot-0",
                        appearance = baseApp,
                        faceIndex = 0,
                        textureAnim = slideAnim,
                        localId = 100L, // 100 % 2 == 0
                    ),
                    GlesHudFaceCandidate(
                        orderIndex = 1,
                        viewZ = 0f,
                        modelMatrix = identity,
                        mesh = "hud-slot-1",
                        appearance = baseApp,
                        faceIndex = 0,
                        textureAnim = slideAnim,
                        localId = 101L, // 101 % 2 == 1
                    ),
                ),
                whiteTextureId = 1,
                resolveTexture = { GlesTexture(glId = 7, hasAlpha = false, width = 32, height = 32) },
                elapsedSeconds = 0f,
                uvScratch = scratch,
            )
        val cmd0 = plan.animatedCommands[0]
        val cmd1 = plan.animatedCommands[1]

        // Frame 0 with divisor 2 updates only cmd0 (slot 0); cmd1 retains 0f.
        GlesHudDrawPlanner.refreshAnimatedUvs(
            plan = plan,
            elapsedSeconds = 1.0f,
            uvScratch = scratch,
            frameIndex = 0L,
            stepDivisor = 2,
        )
        assertEquals(0.25f, cmd0.offsetU, 1e-5f)
        assertEquals(0f, cmd1.offsetU, 1e-5f)

        // Frame 1 with divisor 2 updates only cmd1 (slot 1); cmd0 retains 0.25f.
        GlesHudDrawPlanner.refreshAnimatedUvs(
            plan = plan,
            elapsedSeconds = 2.0f,
            uvScratch = scratch,
            frameIndex = 1L,
            stepDivisor = 2,
        )
        assertEquals(0.25f, cmd0.offsetU, 1e-5f)
        assertEquals(0.50f, cmd1.offsetU, 1e-5f)

        // Verify zero steady-state heap allocations in refreshAnimatedUvs.
        val threadBean = java.lang.management.ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        val canMeasureAlloc = threadBean != null && threadBean.isThreadAllocatedMemorySupported && threadBean.isThreadAllocatedMemoryEnabled
        if (canMeasureAlloc) {
            for (w in 0 until 60) {
                GlesHudDrawPlanner.refreshAnimatedUvs(
                    plan = plan,
                    elapsedSeconds = w * 0.016f,
                    uvScratch = scratch,
                    frameIndex = w.toLong(),
                    stepDivisor = 1,
                )
            }
            var minAlloc = Long.MAX_VALUE
            for (pass in 0 until 3) {
                val start = threadBean.currentThreadAllocatedBytes
                for (f in 0 until 120) {
                    GlesHudDrawPlanner.refreshAnimatedUvs(
                        plan = plan,
                        elapsedSeconds = (60 + f) * 0.016f,
                        uvScratch = scratch,
                        frameIndex = (60 + f).toLong(),
                        stepDivisor = 1,
                    )
                }
                val delta = threadBean.currentThreadAllocatedBytes - start
                if (delta < minAlloc) minAlloc = delta
            }
            assertEquals("Expected zero steady-state heap allocations in GlesHudDrawPlanner.refreshAnimatedUvs", 0L, minAlloc)
        }
    }
}
