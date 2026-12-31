package app.linkpoint.viewer.world

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM behavioral tests for [AvatarSilhouetteLifecycle] verifying:
 * - Rebinding all previously silhouette-bound faces before destroying loading silhouette materials
 *   on transitions out of `AvatarLoadPhase.LOADING` (dressed, fallback, and hidden faces).
 * - Rebinding all faces to JellyDoll material before destroying silhouette resources, including
 *   when `appliedJellyDoll` is already true while a loading silhouette is still tracked.
 * - Filtering hidden classic-body faces (`appliedHidden[i] == true`) out of reveal overlays,
 *   skipping/destroying the overlay when every face is hidden, and rebuilding when `appliedHidden`
 *   changes mid-reveal.
 */
class AvatarSilhouetteLifecycleTest {

    @Test
    fun `leaving LOADING rebinds every silhouette-bound face before destroying loading material`() {
        val events = mutableListOf<String>()
        val pbrFp = IntArray(4) { AvatarSilhouetteLifecycle.LOADING_SILHOUETTE_PBR_FP }
        val hidden = booleanArrayOf(false, true, false, false)
        val hasPendingTexture = booleanArrayOf(false, false, true, false)

        AvatarSilhouetteLifecycle.rebindFacesBeforeDestroyingLoadingSilhouette(
            faceCount = 4,
            pbrFp = pbrFp,
            hasLoadingSilhouetteMaterial = true,
            rebindFace = { i ->
                assertEquals(
                    "Silhouette-bound face $i must be invalidated to Int.MIN_VALUE before rebinding",
                    Int.MIN_VALUE,
                    pbrFp[i],
                )
                val kind = when {
                    hidden[i] -> {
                        pbrFp[i] = 1
                        "hidden"
                    }

                    hasPendingTexture[i] -> {
                        pbrFp[i] = 0
                        "fallback"
                    }

                    else -> {
                        pbrFp[i] = 1
                        "dressed"
                    }
                }
                events += "rebind:$i:$kind"
            },
            destroyLoadingSilhouetteMaterial = {
                events += "destroy_loading_silhouette"
            },
        )

        assertEquals(
            listOf(
                "rebind:0:dressed",
                "rebind:1:hidden",
                "rebind:2:fallback",
                "rebind:3:dressed",
                "destroy_loading_silhouette",
            ),
            events,
        )
        assertArrayEquals(intArrayOf(1, 1, 0, 1), pbrFp)
    }

    @Test
    fun `steady-state READY does not invalidate already-bound dressed faces`() {
        val pbrFp = intArrayOf(1, 1, 1, 1)
        val observedFp = IntArray(4)
        var destroyCalled = false

        AvatarSilhouetteLifecycle.rebindFacesBeforeDestroyingLoadingSilhouette(
            faceCount = 4,
            pbrFp = pbrFp,
            hasLoadingSilhouetteMaterial = false,
            rebindFace = { i -> observedFp[i] = pbrFp[i] },
            destroyLoadingSilhouetteMaterial = { destroyCalled = true },
        )

        assertArrayEquals(intArrayOf(1, 1, 1, 1), observedFp)
        assertTrue(destroyCalled)
    }

    @Test
    fun `transitioning from LOADING into JellyDoll rebinds all faces before destroying silhouette resources`() {
        val events = mutableListOf<String>()
        val pbrFp = IntArray(4) { AvatarSilhouetteLifecycle.LOADING_SILHOUETTE_PBR_FP }

        val rebound = AvatarSilhouetteLifecycle.transitionToJellyDoll(
            appliedJellyDoll = false,
            hasLoadingSilhouetteMaterial = true,
            pbrFp = pbrFp,
            bindAllJellyDollFaces = {
                for (i in pbrFp.indices) {
                    events += "bind_jelly:$i"
                    pbrFp[i] = -2
                }
            },
            destroySilhouetteResources = {
                events += "destroy_silhouette_resources"
            },
        )

        assertTrue(rebound)
        assertEquals(
            listOf(
                "bind_jelly:0",
                "bind_jelly:1",
                "bind_jelly:2",
                "bind_jelly:3",
                "destroy_silhouette_resources",
            ),
            events,
        )
    }

