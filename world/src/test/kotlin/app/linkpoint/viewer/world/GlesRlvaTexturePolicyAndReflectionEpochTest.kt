package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaCameraTextureOverride
import app.linkpoint.viewer.world.gles.GlesLightSceneEntry
import app.linkpoint.viewer.world.gles.GlesLocalProbeCapturePass
import app.linkpoint.viewer.world.gles.GlesOffscreenGlHooks
import app.linkpoint.viewer.world.gles.GlesPlanarMirrorPass
import app.linkpoint.viewer.world.gles.GlesProjectorTextureHandle
import app.linkpoint.viewer.world.gles.combineGlesReflectionCacheVersion
import app.linkpoint.viewer.world.gles.reconcileGlesTerrainDetailSlots
import app.linkpoint.viewer.world.gles.resolveGlesEs2TerrainLayers
import app.linkpoint.viewer.world.gles.resolveGlesSpotProjectors
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class GlesRlvaTexturePolicyAndReflectionEpochTest {
    private val baseTex = UUID.fromString("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb")
    private val overrideTex = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val normalTex = UUID.fromString("22222222-2222-3333-4444-555555555555")
    private val mrTex = UUID.fromString("33333333-2222-3333-4444-555555555555")
    private val occTex = UUID.fromString("44444444-2222-3333-4444-555555555555")
    private val emissiveTex = UUID.fromString("55555555-2222-3333-4444-555555555555")
    private val mediaTex = UUID.fromString("66666666-2222-3333-4444-555555555555")
    private val goboTex = UUID.fromString("77777777-2222-3333-4444-555555555555")
    private val matId = UUID.fromString("88888888-2222-3333-4444-555555555555")

    private val blankOverride = RlvaCameraTextureOverride(active = true, textureId = null)
    private val uuidOverride = RlvaCameraTextureOverride(active = true, textureId = overrideTex)
    private val inactiveOverride = RlvaCameraTextureOverride(active = false, textureId = overrideTex)

    @Test
    fun classicAvatarPolicyHonorsCamTexturesWhilePreservingJellyBomAndInvisibleSemantics() {
        // Inactive / null passes through baked texture.
        assertEquals(
            baseTex,
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = baseTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = null,
            ),
        )
        assertEquals(
            baseTex,
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = baseTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = inactiveOverride,
            ),
        )

        // Active blank and UUID overrides apply to visible classic avatar slots.
        assertNull(
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = baseTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = blankOverride,
            ),
        )
        assertEquals(
            overrideTex,
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = baseTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = uuidOverride,
            ),
        )

        // Jellydoll, BoM/mouselook hidden slots, and invisible textures stay null even under UUID override.
        assertNull(
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = baseTex,
                isJelly = true,
                isHiddenByBomOrMouselook = false,
                isInvisible = false,
                override = uuidOverride,
            ),
        )
        assertNull(
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = baseTex,
                isJelly = false,
                isHiddenByBomOrMouselook = true,
                isInvisible = false,
                override = uuidOverride,
            ),
        )
        assertNull(
            resolveRlvaClassicAvatarTextureId(
                resolvedTextureId = baseTex,
                isJelly = false,
                isHiddenByBomOrMouselook = false,
                isInvisible = true,
                override = uuidOverride,
            ),
        )
    }

    @Test
    fun secondaryPbrAndSharedMediaSuppressionAppliesToWorldAndExemptsHuds() {
        assertFalse(shouldSuppressRlvaSecondaryMaps(null, isHud = false))
        assertFalse(shouldSuppressRlvaSecondaryMaps(inactiveOverride, isHud = false))
        assertTrue(shouldSuppressRlvaSecondaryMaps(blankOverride, isHud = false))
        assertTrue(shouldSuppressRlvaSecondaryMaps(uuidOverride, isHud = false))
        assertFalse(shouldSuppressRlvaSecondaryMaps(blankOverride, isHud = true))
        assertFalse(shouldSuppressRlvaSecondaryMaps(uuidOverride, isHud = true))

        assertEquals(normalTex, resolveRlvaSecondaryTextureId(normalTex, inactiveOverride, isHud = false))
        assertNull(resolveRlvaSecondaryTextureId(normalTex, blankOverride, isHud = false))
        assertNull(resolveRlvaSecondaryTextureId(normalTex, uuidOverride, isHud = false))
        assertEquals(normalTex, resolveRlvaSecondaryTextureId(normalTex, uuidOverride, isHud = true))

        assertEquals(mediaTex, resolveRlvaEffectiveMediaId(mediaTex, inactiveOverride, isHud = false))
        assertNull(resolveRlvaEffectiveMediaId(mediaTex, blankOverride, isHud = false))
        assertNull(resolveRlvaEffectiveMediaId(mediaTex, uuidOverride, isHud = false))
        assertEquals(mediaTex, resolveRlvaEffectiveMediaId(mediaTex, uuidOverride, isHud = true))
    }

    @Test
    fun es3TerrainPbrReconciliationEnforcesAndRestoresUnderCamTextures() {
        val state = TerrainPbrLayerState()
        val pbrMaterial = GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            emissive = floatArrayOf(0.5f, 0.5f, 0.5f),
            occlusionStrength = 0.8f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseTex,
                TextureSlot.NORMAL to normalTex,
                TextureSlot.METALLIC_ROUGHNESS to mrTex,
                TextureSlot.OCCLUSION to occTex,
                TextureSlot.EMISSIVE to emissiveTex,
            ),
        )
        val info = TerrainInfo(
            detailTextureIds = listOf(baseTex, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(matId, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
        )
        val dummyRgba = ByteArray(16)
        val uploadedDetail = mutableListOf<Pair<Int, UUID>>()
        val unbound = mutableListOf<UUID>()

        fun reconcile(override: RlvaCameraTextureOverride?) {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = {},
                peekMaterial = { id -> if (id == matId) pbrMaterial else null },
                resolveDetailSlice = { id ->
                    uploadedDetail += 0 to id
                    dummyRgba
                },
                resolveNormalSlice = { dummyRgba },
                resolveMrSlice = { dummyRgba },
                resolveOcclusionSlice = { dummyRgba },
                resolveEmissiveSlice = { dummyRgba },
                uploadDetailSlice = { _, _ -> },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
                uploadOcclusionSlice = { _, _ -> },
                uploadEmissiveSlice = { _, _ -> },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateOcclusionUse = {},
                updateEmissiveUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateEmissiveFactor = { _, _, _, _ -> },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                updateOcclusionTransform = { _, _ -> },
                updateOcclusionOffsets = {},
                updateEmissiveTransform = { _, _ -> },
                updateEmissiveOffsets = {},
                onUnbindTexture = { unbound += it },
                pbrEnabled = true,
                allowSecondaryMaps = true,
                rlvaCameraTextureOverride = override,
            )
        }

        // 1. Unrestricted: detail and all secondary PBR slices bind cleanly.
        reconcile(null)
        assertTrue(state.detailApplied[0])
        assertEquals(baseTex, state.detailIds[0])
        assertTrue(state.normalApplied[0])
        assertTrue(state.mrApplied[0])
        assertTrue(state.occlusionApplied[0])
        assertTrue(state.emissiveApplied[0])
        val uploadsAfterInitial = uploadedDetail.size

        // Steady-state frame with inactive override performs zero redundant uploads.
        reconcile(inactiveOverride)
        assertEquals(uploadsAfterInitial, uploadedDetail.size)

        // 2. Blank @camtextures: unbinds detail and all secondary PBR maps.
        unbound.clear()
        reconcile(blankOverride)
        assertFalse(state.detailApplied[0])
        assertNull(state.detailIds[0])
        assertFalse(state.normalApplied[0])
        assertNull(state.normalIds[0])
        assertFalse(state.mrApplied[0])
        assertNull(state.mrIds[0])
        assertFalse(state.occlusionApplied[0])
        assertNull(state.occlusionIds[0])
        assertFalse(state.emissiveApplied[0])
        assertNull(state.emissiveIds[0])
        assertTrue(baseTex in unbound)
        assertTrue(normalTex in unbound)
        assertTrue(mrTex in unbound)
        assertTrue(occTex in unbound)
        assertTrue(emissiveTex in unbound)

        // 3. @camtextures:<uuid>: binds override detail across all 4 terrain layers, keeps secondary maps suppressed.
        reconcile(uuidOverride)
        for (slot in 0..3) {
            assertTrue(state.detailApplied[slot])
            assertEquals(overrideTex, state.detailIds[slot])
            assertFalse(state.normalApplied[slot])
            assertFalse(state.mrApplied[slot])
            assertFalse(state.occlusionApplied[slot])
            assertFalse(state.emissiveApplied[slot])
        }

        // 4. Clearing @camtextures restores original detail and secondary PBR maps on layer 0 and clears layers 1..3.
        reconcile(null)
        assertTrue(state.detailApplied[0])
        assertEquals(baseTex, state.detailIds[0])
        assertTrue(state.normalApplied[0])
        assertEquals(normalTex, state.normalIds[0])
        assertTrue(state.mrApplied[0])
        assertEquals(mrTex, state.mrIds[0])
        assertTrue(state.occlusionApplied[0])
        assertEquals(occTex, state.occlusionIds[0])
        assertTrue(state.emissiveApplied[0])
        assertEquals(emissiveTex, state.emissiveIds[0])
        for (slot in 1..3) {
            assertFalse(state.detailApplied[slot])
            assertNull(state.detailIds[slot])
        }
    }

    @Test
    fun es2TerrainDetailLayersHonorAndRestoreUnderCamTextures() {
        val info = TerrainInfo(
            detailTextureIds = listOf(baseTex, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
        )
        val outDetailIds = MutableList(4) { FaceAppearance.NULL_ID }
        val fallbacks = Array(4) { FloatArray(3) }
        val baseFactors = Array(4) { FloatArray(3) }
        val emissiveFactors = Array(4) { FloatArray(3) }
        val detailGlIds = IntArray(4)
        val detailApplied = BooleanArray(4)
        val detailIds = arrayOfNulls<UUID>(4)
        val detailIsPreview = BooleanArray(4)
        val unbound = mutableListOf<UUID>()

        fun syncEs2(override: RlvaCameraTextureOverride?) {
            resolveGlesEs2TerrainLayers(
                info = info,
                pbrEnabled = false,
                requestMaterial = null,
                peekMaterial = null,
                resolveMaterialBaseColor = null,
                outDetailIds = outDetailIds,
                outFallbacks = fallbacks,
                outBaseColorFactors = baseFactors,
                outEmissiveFactors = emissiveFactors,
                rlvaCameraTextureOverride = override,
            )
            reconcileGlesTerrainDetailSlots(
                detailTextureIds = outDetailIds,
                detailGlIds = detailGlIds,
                detailApplied = detailApplied,
                detailIds = detailIds,
                detailIsPreview = detailIsPreview,
                resolveTexture = { id ->
                    when (id) {
                        baseTex -> 101 to false
                        overrideTex -> 202 to false
                        else -> null
                    }
                },
                onUnbindTexture = { unbound += it },
            )
        }

        syncEs2(null)
        assertTrue(detailApplied[0])
        assertEquals(101, detailGlIds[0])
        assertEquals(baseTex, detailIds[0])

        syncEs2(blankOverride)
        assertFalse(detailApplied[0])
        assertEquals(0, detailGlIds[0])
        assertNull(detailIds[0])
        assertTrue(baseTex in unbound)

        syncEs2(uuidOverride)
        for (slot in 0..3) {
            assertTrue(detailApplied[slot])
            assertEquals(202, detailGlIds[slot])
            assertEquals(overrideTex, detailIds[slot])
        }

        syncEs2(null)
        assertTrue(detailApplied[0])
        assertEquals(101, detailGlIds[0])
        assertEquals(baseTex, detailIds[0])
        for (slot in 1..3) {
            assertFalse(detailApplied[slot])
            assertEquals(0, detailGlIds[slot])
            assertNull(detailIds[slot])
        }
    }

    @Test
    fun spotlightProjectorsSuppressGoboAndPrefetchUnderCamTextures() {
        val budget = ResolvedEffectsBudget(
            maxFilamentLocalLights = 16,
            maxGlesLocalLights = 8,
            maxLightRangeMeters = 64f,
            allowProjectorPrefetch = true,
            maxParticles = 512,
            particleStepDivisor = 1,
            maxWeatherDrops = 128,
            allowWeather = true,
            allowWeatherShelterQuery = true,
            weatherShelterCheckIntervalNs = 350_000_000L,
        )
        val entry = GlesLightSceneEntry(
            localId = 42L,
            position = Vec3(0f, 5f, 2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            light = LightParams(
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                radius = 12f,
                falloff = 0.5f,
                cutoff = 0f,
                intensity = 1f,
            ),
            lightImage = LightImageParams(
                texture = goboTex,
                fov = 1.0f,
                focus = 0f,
                ambiance = 0f,
            ),
        )
        val requestedLookups = mutableListOf<UUID>()

        // 1. Blank @camtextures suppresses both active projection and prefetching.
        val blankRes = resolveGlesSpotProjectors(
            entries = listOf(entry),
            eye = Vec3.ZERO,
            effectsBudget = budget,
            isEs3 = true,
            resolveTexture = { id ->
                requestedLookups += id
                GlesProjectorTextureHandle(glId = 55, width = 256, flipY = false)
            },
            rlvaCameraTextureOverride = blankOverride,
        )
        assertTrue(blankRes.projectors.isEmpty())
        assertTrue(blankRes.activeLocalIds.isEmpty())
        assertTrue(blankRes.prefetchTextureIds.isEmpty())
        assertTrue(requestedLookups.isEmpty())

        // 2. @camtextures:<uuid> substitutes override texture for both lookup and prefetch.
        val uuidPrefetchRes = resolveGlesSpotProjectors(
            entries = listOf(entry),
            eye = Vec3.ZERO,
            effectsBudget = budget,
            isEs3 = true,
            resolveTexture = { id ->
                requestedLookups += id
                null
            },
            rlvaCameraTextureOverride = uuidOverride,
        )
        assertEquals(listOf(overrideTex), requestedLookups)
        assertEquals(listOf(overrideTex), uuidPrefetchRes.prefetchTextureIds)

        val uuidResidentRes = resolveGlesSpotProjectors(
            entries = listOf(entry),
            eye = Vec3.ZERO,
            effectsBudget = budget,
            isEs3 = true,
            resolveTexture = { id ->
                if (id == overrideTex) GlesProjectorTextureHandle(glId = 77, width = 256, flipY = false) else null
            },
            rlvaCameraTextureOverride = uuidOverride,
        )
        assertEquals(1, uuidResidentRes.projectors.size)
        assertEquals(77, uuidResidentRes.projectors[0].textureGlId)

        // 3. Inactive override restores original gobo texture.
        val restoredRes = resolveGlesSpotProjectors(
            entries = listOf(entry),
            eye = Vec3.ZERO,
            effectsBudget = budget,
            isEs3 = true,
            resolveTexture = { id ->
                if (id == goboTex) GlesProjectorTextureHandle(glId = 88, width = 256, flipY = false) else null
            },
            rlvaCameraTextureOverride = null,
        )
        assertEquals(1, restoredRes.projectors.size)
        assertEquals(88, restoredRes.projectors[0].textureGlId)
    }

    @Test
    fun reflectionEpochInvalidatesCachedProbesImmediatelyAndForcesStationaryMirrorRedraw() {
        // Combined version preserves structuralVersion at epoch 0 and changes monotonically with epoch.
        assertEquals(17L, combineGlesReflectionCacheVersion(structuralVersion = 17L, rlvaVisualEpoch = 0L))
        val verEpoch0 = combineGlesReflectionCacheVersion(structuralVersion = 17L, rlvaVisualEpoch = 0L)
        val verEpoch1 = combineGlesReflectionCacheVersion(structuralVersion = 17L, rlvaVisualEpoch = 1L)
        val verEpoch2 = combineGlesReflectionCacheVersion(structuralVersion = 17L, rlvaVisualEpoch = 2L)
        assertNotEquals(verEpoch0, verEpoch1)
        assertNotEquals(verEpoch1, verEpoch2)
        assertNotEquals(verEpoch0, verEpoch2)

        // Minimal fake GL hooks for pure-JVM probe + mirror verification.
        var nextFbo = 10
        var nextTex = 100
        var nextRb = 500
        val deletedTextures = mutableListOf<Int>()
        val hooks = GlesOffscreenGlHooks(
            glBindFramebuffer = { _, _ -> },
            glViewport = { _, _, _, _ -> },
            glInvalidateFramebuffer = { _, _ -> },
            glGenFramebuffers = { n, out, off -> for (i in 0 until n) out[off + i] = nextFbo++ },
            glDeleteFramebuffers = { _, _, _ -> },
            glGenTextures = { n, out, off -> for (i in 0 until n) out[off + i] = nextTex++ },
            glDeleteTextures = { n, ids, off -> for (i in 0 until n) deletedTextures += ids[off + i] },
            glGenRenderbuffers = { n, out, off -> for (i in 0 until n) out[off + i] = nextRb++ },
            glDeleteRenderbuffers = { _, _, _ -> },
            glFramebufferTexture2D = { _, _, _, _, _ -> },
            glCheckFramebufferStatus = { GLES20.GL_FRAMEBUFFER_COMPLETE },
            glGetError = { GLES20.GL_NO_ERROR },
            glBindRenderbuffer = { _, _ -> },
            glRenderbufferStorage = { _, _, _, _ -> },
            glFramebufferRenderbuffer = { _, _, _, _ -> },
            glActiveTexture = { _ -> },
            glBindTexture = { _, _ -> },
            glTexParameteri = { _, _, _ -> },
            glTexImage2D = { _, _, _, _, _, _, _, _, _ -> },
            glGenerateMipmap = { _ -> },
        )

        // 1. Static local reflection probe: capture 6 faces at epoch 0 so it is cached and ready.
        val probePass = GlesLocalProbeCapturePass(isEs3 = true, enableGgxPrefilter = false, gl = hooks)
        val staticProbe = ReflectionProbeParams(
            ambiance = 1f,
            clipDistance = 0.25f,
            isDynamic = false,
            isMirror = false,
        )
        var readyTex = 0
        repeat(6) {
            readyTex = probePass.stepAndRender(
                probeLocalId = 1001L,
                probeCenter = Vec3(0f, 0f, 2f),
                probe = staticProbe,
                structuralVersion = verEpoch0,
                cameraNear = 0.1f,
                cameraFar = 128f,
                moderateLoad = false,
                allowCapture = true,
                allowDynamicRecapture = true,
                wantHdrColorTarget = false,
                restoreFbo = 0,
                restoreViewportX = 0,
                restoreViewportY = 0,
                restoreWidth = 800,
                restoreHeight = 600,
            ) { _, _, _ -> }
        }
        assertTrue("Probe must be ready after 6 faces", readyTex != 0)
        assertEquals(1, probePass.cachedProbeCount)

        // RLVa visual epoch changes: invalidateCachedProbes immediately evicts stale cubemap.
        probePass.invalidateCachedProbes()
        assertEquals(0, probePass.cachedProbeCount)
        assertEquals(0, probePass.readyTextureFor(1001L))
        assertTrue("Stale probe texture must be deleted immediately", readyTex in deletedTextures)

        // First frame of recapture at epoch 1 must return 0 (never serving stale pre-restriction cubemap).
        val firstRecaptureFrameTex = probePass.stepAndRender(
            probeLocalId = 1001L,
            probeCenter = Vec3(0f, 0f, 2f),
            probe = staticProbe,
            structuralVersion = verEpoch1,
            cameraNear = 0.1f,
            cameraFar = 128f,
            moderateLoad = false,
            allowCapture = true,
            allowDynamicRecapture = true,
            wantHdrColorTarget = false,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 800,
            restoreHeight = 600,
        ) { _, _, _ -> }
        assertEquals(0, firstRecaptureFrameTex)

        // 2. Stationary planar mirror: capture at epoch 0, verify stationary reuse, then invalidate at epoch 1.
        val mirrorPass = GlesPlanarMirrorPass(isEs3 = true, gpuMipmapsSupported = true, gl = hooks)
        val mirror = ResolvedPlanarMirror(
            localId = 2002L,
            planePoint = Vec3(0f, 4f, 1.5f),
            planeNormal = Vec3(0f, -1f, 0f),
            scale = Vec3(2f, 0.1f, 2f),
            clipDistance = 0.1f,
            ambiance = 1f,
            isDynamic = false,
            distSq = 16f,
        )
        val stationaryPose = CameraPose(
            eye = Vec3(0f, 0f, 1.5f),
            center = Vec3(0f, 4f, 1.5f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        assertTrue(mirrorPass.beginPass(800, 600, wantHdrColorTarget = false, restoreFbo = 0))
        mirrorPass.endPass(
            activeMirror = mirror,
            restoreFbo = 0,
            restoreViewportX = 0,
            restoreViewportY = 0,
            restoreWidth = 800,
            restoreHeight = 600,
            cameraPose = stationaryPose,
            structuralVersion = verEpoch0,
        )
        // Stationary camera at same epoch reuses cached mirror target.
        assertFalse(
            mirrorPass.shouldRedrawForFrame(
                viewportWidth = 800,
                viewportHeight = 600,
                wantHdrColorTarget = false,
                activeMirrorLocalId = mirror.localId,
                currentPose = stationaryPose,
                structuralVersion = verEpoch0,
                moderateLoad = false,
            ),
        )
        // Epoch change + invalidation forces redraw on the very next frame even when stationary.
        mirrorPass.invalidateCachedReflection()
        assertFalse(mirrorPass.hasValidCachedTarget)
        assertTrue(
            mirrorPass.shouldRedrawForFrame(
                viewportWidth = 800,
                viewportHeight = 600,
                wantHdrColorTarget = false,
                activeMirrorLocalId = mirror.localId,
                currentPose = stationaryPose,
                structuralVersion = verEpoch1,
                moderateLoad = false,
            ),
        )
    }
}
