package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.viewer.world.gles.shouldRunGlesSceneSync
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlesSceneSyncPolicyTest {
    private val baseSyncNs = 10_000_000_000L

    @Test(timeout = 10_000L)
    fun `structuralVersion bursts throttle to 80ms under normal load and 180ms under overload or battery saver`() {
        val minBurstNs = FilamentRenderPolicy.MIN_SCENE_SYNC_INTERVAL_MS * 1_000_000L
        val overloadedBurstNs = FilamentRenderPolicy.OVERLOADED_SCENE_SYNC_INTERVAL_MS * 1_000_000L

        assertFalse(
            "Burst structuralVersion update before 80ms must be throttled under normal load",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 11L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + minBurstNs - 1_000_000L,
                lastSyncNanos = baseSyncNs,
            ),
        )
        assertTrue(
            "Burst structuralVersion update at 80ms must run under normal load",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 11L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + minBurstNs,
                lastSyncNanos = baseSyncNs,
            ),
        )

        assertFalse(
            "Burst structuralVersion update before 180ms must be throttled under GPU overload",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 11L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + overloadedBurstNs - 1_000_000L,
                lastSyncNanos = baseSyncNs,
                gpuOverloaded = true,
            ),
        )
        assertTrue(
            "Burst structuralVersion update at 180ms must run under GPU overload",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 11L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + overloadedBurstNs,
                lastSyncNanos = baseSyncNs,
                gpuOverloaded = true,
            ),
        )

        assertFalse(
            "Burst structuralVersion update before 180ms must be throttled under battery saver",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 11L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + overloadedBurstNs - 1_000_000L,
                lastSyncNanos = baseSyncNs,
                batterySaver = true,
            ),
        )
        assertTrue(
            "Burst structuralVersion update at 180ms must run under battery saver",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 11L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + overloadedBurstNs,
                lastSyncNanos = baseSyncNs,
                batterySaver = true,
            ),
        )
    }

    @Test(timeout = 10_000L)
    fun `idle periodic syncs back off to 250ms normally and 500ms under overload or battery saver`() {
        val periodicNs = FilamentRenderPolicy.PERIODIC_SCENE_SYNC_INTERVAL_MS * 1_000_000L
        val overloadedPeriodicNs = periodicNs * 2L

        assertFalse(
            "Idle periodic sync at 200ms must not run under normal load",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + 200_000_000L,
                lastSyncNanos = baseSyncNs,
            ),
        )
        assertTrue(
            "Idle periodic sync at 250ms must run under normal load",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + periodicNs,
                lastSyncNanos = baseSyncNs,
            ),
        )

        assertFalse(
            "Idle periodic sync before 500ms must be skipped under GPU overload",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + overloadedPeriodicNs - 1_000_000L,
                lastSyncNanos = baseSyncNs,
                gpuOverloaded = true,
            ),
        )
        assertTrue(
            "Idle periodic sync at 500ms must run under GPU overload",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + overloadedPeriodicNs,
                lastSyncNanos = baseSyncNs,
                gpuOverloaded = true,
            ),
        )

        assertFalse(
            "Idle periodic sync before 500ms must be skipped under battery saver",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + overloadedPeriodicNs - 1_000_000L,
                lastSyncNanos = baseSyncNs,
                batterySaver = true,
            ),
        )
        assertTrue(
            "Idle periodic sync at 500ms must run under battery saver",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + overloadedPeriodicNs,
                lastSyncNanos = baseSyncNs,
                batterySaver = true,
            ),
        )
    }

    @Test(timeout = 10_000L)
    fun `pending streams accelerate periodic syncs to 120ms and version completions force immediate sync`() {
        val streamIntervalNs = WorldRenderOptimization.STREAMING_SYNC_INTERVAL_NS

        assertFalse(
            "Pending streams at or before 120ms must not trigger early sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + streamIntervalNs,
                lastSyncNanos = baseSyncNs,
                anyPendingStreams = true,
            ),
        )
        assertTrue(
            "Pending streams beyond 120ms must accelerate periodic sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = baseSyncNs + streamIntervalNs + 1L,
                lastSyncNanos = baseSyncNs,
                anyPendingStreams = true,
            ),
        )

        val immediateNs = baseSyncNs + 16_000_000L
        assertTrue(
            "Mesh decode version change must force immediate sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = immediateNs,
                lastSyncNanos = baseSyncNs,
                meshDecodeVersion = 5L,
                lastMeshDecodeVersion = 4L,
            ),
        )
        assertTrue(
            "Material completion version change must force immediate sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = immediateNs,
                lastSyncNanos = baseSyncNs,
                materialVersion = 3L,
                lastMaterialVersion = 2L,
            ),
        )
        assertTrue(
            "Legacy material completion version change must force immediate sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = immediateNs,
                lastSyncNanos = baseSyncNs,
                legacyMaterialVersion = 7L,
                lastLegacyMaterialVersion = 6L,
            ),
        )
        assertTrue(
            "Cubemap capture sync requirement must force immediate sync",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = true,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = immediateNs,
                lastSyncNanos = baseSyncNs,
            ),
        )
        assertTrue(
            "Initial sync with lastSyncNanos == 0 must run immediately",
            shouldRunGlesSceneSync(
                forceSync = false,
                cubemapNeedsSync = false,
                structuralVersion = 10L,
                lastStructuralVersion = 10L,
                jellyDollStateVersion = 1L,
                lastJellyDollStateVersion = 1L,
                nowNanos = 16_000_000L,
                lastSyncNanos = 0L,
            ),
        )
    }
}
