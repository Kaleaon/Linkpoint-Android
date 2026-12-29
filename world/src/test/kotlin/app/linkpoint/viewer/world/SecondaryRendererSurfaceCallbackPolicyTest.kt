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

    private class FakeSurfaceTexture(val name: String)

    private class FakeTextureSurface(val texture: FakeSurfaceTexture) {
        var valid: Boolean = true
        var released: Boolean = false

        fun release() {
            released = true
            valid = false
        }
    }

    private class FakeTextureView(
        var surfaceTexture: FakeSurfaceTexture?,
        var isAvailable: Boolean,
        val width: Int = 1080,
        val height: Int = 1920,
    ) {
        var listener: Any? = null
        var setListenerCalls: Int = 0
        var clearListenerCalls: Int = 0
    }

    @Test
    fun `offline studio TextureView attach manages Surface and SwapChain across replace resize detach and destroy`() {
        val destroyedSwapChains = mutableListOf<FakeSwapChain>()
        val createdSurfaces = mutableListOf<FakeTextureSurface>()
        val coordinator = SwapChainLifecycleCoordinator<FakeSwapChain>(
            flushAndWait = { true },
            destroySwapChain = { destroyedSwapChains += it },
        )

        val listenerToken = Any()
        var attachedTextureView: FakeTextureView? = null
        var attachedSurfaceTexture: FakeSurfaceTexture? = null
        var attachedSurface: FakeTextureSurface? = null
        var destroyed = false
        var width = 1
        var height = 1
        var swapChainSeq = 0
        var displayPowerStopCalls = 0
        var gpuCacheFlushScheduleCalls = 0
        val pendingGpuCacheFlush = true

        fun releaseAttachedSurface() {
            attachedSurface?.release()
            attachedSurface = null
            attachedSurfaceTexture = null
        }

        fun releaseAttachedSurfaceAndSwapChain() {
            val _ = coordinator.onSurfaceDestroyed()
            releaseAttachedSurface()
        }

        fun recreateSwapChain(surfaceTexture: FakeSurfaceTexture) {
            if (destroyed) return
            if (attachedSurfaceTexture === surfaceTexture && attachedSurface?.valid == true && coordinator.windowSwapChain != null) {
                return
            }
            releaseAttachedSurfaceAndSwapChain()
            val surface = FakeTextureSurface(surfaceTexture).also { createdSurfaces += it }
            attachedSurfaceTexture = surfaceTexture
            attachedSurface = surface
            val _ = coordinator.onSurfaceCreated { FakeSwapChain("${surfaceTexture.name}-${++swapChainSeq}") }
        }

        fun attach(textureView: FakeTextureView) {
            if (destroyed) return
            if (attachedTextureView === textureView) return
            SurfaceCallbackPolicy.attach(
                previousSurface = attachedTextureView,
                newSurface = textureView,
                holderOf = { it },
                removeCallback = { view ->
                    if (view.listener === listenerToken) {
                        view.listener = null
                        view.clearListenerCalls++
                    }
                },
                addCallback = { view ->
                    view.listener = listenerToken
                    view.setListenerCalls++
                },
                onReplaceSurface = {
                    releaseAttachedSurfaceAndSwapChain()
                },
                onAttachSurface = { next ->
                    attachedTextureView = next
                },
            )
            val existingTexture = textureView.surfaceTexture
            if (textureView.isAvailable && existingTexture != null) {
                width = textureView.width.coerceAtLeast(1)
                height = textureView.height.coerceAtLeast(1)
                recreateSwapChain(existingTexture)
            }
        }

        fun onSurfaceTextureAvailable(surfaceTexture: FakeSurfaceTexture, nextWidth: Int, nextHeight: Int) {
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, attachedTextureView?.surfaceTexture)) {
                return
            }
            width = nextWidth.coerceAtLeast(1)
            height = nextHeight.coerceAtLeast(1)
            recreateSwapChain(surfaceTexture)
        }

        fun onSurfaceTextureSizeChanged(surfaceTexture: FakeSurfaceTexture, nextWidth: Int, nextHeight: Int) {
            val activeTexture = attachedSurfaceTexture ?: attachedTextureView?.surfaceTexture
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, activeTexture)) return
            width = nextWidth.coerceAtLeast(1)
            height = nextHeight.coerceAtLeast(1)
        }

        fun onSurfaceTextureDestroyed(surfaceTexture: FakeSurfaceTexture): Boolean {
            val activeTexture = attachedSurfaceTexture ?: attachedTextureView?.surfaceTexture
            if (!SurfaceCallbackPolicy.shouldHandleCallback(destroyed, surfaceTexture, activeTexture)) return true
            displayPowerStopCalls++
            releaseAttachedSurfaceAndSwapChain()
            if (pendingGpuCacheFlush) {
                gpuCacheFlushScheduleCalls++
            }
            return true
        }

        val textureA = FakeSurfaceTexture("A")
        val viewA = FakeTextureView(surfaceTexture = textureA, isAvailable = true, width = 720, height = 900)
        val textureB = FakeSurfaceTexture("B")
        val viewB = FakeTextureView(surfaceTexture = null, isAvailable = false, width = 1080, height = 1350)

        // 1. Initial attach with an already-available TextureView creates Surface + SwapChain immediately.
        attach(viewA)
        val swapChainA = coordinator.windowSwapChain
        val surfaceA = attachedSurface
        assertNotNull(swapChainA)
        assertNotNull(surfaceA)
        assertSame(listenerToken, viewA.listener)
        assertEquals(1, viewA.setListenerCalls)
        assertEquals(720, width)
        assertEquals(900, height)

        // 2. Recomposition passing the same TextureView is idempotent.
        attach(viewA)
        assertSame(swapChainA, coordinator.windowSwapChain)
        assertSame(surfaceA, attachedSurface)
        assertEquals(1, createdSurfaces.size)
        assertTrue(destroyedSwapChains.isEmpty())

        // 3. Re-entrant onSurfaceTextureAvailable for the same SurfaceTexture does not recreate Surface/SwapChain.
        onSurfaceTextureAvailable(textureA, 720, 900)
        assertSame(swapChainA, coordinator.windowSwapChain)
        assertSame(surfaceA, attachedSurface)
        assertEquals(1, createdSurfaces.size)

        // 4. Replacing with an unavailable TextureView B detaches A, retires swapChainA, and releases surfaceA.
        attach(viewB)
        assertNull(viewA.listener)
        assertEquals(1, viewA.clearListenerCalls)
        assertSame(listenerToken, viewB.listener)
        assertNull(coordinator.windowSwapChain)
        assertNull(attachedSurface)
        assertTrue("Replaced TextureView Surface must be released immediately", surfaceA!!.released)
        assertEquals(listOf(swapChainA), destroyedSwapChains)

        // 5. TextureView B becomes available and resizes.
        viewB.surfaceTexture = textureB
        viewB.isAvailable = true
        onSurfaceTextureAvailable(textureB, 1080, 1350)
        val swapChainB = coordinator.windowSwapChain
        val surfaceB = attachedSurface
        assertNotNull(swapChainB)
        assertNotNull(surfaceB)
        assertFalse(surfaceB!!.released)

        onSurfaceTextureSizeChanged(textureB, 900, 1125)
        assertEquals(900, width)
        assertEquals(1125, height)

        // 6. Stale callbacks from textureA do not disturb textureB, and stale destroy still returns true.
        onSurfaceTextureAvailable(textureA, 640, 480)
        onSurfaceTextureSizeChanged(textureA, 640, 480)
        assertTrue(onSurfaceTextureDestroyed(textureA))
        assertSame(swapChainB, coordinator.windowSwapChain)
        assertSame(surfaceB, attachedSurface)
        assertFalse(surfaceB.released)
        assertEquals(900, width)
        assertEquals(1125, height)
        assertEquals(0, displayPowerStopCalls)
        assertEquals(0, gpuCacheFlushScheduleCalls)

        // 7. Active onSurfaceTextureDestroyed retires SwapChain and releases Surface before returning true.
        assertTrue(onSurfaceTextureDestroyed(textureB))
        assertNull(coordinator.windowSwapChain)
        assertNull(attachedSurface)
        assertTrue("Detached TextureView Surface must be released before returning true", surfaceB.released)
        assertEquals(listOf(swapChainA, swapChainB), destroyedSwapChains)
        assertEquals(1, displayPowerStopCalls)
        assertEquals(1, gpuCacheFlushScheduleCalls)

        // 8. Post-destroy callback performs zero mutations and returns true.
        destroyed = true
        assertTrue(onSurfaceTextureDestroyed(textureB))
        assertEquals(1, displayPowerStopCalls)
        assertEquals(1, gpuCacheFlushScheduleCalls)
    }
}