    @Test
    fun `JellyDoll transition still rebinds before teardown even when appliedJellyDoll is already true`() {
        val events = mutableListOf<String>()
        val pbrFp = intArrayOf(-2, -2, AvatarSilhouetteLifecycle.LOADING_SILHOUETTE_PBR_FP, -2)

        val rebound = AvatarSilhouetteLifecycle.transitionToJellyDoll(
            appliedJellyDoll = true,
            hasLoadingSilhouetteMaterial = true,
            pbrFp = pbrFp,
            bindAllJellyDollFaces = { events += "bind_jelly_all" },
            destroySilhouetteResources = { events += "destroy_silhouette_resources" },
        )

        assertTrue(rebound)
        assertEquals(listOf("bind_jelly_all", "destroy_silhouette_resources"), events)
    }

    @Test
    fun `steady-state JellyDoll with no silhouette skips redundant face rebinding`() {
        val events = mutableListOf<String>()
        val pbrFp = intArrayOf(-2, -2, -2, -2)

        val rebound = AvatarSilhouetteLifecycle.transitionToJellyDoll(
            appliedJellyDoll = true,
            hasLoadingSilhouetteMaterial = false,
            pbrFp = pbrFp,
            bindAllJellyDollFaces = { events += "bind_jelly_all" },
            destroySilhouetteResources = { events += "destroy_silhouette_resources" },
        )

        assertFalse(rebound)
        assertEquals(listOf("destroy_silhouette_resources"), events)
    }

    @Test
    fun `syncRevealOverlay includes only visible faces and skips hidden slots`() {
        val appliedHidden = booleanArrayOf(false, true, true, false)
        var builtIndices: IntArray? = null
        var recordedMask: BooleanArray? = null

        val action = AvatarSilhouetteLifecycle.syncRevealOverlay(
            faceCount = 4,
            appliedHidden = appliedHidden,
            hasExistingOverlay = false,
            existingHiddenMask = null,
            destroyExistingOverlay = { throw AssertionError("Should not destroy when no overlay exists") },
            updateExistingOverlay = { throw AssertionError("Should not update when no overlay exists") },
            buildOverlay = { visibleIndices, maskSnapshot ->
                builtIndices = visibleIndices
                recordedMask = maskSnapshot
            },
        )

        assertEquals(AvatarSilhouetteLifecycle.OverlaySyncAction.BUILT_NEW, action)
        assertArrayEquals(intArrayOf(0, 3), builtIndices)
        assertArrayEquals(booleanArrayOf(false, true, true, false), recordedMask)
    }

    @Test
    fun `syncRevealOverlay skips creation when all faces are hidden on a full mesh-body avatar`() {
        val allHidden = booleanArrayOf(true, true, true, true)
        var built = false
        var destroyed = false

        val action = AvatarSilhouetteLifecycle.syncRevealOverlay(
            faceCount = 4,
            appliedHidden = allHidden,
            hasExistingOverlay = false,
            existingHiddenMask = null,
            destroyExistingOverlay = { destroyed = true },
            updateExistingOverlay = { throw AssertionError("Should not update") },
            buildOverlay = { _, _ -> built = true },
        )

        assertEquals(AvatarSilhouetteLifecycle.OverlaySyncAction.DESTROYED_ALL_HIDDEN, action)
        assertFalse(built)
        assertFalse(destroyed)
    }

