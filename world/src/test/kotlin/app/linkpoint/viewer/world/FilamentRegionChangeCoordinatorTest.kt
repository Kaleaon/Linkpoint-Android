package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout

class FilamentRegionChangeCoordinatorTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(10)

    @Test
    fun unchangedRegionHandleIsNoOp() {
        val events = mutableListOf<String>()
        var trackedHandle = 42L
        val changed = FilamentRegionChangeCoordinator.handleRegionChangeBeforeSync(
            previousRegionHandle = trackedHandle,
            newRegionHandle = 42L,
            isSoftwareGlRenderer = true,
            updateRegionHandle = {
                trackedHandle = it
                events += "update:$it"
            },
            resetFadeState = { events += "resetFade" },
            onDepartingRegionResetState = { events += "departingReset" },
            destroyPriorRegionEntities = { events += "destroyEntities" },
            evictInactiveCaches = { events += "evictCaches" },
            scheduleReclaimMemorySkipFrame = { events += "reclaimSkipFrame" },
            markForceSync = { events += "forceSync" },
        )
        assertFalse(changed)
        assertEquals(42L, trackedHandle)
        assertTrue(events.isEmpty())
    }

    @Test
    fun initialRegionEntryResetsFadeWithoutEvictingPriorEntities() {
        val events = mutableListOf<String>()
        var trackedHandle = 0L
        val changed = FilamentRegionChangeCoordinator.handleRegionChangeBeforeSync(
            previousRegionHandle = trackedHandle,
            newRegionHandle = 100L,
            isSoftwareGlRenderer = true,
            updateRegionHandle = {
                trackedHandle = it
                events += "update:$it"
            },
            resetFadeState = { events += "resetFade" },
            onDepartingRegionResetState = { events += "departingReset" },
            destroyPriorRegionEntities = { events += "destroyEntities" },
            evictInactiveCaches = { events += "evictCaches" },
            scheduleReclaimMemorySkipFrame = { events += "reclaimSkipFrame" },
            markForceSync = { events += "forceSync" },
        )
        assertTrue(changed)
        assertEquals(100L, trackedHandle)
        assertEquals(listOf("update:100", "resetFade"), events)
    }

    @Test
    fun regionCrossingOnSoftwareGlDestroysEntitiesAndEvictsCachesBeforeSyncAndSchedulesReclaim() {
        val events = mutableListOf<String>()
        var trackedHandle = 100L
        val changed = FilamentRegionChangeCoordinator.handleRegionChangeBeforeSync(
            previousRegionHandle = trackedHandle,
            newRegionHandle = 200L,
            isSoftwareGlRenderer = true,
            updateRegionHandle = {
                trackedHandle = it
                events += "update:$it"
            },
            resetFadeState = { events += "resetFade" },
            onDepartingRegionResetState = { events += "departingReset" },
            destroyPriorRegionEntities = { events += "destroyEntities" },
            evictInactiveCaches = { events += "evictCaches" },
            scheduleReclaimMemorySkipFrame = { events += "reclaimSkipFrame" },
            markForceSync = { events += "forceSync" },
        )
        assertTrue(changed)
        assertEquals(200L, trackedHandle)
        assertEquals(
            listOf(
                "update:200",
                "resetFade",
                "departingReset",
                "destroyEntities",
                "evictCaches",
                "reclaimSkipFrame",
                "forceSync",
            ),
            events,
        )
    }

    @Test
    fun regionCrossingOnHardwareGpuEvictsCachesWithoutForcingSkipFrameReclaim() {
        val events = mutableListOf<String>()
        var trackedHandle = 100L
        val changed = FilamentRegionChangeCoordinator.handleRegionChangeBeforeSync(
            previousRegionHandle = trackedHandle,
            newRegionHandle = 200L,
            isSoftwareGlRenderer = false,
            updateRegionHandle = {
                trackedHandle = it
                events += "update:$it"
            },
            resetFadeState = { events += "resetFade" },
            onDepartingRegionResetState = { events += "departingReset" },
            destroyPriorRegionEntities = { events += "destroyEntities" },
            evictInactiveCaches = { events += "evictCaches" },
            scheduleReclaimMemorySkipFrame = { events += "reclaimSkipFrame" },
            markForceSync = { events += "forceSync" },
        )
        assertTrue(changed)
        assertEquals(200L, trackedHandle)
        assertEquals(
            listOf(
                "update:200",
                "resetFade",
                "departingReset",
                "destroyEntities",
                "evictCaches",
                "forceSync",
            ),
            events,
        )
    }
}
