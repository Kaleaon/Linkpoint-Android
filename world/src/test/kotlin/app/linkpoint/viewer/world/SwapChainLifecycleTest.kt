package app.linkpoint.viewer.world

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AlphaResolver
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Unit tests for Issue #36 (`WorldRenderer.surfaceDestroyed` -> `Engine.destroySwapChain` ANR):
 * verifies bounded-flush teardown, deferred SwapChain reclamation on stalled backends, FIFO
 * ordering across rapid surface recreations, headless warmup lifecycle, final teardown, and
 * `WorldRenderer` wiring invariants.
 */
class SwapChainLifecycleTest {

    private data class FakeSwapChain(val id: String)

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun `resolveWorldDestroyFlushTimeoutNanos grants software renderers a 4s flush budget below ANR threshold`() {
        val hwTimeout = resolveWorldDestroyFlushTimeoutNanos(postProcessingSupported = true)
        val swTimeout = resolveWorldDestroyFlushTimeoutNanos(postProcessingSupported = false)
        assertEquals(WorldRenderer.DESTROY_FLUSH_TIMEOUT_NS, hwTimeout)
        assertEquals(WORLD_SOFTWARE_DESTROY_FLUSH_TIMEOUT_NS, swTimeout)
        assertTrue("Software destroy flush timeout must exceed hardware default", swTimeout > hwTimeout)
        assertTrue("Software destroy flush timeout must remain below 5s ANR threshold", swTimeout < 5_000_000_000L)
    }

    @Test
    fun `surfaceDestroyed destroys SwapChain synchronously and flushes before and after destroySwapChain`() {
        val events = mutableListOf<String>()
        val flushTimeouts = mutableListOf<Long>()
        val destroyed = mutableListOf<FakeSwapChain>()
        var scheduledCount = 0

        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { timeoutNs ->
                events += "flush:$timeoutNs"
                flushTimeouts += timeoutNs
                true
            },
            destroySwapChain = {
                events += "destroy:${it.id}"
                destroyed += it
            },
            scheduleDeferredDrain = { scheduledCount++ },
        )

        val sc = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        assertSame(sc, coordinator.windowSwapChain)

