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
}