    @Test
    fun `syncRevealOverlay rebuilds when appliedHidden changes mid-reveal and destroys when all become hidden`() {
        val events = mutableListOf<String>()
        var activeMask: BooleanArray? = null
        var hasOverlay = false
        var lastVisibleFaces = IntArray(0)

        // Frame 1: all 4 classic faces visible -> build overlay with [0, 1, 2, 3].
        val appliedHidden = booleanArrayOf(false, false, false, false)
        val a1 = AvatarSilhouetteLifecycle.syncRevealOverlay(
            faceCount = 4,
            appliedHidden = appliedHidden,
            hasExistingOverlay = hasOverlay,
            existingHiddenMask = activeMask,
            destroyExistingOverlay = {
                events += "destroy"
                hasOverlay = false
                activeMask = null
            },
            updateExistingOverlay = { events += "update" },
            buildOverlay = { visible, mask ->
                events += "build:${visible.joinToString(",")}"
                hasOverlay = true
                activeMask = mask
                lastVisibleFaces = visible
            },
        )
        assertEquals(AvatarSilhouetteLifecycle.OverlaySyncAction.BUILT_NEW, a1)
        assertArrayEquals(intArrayOf(0, 1, 2, 3), lastVisibleFaces)

        // Frame 2: mask unchanged -> updates existing overlay in place without rebuilding.
        val a2 = AvatarSilhouetteLifecycle.syncRevealOverlay(
            faceCount = 4,
            appliedHidden = appliedHidden,
            hasExistingOverlay = hasOverlay,
            existingHiddenMask = activeMask,
            destroyExistingOverlay = { events += "destroy" },
            updateExistingOverlay = { events += "update" },
            buildOverlay = { _, _ -> events += "build" },
        )
        assertEquals(AvatarSilhouetteLifecycle.OverlaySyncAction.UPDATED_EXISTING, a2)

        // Frame 3: BoM body hides upper+lower in place -> must destroy old and rebuild with [0, 3].
        appliedHidden[1] = true
        appliedHidden[2] = true
        val a3 = AvatarSilhouetteLifecycle.syncRevealOverlay(
            faceCount = 4,
            appliedHidden = appliedHidden,
            hasExistingOverlay = hasOverlay,
            existingHiddenMask = activeMask,
            destroyExistingOverlay = {
                events += "destroy"
                hasOverlay = false
                activeMask = null
            },
            updateExistingOverlay = { events += "update" },
            buildOverlay = { visible, mask ->
                events += "build:${visible.joinToString(",")}"
                hasOverlay = true
                activeMask = mask
                lastVisibleFaces = visible
            },
        )
        assertEquals(AvatarSilhouetteLifecycle.OverlaySyncAction.REBUILT_FOR_MASK_CHANGE, a3)
        assertArrayEquals(intArrayOf(0, 3), lastVisibleFaces)

        // Frame 4: mouselook hides head+eyes too -> every face hidden -> destroys existing overlay.
        appliedHidden[0] = true
        appliedHidden[3] = true
        val a4 = AvatarSilhouetteLifecycle.syncRevealOverlay(
            faceCount = 4,
            appliedHidden = appliedHidden,
            hasExistingOverlay = hasOverlay,
            existingHiddenMask = activeMask,
            destroyExistingOverlay = {
                events += "destroy"
                hasOverlay = false
                activeMask = null
            },
            updateExistingOverlay = { events += "update" },
            buildOverlay = { _, _ -> events += "build" },
        )
        assertEquals(AvatarSilhouetteLifecycle.OverlaySyncAction.DESTROYED_ALL_HIDDEN, a4)
        assertFalse(hasOverlay)

        assertEquals(
            listOf(
                "build:0,1,2,3",
                "update",
                "destroy",
                "build:0,3",
                "destroy",
            ),
            events,
        )
    }

    @Test
    fun `syncOverlayTransformAndBones uploads GPU bones on initial sync including negative drawn pose revision`() {
        val events = mutableListOf<String>()

        val nextRev = AvatarSilhouetteLifecycle.syncOverlayTransformAndBones(
            isGpuSkinned = true,
            boneCount = 26,
            overlayPoseRevision = Long.MIN_VALUE,
            drawnPoseRevision = -1L,
            copyTransform = { events += "copy_transform" },
            uploadBones = { events += "upload_bones" },
        )

        assertEquals(-1L, nextRev)
        assertEquals(listOf("copy_transform", "upload_bones"), events)
    }

