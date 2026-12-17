package app.linkpoint.core

import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.LightSyncGate
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-Kotlin behavioral tests for [LightSyncGate] dirty-input gating and
 * [SceneStore.forEachLightObject] / [SceneStore.hasLights].
 */
class LightSyncGateTest {
    private fun shouldSyncDefault(
        gate: LightSyncGate,
        sceneVersion: Long = 10L,
        camX: Float = 128f,
        camY: Float = 128f,
        camZ: Float = 25f,
        targetX: Float = 128f,
        targetY: Float = 138f,
        targetZ: Float = 25f,
        maxLocalLights: Int = 24,
        maxLightRangeMeters: Float = 96f,
        allowProjectorPrefetch: Boolean = true,
        effectiveSpotShadowDetail: Int = 2,
        effectiveBatterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        hasActiveFades: Boolean = false,
        allowPendingProjectorRetry: Boolean = false,
        spotShadowMapSize: Int = 512,
    ): Boolean = gate.shouldSync(
        sceneVersion = sceneVersion,
        camX = camX,
        camY = camY,
        camZ = camZ,
        targetX = targetX,
        targetY = targetY,
        targetZ = targetZ,
        maxLocalLights = maxLocalLights,
        maxLightRangeMeters = maxLightRangeMeters,
        allowProjectorPrefetch = allowProjectorPrefetch,
        effectiveSpotShadowDetail = effectiveSpotShadowDetail,
        effectiveBatterySaver = effectiveBatterySaver,
        gpuOverloaded = gpuOverloaded,
        hasActiveFades = hasActiveFades,
        allowPendingProjectorRetry = allowPendingProjectorRetry,
        spotShadowMapSize = spotShadowMapSize,
    )

    private fun recordDefault(
        gate: LightSyncGate,
        sceneVersion: Long = 10L,
        camX: Float = 128f,
        camY: Float = 128f,
        camZ: Float = 25f,
        targetX: Float = 128f,
        targetY: Float = 138f,
        targetZ: Float = 25f,
        maxLocalLights: Int = 24,
        maxLightRangeMeters: Float = 96f,
        allowProjectorPrefetch: Boolean = true,
        effectiveSpotShadowDetail: Int = 2,
        effectiveBatterySaver: Boolean = false,
        gpuOverloaded: Boolean = false,
        hasPendingProjectorTextures: Boolean = false,
        spotShadowMapSize: Int = 512,
    ) {
        gate.recordSynced(
            sceneVersion = sceneVersion,
            camX = camX,
            camY = camY,
            camZ = camZ,
            targetX = targetX,
            targetY = targetY,
            targetZ = targetZ,
            maxLocalLights = maxLocalLights,
            maxLightRangeMeters = maxLightRangeMeters,
            allowProjectorPrefetch = allowProjectorPrefetch,
            effectiveSpotShadowDetail = effectiveSpotShadowDetail,
            effectiveBatterySaver = effectiveBatterySaver,
            gpuOverloaded = gpuOverloaded,
            hasPendingProjectorTextures = hasPendingProjectorTextures,
            spotShadowMapSize = spotShadowMapSize,
        )
    }

    @Test
    fun stationarySettledFramesAreSkippedAfterInitialSync() {
        val gate = LightSyncGate()
        assertTrue("initial unsynced frame must sync", shouldSyncDefault(gate))
        recordDefault(gate)

        var executedSyncs = 0
        repeat(120) {
            if (shouldSyncDefault(gate)) executedSyncs++
        }
        assertEquals("stationary settled frames must execute zero light syncs", 0, executedSyncs)
    }

