package app.linkpoint.viewer

import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.model.TeleportSessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class HoverSyncDebouncerTest {

    @Test
    fun dispatchesAfterDebounceDelayWhenConnectedInSameRegion() = runTest {
        val synced = mutableListOf<Float>()
        val generation = MutableStateFlow(1L)
        val debouncer = HoverSyncDebouncer(
            scope = backgroundScope,
            isConnected = { true },
            currentRegionGeneration = { generation.value },
            syncToGrid = { synced += it },
        )

        debouncer.schedule(0.30f, syncImmediately = false)
        assertTrue(debouncer.isPending)

        advanceTimeBy(HoverSyncDebouncer.DEFAULT_DELAY_MS - 1L)
        runCurrent()
        assertTrue("Must not sync before debounce delay elapses", synced.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(0.30f), synced)
        assertFalse(debouncer.isPending)
    }

    @Test
    fun cancelsPendingHoverSyncWhenRegionTransitionGenerationAdvances() = runTest {
        val synced = mutableListOf<Float>()
        val generation = MutableStateFlow(1L)
        val teleport = MutableStateFlow<TeleportSessionState?>(null)
        val region = MutableStateFlow<RegionInfo?>(null)
        val debouncer = HoverSyncDebouncer(
            scope = backgroundScope,
            isConnected = { true },
            currentRegionGeneration = { generation.value },
            syncToGrid = { synced += it },
        )
        debouncer.observeTransitions(
            regionTransitionGeneration = generation,
            teleportSession = teleport,
            region = region,
        )
        runCurrent()

        debouncer.schedule(0.55f, syncImmediately = false)
        assertTrue(debouncer.isPending)

        // Simulate switchCircuit / enterSimulator advancing region transition generation mid-debounce.
        advanceTimeBy(100L)
        generation.value = 2L
        runCurrent()
        assertFalse("Pending hoverSyncJob must be cancelled on region transition", debouncer.isPending)

        advanceTimeBy(HoverSyncDebouncer.DEFAULT_DELAY_MS)
        runCurrent()
        assertTrue("Cancelled hoverSyncJob must never sync to grid after region handoff", synced.isEmpty())
    }

    @Test
    fun cancelsPendingHoverSyncWhenTeleportStarts() = runTest {
        val synced = mutableListOf<Float>()
        val generation = MutableStateFlow(1L)
        val teleport = MutableStateFlow<TeleportSessionState?>(null)
        val region = MutableStateFlow<RegionInfo?>(null)
        val debouncer = HoverSyncDebouncer(
            scope = backgroundScope,
            isConnected = { true },
            currentRegionGeneration = { generation.value },
            syncToGrid = { synced += it },
        )
        debouncer.observeTransitions(
            regionTransitionGeneration = generation,
            teleportSession = teleport,
            region = region,
        )
        runCurrent()

        debouncer.schedule(-0.40f, syncImmediately = false)
        assertTrue(debouncer.isPending)

        teleport.value = TeleportSessionState(
            destination = "Ahern",
            phase = TeleportPhase.INITIATING,
            stepPercent = 15,
            statusText = "Teleporting to Ahern...",
        )
        runCurrent()
        assertFalse("Pending hoverSyncJob must be cancelled when teleport starts", debouncer.isPending)

        advanceTimeBy(HoverSyncDebouncer.DEFAULT_DELAY_MS)
        runCurrent()
        assertTrue("Cancelled hoverSyncJob must never fire during teleport", synced.isEmpty())
    }

    @Test
    fun cancelsPendingHoverSyncWhenRegionHandleChanges() = runTest {
        val synced = mutableListOf<Float>()
        val generation = MutableStateFlow(1L)
        val teleport = MutableStateFlow<TeleportSessionState?>(null)
        val region = MutableStateFlow<RegionInfo?>(
            RegionInfo(name = "RegionA", regionId = UUID.randomUUID(), handle = 100L, access = 13, waterHeight = 20f),
        )
        val debouncer = HoverSyncDebouncer(
            scope = backgroundScope,
            isConnected = { true },
            currentRegionGeneration = { generation.value },
            syncToGrid = { synced += it },
        )
        debouncer.observeTransitions(
            regionTransitionGeneration = generation,
            teleportSession = teleport,
            region = region,
        )
        runCurrent()

        debouncer.schedule(0.25f, syncImmediately = false)
        assertTrue(debouncer.isPending)

        region.value = RegionInfo(name = "RegionB", regionId = UUID.randomUUID(), handle = 200L, access = 13, waterHeight = 20f)
        runCurrent()
        assertFalse("Pending hoverSyncJob must be cancelled when region handle changes", debouncer.isPending)

        advanceTimeBy(HoverSyncDebouncer.DEFAULT_DELAY_MS)
        runCurrent()
        assertTrue(synced.isEmpty())
    }

    @Test
    fun cancelAndSyncImmediatelyAndDisconnectPreventStaleDebounce() = runTest {
        val synced = mutableListOf<Float>()
        var connected = true
        val generation = MutableStateFlow(1L)
        val debouncer = HoverSyncDebouncer(
            scope = backgroundScope,
            isConnected = { connected },
            currentRegionGeneration = { generation.value },
            syncToGrid = { synced += it },
        )

        // syncImmediately cancels any prior pending debounce.
        debouncer.schedule(0.15f, syncImmediately = false)
        assertTrue(debouncer.isPending)
        debouncer.schedule(0.20f, syncImmediately = true)
        assertFalse(debouncer.isPending)
        advanceTimeBy(HoverSyncDebouncer.DEFAULT_DELAY_MS)
        runCurrent()
        assertTrue(synced.isEmpty())

        // Disconnect before timer fires prevents sync even if cancel() had not run yet.
        debouncer.schedule(0.45f, syncImmediately = false)
        connected = false
        advanceTimeBy(HoverSyncDebouncer.DEFAULT_DELAY_MS)
        runCurrent()
        assertTrue(synced.isEmpty())
    }
}