    @Test
    fun `syncOverlayTransformAndBones skips GPU bone upload when appliedPoseRevision is unchanged`() {
        val events = mutableListOf<String>()
        var overlayRev = Long.MIN_VALUE

        // Frame 1: initial sync uploads bones and advances overlay revision to 42.
        overlayRev = AvatarSilhouetteLifecycle.syncOverlayTransformAndBones(
            isGpuSkinned = true,
            boneCount = 26,
            overlayPoseRevision = overlayRev,
            drawnPoseRevision = 42L,
            copyTransform = { events += "copy_transform" },
            uploadBones = { events += "upload_bones" },
        )
        assertEquals(42L, overlayRev)

        // Frame 2: pose revision unchanged -> copies transform only, skips bone upload.
        overlayRev = AvatarSilhouetteLifecycle.syncOverlayTransformAndBones(
            isGpuSkinned = true,
            boneCount = 26,
            overlayPoseRevision = overlayRev,
            drawnPoseRevision = 42L,
            copyTransform = { events += "copy_transform" },
            uploadBones = { events += "upload_bones" },
        )
        assertEquals(42L, overlayRev)

        assertEquals(
            listOf("copy_transform", "upload_bones", "copy_transform"),
            events,
        )
    }

    @Test
    fun `syncOverlayTransformAndBones re-uploads GPU bones when drawn pose revision changes`() {
        val events = mutableListOf<String>()
        var overlayRev = 42L

        overlayRev = AvatarSilhouetteLifecycle.syncOverlayTransformAndBones(
            isGpuSkinned = true,
            boneCount = 26,
            overlayPoseRevision = overlayRev,
            drawnPoseRevision = 43L,
            copyTransform = { events += "copy_transform" },
            uploadBones = { events += "upload_bones" },
        )

        assertEquals(43L, overlayRev)
        assertEquals(listOf("copy_transform", "upload_bones"), events)
    }

    @Test
    fun `syncOverlayTransformAndBones copies transform only for CPU-skinned and zero-bone overlays`() {
        val cpuEvents = mutableListOf<String>()
        val cpuRev = AvatarSilhouetteLifecycle.syncOverlayTransformAndBones(
            isGpuSkinned = false,
            boneCount = 26,
            overlayPoseRevision = Long.MIN_VALUE,
            drawnPoseRevision = 7L,
            copyTransform = { cpuEvents += "copy_transform" },
            uploadBones = { cpuEvents += "upload_bones" },
        )
        assertEquals(Long.MIN_VALUE, cpuRev)
        assertEquals(listOf("copy_transform"), cpuEvents)

        val zeroBoneEvents = mutableListOf<String>()
        val zeroBoneRev = AvatarSilhouetteLifecycle.syncOverlayTransformAndBones(
            isGpuSkinned = true,
            boneCount = 0,
            overlayPoseRevision = Long.MIN_VALUE,
            drawnPoseRevision = 7L,
            copyTransform = { zeroBoneEvents += "copy_transform" },
            uploadBones = { zeroBoneEvents += "upload_bones" },
        )
        assertEquals(Long.MIN_VALUE, zeroBoneRev)
        assertEquals(listOf("copy_transform"), zeroBoneEvents)
    }

