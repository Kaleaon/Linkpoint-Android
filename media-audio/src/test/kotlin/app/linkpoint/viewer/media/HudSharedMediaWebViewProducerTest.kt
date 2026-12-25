package app.linkpoint.viewer.media

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.audio.MediaDomainDecision
import app.linkpoint.core.audio.MediaDomainFilterStore
import app.linkpoint.core.audio.MediaFilterRules
import app.linkpoint.core.audio.MediaFilterSource
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class HudSharedMediaWebViewProducerTest {

    private class FakeSurface(
        initialWidth: Int,
        initialHeight: Int,
        private val onCrashCallback: () -> Unit,
        private val fillByte: Byte = 0x5A,
    ) : HudSharedMediaSurface {
        override var width: Int = initialWidth
            private set
        override var height: Int = initialHeight
            private set
        override var loadedUrl: String? = null
            private set
        override var isDestroyed: Boolean = false
            private set

        val loadedUrls = mutableListOf<String>()
        val resizeHistory = mutableListOf<Pair<Int, Int>>()
        var captureCount: Int = 0
            private set
        var destroyCount: Int = 0
            private set

        override fun resize(width: Int, height: Int) {
            this.width = width
            this.height = height
            resizeHistory += width to height
        }

        override fun loadUrl(url: String) {
            loadedUrl = url
            loadedUrls += url
        }

        override fun captureRgba(backgroundColorArgb: Int): ByteArray? {
            if (isDestroyed) return null
            captureCount++
            return ByteArray(width * height * 4) { fillByte }
        }

        override fun destroy() {
            if (isDestroyed) return
            isDestroyed = true
            destroyCount++
        }

        fun simulateRenderProcessGone() {
            destroy()
            onCrashCallback()
        }
    }

    private fun stubHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun seedMediaPrim(
        session: ViewerSession,
        localId: Long,
        fullId: UUID = UUID.randomUUID(),
        parentId: Long = 0L,
        attachmentPoint: Int = 0,
        url: String = "https://example.com/hud",
        widthPx: Int = 512,
        heightPx: Int = 256,
        play: Boolean = true,
        clearFocusAfterSeed: Boolean = true,
        whitelistEnable: Boolean = false,
        whitelist: List<String> = emptyList(),
    ): UUID {
        val entry = MediaEntry(
            homeUrl = url,
            currentUrl = url,
            autoPlay = true,
            autoLoop = true,
            widthPx = widthPx,
            heightPx = heightPx,
            whitelistEnable = whitelistEnable,
            whitelist = whitelist,
        )
        val obj = SimObject(
            localId = localId,
            fullId = fullId,
            parentId = parentId,
            attachmentPoint = attachmentPoint,
            position = Vec3(128f, 128f, 25f),
            mediaEntries = listOf(entry),
            mediaTextureIds = listOf(UUID.randomUUID()),
        )
        session.scene.putForTest(obj)
        session.focusObjectMedia(fullId, 0)
        if (clearFocusAfterSeed) {
            session.clearObjectMediaFocus()
        }
        if (play) {
            session.playObjectMedia(fullId, 0)
        } else {
            session.stopObjectMedia(fullId, 0)
        }
        return fullId
    }

    @Test
    fun pollsOnlyWornHudFacesInLoadingOrPlayingState() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            // 1. Worn HUD root prim in PLAYING state -> should produce
            val hudRootId = seedMediaPrim(
                session = session,
                localId = 10L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-root",
                widthPx = 128,
                heightPx = 128,
                play = true,
            )
            // 2. Child prim linked to a HUD root prim worn by the avatar in PLAYING state -> should produce
            val avatarObj = SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = 47,
                position = Vec3.ZERO,
            )
            session.scene.putForTest(avatarObj)
            val hudLinkRoot = SimObject(
                localId = 20L,
                fullId = UUID.randomUUID(),
                parentId = avatarObj.localId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
            )
            session.scene.putForTest(hudLinkRoot)
            val hudChildId = seedMediaPrim(
                session = session,
                localId = 21L,
                parentId = 20L,
                attachmentPoint = 0,
                url = "https://example.com/hud-child",
                widthPx = 64,
                heightPx = 64,
                play = true,
            )
            // 3. In-world (non-HUD) prim in PLAYING state -> must be ignored
            val worldId = seedMediaPrim(
                session = session,
                localId = 30L,
                attachmentPoint = 0,
                url = "https://example.com/world-tv",
                widthPx = 128,
                heightPx = 128,
                play = true,
            )
            // 4. Body attachment (non-HUD, id 1 = Chest) in PLAYING state -> must be ignored
            val bodyId = seedMediaPrim(
                session = session,
                localId = 40L,
                attachmentPoint = 1,
                url = "https://example.com/chest-badge",
                widthPx = 128,
                heightPx = 128,
                play = true,
            )
            // 5. Worn HUD in IDLE state (not playing/loading) -> must be ignored
            val idleHudId = seedMediaPrim(
                session = session,
                localId = 50L,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://example.com/idle-hud",
                widthPx = 128,
                heightPx = 128,
                play = false,
            )
            // 6. Worn HUD pointing at direct video stream -> must be ignored by WebView producer
            val videoHudId = seedMediaPrim(
                session = session,
                localId = 60L,
                attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                url = "https://example.com/stream.mp4",
                widthPx = 128,
                heightPx = 128,
                play = true,
            )

            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
            )

            val submitted = producer.pollAndProduce()
            assertEquals(2, submitted)
            assertEquals(2, producer.activePoolSize)
            assertEquals(
                setOf(HudSharedMediaFaceKey(hudRootId, 0), HudSharedMediaFaceKey(hudChildId, 0)),
                producer.activeFaceKeys,
            )
            assertFalse(HudSharedMediaFaceKey(worldId, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(bodyId, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(idleHudId, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(videoHudId, 0) in producer.activeFaceKeys)

            val drained = session.drainMediaFrames()
            assertEquals(2, drained.size)
            assertEquals(setOf(hudRootId, hudChildId), drained.map { it.objectId }.toSet())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun throttlesCaptureCadenceWithinFiveToTenHzBand() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val hudId = seedMediaPrim(
                session = session,
                localId = 100L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                widthPx = 64,
                heightPx = 64,
            )

            val surfaces = mutableListOf<FakeSurface>()
            var nowMs = 10_000L
            // Requesting 10ms (100 Hz) must clamp to MIN_CAPTURE_INTERVAL_MS (100ms = 10 Hz).
            val fastProducer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash).also { surfaces += it } },
                captureIntervalMs = 10L,
                clockMs = { nowMs },
            )
            assertEquals(HudSharedMediaWebViewProducer.MIN_CAPTURE_INTERVAL_MS, fastProducer.effectiveCaptureIntervalMs)

            // Requesting 1000ms (1 Hz) must clamp to MAX_CAPTURE_INTERVAL_MS (200ms = 5 Hz).
            val slowProducer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash) },
                captureIntervalMs = 1_000L,
                clockMs = { nowMs },
            )
            assertEquals(HudSharedMediaWebViewProducer.MAX_CAPTURE_INTERVAL_MS, slowProducer.effectiveCaptureIntervalMs)

            // First tick captures immediately.
            assertEquals(1, fastProducer.pollAndProduce())
            assertEquals(1, surfaces.single().captureCount)
            assertEquals(1, session.drainMediaFrames().size)

            // 50ms later (< 100ms interval): throttled, no capture.
            nowMs += 50L
            assertEquals(0, fastProducer.pollAndProduce())
            assertEquals(1, surfaces.single().captureCount)

            // 99ms total elapsed: still throttled.
            nowMs += 49L
            assertEquals(0, fastProducer.pollAndProduce())
            assertEquals(1, surfaces.single().captureCount)

            // 100ms total elapsed: allowed to capture again.
            nowMs += 1L
            assertEquals(1, fastProducer.pollAndProduce())
            assertEquals(2, surfaces.single().captureCount)
            val drained = session.drainMediaFrames()
            assertEquals(1, drained.size)
            assertEquals(hudId, drained.single().objectId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun capsConcurrentWebViewPoolAndEvictsCleanlyOnTierDowngrade() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val ids = (1..5).map { idx ->
                seedMediaPrim(
                    session = session,
                    localId = 200L + idx,
                    fullId = UUID(0L, idx.toLong()),
                    attachmentPoint = AttachmentPoint.HUD_TOP,
                    url = "https://example.com/hud/$idx",
                    widthPx = 64,
                    heightPx = 64,
                )
            }
            // Focus the 5th HUD so it gets priority over unfocused HUDs.
            session.focusObjectMedia(ids[4], 0)

            var currentTier = DeviceTier.HIGH_END
            val surfacesByOrder = mutableListOf<FakeSurface>()
            var nowMs = 5_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { currentTier },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash).also { surfacesByOrder += it } },
                clockMs = { nowMs },
            )

            // HIGH_END caps pool at 4. Focused HUD #5 must be included.
            assertEquals(4, producer.pollAndProduce())
            assertEquals(HudSharedMediaWebViewProducer.HIGH_END_MAX_WEBVIEW_POOL_SIZE, producer.activePoolSize)
            assertTrue(HudSharedMediaFaceKey(ids[4], 0) in producer.activeFaceKeys)
            val _ = session.drainMediaFrames()

            // Downgrade to CONSTRAINED (max pool = 2): 2 slots must be evicted and destroyed cleanly.
            currentTier = DeviceTier.CONSTRAINED
            nowMs += 200L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(HudSharedMediaWebViewProducer.CONSTRAINED_MAX_WEBVIEW_POOL_SIZE, producer.activePoolSize)
            assertTrue(HudSharedMediaFaceKey(ids[4], 0) in producer.activeFaceKeys)
            assertEquals(2, surfacesByOrder.count { it.isDestroyed })
            assertEquals(2, surfacesByOrder.count { !it.isDestroyed })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun capsCaptureDimensionsToRenderTierPolicyMaxMediaTextureDimension() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val hudId = seedMediaPrim(
                session = session,
                localId = 300L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                widthPx = 2048,
                heightPx = 1024,
            )

            var tier = DeviceTier.HIGH_END
            val surfaces = mutableListOf<FakeSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { tier },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash).also { surfaces += it } },
                clockMs = { nowMs },
            )

            // HIGH_END allows 2048x1024.
            assertEquals(1, producer.pollAndProduce())
            val highEndFrame = session.drainMediaFrames().single().frame
            assertEquals(RenderTierPolicy.HIGH_END.maxMediaTextureDimension, highEndFrame.textureWidth)
            assertEquals(1024, highEndFrame.textureHeight)

            // STANDARD caps to 1024x1024.
            tier = DeviceTier.STANDARD
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val standardFrame = session.drainMediaFrames().single().frame
            assertEquals(RenderTierPolicy.STANDARD.maxMediaTextureDimension, standardFrame.textureWidth)
            assertEquals(1024, standardFrame.textureHeight)

            // CONSTRAINED caps to 256x256 and resizes existing surface in place.
            tier = DeviceTier.CONSTRAINED
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val constrainedFrame = session.drainMediaFrames().single().frame
            assertEquals(RenderTierPolicy.CONSTRAINED.maxMediaTextureDimension, constrainedFrame.textureWidth)
            assertEquals(RenderTierPolicy.CONSTRAINED.maxMediaTextureDimension, constrainedFrame.textureHeight)
            assertEquals(1, surfaces.size)
            assertEquals(listOf(1024 to 1024, 256 to 256), surfaces.single().resizeHistory)
            assertEquals(hudId, session.mediaImplsSnapshot().single().objectId)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun respectsViewerSessionMediaFrameQueueByteBudgetBackpressure() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // Each 64x64 RGBA8 frame = 16,384 bytes. Budget allows exactly 1 frame per tick.
            val singleFrameBytes = 64L * 64L * 4L
            val session = ViewerSession(
                http = stubHttp(),
                scope = scope,
                deviceTier = DeviceTier.STANDARD,
                maxMediaFrameQueueBytes = singleFrameBytes,
            )
            val hudA = seedMediaPrim(
                session = session,
                localId = 400L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-a",
                widthPx = 64,
                heightPx = 64,
            )
            val hudB = seedMediaPrim(
                session = session,
                localId = 401L,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://example.com/hud-b",
                widthPx = 64,
                heightPx = 64,
            )
            // Focus hudA so it is deterministically prioritized first.
            session.focusObjectMedia(hudA, 0)

            val surfaces = mutableListOf<FakeSurface>()
            var nowMs = 2_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash).also { surfaces += it } },
                queueByteBudgetProvider = { singleFrameBytes },
                clockMs = { nowMs },
            )

            // First face fills the per-tick queue byte budget; second face is skipped without wasting a draw.
            assertEquals(1, producer.pollAndProduce())
            assertEquals(2, surfaces.size)
            assertEquals(1, surfaces[0].captureCount)
            assertEquals(0, surfaces[1].captureCount)

            val drained = session.drainMediaFrames()
            assertEquals(1, drained.size)
            assertEquals(hudA, drained.single().objectId)
            assertEquals(singleFrameBytes, drained.single().frame.rgba.size.toLong())

            // On the next tick within hudA's throttle window, hudB (not yet captured) fits in the budget.
            nowMs += 50L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, surfaces[0].captureCount)
            assertEquals(1, surfaces[1].captureCount)
            val drainedB = session.drainMediaFrames()
            assertEquals(1, drainedB.size)
            assertEquals(hudB, drainedB.single().objectId)

            // Also verify oversized single frame (> entire budget) never triggers capture.
            val oversizedSession = ViewerSession(
                http = stubHttp(),
                scope = scope,
                deviceTier = DeviceTier.STANDARD,
                maxMediaFrameQueueBytes = singleFrameBytes - 1L,
            )
            val _ = seedMediaPrim(
                session = oversizedSession,
                localId = 402L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                widthPx = 64,
                heightPx = 64,
            )
            val oversizedSurfaces = mutableListOf<FakeSurface>()
            val oversizedProducer = HudSharedMediaWebViewProducer(
                session = oversizedSession,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash).also { oversizedSurfaces += it } },
                queueByteBudgetProvider = { singleFrameBytes - 1L },
                clockMs = { nowMs },
            )
            assertEquals(0, oversizedProducer.pollAndProduce())
            assertEquals(0, oversizedSurfaces.single().captureCount)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun destroysSurfacesCleanlyOnStopDetachRenderCrashAndDispose() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val hudA = seedMediaPrim(
                session = session,
                localId = 500L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/a",
                widthPx = 64,
                heightPx = 64,
            )
            val hudB = seedMediaPrim(
                session = session,
                localId = 501L,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://example.com/b",
                widthPx = 64,
                heightPx = 64,
            )
            val hudC = seedMediaPrim(
                session = session,
                localId = 502L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                url = "https://example.com/c",
                widthPx = 64,
                heightPx = 64,
            )

            val surfaceMap = mutableMapOf<String, FakeSurface>()
            var nowMs = 3_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { surface ->
                        surfaceMap["s${surfaceMap.size}"] = surface
                    }
                },
                clockMs = { nowMs },
            )

            assertEquals(3, producer.pollAndProduce())
            assertEquals(3, producer.activePoolSize)
            val surfaceByUrl = surfaceMap.values.associateBy { it.loadedUrl }
            val surfaceA = surfaceByUrl["https://example.com/a"]
            val surfaceB = surfaceByUrl["https://example.com/b"]
            val surfaceC = surfaceByUrl["https://example.com/c"]
            assertNotNull(surfaceA)
            assertNotNull(surfaceB)
            assertNotNull(surfaceC)

            // 1. Stop hudA -> destroyed on next poll.
            session.stopObjectMedia(hudA, 0)
            nowMs += 200L
            val _ = session.drainMediaFrames()
            assertEquals(2, producer.pollAndProduce())
            assertTrue(surfaceA!!.isDestroyed)
            assertEquals(1, surfaceA.destroyCount)
            assertFalse(surfaceB!!.isDestroyed)

            // 2. Detach hudB (killed from scene) -> destroyed on next poll.
            val _ = session.scene.process(Received(Msg.KillObject, WireWriter().u8(1).u32(501L).toByteArray()))
            nowMs += 200L
            val _ = session.drainMediaFrames()
            assertEquals(1, producer.pollAndProduce())
            assertTrue(surfaceB.isDestroyed)
            assertEquals(1, surfaceB.destroyCount)
            assertEquals(setOf(HudSharedMediaFaceKey(hudC, 0)), producer.activeFaceKeys)

            // 3. Simulate Chromium render process crash on hudC -> evicted cleanly, recreated on next poll.
            surfaceC!!.simulateRenderProcessGone()
            assertTrue(surfaceC.isDestroyed)
            assertEquals(0, producer.activePoolSize)

            nowMs += 200L
            val _ = session.drainMediaFrames()
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, producer.activePoolSize)
            val recreatedSurface = surfaceMap.values.last()
            assertFalse(recreatedSurface.isDestroyed)

            // 4. Dispose producer (WorldScreen dispose) -> destroys remaining surfaces and ignores future polls.
            producer.dispose()
            assertTrue(recreatedSurface.isDestroyed)
            assertEquals(1, recreatedSurface.destroyCount)
            assertEquals(0, producer.activePoolSize)

            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertEquals(hudB.toString().isNotEmpty(), true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun focusingNonAutoplayHudFaceRendersOnNextCaptureTickWithoutSecondTap() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val hudId = UUID.randomUUID()
            val entry = MediaEntry(
                homeUrl = "https://example.com/hud-manual-panel",
                currentUrl = "",
                autoPlay = false,
                firstClickInteract = false,
                widthPx = 128,
                heightPx = 128,
            )
            session.scene.putForTest(
                SimObject(
                    localId = 601L,
                    fullId = hudId,
                    attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                    position = Vec3.ZERO,
                    mediaEntries = listOf(entry),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )

            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 5_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
            )

            // Before focus, non-autoplay HUD face must not allocate an offscreen WebView.
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, createdSurfaces.size)

            // First tap focuses the face -> transitions to LOADING with homeUrl and renders on next capture tick.
            session.focusObjectMedia(hudId, 0)
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, createdSurfaces.size)
            assertEquals("https://example.com/hud-manual-panel", createdSurfaces.single().loadedUrl)
            assertEquals(setOf(HudSharedMediaFaceKey(hudId, 0)), producer.activeFaceKeys)

            val drained = session.drainMediaFrames()
            assertEquals(1, drained.size)
            assertEquals(hudId, drained.single().objectId)
            assertEquals(0, drained.single().faceIndex)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun enforcesPrimWhitelistOnInitialLoadAndEvictsWhenWhitelistRevokesUrl() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val blockedByWhitelistId = seedMediaPrim(
                session = session,
                localId = 600L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://untrusted.example/page",
                widthPx = 64,
                heightPx = 64,
                whitelistEnable = true,
                whitelist = listOf("https://trusted.example/"),
            )
            val allowedByWhitelistId = seedMediaPrim(
                session = session,
                localId = 601L,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://trusted.example/hud",
                widthPx = 64,
                heightPx = 64,
                whitelistEnable = true,
                whitelist = listOf("https://trusted.example/"),
            )

            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
            )

            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, createdSurfaces.size)
            assertEquals("https://trusted.example/hud", createdSurfaces.single().loadedUrl)
            assertEquals(setOf(HudSharedMediaFaceKey(allowedByWhitelistId, 0)), producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(blockedByWhitelistId, 0) in producer.activeFaceKeys)
            val _ = session.drainMediaFrames()

            // Narrow the prim whitelist so the currently loaded URL is no longer permitted -> slot evicted.
            val existingObj = session.scene.findByFullId(allowedByWhitelistId)!!
            val updatedEntry = existingObj.mediaEntries.first()!!.copy(
                whitelist = listOf("https://other.example/"),
            )
            session.scene.putForTest(existingObj.copy(mediaEntries = listOf(updatedEntry)))

            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.single().isDestroyed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun allowsWildcardAndSchemelessWhitelistEntriesOnHudFacesAndRejectsSpoofedHosts() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val wildcardAllowedId = seedMediaPrim(
                session = session,
                localId = 602L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://panel.trusted.example/app/hud",
                widthPx = 64,
                heightPx = 64,
                whitelistEnable = true,
                whitelist = listOf("https://*.trusted.example/app/*"),
            )
            val schemelessAllowedId = seedMediaPrim(
                session = session,
                localId = 603L,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://hud.example.org/status",
                widthPx = 64,
                heightPx = 64,
                whitelistEnable = true,
                whitelist = listOf("hud.example.org"),
            )
            val hostPrefixSpoofedId = seedMediaPrim(
                session = session,
                localId = 604L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                url = "https://hud.example.org.evil.test/status",
                widthPx = 64,
                heightPx = 64,
                whitelistEnable = true,
                whitelist = listOf("https://hud.example.org"),
            )
            val userInfoSpoofedId = seedMediaPrim(
                session = session,
                localId = 605L,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                url = "https://hud.example.org@evil.test/status",
                widthPx = 64,
                heightPx = 64,
                whitelistEnable = true,
                whitelist = listOf("https://hud.example.org/*"),
            )

            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
            )

            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, createdSurfaces.size)
            assertEquals(
                setOf("https://panel.trusted.example/app/hud", "https://hud.example.org/status"),
                createdSurfaces.mapNotNull { it.loadedUrl }.toSet(),
            )
            assertEquals(
                setOf(
                    HudSharedMediaFaceKey(wildcardAllowedId, 0),
                    HudSharedMediaFaceKey(schemelessAllowedId, 0),
                ),
                producer.activeFaceKeys,
            )
            assertFalse(HudSharedMediaFaceKey(hostPrefixSpoofedId, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(userInfoSpoofedId, 0) in producer.activeFaceKeys)
            val _ = session.drainMediaFrames()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun enforcesDomainFilterPromptDeduplicationConsentResumptionAndPolicyEviction() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val blockedId = seedMediaPrim(
                session = session,
                localId = 610L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://blocked.example/ad",
                widthPx = 64,
                heightPx = 64,
            )
            val unknownId = seedMediaPrim(
                session = session,
                localId = 611L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                url = "https://unknown.example/hud",
                widthPx = 64,
                heightPx = 64,
            )
            val nonWhitelistedUnknownId = seedMediaPrim(
                session = session,
                localId = 612L,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://unlisted.example/hud",
                widthPx = 64,
                heightPx = 64,
                whitelistEnable = true,
                whitelist = listOf("https://unknown.example/"),
            )

            val filterStore = MediaDomainFilterStore(
                initialRules = MediaFilterRules(blockedDomains = listOf("blocked.example")),
            )
            var filterEnabled = true
            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 2_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                domainFilterCheck = { url -> filterStore.evaluateUrl(url, filterEnabled = filterEnabled) },
                onDomainPromptRequired = { url ->
                    val _ = filterStore.requestPrompt(url, MediaFilterSource.SHARED_MEDIA)
                },
            )

            // Poll twice while filter is enabled: zero surfaces created, one deduplicated prompt queued.
            assertEquals(0, producer.pollAndProduce())
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertTrue(createdSurfaces.isEmpty())
            assertEquals(0, producer.activePoolSize)
            val prompts = filterStore.state.value.pendingPrompts
            assertEquals(1, prompts.size)
            assertEquals("unknown.example", prompts.single().domain)
            assertEquals(MediaFilterSource.SHARED_MEDIA, prompts.single().source)

            // Resident grants consent -> unknown HUD loads automatically on next poll tick.
            val _ = filterStore.resolvePrompt("unknown.example", MediaDomainDecision.ALLOW_ONCE)
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, createdSurfaces.size)
            assertEquals("https://unknown.example/hud", createdSurfaces.single().loadedUrl)
            assertEquals(setOf(HudSharedMediaFaceKey(unknownId, 0)), producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(blockedId, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(nonWhitelistedUnknownId, 0) in producer.activeFaceKeys)
            val _ = session.drainMediaFrames()

            // Resident denies the domain -> active slot is evicted and destroyed on next poll tick.
            val _ = filterStore.resolvePrompt("unknown.example", MediaDomainDecision.DENY_ONCE)
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.single().isDestroyed)

            // Disabling the media filter allows non-whitelisted-free domains, while whitelist still blocks unlisted.example.
            filterEnabled = false
            filterStore.clearSessionDecisions()
            nowMs += 200L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(
                setOf(HudSharedMediaFaceKey(blockedId, 0), HudSharedMediaFaceKey(unknownId, 0)),
                producer.activeFaceKeys,
            )
            assertFalse(HudSharedMediaFaceKey(nonWhitelistedUnknownId, 0) in producer.activeFaceKeys)
            val _ = session.drainMediaFrames()

            // Re-enabling the media filter during an active session evicts both unapproved/blocked slots immediately.
            filterEnabled = true
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.all { it.isDestroyed })
            assertEquals(listOf("unknown.example"), filterStore.state.value.pendingPrompts.map { it.domain })
        } finally {
            scope.cancel()
        }
    }
}
