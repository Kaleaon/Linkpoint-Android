package app.linkpoint.viewer.world

import app.linkpoint.core.MemoryTrimTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM unit tests verifying the [SurfaceCallbackPolicy] lifecycle contracts shared across
 * the five secondary renderers:
 * - `OfflineDressingRoomRenderer`
 * - `OfflineBuildStudioRenderer`
 * - `ArSpatialInspectorRenderer`
 * - `PlanetRenderer`
 * - `GlesPlanetRenderer`
 */
class SecondaryRendererSurfaceCallbackPolicyTest {

    private class FakeSwapChain(val id: String)

    private class FakeHolder(
        val name: String,
        var surfaceValid: Boolean,
    ) {
        var callbackCount: Int = 0
        var removeCalls: Int = 0
        var addCalls: Int = 0
    }

    private class FakeSurfaceView(
        val holder: FakeHolder,
        val width: Int = 1080,
        val height: Int = 1920,
    )

    @Test
    fun `studio and AR attach retires prior SwapChain on invalid replacement preserves immediate valid attach and stays idempotent`() {
        val destroyedSwapChains = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { destroyedSwapChains += it },
        )

        var attachedSurface: FakeSurfaceView? = null
        var attachedHolder: FakeHolder? = null
        var destroyed = false
        var width = 1
        var height = 1
        var swapChainSeq = 0
        var displayPowerStopCalls = 0
        var gpuCacheFlushScheduleCalls = 0
        var pendingGpuCacheFlush = true

        fun recreateSwapChain(holder: FakeHolder) {
            if (!holder.surfaceValid) return
            val _ = coordinator.onSurfaceCreated { FakeSwapChain("${holder.name}-${++swapChainSeq}") }
        }

        fun attach(surfaceView: FakeSurfaceView) {
            if (destroyed) return
            if (attachedSurface === surfaceView) return
            SurfaceCallbackPolicy.attach(
                previousSurface = attachedSurface,
                newSurface = surfaceView,
                holderOf = { it.holder },
                removeCallback = { h ->
                    h.removeCalls++
                    if (h.callbackCount > 0) h.callbackCount--
                },
                addCallback = { h ->
                    h.addCalls++
                    h.callbackCount++
                },
                onReplaceSurface = {
                    val _ = coordinator.onSurfaceDestroyed()
                },
                onAttachSurface = { next ->
                    attachedSurface = next
                    attachedHolder = next.holder
                },
            )
            val holder = surfaceView.holder
            if (holder.surfaceValid) {
                width = surfaceView.width.coerceAtLeast(1)
                height = surfaceView.height.coerceAtLeast(1)
                recreateSwapChain(holder)
            }
        }

        fun surfaceCreated(holder: FakeHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            recreateSwapChain(holder)
        }