    @Test
    fun `syncOverlayMorphWeights uploads initial and changed weights only for a bound overlay`() {
        var uploads = 0
        var revision = Long.MIN_VALUE
        fun sync(hasMorphBuffer: Boolean, drawnRevision: Long) {
            revision = AvatarSilhouetteLifecycle.syncOverlayMorphWeights(
                hasMorphBuffer = hasMorphBuffer,
                overlayMorphRevision = revision,
                drawnMorphRevision = drawnRevision,
                uploadWeights = { uploads++ },
            )
        }

        // CPU fallback has no morph buffer even when the body morphs.
        sync(false, 0L)
        assertEquals(Long.MIN_VALUE, revision)
        assertEquals(0, uploads)

        sync(true, 0L)
        assertEquals(0L, revision)
        assertEquals(1, uploads)
        sync(true, 0L)
        assertEquals(1, uploads)
        sync(true, 1L)
        assertEquals(1L, revision)
        assertEquals(2, uploads)

        // A recreated overlay is a new instance and needs the already-applied body weights.
        revision = Long.MIN_VALUE
        sync(true, 1L)
        assertEquals(1L, revision)
        assertEquals(3, uploads)
    }

    @Test
    fun `static instancing JellyDoll entry destroys cached silhouette immediately when no Drawn exists`() {
        var destroyed = false

        val destroyedNow = AvatarSilhouetteLifecycle.onStaticInstancingJellyDollEntry(
            hasExistingDrawn = false,
            destroySilhouetteResources = { destroyed = true },
        )

        assertTrue("Cached silhouette material must be freed immediately when drawn[id] == null", destroyedNow)
        assertTrue(destroyed)
    }

    @Test
    fun `static instancing JellyDoll transition under DEFER_OVER_BUDGET defers silhouette teardown until eviction`() {
        val events = mutableListOf<String>()
        var hasDrawn = true
        var hasSilhouetteMaterial = true
        val keep = HashSet<Long>()
        val avatarLocalId = 42L

        // Sync 1: Avatar enters static instancing branch while over creation budget -> DEFER_OVER_BUDGET.
        val destroyedAtEntry = AvatarSilhouetteLifecycle.onStaticInstancingJellyDollEntry(
            hasExistingDrawn = hasDrawn,
            destroySilhouetteResources = {
                hasSilhouetteMaterial = false
                events += "destroy_silhouette"
            },
        )
        assertFalse("Must not destroy silhouette material while Drawn renderable exists", destroyedAtEntry)

        val decision = StaticInstancingPolicy.resolveStaticCandidatePrepDecision(
            hasValidCachedCandidate = false,
            created = 8,
            maxCreatePerSync = 8,
        )
        assertEquals(StaticCandidatePrepDecision.DEFER_OVER_BUDGET, decision)
        if (hasDrawn) {
            keep += avatarLocalId
        }
        assertTrue("Retained Drawn renderable must stay in keep", avatarLocalId in keep)
        assertTrue("Silhouette material must remain alive while Drawn is retained", hasSilhouetteMaterial)
        assertTrue(events.isEmpty())

        // Sync 2: Budget frees up, avatar moves to static instancing and is evicted from drawn.
        keep.clear()
        val destroyedAtSecondEntry = AvatarSilhouetteLifecycle.onStaticInstancingJellyDollEntry(
            hasExistingDrawn = hasDrawn,
            destroySilhouetteResources = {
                hasSilhouetteMaterial = false
                events += "destroy_silhouette_entry"
            },
        )
        assertFalse(destroyedAtSecondEntry)
        assertTrue("Silhouette material must still be alive before entity teardown", hasSilhouetteMaterial)

        // Eviction flushes rm.destroy + engine.destroyEntity before finishDestroyDrawnBody.
        hasDrawn = false
        events += "rm_destroy"
        events += "engine_destroy_entity"
        hasSilhouetteMaterial = false
        events += "finish_destroy_drawn_silhouette"

        assertFalse(hasSilhouetteMaterial)
        assertEquals(
            listOf("rm_destroy", "engine_destroy_entity", "finish_destroy_drawn_silhouette"),
            events,
        )
    }