        val destroyedSync = coordinator.onSurfaceDestroyed()
        assertTrue("Normal surfaceDestroyed should destroy SwapChain synchronously", destroyedSync)
        assertNull("windowSwapChain must be cleared immediately", coordinator.windowSwapChain)
        assertEquals(listOf(sc), destroyed)
        val expectedTimeout = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS
        assertEquals(listOf(expectedTimeout, expectedTimeout), flushTimeouts)
        assertEquals(
            listOf("flush:$expectedTimeout", "destroy:win-1", "flush:$expectedTimeout"),
            events,
        )
        assertEquals(0, coordinator.pendingDestroyCount)
        assertEquals(0, scheduledCount)
    }

    @Test
    fun `surfaceDestroyed defers destruction instead of blocking into ANR when backend is stalled`() {
        var backendDrained = false
        val destroyed = mutableListOf<FakeSwapChain>()
        val scheduledDelays = mutableListOf<Long>()
        var cancelCalls = 0

        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { destroyed += it },
            scheduleDeferredDrain = { scheduledDelays += it },
            cancelDeferredDrain = { cancelCalls++ },
        )

        val sc = coordinator.onSurfaceCreated { FakeSwapChain("win-stalled") }
        val destroyedSync = coordinator.onSurfaceDestroyed()

        assertFalse("Stalled backend must defer SwapChain destruction rather than block indefinitely", destroyedSync)
        assertNull("windowSwapChain must be cleared immediately so no future beginFrame targets it", coordinator.windowSwapChain)
        assertTrue("destroySwapChain must not be called while backend is stalled", destroyed.isEmpty())
        assertEquals(1, coordinator.pendingDestroyCount)
        assertEquals(listOf(SwapChainLifecycleCoordinator.DEFAULT_RETRY_DELAY_MS), scheduledDelays)

        // First retry while still stalled: re-schedules without destroying.
        assertEquals(0, coordinator.drainPending())
        assertTrue(destroyed.isEmpty())
        assertEquals(1, coordinator.pendingDestroyCount)
        assertEquals(2, scheduledDelays.size)

        // Backend finishes draining: deferred SwapChain is reclaimed immediately.
        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertEquals(listOf(sc), destroyed)
        assertEquals(0, coordinator.pendingDestroyCount)
        assertFalse(coordinator.hasPendingDestroy)
        assertEquals(1, cancelCalls)
    }

    @Test
    fun `rapid surfaceDestroyed and surfaceCreated while stalled defers creation, coalesces, cancels on destroy, and drains in FIFO order`() {
        var backendDrained = false
        val events = mutableListOf<String>()
        val destroyed = mutableListOf<FakeSwapChain>()
        val scheduledDelays = mutableListOf<Long>()

        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = {
                events += "destroy:${it.id}"
                destroyed += it
            },
            scheduleDeferredDrain = { scheduledDelays += it },
        )

        val sc1 = coordinator.onSurfaceCreated {
            events += "create:win-1"
            FakeSwapChain("win-1")
        }
        assertFalse(coordinator.onSurfaceDestroyed())
        assertEquals(1, coordinator.pendingDestroyCount)
        assertTrue(coordinator.hasPendingDestroy)
        events.clear()

        // User switches back to World tab before backend finished draining sc1: creation must defer.
        val deferredStale = coordinator.onSurfaceCreated {
            events += "create:win-2-stale"
            FakeSwapChain("win-2-stale")
        }
        assertNull("Surface creation must defer while sc1 teardown is pending", deferredStale)
        assertNull(coordinator.windowSwapChain)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertEquals(1, coordinator.pendingDestroyCount)
        assertTrue("Queued creation lambda must not run while stalled", events.isEmpty())

        // Follow-up surfaceChanged / onSurfaceCreated coalesces onto pendingWindowCreate.
        val deferredCoalesced = coordinator.onSurfaceCreated {
            events += "create:win-2-coalesced"
            FakeSwapChain("win-2-coalesced")
        }
        assertNull(deferredCoalesced)
        assertNull(coordinator.windowSwapChain)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertTrue(events.isEmpty())

        // User switches away again before backend drains: queued creation is cancelled while sc1 stays queued.
        assertTrue(coordinator.onSurfaceDestroyed())
        assertNull(coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertEquals(1, coordinator.pendingDestroyCount)
        assertTrue(destroyed.isEmpty())

        // User returns once more while still stalled, then backend drains: sc1 destroys before win-3 creates.
        assertNull(
            coordinator.onSurfaceCreated {
                events += "create:win-3"
                FakeSwapChain("win-3")
            },
        )
        assertTrue(coordinator.hasPendingWindowCreate)

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertEquals(listOf(sc1), destroyed)
        assertEquals(FakeSwapChain("win-3"), coordinator.windowSwapChain)
        assertEquals(listOf("destroy:win-1", "create:win-3"), events)
        assertEquals(0, coordinator.pendingDestroyCount)
        assertFalse(coordinator.hasPendingWindowCreate)

        // When both window and external SwapChains stall on teardown, they drain in FIFO order.
        val sc3 = coordinator.windowSwapChain!!
        val ext1 = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-1") }!!
        backendDrained = false
        assertFalse(coordinator.onSurfaceDestroyed())
        assertFalse(coordinator.onExternalSurfaceDestroyed())
        assertEquals(2, coordinator.pendingDestroyCount)

        backendDrained = true
        assertEquals(2, coordinator.drainPending())
        assertEquals(listOf(sc1, sc3, ext1), destroyed)
        assertEquals(0, coordinator.pendingDestroyCount)
    }

    @Test
    fun `onSurfaceCreated after surfaceDestroyed drains synchronously when backend has already recovered`() {
        var backendDrained = false
        val events = mutableListOf<String>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { events += "destroy:${it.id}" },
        )

        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        assertFalse(coordinator.onSurfaceDestroyed())
        assertEquals(1, coordinator.pendingDestroyCount)
        events.clear()

        // Backend recovers before the next surfaceCreated arrives: drainPending destroys win-1 and
        // completes win-2 synchronously inside onSurfaceCreated.
        backendDrained = true
        val sc2 = coordinator.onSurfaceCreated {
            events += "create:win-2"
            FakeSwapChain("win-2")
        }
        assertEquals(FakeSwapChain("win-2"), sc2)
        assertSame(sc2, coordinator.windowSwapChain)
        assertEquals(0, coordinator.pendingDestroyCount)
        assertFalse(coordinator.hasPendingDestroy)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertEquals(listOf("destroy:win-1", "create:win-2"), events)
    }

    @Test
    fun `onSurfaceCreated defers creation when surfaceDestroyed timed out on post-destroy flush`() {
        val flushResponses = ArrayDeque<Boolean>()
        val events = mutableListOf<String>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = {
                val ok = flushResponses.removeFirst()
                events += "flush:$ok"
                ok
            },
            destroySwapChain = { events += "destroy:${it.id}" },
        )

        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        events.clear()

        // Pre-destroy flush succeeds, destroySwapChain(win-1) runs, post-destroy flush times out.
        flushResponses.addLast(true)
        flushResponses.addLast(false)
        assertFalse(coordinator.onSurfaceDestroyed())
        assertEquals(0, coordinator.pendingDestroyCount)
        assertTrue(coordinator.hasPendingDestroy)

        // New surface arrives while post-destroy flush is still pending and stalled: creation defers.
        flushResponses.addLast(false)
        val deferred = coordinator.onSurfaceCreated {
            events += "create:win-2"
            FakeSwapChain("win-2")
        }
        assertNull("Creation must defer while post-destroy flush is pending", deferred)
        assertNull(coordinator.windowSwapChain)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertTrue("create:win-2" !in events)

        // Once post-destroy flush succeeds, win-2 is created without double-destroying win-1.
        flushResponses.addLast(true)
        assertEquals(0, coordinator.drainPending())
        assertEquals(FakeSwapChain("win-2"), coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingDestroy)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertEquals(
            listOf("flush:true", "destroy:win-1", "flush:false", "flush:false", "flush:true", "create:win-2"),
            events,
        )
    }

    @Test
    fun `duplicate surfaceCreated without surfaceDestroyed retires previous window SwapChain`() {
        val destroyed = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { destroyed += it },
        )

        val sc1 = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        val sc2 = coordinator.onSurfaceCreated { FakeSwapChain("win-2") }

        assertSame(sc2, coordinator.windowSwapChain)
        assertEquals(listOf(sc1), destroyed)
    }

    @Test
    fun `stalled in-place onSurfaceCreated defers creation until drainPending flushes and blocks headless warmup`() {
        var backendDrained = true
        val events = mutableListOf<String>()
        val scheduledDelays = mutableListOf<Long>()
        var cancelCalls = 0
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { timeoutNs ->
                events += "flush:$timeoutNs:$backendDrained"
                backendDrained
            },
            destroySwapChain = { events += "destroy:${it.id}" },
            scheduleDeferredDrain = { scheduledDelays += it },
            cancelDeferredDrain = { cancelCalls++ },
        )

        val sc1 = coordinator.onSurfaceCreated {
            events += "create:win-1"
            FakeSwapChain("win-1")
        }
        assertSame(sc1, coordinator.windowSwapChain)
        events.clear()

        // Backend stalls before an in-place replacement (e.g. Camera Passthrough flag toggle).
        backendDrained = false
        val deferredResult = coordinator.onSurfaceCreated {
            events += "create:win-2"
            FakeSwapChain("win-2")
        }

        assertNull("In-place replacement on a stalled backend must defer creation", deferredResult)
        assertNull("Active windowSwapChain must be cleared while replacement is pending", coordinator.windowSwapChain)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertTrue(coordinator.hasPendingDestroy)
        assertEquals(1, coordinator.pendingDestroyCount)
        assertEquals(listOf(SwapChainLifecycleCoordinator.DEFAULT_RETRY_DELAY_MS), scheduledDelays)
        assertNull(
            "Headless warmup must stay blocked while window replacement is pending",
            coordinator.ensureHeadlessSwapChain {
                events += "create:headless"
                FakeSwapChain("headless")
            },
        )
        assertTrue("Replacement SwapChain must not be created before prior teardown drains", "create:win-2" !in events)

        // Retry while still stalled keeps win-1 queued and does not run win-2 creation.
        assertEquals(0, coordinator.drainPending())
        assertNull(coordinator.windowSwapChain)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertEquals(1, coordinator.pendingDestroyCount)
        assertTrue("create:win-2" !in events)

        // Backend drains: win-1 is destroyed and flushed strictly before win-2 is created.
        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertEquals(FakeSwapChain("win-2"), coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertFalse(coordinator.hasPendingDestroy)
        assertEquals(0, coordinator.pendingDestroyCount)
        assertEquals(1, cancelCalls)

        val destroyTimeout = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS
        val probeTimeout = SwapChainLifecycleCoordinator.DEFAULT_PROBE_FLUSH_TIMEOUT_NS
        assertEquals(
            listOf(
                "flush:$destroyTimeout:false",
                "flush:$probeTimeout:false",
                "flush:$probeTimeout:true",
                "destroy:win-1",
                "flush:$probeTimeout:true",
                "create:win-2",
            ),
            events,
        )
    }

    @Test
    fun `stalled in-place onExternalSurfaceCreated defers creation until drainPending flushes and blocks headless warmup`() {
        var backendDrained = true
        val events = mutableListOf<String>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { events += "destroy:${it.id}" },
        )

        val ext1 = coordinator.onExternalSurfaceCreated {
            events += "create:ext-1"
            FakeSwapChain("ext-1")
        }
        assertSame(ext1, coordinator.externalSwapChain)
        events.clear()

        backendDrained = false
        val deferred = coordinator.onExternalSurfaceCreated {
            events += "create:ext-2"
            FakeSwapChain("ext-2")
        }
        assertNull(deferred)
        assertNull(coordinator.externalSwapChain)
        assertTrue(coordinator.hasPendingExternalCreate)
        assertEquals(1, coordinator.pendingDestroyCount)
        assertNull(
            "Headless warmup must stay blocked while external replacement is pending",
            coordinator.ensureHeadlessSwapChain { FakeSwapChain("headless") },
        )
        assertTrue("ext-2 must not be created while ext-1 is still pending destroy", events.isEmpty())

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertEquals(FakeSwapChain("ext-2"), coordinator.externalSwapChain)
        assertFalse(coordinator.hasPendingExternalCreate)
        assertEquals(listOf("destroy:ext-1", "create:ext-2"), events)
    }

    @Test
    fun `in-place replacement drains pre-existing pendingDestroy with destroy timeout on healthy backend and defers in FIFO order when stalled`() {
        var backendDrained = false
        val events = mutableListOf<String>()
        val flushTimeouts = mutableListOf<Long>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { timeoutNs ->
                flushTimeouts += timeoutNs
                events += "flush:$timeoutNs:$backendDrained"
                backendDrained
            },
            destroySwapChain = { events += "destroy:${it.id}" },
        )

        // Seed an active window SwapChain and a pre-existing pendingDestroy entry (from an external surface).
        backendDrained = true
        val win1 = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        val _ = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-0") }
        backendDrained = false
        assertFalse(coordinator.onExternalSurfaceDestroyed())
        assertSame(win1, coordinator.windowSwapChain)
        assertEquals(1, coordinator.pendingDestroyCount)

        // Case 1: Backend recovers before in-place replacement; pendingDestroy drains with surfaceDestroyFlushTimeoutNanos first.
        backendDrained = true
        events.clear()
        flushTimeouts.clear()
        val win2 = coordinator.onSurfaceCreated {
            events += "create:win-2"
            FakeSwapChain("win-2")
        }
        assertEquals(FakeSwapChain("win-2"), win2)
        assertSame(win2, coordinator.windowSwapChain)
        assertEquals(0, coordinator.pendingDestroyCount)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertTrue(
            "Pre-existing pendingDestroy drain must use surfaceDestroyFlushTimeoutNanos",
            flushTimeouts.all { it == SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS },
        )
        assertEquals(
            listOf("destroy:ext-0", "destroy:win-1", "create:win-2"),
            events.filterNot { it.startsWith("flush:") },
        )

        // Case 2: Pre-existing pendingDestroy while backend remains stalled queues win-2 behind ext-old in FIFO order.
        val _ = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-old") }
        backendDrained = false
        assertFalse(coordinator.onExternalSurfaceDestroyed())
        assertEquals(1, coordinator.pendingDestroyCount)
        events.clear()

        val deferred = coordinator.onSurfaceCreated {
            events += "create:win-3"
            FakeSwapChain("win-3")
        }
        assertNull(deferred)
        assertNull(coordinator.windowSwapChain)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertEquals(2, coordinator.pendingDestroyCount)
        assertTrue("create:win-3" !in events)

        backendDrained = true
        assertEquals(2, coordinator.drainPending())
        assertEquals(FakeSwapChain("win-3"), coordinator.windowSwapChain)
        assertEquals(
            listOf("destroy:ext-old", "destroy:win-2", "create:win-3"),
            events.filterNot { it.startsWith("flush:") },
        )
    }

    @Test
    fun `post-destroy flush timeout defers replacement creation without double-destroying previous SwapChain`() {
        val flushResponses = ArrayDeque<Boolean>()
        val events = mutableListOf<String>()
        val scheduledDelays = mutableListOf<Long>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = {
                val ok = flushResponses.removeFirst()
                events += "flush:$ok"
                ok
            },
            destroySwapChain = { events += "destroy:${it.id}" },
            scheduleDeferredDrain = { scheduledDelays += it },
        )

        val sc1 = coordinator.onSurfaceCreated {
            events += "create:win-1"
            FakeSwapChain("win-1")
        }
        assertSame(sc1, coordinator.windowSwapChain)
        events.clear()

        // Pre-destroy flush succeeds, destroySwapChain(win-1) runs, post-destroy flush times out.
        flushResponses.addLast(true)
        flushResponses.addLast(false)
        val deferred = coordinator.onSurfaceCreated {
            events += "create:win-2"
            FakeSwapChain("win-2")
        }

        assertNull("Post-destroy flush timeout must defer replacement creation", deferred)
        assertNull(coordinator.windowSwapChain)
        assertEquals(0, coordinator.pendingDestroyCount)
        assertTrue("Coordinator must track pending post-destroy flush", coordinator.hasPendingDestroy)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertTrue(coordinator.hasAnySwapChain)
        assertEquals(listOf(SwapChainLifecycleCoordinator.DEFAULT_RETRY_DELAY_MS), scheduledDelays)
        assertEquals(listOf("flush:true", "destroy:win-1", "flush:false"), events)

        // First drain retry: post-destroy flush still fails; must not destroy win-1 again or create win-2.
        flushResponses.addLast(false)
        assertEquals(0, coordinator.drainPending())
        assertNull(coordinator.windowSwapChain)
        assertTrue(coordinator.hasPendingDestroy)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertEquals(listOf("flush:true", "destroy:win-1", "flush:false", "flush:false"), events)

        // Second drain retry: post-destroy flush succeeds; win-2 is created now without re-destroying win-1.
        flushResponses.addLast(true)
        assertEquals(0, coordinator.drainPending())
        assertEquals(FakeSwapChain("win-2"), coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingDestroy)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertEquals(
            listOf("flush:true", "destroy:win-1", "flush:false", "flush:false", "flush:true", "create:win-2"),
            events,
        )
    }

    @Test
    fun `coalesced in-place onSurfaceCreated calls while stalled run only the latest creation lambda`() {
        var backendDrained = true
        val created = mutableListOf<String>()
        val destroyed = mutableListOf<String>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { destroyed += it.id },
        )

        val _ = coordinator.onSurfaceCreated {
            created += "default-1"
            FakeSwapChain("default-1")
        }
        created.clear()

        // User toggles Camera Passthrough ON then OFF while backend is stalled.
        backendDrained = false
        assertNull(
            coordinator.onSurfaceCreated {
                created += "transparent-stale"
                FakeSwapChain("transparent-stale")
            },
        )
        assertNull(
            coordinator.onSurfaceCreated {
                created += "default-latest"
                FakeSwapChain("default-latest")
            },
        )
        assertTrue("Neither queued lambda may run while stalled", created.isEmpty())
        assertEquals(1, coordinator.pendingDestroyCount)

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertEquals(listOf("default-1"), destroyed)
        assertEquals(listOf("default-latest"), created)
        assertEquals(FakeSwapChain("default-latest"), coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingWindowCreate)
    }

    @Test
    fun `surfaceDestroyed, externalSurfaceDestroyed, destroyAll, and abandonAll cancel queued replacement lambdas`() {
        var backendDrained = true
        val created = mutableListOf<String>()
        val destroyed = mutableListOf<String>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { destroyed += it.id },
        )

        // 1. onSurfaceDestroyed cancels queued window replacement while preserving pending destroy of win-1.
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        backendDrained = false
        assertNull(
            coordinator.onSurfaceCreated {
                created += "win-cancelled"
                FakeSwapChain("win-cancelled")
            },
        )
        assertTrue(coordinator.hasPendingWindowCreate)
        assertTrue(coordinator.onSurfaceDestroyed())
        assertFalse(coordinator.hasPendingWindowCreate)

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertNull(coordinator.windowSwapChain)
        assertTrue("Cancelled window creation lambda must never run", created.isEmpty())
        assertEquals(listOf("win-1"), destroyed)

        // 2. onExternalSurfaceDestroyed cancels queued external replacement.
        val _ = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-1") }
        backendDrained = false
        assertNull(
            coordinator.onExternalSurfaceCreated {
                created += "ext-cancelled"
                FakeSwapChain("ext-cancelled")
            },
        )
        assertTrue(coordinator.hasPendingExternalCreate)
        assertTrue(coordinator.onExternalSurfaceDestroyed())
        assertFalse(coordinator.hasPendingExternalCreate)

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertNull(coordinator.externalSwapChain)
        assertTrue("Cancelled external creation lambda must never run", created.isEmpty())
        assertEquals(listOf("win-1", "ext-1"), destroyed)

        // 3. destroyAll clears queued replacements and destroys pending SwapChains.
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-2") }
        backendDrained = false
        assertNull(
            coordinator.onSurfaceCreated {
                created += "win-destroyAll"
                FakeSwapChain("win-destroyAll")
            },
        )
        coordinator.destroyAll()
        assertFalse(coordinator.hasPendingWindowCreate)
        assertFalse(coordinator.hasPendingDestroy)
        backendDrained = true
        assertEquals(0, coordinator.drainPending())
        assertTrue(created.isEmpty())
        assertEquals(listOf("win-1", "ext-1", "win-2"), destroyed)

        // 4. abandonAll clears queued replacements without destroying anything.
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-3") }
        backendDrained = false
        assertNull(
            coordinator.onSurfaceCreated {
                created += "win-abandonAll"
                FakeSwapChain("win-abandonAll")
            },
        )
        coordinator.abandonAll()
        assertFalse(coordinator.hasPendingWindowCreate)
        assertFalse(coordinator.hasPendingDestroy)
        assertFalse(coordinator.hasAnySwapChain)
        backendDrained = true
        assertEquals(0, coordinator.drainPending())
        assertTrue(created.isEmpty())
        assertEquals(listOf("win-1", "ext-1", "win-2"), destroyed)
    }

    @Test
    fun `deferred creation lambda returning null when surface becomes invalid leaves SwapChain null`() {
        var backendDrained = true
        var surfaceStillValid = true
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = {},
        )

        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        backendDrained = false
        assertNull(
            coordinator.onSurfaceCreated {
                if (surfaceStillValid) FakeSwapChain("win-2") else null
            },
        )

        surfaceStillValid = false
        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertNull("Invalidated surface must decline deferred SwapChain creation", coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingWindowCreate)
    }

    @Test
    fun `headless SwapChain is created lazily only when window SwapChain is absent and retired safely`() {
        var backendDrained = true
        val destroyed = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { destroyed += it },
        )

        val win1 = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        assertNull(
            "Headless SwapChain must not be created while window SwapChain is active",
            coordinator.ensureHeadlessSwapChain { FakeSwapChain("headless-should-not-exist") },
        )

        assertTrue(coordinator.onSurfaceDestroyed())
        assertEquals(listOf(win1), destroyed)
        assertNull(coordinator.headlessSwapChain)

        val headless = coordinator.ensureHeadlessSwapChain { FakeSwapChain("headless-1") }
        assertEquals(FakeSwapChain("headless-1"), headless)
        assertSame(headless, coordinator.headlessSwapChain)

        // Returning to World tab when backend is temporarily busy defers headless destruction
        // and queues window SwapChain creation until the backend drains.
        backendDrained = false
        val win2 = coordinator.onSurfaceCreated { FakeSwapChain("win-2") }
        assertNull("Window creation must defer while headless teardown is pending", win2)
        assertNull(coordinator.windowSwapChain)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertNull(coordinator.headlessSwapChain)
        assertEquals(1, coordinator.pendingDestroyCount)

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertEquals(listOf(win1, headless), destroyed)
        assertEquals(FakeSwapChain("win-2"), coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingWindowCreate)
    }

    @Test
    fun `destroyAll cancels scheduled drains and destroys active headless, window, and pending SwapChains`() {
        var cancelCalls = 0
        val destroyed = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { false },
            destroySwapChain = { destroyed += it },
            cancelDeferredDrain = { cancelCalls++ },
        )

        val sc1 = coordinator.onSurfaceCreated { FakeSwapChain("win-pending") }!!
        assertFalse(coordinator.onSurfaceDestroyed())
        val headless = coordinator.ensureHeadlessSwapChain { FakeSwapChain("headless-live") }!!
        val sc2 = coordinator.onSurfaceCreated { FakeSwapChain("win-deferred") }
        // headless moved to pendingDestroy and win-deferred was queued behind pending teardown.
        assertNull(sc2)
        assertTrue(coordinator.hasPendingWindowCreate)
        assertEquals(2, coordinator.pendingDestroyCount)

        coordinator.destroyAll()

        assertEquals(1, cancelCalls)
        assertNull(coordinator.windowSwapChain)
        assertNull(coordinator.headlessSwapChain)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertEquals(0, coordinator.pendingDestroyCount)
        assertEquals(setOf(sc1, headless), destroyed.toSet())
        assertEquals(2, destroyed.size)
    }

    @Test
    fun `drainPending flushes after destroying queued SwapChains`() {
        var backendDrained = false
        val events = mutableListOf<String>()

        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { timeoutNs ->
                events += "flush:$timeoutNs"
                backendDrained
            },
            destroySwapChain = { events += "destroy:${it.id}" },
        )

        coordinator.onSurfaceCreated { FakeSwapChain("win-queued") }
        assertFalse(coordinator.onSurfaceDestroyed())
        events.clear()

        backendDrained = true
        val probeTimeout = SwapChainLifecycleCoordinator.DEFAULT_PROBE_FLUSH_TIMEOUT_NS
        assertEquals(1, coordinator.drainPending())
        assertEquals(
            listOf("flush:$probeTimeout", "destroy:win-queued", "flush:$probeTimeout"),
            events,
        )
    }

    @Test
    fun `default surfaceDestroyed flush timeout stays well below Android 5s input ANR threshold`() {
        assertTrue(
            "surfaceDestroyed flush budget must be positive",
            SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS > 0L,
        )
        assertTrue(
            "combined pre+post surfaceDestroyed flush budget must stay strictly below 2.5s (half of 5s ANR limit)",
            SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS * 2L <= 2_500_000_000L,
        )
    }

    @Test
    fun `worldRenderer guards attach teardown, surfaceChanged dimensions, and windowed doFrame surface readiness`() {
        val src = loadPackage("world", "app.linkpoint.viewer.world")

        val attachStart = src.indexOf("fun attach(sv: WorldSurfaceView) {")
        val attachEnd = src.indexOf("fun attachExternalDisplay(", startIndex = attachStart)
        assertTrue("attach() located", attachStart in 0 until attachEnd)
        val attachBody = src.substring(attachStart, attachEnd)
        assertTrue(
            "attach() delegates surface replacement and callback deduplication to SurfaceCallbackPolicy.attach",
            attachBody.contains("SurfaceCallbackPolicy.attach("),
        )
        assertTrue(
            "attach() resets surfaceFrameRateApplier when detaching previous surface",
            attachBody.contains("surfaceFrameRateApplier.reset()"),
        )
        assertTrue(
            "attach() tears down previous surface SwapChain via swapChainCoordinator.onSurfaceDestroyed()",
            attachBody.contains("swapChainCoordinator.onSurfaceDestroyed()"),
        )
        assertTrue(
            "attach() resets viewport dimensions when detaching previous surface",
            attachBody.contains("viewportWidth = 0") && attachBody.contains("viewportHeight = 0"),
        )

        val changedStart = src.indexOf("\n    fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {")
        val destroyedStart = src.indexOf("\n    fun surfaceDestroyed(holder: SurfaceHolder) {")
        assertTrue("surfaceChanged() located", changedStart in 0 until destroyedStart)
        val changedBody = src.substring(changedStart, destroyedStart)
        val nonPositiveGuardAt = changedBody.indexOf("if (width <= 0 || height <= 0)")
        val viewportAssignAt = changedBody.indexOf("view.viewport = Viewport(0, 0, width, height)")
        assertTrue(
            "surfaceChanged guards non-positive dimensions before configuring Filament viewport",
            nonPositiveGuardAt in 0 until viewportAssignAt,
        )
        val nonPositiveGuardBody = changedBody.substring(nonPositiveGuardAt, viewportAssignAt)
        assertTrue(
            "surfaceChanged clears viewportWidth and viewportHeight when dimensions are non-positive",
            nonPositiveGuardBody.contains("viewportWidth = 0") &&
                nonPositiveGuardBody.contains("viewportHeight = 0"),
        )

        val doFrameStart = src.indexOf("\n    fun doFrame(frameTimeNanos: Long) {")
        val doFrameEnd = src.indexOf("private fun recordSkippedFrameTelemetry(", startIndex = doFrameStart)
        assertTrue("doFrame() located", doFrameStart in 0 until doFrameEnd)
        val doFrameBody = src.substring(doFrameStart, doFrameEnd)
        val visibilityCheckAt = doFrameBody.indexOf("it.isVisible")
        val validCheckAt = doFrameBody.indexOf("it.holder.surface?.isValid == true")
        val viewportCheckAt = doFrameBody.indexOf("viewportWidth <= 0 || viewportHeight <= 0")
        val beginFrameAt = doFrameBody.indexOf("if (renderer.beginFrame(sc, frameTimeNanos))")
        assertTrue(
            "doFrame checks attachedSurface visibility before renderer.beginFrame(sc, ...)",
            visibilityCheckAt in 0 until beginFrameAt,
        )
        assertTrue(
            "doFrame checks attachedSurface.holder.surface?.isValid before renderer.beginFrame(sc, ...)",
            validCheckAt in 0 until beginFrameAt,
        )
        assertTrue(
            "doFrame checks positive viewportWidth/viewportHeight before renderer.beginFrame(sc, ...)",
            viewportCheckAt in 0 until beginFrameAt,
        )
    }

    @Test
    fun `worldRenderer routes surface teardown through SwapChainLifecycleCoordinator and gates update on beginFrame`() {
        val src = loadPackage("world", "app.linkpoint.viewer.world")

        val destroyedStart = src.indexOf("\n    fun surfaceDestroyed(holder: SurfaceHolder) {")
        val doFrameStart = src.indexOf("\n    fun doFrame(frameTimeNanos: Long) {")
        assertTrue("surfaceDestroyed and doFrame located", destroyedStart in 0 until doFrameStart)
        val surfaceDestroyedBody = src.substring(destroyedStart, doFrameStart)

        assertTrue(
            "surfaceDestroyed delegates to swapChainCoordinator.onSurfaceDestroyed()",
            surfaceDestroyedBody.contains("swapChainCoordinator.onSurfaceDestroyed()"),
        )
        assertFalse(
            "surfaceDestroyed must not call unbounded engine.destroySwapChain directly",
            surfaceDestroyedBody.contains("engine.destroySwapChain("),
        )
        assertFalse(
            "surfaceDestroyed must not eagerly create headless SwapChain during teardown",
            surfaceDestroyedBody.contains("engine.createSwapChain("),
        )

        val doFrameEnd = src.indexOf("private fun recordSkippedFrameTelemetry(", startIndex = doFrameStart)
        assertTrue("doFrame body located", doFrameEnd > doFrameStart)
        val doFrameBody = src.substring(doFrameStart, doFrameEnd)

        val windowBeginIdx = doFrameBody.indexOf("if (renderer.beginFrame(sc, frameTimeNanos))")
        val windowUpdateIdx = doFrameBody.indexOf("update(dt, frameTimeNanos)", startIndex = windowBeginIdx)
        val finallyEndIdx = doFrameBody.indexOf("renderer.endFrame()", startIndex = windowUpdateIdx)
        assertTrue(
            "Windowed doFrame must gate update() inside renderer.beginFrame(sc, ...) and balance with endFrame()",
            windowBeginIdx >= 0 && windowUpdateIdx > windowBeginIdx && finallyEndIdx > windowUpdateIdx,
        )
        assertTrue(
            "doFrame reports GPU backpressure when beginFrame returns false",
            doFrameBody.contains("framePacing.recordSkippedFrame("),
        )

        val destroyStart = src.indexOf("override fun destroy()")
        assertTrue("destroy() located", destroyStart >= 0)
        val destroyBody = src.substring(destroyStart)
        assertTrue(
            "destroy() detaches SurfaceHolder.Callback from attachedSurface",
            destroyBody.contains("attachedSurface?.holder?.removeCallback(this)"),
        )
        assertTrue(
            "destroy() tears down all SwapChains via swapChainCoordinator.destroyAll()",
            destroyBody.contains("swapChainCoordinator.destroyAll()"),
        )
    }

    @Test
    fun `stale surfaceCreated, surfaceChanged, and surfaceDestroyed from replaced holder leave active SwapChain and viewport intact`() {
        class FakeHolder(val name: String) {
            var callbackCount: Int = 0
        }
        class FakeSurfaceView(val holder: FakeHolder)

        val destroyedSwapChains = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { destroyedSwapChains += it },
        )

        var attachedSurface: FakeSurfaceView? = null
        var destroyed = false
        var viewportWidth = 0
        var viewportHeight = 0
        var swapChainSeq = 0

        fun attach(sv: FakeSurfaceView) {
            SurfaceCallbackPolicy.attach(
                previousSurface = attachedSurface,
                newSurface = sv,
                holderOf = { it.holder },
                removeCallback = { h -> if (h.callbackCount > 0) h.callbackCount-- },
                addCallback = { h -> h.callbackCount++ },
                onReplaceSurface = {
                    val _ = coordinator.onSurfaceDestroyed()
                    viewportWidth = 0
                    viewportHeight = 0
                },
                onAttachSurface = { next -> attachedSurface = next },
            )
        }

        fun surfaceCreated(holder: FakeHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            val _ = coordinator.onSurfaceCreated { FakeSwapChain("${holder.name}-${++swapChainSeq}") }
        }

        fun surfaceChanged(holder: FakeHolder, width: Int, height: Int) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            if (width <= 0 || height <= 0) {
                viewportWidth = 0
                viewportHeight = 0
                return
            }
            viewportWidth = width
            viewportHeight = height
        }

        fun surfaceDestroyed(holder: FakeHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            val _ = coordinator.onSurfaceDestroyed()
        }

        val holderA = FakeHolder("A")
        val holderB = FakeHolder("B")
        val viewA = FakeSurfaceView(holderA)
        val viewB = FakeSurfaceView(holderB)

        attach(viewA)
        surfaceCreated(holderA)
        surfaceChanged(holderA, 1080, 1920)
        val scA = coordinator.windowSwapChain!!
        assertEquals(1, holderA.callbackCount)
        assertEquals(1080, viewportWidth)
        assertEquals(1920, viewportHeight)

        // Repeated attach with the same view must not tear down the active SwapChain or duplicate callbacks.
        attach(viewA)
        assertSame(scA, coordinator.windowSwapChain)
        assertEquals(1, holderA.callbackCount)
        assertTrue(destroyedSwapChains.isEmpty())
        assertEquals(1080, viewportWidth)
        assertEquals(1920, viewportHeight)

        // Compose replaces viewA with viewB: old callback is removed and old SwapChain is torn down.
        attach(viewB)
        assertEquals(0, holderA.callbackCount)
        assertEquals(1, holderB.callbackCount)
        assertNull(coordinator.windowSwapChain)
        assertEquals(listOf(scA), destroyedSwapChains)
        assertEquals(0, viewportWidth)
        assertEquals(0, viewportHeight)

        // Active holderB creates and sizes its SwapChain.
        surfaceCreated(holderB)
        surfaceChanged(holderB, 1440, 2560)
        val scB = coordinator.windowSwapChain!!
        assertEquals("B-2", scB.id)
        assertEquals(1440, viewportWidth)
        assertEquals(2560, viewportHeight)

        // Stale surfaceCreated, surfaceChanged, and surfaceDestroyed from holderA are all ignored.
        surfaceCreated(holderA)
        assertSame(scB, coordinator.windowSwapChain)
        assertEquals(listOf(scA), destroyedSwapChains)

        surfaceChanged(holderA, 640, 480)
        assertEquals(1440, viewportWidth)
        assertEquals(2560, viewportHeight)

        surfaceDestroyed(holderA)
        assertSame(scB, coordinator.windowSwapChain)
        assertEquals(listOf(scA), destroyedSwapChains)

        // After destroy() clears attachedSurface and marks destroyed=true, callbacks from holderB are ignored.
        destroyed = true
        attachedSurface = null
        surfaceCreated(holderB)
        surfaceChanged(holderB, 800, 600)
        surfaceDestroyed(holderB)
        assertSame(scB, coordinator.windowSwapChain)
        assertEquals(1440, viewportWidth)
        assertEquals(2560, viewportHeight)
        assertEquals(listOf(scA), destroyedSwapChains)
    }

    @Test
    fun `externalSwapChain creation, synchronous teardown, and bounded pre-post flush`() {
        val events = mutableListOf<String>()
        val destroyed = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { timeoutNs ->
                events += "flush:$timeoutNs"
                true
            },
            destroySwapChain = {
                events += "destroy:${it.id}"
                destroyed += it
            },
        )

        val win = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        val ext = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-1") }
        assertSame(win, coordinator.windowSwapChain)
        assertSame(ext, coordinator.externalSwapChain)

        val destroyedSync = coordinator.onExternalSurfaceDestroyed()
        assertTrue("Normal external surface teardown should complete synchronously", destroyedSync)
        assertNull("externalSwapChain must be cleared immediately", coordinator.externalSwapChain)
        assertSame("Primary windowSwapChain must remain untouched", win, coordinator.windowSwapChain)
        assertEquals(listOf(ext), destroyed)
        val expectedTimeout = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS
        assertEquals(
            listOf("flush:$expectedTimeout", "destroy:ext-1", "flush:$expectedTimeout"),
            events,
        )
    }

    @Test
    fun `externalSwapChain defers teardown on stalled backend and suppresses headless warmup while active`() {
        var backendDrained = false
        val destroyed = mutableListOf<FakeSwapChain>()
        val scheduledDelays = mutableListOf<Long>()

        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { destroyed += it },
            scheduleDeferredDrain = { scheduledDelays += it },
        )

        val ext1 = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-stalled") }
        assertNull(
            "Headless SwapChain must not be created while externalSwapChain is active",
            coordinator.ensureHeadlessSwapChain { FakeSwapChain("headless-should-not-exist") },
        )

        assertFalse("Stalled backend must defer externalSwapChain destruction", coordinator.onExternalSurfaceDestroyed())
        assertNull(coordinator.externalSwapChain)
        assertEquals(1, coordinator.pendingDestroyCount)
        assertEquals(listOf(SwapChainLifecycleCoordinator.DEFAULT_RETRY_DELAY_MS), scheduledDelays)
        assertTrue(destroyed.isEmpty())

        // Reconnect external display before backend finishes draining ext1: creation defers until drain completes.
        val deferredExt2 = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-live") }
        assertNull("External creation must defer while ext1 teardown is pending", deferredExt2)
        assertNull(coordinator.externalSwapChain)
        assertTrue(coordinator.hasPendingExternalCreate)
        assertEquals(1, coordinator.pendingDestroyCount)
        assertNull(
            "Headless SwapChain must stay blocked while external creation is pending",
            coordinator.ensureHeadlessSwapChain { FakeSwapChain("headless-should-not-exist") },
        )

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertEquals(listOf(ext1), destroyed)
        val ext2 = coordinator.externalSwapChain
        assertEquals(FakeSwapChain("ext-live"), ext2)
        assertFalse(coordinator.hasPendingExternalCreate)

        coordinator.destroyAll()
        assertNull(coordinator.externalSwapChain)
        assertEquals(listOf(ext1, ext2), destroyed)
    }

    @Test
    fun `destroying non-matching SwapChain preserves firstFrameCallbackSwapChain`() {
        val events = mutableListOf<String>()
        val tracker = FirstFrameSwapChainCallbackTracker<FakeSwapChain>(
            attachCallback = { events += "attach:${it.id}" },
            detachCallback = { events += "detach:${it.id}" },
            cancelPendingRunnable = { events += "cancel" },
        )
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { sc ->
                val _ = tracker.clearIfMatches(sc)
                events += "destroy:${sc.id}"
            },
        )

        val win = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }!!
        val ext = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-1") }!!
        tracker.attachIfNeeded(win)
        assertSame(win, tracker.activeSwapChain)
        events.clear()

        // Destroying the external SwapChain must NOT clear the callback registered on primary window SwapChain.
        assertTrue(coordinator.onExternalSurfaceDestroyed())
        assertSame("Primary window first-frame callback must stay intact", win, tracker.activeSwapChain)
        assertEquals(listOf("destroy:ext-1"), events)

        // Conversely, registering callback on external SwapChain and destroying primary window preserves external callback.
        val ext2 = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-2") }!!
        tracker.attachIfNeeded(ext2)
        assertSame(ext2, tracker.activeSwapChain)
        events.clear()

        assertTrue(coordinator.onSurfaceDestroyed())
        assertSame("External first-frame callback must stay intact when primary is destroyed", ext2, tracker.activeSwapChain)
        assertEquals(listOf("destroy:win-1"), events)
    }

    @Test
    fun `destroying matching SwapChain clears first-frame callback before native destruction on every retirement path`() {
        var backendDrained = true
        val events = mutableListOf<String>()
        val tracker = FirstFrameSwapChainCallbackTracker<FakeSwapChain>(
            attachCallback = { events += "attach:${it.id}" },
            detachCallback = { events += "detach:${it.id}" },
            cancelPendingRunnable = { events += "cancel" },
        )
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { sc ->
                val _ = tracker.clearIfMatches(sc)
                events += "destroy:${sc.id}"
            },
        )

        // 1. Synchronous primary teardown (surfaceDestroyed / attach onReplaceSurface)
        val win1 = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }!!
        tracker.attachIfNeeded(win1)
        events.clear()
        assertTrue(coordinator.onSurfaceDestroyed())
        assertNull(tracker.activeSwapChain)
        assertEquals(listOf("cancel", "detach:win-1", "destroy:win-1"), events)

        // 2. Synchronous external teardown (detachExternalDisplay / externalSurfaceCallback.surfaceDestroyed)
        val ext1 = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-1") }!!
        tracker.attachIfNeeded(ext1)
        events.clear()
        assertTrue(coordinator.onExternalSurfaceDestroyed())
        assertNull(tracker.activeSwapChain)
        assertEquals(listOf("cancel", "detach:ext-1", "destroy:ext-1"), events)

        // 3. Replacement on external surfaceCreated / attachExternalDisplay
        val ext2 = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-2") }!!
        tracker.attachIfNeeded(ext2)
        events.clear()
        val ext3 = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-3") }!!
        assertNull(tracker.activeSwapChain)
        assertEquals(listOf("cancel", "detach:ext-2", "destroy:ext-2"), events)

        // 4. Deferred teardown via drainPending when backend is stalled
        tracker.attachIfNeeded(ext3)
        backendDrained = false
        events.clear()
        assertFalse(coordinator.onExternalSurfaceDestroyed())
        assertSame("Callback remains attached until native SwapChain is actually destroyed", ext3, tracker.activeSwapChain)
        assertTrue(events.isEmpty())

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertNull(tracker.activeSwapChain)
        assertEquals(listOf("cancel", "detach:ext-3", "destroy:ext-3"), events)

        // 5. Final teardown via destroyAll()
        val win2 = coordinator.onSurfaceCreated { FakeSwapChain("win-2") }!!
        tracker.attachIfNeeded(win2)
        events.clear()
        coordinator.destroyAll()
        assertNull(tracker.activeSwapChain)
        assertEquals(listOf("cancel", "detach:win-2", "destroy:win-2"), events)
    }

    @Test
    fun `shouldRunHeadlessBackgroundWarmup suppresses pbuffer creation while a visible surface is attached`() {
        assertFalse(
            "Visible attached surface awaiting surfaceCreated must not spin up a headless SwapChain",
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = true,
                effectiveBatterySaver = false,
                hasVisibleAttachedSurface = true,
            ),
        )
        assertTrue(
            "Background warmup should run when enabled, not in battery saver, and no visible surface is attached",
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = true,
                effectiveBatterySaver = false,
                hasVisibleAttachedSurface = false,
            ),
        )
        assertFalse(
            "Background warmup must stay disabled when backgroundWarmupEnabled is false",
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = false,
                effectiveBatterySaver = false,
                hasVisibleAttachedSurface = false,
            ),
        )
        assertFalse(
            "Background warmup must stay disabled under battery saver",
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = true,
                effectiveBatterySaver = true,
                hasVisibleAttachedSurface = false,
            ),
        )
    }

    @Test
    fun `hasAnySwapChain reflects active window, external, headless, and pending-destroy SwapChains`() {
        var backendDrained = true
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = {},
        )

        assertFalse("Fresh coordinator should report no SwapChains", coordinator.hasAnySwapChain)

        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        assertTrue("Active window SwapChain must set hasAnySwapChain", coordinator.hasAnySwapChain)

        assertTrue(coordinator.onSurfaceDestroyed())
        assertFalse("Synchronous teardown should clear hasAnySwapChain", coordinator.hasAnySwapChain)

        val _ = coordinator.ensureHeadlessSwapChain { FakeSwapChain("headless-1") }
        assertTrue("Active headless SwapChain must set hasAnySwapChain", coordinator.hasAnySwapChain)

        backendDrained = false
        assertFalse(coordinator.retireHeadlessSwapChain())
        assertTrue("Deferred pending-destroy SwapChain must keep hasAnySwapChain true", coordinator.hasAnySwapChain)

        coordinator.destroyAll()
        assertFalse("destroyAll must clear hasAnySwapChain", coordinator.hasAnySwapChain)
    }

    @Test
    fun `abandonAll cancels scheduled drains and clears SwapChains without calling destroySwapChain`() {
        var cancelCalls = 0
        val destroyed = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { false },
            destroySwapChain = { destroyed += it },
            cancelDeferredDrain = { cancelCalls++ },
        )

        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-pending") }
        assertFalse(coordinator.onSurfaceDestroyed())
        val _ = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-live") }
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-live") }
        assertTrue(coordinator.hasAnySwapChain)
        assertEquals(1, coordinator.pendingDestroyCount)

        coordinator.abandonAll()

        assertEquals(1, cancelCalls)
        assertNull(coordinator.windowSwapChain)
        assertNull(coordinator.externalSwapChain)
        assertNull(coordinator.headlessSwapChain)
        assertEquals(0, coordinator.pendingDestroyCount)
        assertFalse(coordinator.hasAnySwapChain)
        assertTrue("abandonAll must never call destroySwapChain on a wedged backend", destroyed.isEmpty())
    }

    @Test
    fun `finishFilamentEngineDestroyBounded runs full synchronous teardown when backend flushes cleanly`() {
        val events = mutableListOf<String>()
        val completed = finishFilamentEngineDestroyBounded(
            initialBackendFlushed = true,
            hasAnySwapChain = true,
            flushAllTextures = { events += "flushAllTextures" },
            destroyAllSwapChains = { events += "destroyAllSwapChains" },
            abandonAllSwapChains = { events += "abandonAllSwapChains" },
            flushAfterSwapChainDestroy = {
                events += "flushAfterSwapChainDestroy"
                true
            },
            releaseScratchBuffers = { events += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { events += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> events += "abandon:$stage" },
        )

        assertTrue("Healthy backend must complete full teardown", completed)
        assertEquals(
            listOf(
                "flushAllTextures",
                "destroyAllSwapChains",
                "flushAfterSwapChainDestroy",
                "releaseScratchBuffers",
                "destroyEngineAndCoreHandles",
            ),
            events,
        )
    }

    @Test
    fun `finishFilamentEngineDestroyBounded abandons SwapChains and skips blocking destroy calls on initial flush timeout`() {
        val events = mutableListOf<String>()
        val completed = finishFilamentEngineDestroyBounded(
            initialBackendFlushed = false,
            hasAnySwapChain = true,
            flushAllTextures = { events += "flushAllTextures" },
            destroyAllSwapChains = { events += "destroyAllSwapChains" },
            abandonAllSwapChains = { events += "abandonAllSwapChains" },
            flushAfterSwapChainDestroy = {
                events += "flushAfterSwapChainDestroy"
                true
            },
            releaseScratchBuffers = { events += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { events += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> events += "abandon:$stage" },
        )

        assertFalse("Timed-out backend must abandon synchronous teardown instead of wedging", completed)
        assertEquals(
            listOf(
                "abandonAllSwapChains",
                "releaseScratchBuffers",
                "abandon:initial-flush-timeout",
            ),
            events,
        )
    }

    @Test
    fun `finishFilamentEngineDestroyBounded skips engine destroy when post-swapchain flush times out`() {
        val events = mutableListOf<String>()
        val completed = finishFilamentEngineDestroyBounded(
            initialBackendFlushed = true,
            hasAnySwapChain = true,
            flushAllTextures = { events += "flushAllTextures" },
            destroyAllSwapChains = { events += "destroyAllSwapChains" },
            abandonAllSwapChains = { events += "abandonAllSwapChains" },
            flushAfterSwapChainDestroy = {
                events += "flushAfterSwapChainDestroy"
                false
            },
            releaseScratchBuffers = { events += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { events += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> events += "abandon:$stage" },
        )

        assertFalse("Post-swapchain flush timeout must skip blocking engine.destroy()", completed)
        assertEquals(
            listOf(
                "flushAllTextures",
                "destroyAllSwapChains",
                "flushAfterSwapChainDestroy",
                "releaseScratchBuffers",
                "abandon:swapchain-flush-timeout",
            ),
            events,
        )
    }

    @Test
    fun `destroyFilamentRendererBounded runs full synchronous teardown when backend flushes cleanly`() {
        val events = mutableListOf<String>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { events += "destroySwapChain:${it.id}" },
        )
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }

        val completed = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { timeoutNs ->
                events += "flush:$timeoutNs"
                true
            },
            hasAnySwapChain = { coordinator.hasAnySwapChain },
            onInitialFlushTimeout = { events += "initialTimeout:$it" },
            onPostSwapChainFlushTimeout = { events += "postTimeout:$it" },
            destroySceneResources = {
                events += "destroySceneResources"
                true
            },
            abandonResourcesCpuOnly = { events += "abandonResourcesCpuOnly" },
            flushAllTextures = { events += "flushAllTextures" },
            destroyAllSwapChains = { coordinator.destroyAll() },
            abandonAllSwapChains = { coordinator.abandonAll() },
            releaseScratchBuffers = { events += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { events += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> events += "abandon:$stage" },
        )

        val timeout = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS
        assertTrue("Healthy teardown must return true", completed)
        assertFalse(coordinator.hasAnySwapChain)
        assertEquals(
            listOf(
                "flush:$timeout",
                "destroySceneResources",
                "flushAllTextures",
                "destroySwapChain:win-1",
                "flush:$timeout",
                "releaseScratchBuffers",
                "destroyEngineAndCoreHandles",
            ),
            events,
        )
    }

    @Test
    fun `destroyFilamentRendererBounded skips post-swapchain flush when no SwapChain is active`() {
        val events = mutableListOf<String>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { events += "destroySwapChain:${it.id}" },
        )

        val completed = destroyFilamentRendererBounded(
            flushAndWait = {
                events += "flush"
                true
            },
            hasAnySwapChain = { coordinator.hasAnySwapChain },
            onInitialFlushTimeout = { events += "initialTimeout" },
            onPostSwapChainFlushTimeout = { events += "postTimeout" },
            destroySceneResources = {
                events += "destroySceneResources"
                true
            },
            abandonResourcesCpuOnly = { events += "abandonResourcesCpuOnly" },
            destroyAllSwapChains = { coordinator.destroyAll() },
            abandonAllSwapChains = { coordinator.abandonAll() },
            releaseScratchBuffers = { events += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { events += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> events += "abandon:$stage" },
        )

        assertTrue(completed)
        assertEquals(
            listOf(
                "flush",
                "destroySceneResources",
                "releaseScratchBuffers",
                "destroyEngineAndCoreHandles",
            ),
            events,
        )
    }

    @Test
    fun `destroyFilamentRendererBounded abandons SwapChains and skips native destroy on initial flush timeout`() {
        val events = mutableListOf<String>()
        var cancelCalls = 0
        val destroyedSwapChains = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { false },
            destroySwapChain = { destroyedSwapChains += it },
            cancelDeferredDrain = { cancelCalls++ },
        )
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-pending") }
        assertFalse(coordinator.onSurfaceDestroyed())
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-active") }

        val completed = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { timeoutNs ->
                events += "flush:$timeoutNs"
                false
            },
            hasAnySwapChain = { coordinator.hasAnySwapChain },
            onInitialFlushTimeout = { events += "initialTimeout:$it" },
            onPostSwapChainFlushTimeout = { events += "postTimeout:$it" },
            destroySceneResources = {
                events += "destroySceneResources"
                true
            },
            abandonResourcesCpuOnly = { events += "abandonResourcesCpuOnly" },
            flushAllTextures = { events += "flushAllTextures" },
            destroyAllSwapChains = {
                events += "destroyAllSwapChains"
                coordinator.destroyAll()
            },
            abandonAllSwapChains = {
                events += "abandonAllSwapChains"
                coordinator.abandonAll()
            },
            releaseScratchBuffers = { events += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { events += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> events += "abandon:$stage" },
        )

        val timeout = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS
        assertFalse("Initial flush timeout must abandon teardown", completed)
        assertEquals(1, cancelCalls)
        assertFalse(coordinator.hasAnySwapChain)
        assertTrue("No SwapChain may be synchronously destroyed on initial flush timeout", destroyedSwapChains.isEmpty())
        assertEquals(
            listOf(
                "flush:$timeout",
                "initialTimeout:$timeout",
                "abandonResourcesCpuOnly",
                "abandonAllSwapChains",
                "releaseScratchBuffers",
                "abandon:initial-flush-timeout",
            ),
            events,
        )
    }

    @Test
    fun `destroyFilamentRendererBounded skips engine destroy and logs stage on post-swapchain flush timeout`() {
        val events = mutableListOf<String>()
        var flushAttempt = 0
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { events += "destroySwapChain:${it.id}" },
        )
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }

        val completed = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = { timeoutNs ->
                flushAttempt++
                events += "flush#$flushAttempt:$timeoutNs"
                flushAttempt == 1
            },
            hasAnySwapChain = { coordinator.hasAnySwapChain },
            onInitialFlushTimeout = { events += "initialTimeout:$it" },
            onPostSwapChainFlushTimeout = { events += "postTimeout:$it" },
            destroySceneResources = {
                events += "destroySceneResources"
                true
            },
            abandonResourcesCpuOnly = { events += "abandonResourcesCpuOnly" },
            flushAllTextures = { events += "flushAllTextures" },
            destroyAllSwapChains = { coordinator.destroyAll() },
            abandonAllSwapChains = { coordinator.abandonAll() },
            releaseScratchBuffers = { events += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { events += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> events += "abandon:$stage" },
        )

        val timeout = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS
        assertFalse("Post-swapchain flush timeout must skip engine.destroy()", completed)
        assertFalse(coordinator.hasAnySwapChain)
        assertEquals(
            listOf(
                "flush#1:$timeout",
                "destroySceneResources",
                "flushAllTextures",
                "destroySwapChain:win-1",
                "flush#2:$timeout",
                "postTimeout:$timeout",
                "releaseScratchBuffers",
                "abandon:swapchain-flush-timeout",
            ),
            events,
        )
    }

    @Test
    fun `destroyFilamentRendererBounded gates video recorder teardown on initial flush health`() {
        // 1. Healthy backend: video recorder destroys normally inside destroySceneResources after initial flush.
        val healthyEvents = mutableListOf<String>()
        val healthyCompleted = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = {
                healthyEvents += "flush"
                true
            },
            hasAnySwapChain = { false },
            onInitialFlushTimeout = { healthyEvents += "initialTimeout" },
            onPostSwapChainFlushTimeout = { healthyEvents += "postTimeout" },
            destroySceneResources = {
                healthyEvents += "videoRecorder.destroy(abandonSwapChain=false)"
                healthyEvents += "destroySceneResources"
                true
            },
            abandonResourcesCpuOnly = {
                healthyEvents += "videoRecorder.destroy(abandonSwapChain=true)"
                healthyEvents += "abandonResourcesCpuOnly"
            },
            destroyAllSwapChains = { healthyEvents += "destroyAllSwapChains" },
            abandonAllSwapChains = { healthyEvents += "abandonAllSwapChains" },
            releaseScratchBuffers = { healthyEvents += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { healthyEvents += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> healthyEvents += "abandon:$stage" },
        )
        assertTrue(healthyCompleted)
        assertEquals(
            listOf(
                "flush",
                "videoRecorder.destroy(abandonSwapChain=false)",
                "destroySceneResources",
                "destroyAllSwapChains",
                "releaseScratchBuffers",
                "destroyEngineAndCoreHandles",
            ),
            healthyEvents,
        )

        // 2. Stalled backend: video recorder runs abandon mode inside abandonResourcesCpuOnly without native destroy.
        val stalledEvents = mutableListOf<String>()
        val stalledCompleted = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = {
                stalledEvents += "flush"
                false
            },
            hasAnySwapChain = { true },
            onInitialFlushTimeout = { stalledEvents += "initialTimeout" },
            onPostSwapChainFlushTimeout = { stalledEvents += "postTimeout" },
            destroySceneResources = {
                stalledEvents += "videoRecorder.destroy(abandonSwapChain=false)"
                stalledEvents += "destroySceneResources"
                true
            },
            abandonResourcesCpuOnly = {
                stalledEvents += "videoRecorder.destroy(abandonSwapChain=true)"
                stalledEvents += "abandonResourcesCpuOnly"
            },
            destroyAllSwapChains = { stalledEvents += "destroyAllSwapChains" },
            abandonAllSwapChains = { stalledEvents += "abandonAllSwapChains" },
            releaseScratchBuffers = { stalledEvents += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { stalledEvents += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> stalledEvents += "abandon:$stage" },
        )
        assertFalse(stalledCompleted)
        assertEquals(
            listOf(
                "flush",
                "initialTimeout",
                "videoRecorder.destroy(abandonSwapChain=true)",
                "abandonResourcesCpuOnly",
                "abandonAllSwapChains",
                "releaseScratchBuffers",
                "abandon:initial-flush-timeout",
            ),
            stalledEvents,
        )
    }

    @Test
    fun `destroyFilamentRendererBounded aborts native teardown when video recorder flush times out mid-teardown`() {
        val events = mutableListOf<String>()
        val destroyedSwapChains = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { destroyedSwapChains += it },
        )
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-active") }

        val recorderDestroy: () -> Boolean = {
            events += "videoRecorder.destroy(abandonSwapChain=false)->timeout"
            false
        }

        val completed = destroyFilamentRendererBounded(
            timeoutNanos = SwapChainLifecycleCoordinator.DEFAULT_SURFACE_DESTROY_FLUSH_TIMEOUT_NS,
            flushAndWait = {
                events += "flush"
                true
            },
            hasAnySwapChain = { coordinator.hasAnySwapChain },
            onInitialFlushTimeout = { events += "initialTimeout" },
            onPostSwapChainFlushTimeout = { events += "postTimeout" },
            destroySceneResources = {
                if (!recorderDestroy()) {
                    return@destroyFilamentRendererBounded false
                }
                events += "destroyDrawn"
                true
            },
            abandonResourcesCpuOnly = {
                events += "videoRecorder.destroy(abandonSwapChain=true)"
                events += "abandonResourcesCpuOnly"
            },
            flushAllTextures = { events += "flushAllTextures" },
            destroyAllSwapChains = {
                events += "destroyAllSwapChains"
                coordinator.destroyAll()
            },
            abandonAllSwapChains = {
                events += "abandonAllSwapChains"
                coordinator.abandonAll()
            },
            releaseScratchBuffers = { events += "releaseScratchBuffers" },
            destroyEngineAndCoreHandles = { events += "destroyEngineAndCoreHandles" },
            onAbandonStalledBackend = { stage -> events += "abandon:$stage" },
        )

        assertFalse("Mid-teardown recorder flush timeout must abandon native teardown", completed)
        assertFalse(coordinator.hasAnySwapChain)
        assertTrue("No SwapChain may be natively destroyed after mid-teardown timeout", destroyedSwapChains.isEmpty())
        assertEquals(
            listOf(
                "flush",
                "videoRecorder.destroy(abandonSwapChain=false)->timeout",
                "videoRecorder.destroy(abandonSwapChain=true)",
                "abandonResourcesCpuOnly",
                "abandonAllSwapChains",
                "releaseScratchBuffers",
                "abandon:scene-teardown-flush-timeout",
            ),
            events,
        )
    }

    @Test
    fun `software GLES defers SwapChain creation until surfaceChanged caps dimensions`() {
        assertTrue(
            "Software OpenGL ES must defer SwapChain creation until surfaceChanged checks fixed-size cap",
            shouldDeferSwapChainCreationUntilSurfaceChanged(postProcessingSupported = false),
        )
        assertFalse(
            "Hardware GPU / Vulkan keeps eager SwapChain creation in surfaceCreated",
            shouldDeferSwapChainCreationUntilSurfaceChanged(postProcessingSupported = true),
        )
        assertEquals(
            480 to 480,
            resolveSoftwareGlFixedSurfaceSize(
                width = 512,
                height = 512,
                postProcessingSupported = false,
                maxDimension = 480,
            ),
        )
        assertEquals(
            216 to 480,
            resolveSoftwareGlFixedSurfaceSize(
                width = 1080,
                height = 2400,
                postProcessingSupported = false,
                maxDimension = 480,
            ),
        )
        assertNull(
            "Already-capped software GLES surface must not re-trigger setFixedSize",
            resolveSoftwareGlFixedSurfaceSize(
                width = 480,
                height = 480,
                postProcessingSupported = false,
                maxDimension = 480,
            ),
        )
        assertNull(
            "Hardware GPU / Vulkan must keep native surface dimensions",
            resolveSoftwareGlFixedSurfaceSize(
                width = 1080,
                height = 2400,
                postProcessingSupported = true,
                maxDimension = 480,
            ),
        )
    }

    @Test
    fun `software GLES skips native SwapChain frame-completed callback and defers SwapChain until capped surfaceChanged`() {
        assertFalse(
            "Software OpenGL ES must avoid native SwapChain.setFrameCompletedCallback EGLSync waits",
            shouldUseNativeFirstFrameCallback(postProcessingSupported = false),
        )
        assertTrue(
            "Hardware GPU / Vulkan keeps native SwapChain.setFrameCompletedCallback",
            shouldUseNativeFirstFrameCallback(postProcessingSupported = true),
        )

        val events = mutableListOf<String>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { events += "destroy:${it.id}" },
        )

        fun simulateSurfaceCreated(postProcessingSupported: Boolean) {
            if (!shouldDeferSwapChainCreationUntilSurfaceChanged(postProcessingSupported)) {
                val _ = coordinator.onSurfaceCreated {
                    events += "createSwapChain"
                    FakeSwapChain("eager")
                }
            }
        }

        fun simulateSurfaceChanged(width: Int, height: Int, postProcessingSupported: Boolean) {
            val capped = resolveSoftwareGlFixedSurfaceSize(
                width = width,
                height = height,
                postProcessingSupported = postProcessingSupported,
                maxDimension = 480,
            )
            if (capped != null) {
                events += "setFixedSize:${capped.first}x${capped.second}"
                return
            }
            if (coordinator.windowSwapChain == null) {
                val _ = coordinator.onSurfaceCreated {
                    events += "createSwapChain:${width}x$height"
                    FakeSwapChain("deferred-${width}x$height")
                }
            }
            events += "viewport:${width}x$height"
        }

        // Software GLES path: 512x512 caps to 480x480 BEFORE any SwapChain is created.
        simulateSurfaceCreated(postProcessingSupported = false)
        assertNull("Software GLES must not create SwapChain during surfaceCreated", coordinator.windowSwapChain)
        simulateSurfaceChanged(512, 512, postProcessingSupported = false)
        assertNull("Software GLES must not create SwapChain before setFixedSize completes", coordinator.windowSwapChain)
        simulateSurfaceChanged(480, 480, postProcessingSupported = false)
        assertNotNull("Software GLES creates SwapChain once capped surfaceChanged arrives", coordinator.windowSwapChain)
        // Follow-up surfaceChanged at the same size must reuse the existing SwapChain.
        simulateSurfaceChanged(480, 480, postProcessingSupported = false)
        assertEquals(
            listOf(
                "setFixedSize:480x480",
                "createSwapChain:480x480",
                "viewport:480x480",
                "viewport:480x480",
            ),
            events,
        )
    }

    @Test
    fun `runBoundedCloseAction returns true on fast completion and false on hung close without blocking`() {
        var ran = false
        var timedOut = false
        val fastOk = runBoundedCloseAction(
            timeoutMs = 1_000L,
            threadName = "test-fast-close",
            action = { ran = true },
            onTimeout = { timedOut = true },
        )
        assertTrue("Fast close action must complete within timeout", fastOk)
        assertTrue("Fast close action must have executed", ran)
        assertFalse("Fast close action must not invoke onTimeout", timedOut)

        val unblock = java.util.concurrent.CountDownLatch(1)
        var hungTimedOut = false
        val startMs = System.currentTimeMillis()
        try {
            val hungOk = runBoundedCloseAction(
                timeoutMs = 100L,
                threadName = "test-hung-close",
                action = {
                    val _ = unblock.await(10L, java.util.concurrent.TimeUnit.SECONDS)
                },
                onTimeout = { hungTimedOut = true },
            )
            val elapsedMs = System.currentTimeMillis() - startMs
            assertFalse("Hung close action must return false on timeout", hungOk)
            assertTrue("Hung close action must invoke onTimeout", hungTimedOut)
            assertTrue("Bounded close must return promptly instead of hanging (elapsed=${elapsedMs}ms)", elapsedMs < 2_000L)
        } finally {
            unblock.countDown()
        }
    }

    @Test
    fun `selectFilamentFaceShader routes opaque masked and blended faces to unlit counterparts when allowLit is false`() {
        val opaque = AlphaResolver.resolve(hud = false, isInvisibleTexture = false, faceAlpha = 1f)
        val masked = AlphaResolver.resolve(
            hud = false,
            isInvisibleTexture = false,
            faceAlpha = 1f,
            pbrAlphaMode = AlphaMode.MASK,
            pbrAlphaCutoff = 0.5f,
        )
        val blended = AlphaResolver.resolve(hud = false, isInvisibleTexture = false, faceAlpha = 0.5f)
        val hidden = AlphaResolver.resolve(hud = false, isInvisibleTexture = true, faceAlpha = 1f)

        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(opaque, fullbright = false, allowLit = true),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.selectFilamentFaceShader(opaque, fullbright = false, allowLit = false),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.MASKED_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(masked, fullbright = false, allowLit = true),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
            WorldRenderOptimization.selectFilamentFaceShader(masked, fullbright = false, allowLit = false),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.BLEND_LIT,
            WorldRenderOptimization.selectFilamentFaceShader(blended, fullbright = false, allowLitBlend = true, allowLit = true),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
            WorldRenderOptimization.selectFilamentFaceShader(blended, fullbright = false, allowLitBlend = true, allowLit = false),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.HIDDEN,
            WorldRenderOptimization.selectFilamentFaceShader(hidden, fullbright = false, allowLit = false),
        )
    }

    @Test
    fun `selectFilamentFaceShader preserves fullbright and HUD routing regardless of allowLit`() {
        val opaque = AlphaResolver.resolve(hud = false, isInvisibleTexture = false, faceAlpha = 1f)
        val masked = AlphaResolver.resolve(
            hud = false,
            isInvisibleTexture = false,
            faceAlpha = 1f,
            pbrAlphaMode = AlphaMode.MASK,
            pbrAlphaCutoff = 0.5f,
        )
        val blended = AlphaResolver.resolve(hud = false, isInvisibleTexture = false, faceAlpha = 0.5f)

        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.selectFilamentFaceShader(opaque, fullbright = true, allowLit = true),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.selectFilamentFaceShader(opaque, fullbright = true, allowLit = false),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_MASK,
            WorldRenderOptimization.selectFilamentFaceShader(masked, fullbright = true, allowLit = false),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
            WorldRenderOptimization.selectFilamentFaceShader(blended, fullbright = false, allowLitBlend = false, allowLit = true),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_OPAQUE,
            WorldRenderOptimization.selectFilamentFaceShader(opaque, fullbright = false, hud = true, allowLit = false),
        )
        assertEquals(
            WorldRenderOptimization.FilamentFaceShader.UNLIT_BLEND,
            WorldRenderOptimization.selectFilamentFaceShader(blended, fullbright = false, hud = true, allowLit = false),
        )
    }

    @Test
    fun `shouldRunHeadlessBackgroundWarmup returns false whenever pocketModeEnabled is true`() {
        assertTrue(
            "Baseline headless warmup should run when enabled and no visible surface is attached",
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = true,
                effectiveBatterySaver = false,
                hasVisibleAttachedSurface = false,
                pocketModeEnabled = false,
            ),
        )
        assertFalse(
            "Pocket 3D-Off mode must disable headless warmup even when background warmup is enabled",
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = true,
                effectiveBatterySaver = false,
                hasVisibleAttachedSurface = false,
                pocketModeEnabled = true,
            ),
        )
        assertFalse(
            "Pocket 3D-Off mode must keep headless warmup disabled even if battery saver is off and surface is detached",
            shouldRunHeadlessBackgroundWarmup(
                backgroundWarmupEnabled = true,
                effectiveBatterySaver = false,
                hasVisibleAttachedSurface = true,
                pocketModeEnabled = true,
            ),
        )
    }

    @Test
    fun `createSwapChainGuarded returns null and invokes onFailure when native creation throws`() {
        val failures = ArrayList<Throwable>()
        var createCalls = 0
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = {},
        )

        val failedResult = coordinator.onSurfaceCreated {
            createSwapChainGuarded(
                isDestroyed = false,
                isSurfaceValid = true,
                create = {
                    createCalls++
                    throw IllegalStateException("native ANativeWindow already connected")
                },
                onFailure = { val _ = failures.add(it) },
            )
        }
        assertNull(failedResult)
        assertNull(coordinator.windowSwapChain)
        assertEquals(1, createCalls)
        assertEquals(1, failures.size)

        // Destroyed renderer or invalid surface must skip native creation without logging failure.
        val skippedDestroyed = createSwapChainGuarded<FakeSwapChain>(
            isDestroyed = true,
            isSurfaceValid = true,
            create = {
                createCalls++
                FakeSwapChain("should-not-create")
            },
            onFailure = { val _ = failures.add(it) },
        )
        val skippedInvalid = createSwapChainGuarded<FakeSwapChain>(
            isDestroyed = false,
            isSurfaceValid = false,
            create = {
                createCalls++
                FakeSwapChain("should-not-create")
            },
            onFailure = { val _ = failures.add(it) },
        )
        assertNull(skippedDestroyed)
        assertNull(skippedInvalid)
        assertEquals(1, createCalls)
        assertEquals(1, failures.size)

        // Subsequent valid surface creation succeeds cleanly.
        val okResult = coordinator.onSurfaceCreated {
            createSwapChainGuarded(
                isDestroyed = false,
                isSurfaceValid = true,
                create = {
                    createCalls++
                    FakeSwapChain("win-recovered")
                },
                onFailure = { val _ = failures.add(it) },
            )
        }
        assertEquals(FakeSwapChain("win-recovered"), okResult)
        assertSame(okResult, coordinator.windowSwapChain)
        assertEquals(2, createCalls)
        assertEquals(1, failures.size)
    }

    @Test
    fun `isFilamentVulkanNativeCrashTrace classifies issue 4350 Vulkan surface aborts and rejects non-Vulkan traces`() {
        val issue4350Tombstone = """
            SIGABRT
            SI_QUEUEr
            terminating due to uncaught exception of type N5utils18PostconditionPanicE: Postcondition\12in createVkSurfaceKHR:682\12reason: vkCreateAndroidSurfaceKHR with error=-1000000001
            ServiceThread
            /data/app/app.linkpoint.viewer/base.apk!libfilament-jni.so
            /apex/com.android.runtime/lib64/bionic/libc.so
        """.trimIndent()
        assertTrue(
            "Issue #4350 createVkSurfaceKHR tombstone without libvulkan frame must classify as Vulkan crash",
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = issue4350Tombstone,
                message = "Native Crash (SIG6)",
            ),
        )
        assertTrue(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "in createVkSurfaceKHR:682",
            ),
        )
        assertTrue(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "vkCreateAndroidSurfaceKHR failed with VK_ERROR_NATIVE_WINDOW_IN_USE_KHR",
            ),
        )
        assertFalse(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "SIGABRT in /data/app/app.linkpoint.viewer/base.apk!libfilament-jni.so\n/vendor/lib64/egl/libGLES_mali.so",
                message = "Native Crash (SIG6)",
            ),
        )
        assertFalse(
            RenderBackendProbe.isFilamentVulkanNativeCrashTrace(
                stackTrace = "SIGSEGV in /system/lib64/libhwui.so",
                message = "Native Crash (SIG11)",
            ),
        )
    }

    @Test
    fun `external surface callbacks ignore stale SurfaceHolder after display switch or destroy`() {
        class FakeExternalHolder(val name: String)
        class FakeExternalSurfaceView(val holder: FakeExternalHolder)

        val destroyedSwapChains = ArrayList<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { val _ = destroyedSwapChains.add(it) },
        )

        var externalSurfaceView: FakeExternalSurfaceView? = null
        var destroyed = false
        var externalViewportWidth = 0
        var externalViewportHeight = 0
        var swapChainSeq = 0
        val readyEvents = ArrayList<Triple<Boolean, Int, Int>>()

        fun externalSurfaceCreated(holder: FakeExternalHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            val _ = coordinator.onExternalSurfaceCreated {
                FakeSwapChain("ext-${holder.name}-${++swapChainSeq}")
            }
        }

        fun externalSurfaceChanged(holder: FakeExternalHolder, width: Int, height: Int) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            if (!coordinator.canAcceptExternalViewport(true, width, height)) {
                externalViewportWidth = 0
                externalViewportHeight = 0
                val _ = readyEvents.add(Triple(false, 0, 0))
                return
            }
            externalViewportWidth = width
            externalViewportHeight = height
            val _ = readyEvents.add(Triple(true, width, height))
        }

        fun externalSurfaceDestroyed(holder: FakeExternalHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            externalViewportWidth = 0
            externalViewportHeight = 0
            val _ = coordinator.onExternalSurfaceDestroyed()
            val _ = readyEvents.add(Triple(false, 0, 0))
        }

        val holderA = FakeExternalHolder("A")
        val holderB = FakeExternalHolder("B")
        val viewA = FakeExternalSurfaceView(holderA)
        val viewB = FakeExternalSurfaceView(holderB)

        // Attach external display A and receive normal callbacks.
        externalSurfaceView = viewA
        externalSurfaceCreated(holderA)
        externalSurfaceChanged(holderA, 1920, 1080)
        val scA = coordinator.externalSwapChain!!
        assertEquals(1920, externalViewportWidth)
        assertEquals(1080, externalViewportHeight)
        assertEquals(listOf(Triple(true, 1920, 1080)), readyEvents)

        // Switch to external display B.
        externalSurfaceView = viewB
        externalSurfaceCreated(holderB)
        externalSurfaceChanged(holderB, 2560, 1440)
        val scB = coordinator.externalSwapChain!!
        assertEquals(listOf(scA), destroyedSwapChains)
        assertEquals(2560, externalViewportWidth)
        assertEquals(1440, externalViewportHeight)
        assertEquals(2, readyEvents.size)

        // Late stale callbacks from holderA must be completely ignored.
        externalSurfaceChanged(holderA, 800, 600)
        externalSurfaceDestroyed(holderA)
        externalSurfaceCreated(holderA)
        assertSame(scB, coordinator.externalSwapChain)
        assertEquals(listOf(scA), destroyedSwapChains)
        assertEquals(2560, externalViewportWidth)
        assertEquals(1440, externalViewportHeight)
        assertEquals(2, readyEvents.size)

        // Once the renderer is destroyed, even active holderB callbacks are ignored.
        destroyed = true
        externalSurfaceChanged(holderB, 1280, 720)
        externalSurfaceDestroyed(holderB)
        assertSame(scB, coordinator.externalSwapChain)
        assertEquals(2560, externalViewportWidth)
        assertEquals(1440, externalViewportHeight)
        assertEquals(2, readyEvents.size)
    }

    @Test
    fun `external resize cannot resurrect readiness after immediate or deferred native creation failure`() {
        var flushSucceeds = true
        var failures = 0
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { flushSucceeds },
            destroySwapChain = {},
        )

        val _ = coordinator.onExternalSurfaceCreated {
            createSwapChainGuarded<FakeSwapChain>(
                isDestroyed = false,
                isSurfaceValid = true,
                create = { throw IllegalStateException("external surface disconnected") },
                onFailure = { failures++ },
            )
        }
        assertNull(coordinator.externalSwapChain)
        assertFalse(coordinator.hasPendingExternalCreate)
        assertEquals(1, failures)
        // Android may report valid surface dimensions after the failed creation.
        assertFalse(coordinator.canAcceptExternalViewport(true, 1920, 1080))

        val active = coordinator.onExternalSurfaceCreated { FakeSwapChain("reconnected") }
        assertNotNull(active)
        assertTrue(coordinator.canAcceptExternalViewport(true, 1920, 1080))
        assertFalse(coordinator.canAcceptExternalViewport(false, 1920, 1080))
        assertFalse(coordinator.canAcceptExternalViewport(true, 0, 1080))

        flushSucceeds = false
        val _ = coordinator.onExternalSurfaceCreated {
            createSwapChainGuarded<FakeSwapChain>(
                isDestroyed = false,
                isSurfaceValid = true,
                create = { throw IllegalStateException("deferred surface disconnected") },
                onFailure = { failures++ },
            )
        }
        assertTrue(coordinator.hasPendingExternalCreate)
        assertNull(coordinator.externalSwapChain)
        // Pending creation must still accept dimensions for a later successful drain.
        assertTrue(coordinator.canAcceptExternalViewport(true, 2560, 1440))

        flushSucceeds = true
        val _ = coordinator.drainPending()
        assertFalse(coordinator.hasPendingExternalCreate)
        assertNull(coordinator.externalSwapChain)
        assertEquals(2, failures)
        assertFalse(coordinator.canAcceptExternalViewport(true, 2560, 1440))

        val _ = coordinator.onExternalSurfaceCreated { FakeSwapChain("fresh-display") }
        assertTrue(coordinator.canAcceptExternalViewport(true, 2560, 1440))
        val _ = coordinator.onExternalSurfaceDestroyed()
        assertFalse(coordinator.canAcceptExternalViewport(true, 2560, 1440))
    }

    @Test
    fun `createSwapChainGuarded catches external SwapChain creation failures and reports not ready`() {
        var flushSucceeds = true
        val failures = ArrayList<Throwable>()
        val readyEvents = ArrayList<Triple<Boolean, Int, Int>>()
        var externalViewportWidth = 1920
        var externalViewportHeight = 1080
        var createCalls = 0
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { flushSucceeds },
            destroySwapChain = {},
        )

        fun createExternalGuarded(shouldThrow: Boolean, tag: String) {
            var creationFailed = false
            val _ = coordinator.onExternalSurfaceCreated {
                createSwapChainGuarded(
                    isDestroyed = false,
                    isSurfaceValid = true,
                    create = {
                        createCalls++
                        if (shouldThrow) {
                            throw IllegalStateException("native external ANativeWindow disconnected")
                        }
                        FakeSwapChain(tag)
                    },
                    onFailure = { t ->
                        creationFailed = true
                        val _ = failures.add(t)
                        externalViewportWidth = 0
                        externalViewportHeight = 0
                        val _ = readyEvents.add(Triple(false, 0, 0))
                    },
                )
            }
            val hasExternalOrPending =
                coordinator.externalSwapChain != null || coordinator.hasPendingExternalCreate
            if (!creationFailed && hasExternalOrPending) {
                externalViewportWidth = 1920
                externalViewportHeight = 1080
                val _ = readyEvents.add(Triple(true, externalViewportWidth, externalViewportHeight))
            }
        }

        // Immediate native failure on hot-unplug must not throw and must report not-ready.
        createExternalGuarded(shouldThrow = true, tag = "ext-fail-1")
        assertNull(coordinator.externalSwapChain)
        assertEquals(1, createCalls)
        assertEquals(1, failures.size)
        assertEquals(0, externalViewportWidth)
        assertEquals(0, externalViewportHeight)
        assertEquals(listOf(Triple(false, 0, 0)), readyEvents)

        // Subsequent reconnect succeeds cleanly and reports ready.
        createExternalGuarded(shouldThrow = false, tag = "ext-ok-1")
        assertEquals(FakeSwapChain("ext-ok-1"), coordinator.externalSwapChain)
        assertEquals(2, createCalls)
        assertEquals(1, failures.size)
        assertEquals(Triple(true, 1920, 1080), readyEvents.last())

        // Deferred external replacement failure during drainPending() is also caught cleanly.
        flushSucceeds = false
        createExternalGuarded(shouldThrow = true, tag = "ext-fail-deferred")
        assertTrue(coordinator.hasPendingExternalCreate)
        assertNull(coordinator.externalSwapChain)

        flushSucceeds = true
        val _ = coordinator.drainPending()
        assertFalse(coordinator.hasPendingExternalCreate)
        assertNull(coordinator.externalSwapChain)
        assertEquals(3, createCalls)
        assertEquals(2, failures.size)
        assertEquals(0, externalViewportWidth)
        assertEquals(0, externalViewportHeight)
        assertEquals(Triple(false, 0, 0), readyEvents.last())
    }

    @Test
    fun `stale external surfaceCreated, surfaceChanged, and surfaceDestroyed leave active external SwapChain and viewport intact`() {
        class FakeExternalHolder(val name: String)
        class FakeExternalSurfaceView(val holder: FakeExternalHolder)

        val destroyedSwapChains = mutableListOf<FakeSwapChain>()
        val readyEvents = mutableListOf<Triple<Boolean, Int, Int>>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { destroyedSwapChains += it },
        )

        var externalSurfaceView: FakeExternalSurfaceView? = null
        var destroyed = false
        var externalViewportWidth = 0
        var externalViewportHeight = 0
        var swapChainSeq = 0

        fun onExternalSurfaceCreated(holder: FakeExternalHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            val _ = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-${holder.name}-${++swapChainSeq}") }
            readyEvents += Triple(
                externalViewportWidth > 0 && externalViewportHeight > 0,
                externalViewportWidth,
                externalViewportHeight,
            )
        }

        fun onExternalSurfaceChanged(holder: FakeExternalHolder, width: Int, height: Int) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            if (!coordinator.canAcceptExternalViewport(true, width, height)) {
                externalViewportWidth = 0
                externalViewportHeight = 0
                readyEvents += Triple(false, 0, 0)
                return
            }
            externalViewportWidth = width
            externalViewportHeight = height
            readyEvents += Triple(true, width, height)
        }

        fun onExternalSurfaceDestroyed(holder: FakeExternalHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, externalSurfaceView?.holder)) return
            externalViewportWidth = 0
            externalViewportHeight = 0
            val _ = coordinator.onExternalSurfaceDestroyed()
            readyEvents += Triple(false, 0, 0)
        }

        val holderA = FakeExternalHolder("A")
        val holderB = FakeExternalHolder("B")
        val viewA = FakeExternalSurfaceView(holderA)
        val viewB = FakeExternalSurfaceView(holderB)

        // Attach external display A and establish active external SwapChain + viewport.
        externalSurfaceView = viewA
        onExternalSurfaceCreated(holderA)
        onExternalSurfaceChanged(holderA, 1920, 1080)
        val extA = coordinator.externalSwapChain!!
        assertEquals("ext-A-1", extA.id)
        assertEquals(1920, externalViewportWidth)
        assertEquals(1080, externalViewportHeight)

        // Swap to external display B: detach A and attach B.
        externalSurfaceView = null
        val _ = coordinator.onExternalSurfaceDestroyed()
        externalViewportWidth = 0
        externalViewportHeight = 0
        externalSurfaceView = viewB
        onExternalSurfaceCreated(holderB)
        onExternalSurfaceChanged(holderB, 2560, 1440)
        val extB = coordinator.externalSwapChain!!
        assertEquals("ext-B-2", extB.id)
        assertEquals(2560, externalViewportWidth)
        assertEquals(1440, externalViewportHeight)
        assertEquals(listOf(extA), destroyedSwapChains)
        readyEvents.clear()

        // Delayed callbacks from detached holderA must be completely ignored.
        onExternalSurfaceCreated(holderA)
        onExternalSurfaceChanged(holderA, 1280, 720)
        onExternalSurfaceChanged(holderA, 0, 0)
        onExternalSurfaceDestroyed(holderA)
        assertSame("Active external SwapChain must remain untouched by stale holderA callbacks", extB, coordinator.externalSwapChain)
        assertEquals(2560, externalViewportWidth)
        assertEquals(1440, externalViewportHeight)
        assertEquals(listOf(extA), destroyedSwapChains)
        assertTrue("Stale holderA callbacks must not emit readiness updates", readyEvents.isEmpty())

        // After detachExternalDisplay clears externalSurfaceView, late holderB callbacks must be ignored.
        externalSurfaceView = null
        val _ = coordinator.onExternalSurfaceDestroyed()
        externalViewportWidth = 0
        externalViewportHeight = 0
        assertEquals(listOf(extA, extB), destroyedSwapChains)
        onExternalSurfaceCreated(holderB)
        onExternalSurfaceChanged(holderB, 1920, 1080)
        onExternalSurfaceDestroyed(holderB)
        assertNull(coordinator.externalSwapChain)
        assertEquals(0, externalViewportWidth)
        assertEquals(0, externalViewportHeight)
        assertEquals(listOf(extA, extB), destroyedSwapChains)
        assertTrue("Post-detach callbacks must not emit readiness updates", readyEvents.isEmpty())

        // Once renderer is destroyed, even matching holder callbacks are ignored.
        externalSurfaceView = viewB
        destroyed = true
        onExternalSurfaceCreated(holderB)
        onExternalSurfaceChanged(holderB, 1920, 1080)
        onExternalSurfaceDestroyed(holderB)
        assertNull(coordinator.externalSwapChain)
        assertEquals(0, externalViewportWidth)
        assertEquals(0, externalViewportHeight)
        assertTrue(readyEvents.isEmpty())
    }

    @Test
    fun `renderSecondaryExternalFramePasses renders ARCore camera background before main view only when ARCore is active`() {
        val arCoreEvents = mutableListOf<String>()
        renderSecondaryExternalFramePasses(
            arCoreSessionActive = true,
            renderArCoreBackground = { arCoreEvents += "arCoreBg" },
            renderMainView = { arCoreEvents += "mainView" },
            shouldRenderHuds = true,
            renderHuds = { arCoreEvents += "huds" },
        )
        assertEquals(
            listOf("arCoreBg", "mainView", "huds"),
            arCoreEvents,
        )

        val nonArEvents = mutableListOf<String>()
        renderSecondaryExternalFramePasses(
            arCoreSessionActive = false,
            renderArCoreBackground = { nonArEvents += "arCoreBg" },
            renderMainView = { nonArEvents += "mainView" },
            shouldRenderHuds = false,
            renderHuds = { nonArEvents += "huds" },
        )
        assertEquals(
            listOf("mainView"),
            nonArEvents,
        )

        for ((arActive, hudsEnabled) in listOf(true to false, false to true)) {
            val events = mutableListOf<String>()
            renderSecondaryExternalFramePasses(
                arCoreSessionActive = arActive,
                renderArCoreBackground = { events += "arCoreBg" },
                renderMainView = { events += "mainView" },
                shouldRenderHuds = hudsEnabled,
                renderHuds = { events += "huds" },
            )
            assertEquals(
                (if (arActive) listOf("arCoreBg") else emptyList()) +
                    listOf("mainView") + (if (hudsEnabled) listOf("huds") else emptyList()),
                events,
            )
        }
    }

    @Test
    fun `coordinator catches immediate and deferred creation exceptions, invokes onCreateFailure, leaves SwapChain null, and recovers`() {
        var backendDrained = true
        val destroyed = mutableListOf<FakeSwapChain>()
        val failures = mutableListOf<Throwable>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = { destroyed += it },
            onCreateFailure = { failures += it },
        )

        // 1. Immediate window creation failure leaves windowSwapChain null and invokes onCreateFailure.
        val err1 = IllegalStateException("native window create failed")
        val immediateResult = coordinator.onSurfaceCreated { throw err1 }
        assertNull(immediateResult)
        assertNull(coordinator.windowSwapChain)
        assertEquals(listOf(err1), failures)

        // Recovery after immediate failure succeeds cleanly.
        val win1 = coordinator.onSurfaceCreated { FakeSwapChain("win-1") }
        assertEquals(FakeSwapChain("win-1"), win1)
        assertSame(win1, coordinator.windowSwapChain)

        // 2. Synchronous in-place replacement failure destroys previous SwapChain and leaves windowSwapChain null.
        val err2 = RuntimeException("in-place window create failed")
        val replaceResult = coordinator.onSurfaceCreated { throw err2 }
        assertNull(replaceResult)
        assertNull(coordinator.windowSwapChain)
        assertEquals(listOf(win1), destroyed)
        assertEquals(listOf(err1, err2), failures)

        // 3. Immediate external creation failure leaves externalSwapChain null and invokes onCreateFailure.
        val err3 = IllegalStateException("native external create failed")
        val extFailResult = coordinator.onExternalSurfaceCreated { throw err3 }
        assertNull(extFailResult)
        assertNull(coordinator.externalSwapChain)
        assertEquals(listOf(err1, err2, err3), failures)

        // 4. Deferred window creation failure during drainPending leaves windowSwapChain null and still runs pending external creation.
        val win2 = coordinator.onSurfaceCreated { FakeSwapChain("win-2") }!!
        backendDrained = false
        val err4 = IllegalStateException("deferred window create failed")
        assertNull(coordinator.onSurfaceCreated { throw err4 })
        assertNull(coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-after-window-fail") })
        assertTrue(coordinator.hasPendingWindowCreate)
        assertTrue(coordinator.hasPendingExternalCreate)

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertNull(coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertEquals(FakeSwapChain("ext-after-window-fail"), coordinator.externalSwapChain)
        assertFalse(coordinator.hasPendingExternalCreate)
        assertEquals(listOf(win1, win2), destroyed)
        assertEquals(listOf(err1, err2, err3, err4), failures)

        // 5. Deferred external creation failure during drainPending leaves externalSwapChain null and invokes onCreateFailure.
        backendDrained = false
        val err5 = IllegalStateException("deferred external create failed")
        assertNull(coordinator.onExternalSurfaceCreated { throw err5 })
        assertTrue(coordinator.hasPendingExternalCreate)

        backendDrained = true
        assertEquals(1, coordinator.drainPending())
        assertNull(coordinator.externalSwapChain)
        assertFalse(coordinator.hasPendingExternalCreate)
        assertEquals(listOf(err1, err2, err3, err4, err5), failures)

        // Subsequent valid creations succeed cleanly.
        val winRecovered = coordinator.onSurfaceCreated { FakeSwapChain("win-recovered") }
        val extRecovered = coordinator.onExternalSurfaceCreated { FakeSwapChain("ext-recovered") }
        assertEquals(FakeSwapChain("win-recovered"), winRecovered)
        assertSame(winRecovered, coordinator.windowSwapChain)
        assertEquals(FakeSwapChain("ext-recovered"), extRecovered)
        assertSame(extRecovered, coordinator.externalSwapChain)
    }

    @Test
    fun `coordinator and createSwapChainGuarded rethrow CancellationException without invoking failure callbacks`() {
        var backendDrained = true
        val coordinatorFailures = mutableListOf<Throwable>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { backendDrained },
            destroySwapChain = {},
            onCreateFailure = { coordinatorFailures += it },
        )

        val cancelImmediate = CancellationException("cancelled immediate window")
        try {
            val _ = coordinator.onSurfaceCreated { throw cancelImmediate }
            fail("Expected CancellationException to propagate from onSurfaceCreated")
        } catch (ce: CancellationException) {
            assertSame(cancelImmediate, ce)
        }
        assertNull(coordinator.windowSwapChain)
        assertTrue(coordinatorFailures.isEmpty())

        val cancelExternal = CancellationException("cancelled immediate external")
        try {
            val _ = coordinator.onExternalSurfaceCreated { throw cancelExternal }
            fail("Expected CancellationException to propagate from onExternalSurfaceCreated")
        } catch (ce: CancellationException) {
            assertSame(cancelExternal, ce)
        }
        assertNull(coordinator.externalSwapChain)
        assertTrue(coordinatorFailures.isEmpty())

        // Deferred drainPending must also propagate CancellationException.
        val _ = coordinator.onSurfaceCreated { FakeSwapChain("win-active") }
        backendDrained = false
        val cancelDeferred = CancellationException("cancelled deferred window")
        assertNull(coordinator.onSurfaceCreated { throw cancelDeferred })
        assertTrue(coordinator.hasPendingWindowCreate)

        backendDrained = true
        try {
            val _ = coordinator.drainPending()
            fail("Expected CancellationException to propagate from drainPending")
        } catch (ce: CancellationException) {
            assertSame(cancelDeferred, ce)
        }
        assertNull(coordinator.windowSwapChain)
        assertFalse(coordinator.hasPendingWindowCreate)
        assertTrue(coordinatorFailures.isEmpty())

        // createSwapChainGuarded must also propagate CancellationException without invoking onFailure.
        var guardedFailureCalled = false
        val cancelGuarded = CancellationException("cancelled guarded")
        try {
            val _ = createSwapChainGuarded<FakeSwapChain>(
                isDestroyed = false,
                isSurfaceValid = true,
                create = { throw cancelGuarded },
                onFailure = { guardedFailureCalled = true },
            )
            fail("Expected CancellationException to propagate from createSwapChainGuarded")
        } catch (ce: CancellationException) {
            assertSame(cancelGuarded, ce)
        }
        assertFalse(guardedFailureCalled)
    }

    @Test
    fun `all main-thread engine createSwapChain call sites in world module are guarded`() {
        val src = loadPackage("world", "app.linkpoint.viewer.world")
        val callRegex = Regex("""engine\.createSwapChain\s*\(""")
        val guardedRegex = Regex("""createSwapChainGuarded\s*\(""")
        val headlessWarmupRegex = Regex("""runCatching\s*\{\s*engine\.createSwapChain\s*\(\s*1\s*,\s*1\s*,\s*0L\s*\)""")
        val videoEncoderRegex = Regex("""swapChain\s*=\s*engine\.createSwapChain\s*\(\s*inputSurface\b""")

        var totalCallSites = 0
        val unguardedSnippets = mutableListOf<String>()
        var match = callRegex.find(src)
        while (match != null) {
            totalCallSites++
            val windowStart = (match.range.first - 450).coerceAtLeast(0)
            val windowEnd = (match.range.last + 80).coerceAtMost(src.length - 1)
            val window = src.slice(windowStart..windowEnd)
            val isGuarded = guardedRegex.find(window) != null ||
                headlessWarmupRegex.find(window) != null ||
                videoEncoderRegex.find(window) != null
            if (!isGuarded) {
                unguardedSnippets += window.trim()
            }
            match = callRegex.find(src, match.range.last + 1)
        }

        assertTrue("Expected at least 9 engine.createSwapChain call sites in world module, found $totalCallSites", totalCallSites >= 9)
        assertTrue(
            "Found unguarded engine.createSwapChain call site(s) in world module:\n${unguardedSnippets.joinToString("\n---\n")}",
            unguardedSnippets.isEmpty(),
        )
    }
}