        fun surfaceChanged(holder: FakeHolder, nextWidth: Int, nextHeight: Int) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            width = nextWidth.coerceAtLeast(1)
            height = nextHeight.coerceAtLeast(1)
        }

        fun surfaceDestroyed(holder: FakeHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            displayPowerStopCalls++
            val _ = coordinator.onSurfaceDestroyed()
            if (pendingGpuCacheFlush) {
                gpuCacheFlushScheduleCalls++
            }
        }

        val holderA = FakeHolder("A", surfaceValid = true)
        val viewA = FakeSurfaceView(holderA, width = 1080, height = 1920)
        val holderB = FakeHolder("B", surfaceValid = false)
        val viewB = FakeSurfaceView(holderB, width = 1440, height = 2560)

        // 1. Initial attach with an already-valid surface creates the SwapChain immediately.
        attach(viewA)
        val swapChainA = coordinator.windowSwapChain
        assertNotNull("valid surface creates SwapChain immediately on attach", swapChainA)
        assertSame(holderA, attachedHolder)
        assertEquals(1, holderA.callbackCount)
        assertEquals(1080, width)
        assertEquals(1920, height)

        // 2. Compose recomposition passing the same SurfaceView is a no-op (idempotent).
        attach(viewA)
        assertSame(swapChainA, coordinator.windowSwapChain)
        assertEquals(1, holderA.addCalls)
        assertTrue(destroyedSwapChains.isEmpty())

        // 3. Replacing with a new SurfaceView whose Surface is NOT yet valid retires swapChainA immediately.
        attach(viewB)
        assertEquals(0, holderA.callbackCount)
        assertEquals(1, holderB.callbackCount)
        assertSame(holderB, attachedHolder)
        assertNull("prior SwapChain must be retired even when replacement Surface is invalid", coordinator.windowSwapChain)
        assertEquals(listOf(swapChainA), destroyedSwapChains)

        // 4. Replacement surface becomes valid and receives surfaceCreated + surfaceChanged.
        holderB.surfaceValid = true
        surfaceCreated(holderB)
        surfaceChanged(holderB, 1440, 2560)
        val swapChainB = coordinator.windowSwapChain
        assertNotNull(swapChainB)
        assertEquals(1440, width)
        assertEquals(2560, height)

        // 5. Late callbacks from stale holderA perform no state mutation and leave swapChainB intact.
        surfaceCreated(holderA)
        surfaceChanged(holderA, 640, 480)
        surfaceDestroyed(holderA)
        assertSame(swapChainB, coordinator.windowSwapChain)
        assertEquals(1440, width)
        assertEquals(2560, height)
        assertEquals(0, displayPowerStopCalls)
        assertEquals(0, gpuCacheFlushScheduleCalls)

        // 6. Post-destroy surfaceDestroyed triggers zero teardown or GPU cache flush schedule calls.
        destroyed = true
        surfaceDestroyed(holderB)
        assertEquals(0, displayPowerStopCalls)
        assertEquals(0, gpuCacheFlushScheduleCalls)
        assertSame(swapChainB, coordinator.windowSwapChain)
    }

    @Test
    fun `planet Filament attachSurface deduplicates callbacks retires prior SwapChain and rejects stale holders`() {
        val destroyedSwapChains = mutableListOf<FakeSwapChain>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { destroyedSwapChains += it },
        )

        var attachedSurface: FakeSurfaceView? = null
        var attachedHolder: FakeHolder? = null
        var destroyed = false
        var started = false
        var width = 1
        var height = 1
        var swapChainSeq = 0

        fun attachSurface(surfaceView: FakeSurfaceView) {
            if (destroyed) return
            SurfaceCallbackPolicy.attach(
                previousSurface = attachedSurface,
                newSurface = surfaceView,
                holderOf = { it.holder },
                removeCallback = { h ->
                    h.removeCalls++
                    if (h.callbackCount > 0) h.callbackCount--
                },
                addCallback = { h ->
                    h.addCalls++
                    h.callbackCount++
                },
                onReplaceSurface = {
                    started = false
                    attachedHolder = null
                    val _ = coordinator.onSurfaceDestroyed()
                },
                onAttachSurface = { next ->
                    attachedSurface = next
                },
            )
        }

        fun surfaceCreated(holder: FakeHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            if (!holder.surfaceValid) return
            attachedHolder = holder
            started = true
            val _ = coordinator.onSurfaceCreated { FakeSwapChain("${holder.name}-${++swapChainSeq}") }
        }

        fun surfaceChanged(holder: FakeHolder, nextWidth: Int, nextHeight: Int) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            width = nextWidth.coerceAtLeast(1)
            height = nextHeight.coerceAtLeast(1)
        }

        fun surfaceDestroyed(holder: FakeHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            started = false
            attachedHolder = null
            val _ = coordinator.onSurfaceDestroyed()
        }

        val holderA = FakeHolder("A", surfaceValid = true)
        val holderB = FakeHolder("B", surfaceValid = true)
        val viewA = FakeSurfaceView(holderA)
        val viewB = FakeSurfaceView(holderB)

        attachSurface(viewA)
        surfaceCreated(holderA)
        surfaceChanged(holderA, 1080, 2400)
        val swapChainA = coordinator.windowSwapChain
        assertNotNull(swapChainA)
        assertEquals(1, holderA.callbackCount)

        // Repeated attachSurface on same view deduplicates callbacks without retiring swapChainA.
        attachSurface(viewA)
        assertEquals(1, holderA.callbackCount)
        assertSame(swapChainA, coordinator.windowSwapChain)
        assertTrue(destroyedSwapChains.isEmpty())

        // Replacing with viewB retires swapChainA immediately.
        attachSurface(viewB)
        assertEquals(0, holderA.callbackCount)
        assertEquals(1, holderB.callbackCount)
        assertFalse(started)
        assertNull(attachedHolder)
        assertNull(coordinator.windowSwapChain)
        assertEquals(listOf(swapChainA), destroyedSwapChains)

        // New holderB creates its SwapChain.
        surfaceCreated(holderB)
        surfaceChanged(holderB, 1440, 3120)
        val swapChainB = coordinator.windowSwapChain
        assertNotNull(swapChainB)
        assertTrue(started)

        // Late callbacks from stale holderA are ignored.
        surfaceCreated(holderA)
        surfaceChanged(holderA, 320, 240)
        surfaceDestroyed(holderA)
        assertSame(swapChainB, coordinator.windowSwapChain)
        assertTrue(started)
        assertEquals(1440, width)
        assertEquals(3120, height)

        // Post-destroy callbacks are ignored.
        destroyed = true
        surfaceDestroyed(holderB)
        assertSame(swapChainB, coordinator.windowSwapChain)
    }

    @Test
    fun `planet GLES attachSurface detaches prior EGL window surface and ignores stale or post-destroy callbacks`() {
        var attachedSurface: FakeSurfaceView? = null
        var destroyed = false
        var activeEglOwner: String? = null
        var detachCalls = 0

        fun attachSurface(surfaceView: FakeSurfaceView) {
            if (destroyed) return
            SurfaceCallbackPolicy.attach(
                previousSurface = attachedSurface,
                newSurface = surfaceView,
                holderOf = { it.holder },
                removeCallback = { h ->
                    h.removeCalls++
                    if (h.callbackCount > 0) h.callbackCount--
                },
                addCallback = { h ->
                    h.addCalls++
                    h.callbackCount++
                },
                onReplaceSurface = {
                    detachCalls++
                    activeEglOwner = null
                },
                onAttachSurface = { next ->
                    attachedSurface = next
                },
            )
        }

        fun surfaceCreated(holder: FakeHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            if (!holder.surfaceValid) return
            activeEglOwner = holder.name
        }

        fun surfaceDestroyed(holder: FakeHolder) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, holder, attachedSurface?.holder)) return
            detachCalls++
            activeEglOwner = null
        }

        val holderA = FakeHolder("A", surfaceValid = true)
        val holderB = FakeHolder("B", surfaceValid = true)
        val viewA = FakeSurfaceView(holderA)
        val viewB = FakeSurfaceView(holderB)

        attachSurface(viewA)
        surfaceCreated(holderA)
        assertEquals("A", activeEglOwner)
        assertEquals(0, detachCalls)

        // Reattaching viewB detaches holderA's EGL window surface immediately.
        attachSurface(viewB)
        assertEquals(1, detachCalls)
        assertNull(activeEglOwner)

        // holderB attaches its EGL window surface.
        surfaceCreated(holderB)
        assertEquals("B", activeEglOwner)

        // Stale holderA callbacks leave holderB's EGL window surface intact.
        surfaceCreated(holderA)
        surfaceDestroyed(holderA)
        assertEquals("B", activeEglOwner)
        assertEquals(1, detachCalls)

        // Post-destroy surfaceDestroyed does not detach again.
        destroyed = true
        surfaceDestroyed(holderB)
        assertEquals(1, detachCalls)
        assertEquals("B", activeEglOwner)
    }

    @Test
    fun `replacement stop schedules trim previously waiting for a render frame`() {
        val pending = PendingTrimSignal()
        val posted = mutableListOf<Runnable>()
        var started = true
        var drained = 0
        val dispatcher = RenderThreadTrimDispatcher(
            pendingTrim = pending,
            postToMain = { posted += it },
            removeFromMain = { runnable -> val _ = posted.remove(runnable) },
            isStarted = { started },
            isDestroyed = { false },
            onDrainStopped = {
                assertEquals(MemoryTrimTier.AGGRESSIVE, pending.consumeTier())
                drained++
            },
        )
        val old = FakeSurfaceView(FakeHolder("old", surfaceValid = true))
        val replacement = FakeSurfaceView(FakeHolder("replacement", surfaceValid = false))
        dispatcher.requestTrim(MemoryTrimTier.AGGRESSIVE)
        assertTrue(pending.isPending)
        assertTrue(posted.isEmpty())

        SurfaceCallbackPolicy.attach(
            previousSurface = old,
            newSurface = replacement,
            holderOf = { it.holder },
            removeCallback = {},
            addCallback = {},
            onReplaceSurface = {
                started = false
                dispatcher.onStopped()
            },
            onAttachSurface = {},
        )
        assertEquals(1, posted.size)
        posted.removeAt(0).run()
        assertEquals(1, drained)
        assertFalse(pending.isPending)
        dispatcher.onStopped()
        assertTrue(posted.isEmpty())
    }
}