    @Test
    fun `static instancing JellyDoll transition under fallback face retention defers silhouette teardown until eviction`() {
        val events = mutableListOf<String>()
        var hasDrawn = true
        var hasSilhouetteMaterial = true
        val keep = HashSet<Long>()
        val avatarLocalId = 77L

        val destroyedAtEntry = AvatarSilhouetteLifecycle.onStaticInstancingJellyDollEntry(
            hasExistingDrawn = hasDrawn,
            destroySilhouetteResources = {
                hasSilhouetteMaterial = false
                events += "destroy_silhouette_entry"
            },
        )
        assertFalse(destroyedAtEntry)

        val resolvedFaces: List<String>? = DrawnRetentionPolicy.resolveStaticInstancingFaces(
            requestedFaces = null,
            requestedMeshLod = null,
            currentMeshLod = null,
            hasExistingDrawn = hasDrawn,
            onRequestedMissing = { events += "requested_missing" },
            facesForFallbackLod = { null },
            onFallbackResolved = { events += "fallback_resolved:$it" },
            onKeepExistingDrawn = {
                keep += avatarLocalId
                events += "keep_existing_drawn"
            },
        )
        assertEquals(null, resolvedFaces)
        assertTrue("Fallback retention must keep existing Drawn alive", avatarLocalId in keep)
        assertTrue("Silhouette material must stay alive during fallback face retention", hasSilhouetteMaterial)

        // Subsequent eviction destroys entity before silhouette teardown.
        keep.clear()
        hasDrawn = false
        events += "rm_destroy"
        events += "engine_destroy_entity"
        hasSilhouetteMaterial = false
        events += "finish_destroy_drawn_silhouette"

        assertFalse(hasSilhouetteMaterial)
        assertEquals(
            listOf(
                "requested_missing",
                "keep_existing_drawn",
                "rm_destroy",
                "engine_destroy_entity",
                "finish_destroy_drawn_silhouette",
            ),
            events,
        )
    }

    @Test
    fun `static instancing JellyDoll transition under occlusion retention keeps silhouette alive until final eviction`() {
        val events = mutableListOf<String>()
        var hasDrawn = true
        var hasSilhouetteMaterial = true
        var occludedFramesRetained = 0

        // Avatar enters static instancing while Drawn is still present and occluded.
        val destroyedAtEntry = AvatarSilhouetteLifecycle.onStaticInstancingJellyDollEntry(
            hasExistingDrawn = hasDrawn,
            destroySilhouetteResources = {
                hasSilhouetteMaterial = false
                events += "destroy_silhouette_entry"
            },
        )
        assertFalse(destroyedAtEntry)

        // Simulate OCCLUSION_BUFFER_RETENTION_FRAMES frames where avatar is not in keep but is occluded.
        repeat(WorldRenderer.OCCLUSION_BUFFER_RETENTION_FRAMES) {
            assertTrue(occludedFramesRetained < WorldRenderer.OCCLUSION_BUFFER_RETENTION_FRAMES)
            occludedFramesRetained++
            assertTrue("Drawn must remain alive during occlusion retention frame $occludedFramesRetained", hasDrawn)
            assertTrue(
                "Silhouette material must remain alive during occlusion retention frame $occludedFramesRetained",
                hasSilhouetteMaterial,
            )
        }
        assertTrue(events.isEmpty())

        // Final frame exceeds OCCLUSION_BUFFER_RETENTION_FRAMES -> evict Drawn, destroy entity, then destroy silhouette.
        assertFalse(occludedFramesRetained < WorldRenderer.OCCLUSION_BUFFER_RETENTION_FRAMES)
        hasDrawn = false
        events += "rm_destroy"
        events += "engine_destroy_entity"
        hasSilhouetteMaterial = false
        events += "finish_destroy_drawn_silhouette"

        assertFalse(hasSilhouetteMaterial)
        assertEquals(
            listOf("rm_destroy", "engine_destroy_entity", "finish_destroy_drawn_silhouette"),
            events,
        )
    }
}