    @Test
    fun everyTrackedInputChangeTriggersResync() {
        val gate = LightSyncGate()
        recordDefault(gate)

        assertTrue("scene version change must sync", shouldSyncDefault(gate, sceneVersion = 11L))
        assertTrue("camera X change must sync", shouldSyncDefault(gate, camX = 128.5f))
        assertTrue("camera Y change must sync", shouldSyncDefault(gate, camY = 128.5f))
        assertTrue("camera Z change must sync", shouldSyncDefault(gate, camZ = 25.5f))
        assertTrue("target X change must sync", shouldSyncDefault(gate, targetX = 129f))
        assertTrue("target Y change must sync", shouldSyncDefault(gate, targetY = 139f))
        assertTrue("target Z change must sync", shouldSyncDefault(gate, targetZ = 26f))
        assertTrue("maxLocalLights change must sync", shouldSyncDefault(gate, maxLocalLights = 12))
        assertTrue("maxLightRangeMeters change must sync", shouldSyncDefault(gate, maxLightRangeMeters = 64f))
        assertTrue("allowProjectorPrefetch change must sync", shouldSyncDefault(gate, allowProjectorPrefetch = false))
        assertTrue("effectiveSpotShadowDetail change must sync", shouldSyncDefault(gate, effectiveSpotShadowDetail = 0))
        assertTrue("spotShadowMapSize change must sync", shouldSyncDefault(gate, spotShadowMapSize = 256))
        assertTrue("effectiveBatterySaver change must sync", shouldSyncDefault(gate, effectiveBatterySaver = true))
        assertTrue("gpuOverloaded change must sync", shouldSyncDefault(gate, gpuOverloaded = true))
        assertTrue("active fades must sync", shouldSyncDefault(gate, hasActiveFades = true))

        // Unchanged inputs still skip.
        assertFalse("unchanged inputs must skip", shouldSyncDefault(gate))
    }

    @Test
    fun pendingProjectorTexturesRetryOnlyOnThrottledSyncTicks() {
        val gate = LightSyncGate()
        recordDefault(gate, hasPendingProjectorTextures = true)
        assertTrue(gate.hasPendingProjectorTextures)

        assertFalse(
            "non-throttled stationary frame should wait for throttled retry",
            shouldSyncDefault(gate, allowPendingProjectorRetry = false),
        )
        assertTrue(
            "throttled sync tick must re-check pending projector textures",
            shouldSyncDefault(gate, allowPendingProjectorRetry = true),
        )

        // Once decoded and bound, throttled sync ticks no longer trigger resyncs.
        recordDefault(gate, hasPendingProjectorTextures = false)
        assertFalse(gate.hasPendingProjectorTextures)
        assertFalse(shouldSyncDefault(gate, allowPendingProjectorRetry = true))
    }

    @Test
    fun invalidateForcesNextSyncEvenWithIdenticalInputs() {
        val gate = LightSyncGate()
        recordDefault(gate, hasPendingProjectorTextures = true)
        gate.invalidate()
        assertFalse(gate.hasPendingProjectorTextures)
        assertTrue("invalidated gate must force sync", shouldSyncDefault(gate))
    }

    @Test
    fun sceneStoreForEachLightObjectAndHasLightsMatchLightObjects() {
        val store = SceneStore()
        assertFalse(store.hasLights)
        var visited = 0
        store.forEachLightObject { visited++ }
        assertEquals(0, visited)

        val lightParams = LightParams(1f, 0.9f, 0.8f, 1f, 10f, 0.75f, 0f)
        store.putForTest(SimObject(localId = 1L, pcode = PCode.PRIM, position = Vec3(1f, 2f, 3f), light = lightParams))
        store.putForTest(SimObject(localId = 2L, pcode = PCode.PRIM, position = Vec3(4f, 5f, 6f), light = null))
        store.putForTest(SimObject(localId = 3L, pcode = PCode.PRIM, position = Vec3(7f, 8f, 9f), light = lightParams))

        assertTrue(store.hasLights)
        val iteratedIds = HashSet<Long>()
        store.forEachLightObject { iteratedIds += it.localId }
        val snapshotIds = store.lightObjects().map { it.localId }.toSet()
        assertEquals(setOf(1L, 3L), iteratedIds)
        assertEquals(snapshotIds, iteratedIds)

        // Removing light params from object 1 removes it from hasLights / forEachLightObject.
        store.putForTest(SimObject(localId = 1L, pcode = PCode.PRIM, position = Vec3(1f, 2f, 3f), light = null))
        iteratedIds.clear()
        store.forEachLightObject { iteratedIds += it.localId }
        assertEquals(setOf(3L), iteratedIds)
        assertTrue(store.hasLights)

        // Removing the last light clears hasLights.
        store.putForTest(SimObject(localId = 3L, pcode = PCode.PRIM, position = Vec3(7f, 8f, 9f), light = null))
        assertFalse(store.hasLights)
        iteratedIds.clear()
        store.forEachLightObject { iteratedIds += it.localId }
        assertTrue(iteratedIds.isEmpty())
    }
}
