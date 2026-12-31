package app.linkpoint.viewer.media

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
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
        val muteHistory = mutableListOf<Boolean>()
        var isMuted: Boolean = true
            private set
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

        override fun ensureMuted() {
            isMuted = true
            muteHistory += true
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
        position: Vec3 = Vec3(128f, 128f, 25f),
        url: String = "https://example.com/hud",
        widthPx: Int = 512,
        heightPx: Int = 256,
        autoScale: Boolean = true,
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
            autoScale = autoScale,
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
            position = position,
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
    fun pollsWornHudsBodyAttachmentsAndNearbyInWorldPrimsInLoadingOrPlayingState() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val cameraPos = Vec3(128f, 128f, 25f)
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
                position = cameraPos,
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
                position = Vec3.ZERO,
                url = "https://example.com/hud-child",
                widthPx = 64,
                heightPx = 64,
                play = true,
            )
            // 3. Nearby in-world (non-HUD) prim in PLAYING state -> should produce
            val worldId = seedMediaPrim(
                session = session,
                localId = 30L,
                attachmentPoint = 0,
                position = Vec3(135f, 128f, 25f),
                url = "https://example.com/world-tv",
                widthPx = 128,
                heightPx = 128,
                play = true,
            )
            // 4. Nearby body attachment (non-HUD, id 1 = Chest) in PLAYING state -> should produce
            val bodyId = seedMediaPrim(
                session = session,
                localId = 40L,
                parentId = avatarObj.localId,
                attachmentPoint = 1,
                position = Vec3(0f, 0.2f, 0.5f),
                url = "https://example.com/chest-badge",
                widthPx = 128,
                heightPx = 128,
                play = true,
            )
            // 5. Out-of-range unfocused in-world prim -> must be excluded
            val farWorldId = seedMediaPrim(
                session = session,
                localId = 45L,
                attachmentPoint = 0,
                position = Vec3(200f, 128f, 25f),
                url = "https://example.com/far-tv",
                widthPx = 128,
                heightPx = 128,
                play = true,
            )
            // 6. Worn HUD in STOPPED state (not playing/loading) -> must be ignored
            val idleHudId = seedMediaPrim(
                session = session,
                localId = 50L,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://example.com/idle-hud",
                widthPx = 128,
                heightPx = 128,
                play = false,
            )
            // 7. Worn HUD pointing at direct video stream -> must be ignored by WebView producer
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
                deviceTierProvider = { DeviceTier.HIGH_END },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                referencePositionProvider = { cameraPos },
                maxWorldMediaDistanceMeters = 32f,
            )

            val submitted = producer.pollAndProduce()
            assertEquals(4, submitted)
            assertEquals(4, producer.activePoolSize)
            assertEquals(
                setOf(
                    HudSharedMediaFaceKey(hudRootId, 0),
                    HudSharedMediaFaceKey(hudChildId, 0),
                    HudSharedMediaFaceKey(worldId, 0),
                    HudSharedMediaFaceKey(bodyId, 0),
                ),
                producer.activeFaceKeys,
            )
            assertFalse(HudSharedMediaFaceKey(farWorldId, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(idleHudId, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(videoHudId, 0) in producer.activeFaceKeys)

            val drained = session.drainMediaFrames()
            assertEquals(4, drained.size)
            assertEquals(setOf(hudRootId, hudChildId, worldId, bodyId), drained.map { it.objectId }.toSet())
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

            // Downgrade to CONSTRAINED (max pool = 1): 3 slots must be evicted and destroyed cleanly.
            currentTier = DeviceTier.CONSTRAINED
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(HudSharedMediaWebViewProducer.CONSTRAINED_MAX_WEBVIEW_POOL_SIZE, producer.activePoolSize)
            assertTrue(HudSharedMediaFaceKey(ids[4], 0) in producer.activeFaceKeys)
            assertEquals(3, surfacesByOrder.count { it.isDestroyed })
            assertEquals(1, surfacesByOrder.count { !it.isDestroyed })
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

            // STANDARD caps proportionally to 1024x512 (preserving 2:1 aspect ratio).
            tier = DeviceTier.STANDARD
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val standardFrame = session.drainMediaFrames().single().frame
            assertEquals(RenderTierPolicy.STANDARD.maxMediaTextureDimension, standardFrame.textureWidth)
            assertEquals(512, standardFrame.textureHeight)
            assertEquals(1024, standardFrame.dirtyWidth)
            assertEquals(512, standardFrame.dirtyHeight)

            // CONSTRAINED caps proportionally to 256x128 and resizes existing surface in place.
            tier = DeviceTier.CONSTRAINED
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val constrainedFrame = session.drainMediaFrames().single().frame
            assertEquals(RenderTierPolicy.CONSTRAINED.maxMediaTextureDimension, constrainedFrame.textureWidth)
            assertEquals(128, constrainedFrame.textureHeight)
            assertEquals(256, constrainedFrame.dirtyWidth)
            assertEquals(128, constrainedFrame.dirtyHeight)
            assertEquals(1, surfaces.size)
            assertEquals(listOf(1024 to 512, 256 to 128), surfaces.single().resizeHistory)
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
    fun missingFaceEntryBlocksNavigationAndEvictsCachedPlaybackWithoutEvictingReplacement() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val cameraPos = Vec3(128f, 128f, 25f)
            val url = "https://trusted.example/screen"
            val id = seedMediaPrim(
                session = session,
                localId = 607L,
                position = cameraPos,
                url = url,
                widthPx = 64,
                heightPx = 64,
                whitelistEnable = true,
                whitelist = listOf("https://trusted.example/"),
            )
            val original = session.scene.findByFullId(id)!!
            val surfaces = mutableListOf<FakeSurface>()
            val intercepts = mutableListOf<(String) -> Boolean>()
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { _, _, _ -> null },
                faceSurfaceFactory = { _, width, height, intercept, crash ->
                    intercepts += intercept
                    FakeSurface(width, height, crash).also { surfaces += it }
                },
                referencePositionProvider = { cameraPos },
            )
            assertEquals(1, producer.pollAndProduce(1_000L))
            assertFalse(intercepts.single()(url))
            val _ = session.drainMediaFrames()

            // Scene state and cached playback state are updated separately.
            session.scene.putForTest(original.copy(mediaEntries = emptyList()))
            assertTrue(intercepts.single()(url))
            assertEquals(0, producer.pollAndProduce(1_200L))
            assertTrue(surfaces.single().isDestroyed)
            assertEquals(0, producer.activePoolSize)

            session.scene.putForTest(original)
            session.focusObjectMedia(id, 0)
            assertEquals(1, producer.pollAndProduce(1_400L))
            assertEquals(2, surfaces.size)
            assertTrue(intercepts.first()(url))
            assertFalse(intercepts.last()(url))
            surfaces.first().simulateRenderProcessGone()
            assertFalse(surfaces.last().isDestroyed)
            assertEquals(setOf(HudSharedMediaFaceKey(id, 0)), producer.activeFaceKeys)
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

    @Test
    fun prioritizesFocusedFaceThenWornHudsThenNearestInWorldPrimsWithinTierPoolCap() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val cameraPos = Vec3(100f, 100f, 25f)

            val hudId = seedMediaPrim(
                session = session,
                localId = 800L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud",
                widthPx = 64,
                heightPx = 64,
            )
            val nearWorldId = seedMediaPrim(
                session = session,
                localId = 801L,
                attachmentPoint = 0,
                position = Vec3(105f, 100f, 25f), // 5m
                url = "https://example.com/near",
                widthPx = 64,
                heightPx = 64,
            )
            val midWorldId = seedMediaPrim(
                session = session,
                localId = 802L,
                attachmentPoint = 0,
                position = Vec3(115f, 100f, 25f), // 15m
                url = "https://example.com/mid",
                widthPx = 64,
                heightPx = 64,
            )
            val farFocusedKioskId = seedMediaPrim(
                session = session,
                localId = 803L,
                attachmentPoint = 0,
                position = Vec3(180f, 100f, 25f), // 80m (beyond maxWorldMediaDistanceMeters, but focused)
                url = "https://example.com/kiosk",
                widthPx = 64,
                heightPx = 64,
            )
            session.focusObjectMedia(farFocusedKioskId, 0)

            var tier = DeviceTier.CONSTRAINED
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { tier },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash) },
                clockMs = { nowMs },
                referencePositionProvider = { cameraPos },
                maxWorldMediaDistanceMeters = 32f,
            )

            // CONSTRAINED (cap 1): focused kiosk (#1) only; worn HUD and unfocused in-world prims excluded.
            assertEquals(1, producer.pollAndProduce())
            assertEquals(
                setOf(HudSharedMediaFaceKey(farFocusedKioskId, 0)),
                producer.activeFaceKeys,
            )
            val _ = session.drainMediaFrames()

            // STANDARD (cap 3): focused kiosk (#1) + worn HUD (#2) + nearest in-world prim (#3).
            tier = DeviceTier.STANDARD
            nowMs += 600L
            assertEquals(3, producer.pollAndProduce())
            assertEquals(
                setOf(
                    HudSharedMediaFaceKey(farFocusedKioskId, 0),
                    HudSharedMediaFaceKey(hudId, 0),
                    HudSharedMediaFaceKey(nearWorldId, 0),
                ),
                producer.activeFaceKeys,
            )
            assertFalse(HudSharedMediaFaceKey(midWorldId, 0) in producer.activeFaceKeys)
            val _ = session.drainMediaFrames()

            // HIGH_END (cap 4): all four fit.
            tier = DeviceTier.HIGH_END
            nowMs += 600L
            assertEquals(4, producer.pollAndProduce())
            assertEquals(
                setOf(
                    HudSharedMediaFaceKey(farFocusedKioskId, 0),
                    HudSharedMediaFaceKey(hudId, 0),
                    HudSharedMediaFaceKey(nearWorldId, 0),
                    HudSharedMediaFaceKey(midWorldId, 0),
                ),
                producer.activeFaceKeys,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun appliesStickinessHysteresisForSpatialRankingAndEvictsWhenLeavingRange() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.CONSTRAINED)
            var cameraPos = Vec3(100f, 100f, 25f)

            val primA = seedMediaPrim(
                session = session,
                localId = 810L,
                attachmentPoint = 0,
                position = Vec3(110f, 100f, 25f), // 10m
                url = "https://example.com/a",
                widthPx = 64,
                heightPx = 64,
            )
            val primB = seedMediaPrim(
                session = session,
                localId = 811L,
                attachmentPoint = 0,
                position = Vec3(112f, 100f, 25f), // 12m
                url = "https://example.com/b",
                widthPx = 64,
                heightPx = 64,
            )
            val primC = seedMediaPrim(
                session = session,
                localId = 812L,
                attachmentPoint = 0,
                position = Vec3(114f, 100f, 25f), // 14m
                url = "https://example.com/c",
                widthPx = 64,
                heightPx = 64,
            )

            val createdSurfaces = mutableMapOf<String, FakeSurface>()
            var nowMs = 2_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                maxPoolSizeProvider = { 2 },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces["s${createdSurfaces.size}"] = it }
                },
                clockMs = { nowMs },
                referencePositionProvider = { cameraPos },
                maxWorldMediaDistanceMeters = 30f,
                distanceHysteresisMeters = 3f,
            )

            // Initial selection: primA (10m) and primB (12m).
            assertEquals(2, producer.pollAndProduce())
            assertEquals(
                setOf(HudSharedMediaFaceKey(primA, 0), HudSharedMediaFaceKey(primB, 0)),
                producer.activeFaceKeys,
            )
            val _ = session.drainMediaFrames()

            // Move primC to 10.5m (1.5m closer than primB, within 3m hysteresis) -> primB stays sticky.
            val objC = session.scene.findByFullId(primC)!!
            session.scene.putForTest(objC.copy(position = Vec3(110.5f, 100f, 25f)))
            nowMs += 600L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(
                setOf(HudSharedMediaFaceKey(primA, 0), HudSharedMediaFaceKey(primB, 0)),
                producer.activeFaceKeys,
            )
            val _ = session.drainMediaFrames()

            // Move primC to 8m (4m closer than primB, exceeding 3m hysteresis) -> primC replaces primB.
            session.scene.putForTest(objC.copy(position = Vec3(108f, 100f, 25f)))
            nowMs += 600L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(
                setOf(HudSharedMediaFaceKey(primA, 0), HudSharedMediaFaceKey(primC, 0)),
                producer.activeFaceKeys,
            )
            val surfaceB = createdSurfaces.values.first { it.loadedUrl == "https://example.com/b" }
            assertTrue(surfaceB.isDestroyed)
            val _ = session.drainMediaFrames()

            // Move camera so primA is at 32m (beyond 30m max, within 30 + 3 = 33m exit hysteresis) -> stays sticky.
            cameraPos = Vec3(78f, 100f, 25f) // primA at 110 -> 32m; primC at 108 -> 30m
            nowMs += 600L
            assertEquals(2, producer.pollAndProduce())
            assertTrue(HudSharedMediaFaceKey(primA, 0) in producer.activeFaceKeys)
            val _ = session.drainMediaFrames()

            // Move camera further so primA is at 35m (> 33m) and primC is at 33.5m (> 33m) -> both evicted.
            cameraPos = Vec3(74.5f, 100f, 25f)
            nowMs += 600L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.values.all { it.isDestroyed })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun capsUnfocusedInWorldResolutionToLowPriorityCeilingAndUsesSlowerCadence() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val cameraPos = Vec3(128f, 128f, 25f)

            val worldId = seedMediaPrim(
                session = session,
                localId = 820L,
                attachmentPoint = 0,
                position = Vec3(132f, 128f, 25f),
                url = "https://example.com/world-hd",
                widthPx = 1024,
                heightPx = 512,
            )
            val hudId = seedMediaPrim(
                session = session,
                localId = 821L,
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-hd",
                widthPx = 1024,
                heightPx = 512,
            )

            val surfacesByUrl = mutableMapOf<String, FakeSurface>()
            var nowMs = 10_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.HIGH_END },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { surfacesByUrl["s${surfacesByUrl.size}"] = it }
                },
                captureIntervalMs = 125L,
                lowPriorityCaptureIntervalMs = 500L,
                clockMs = { nowMs },
                referencePositionProvider = { cameraPos },
            )

            // First tick: unfocused in-world prim capped at 256x128 (<= LOW_PRIORITY_MAX_SIZE); HUD full 1024x512.
            assertEquals(2, producer.pollAndProduce())
            val firstFrames = session.drainMediaFrames().associateBy { it.objectId }
            assertEquals(256, firstFrames[worldId]!!.frame.textureWidth)
            assertEquals(128, firstFrames[worldId]!!.frame.textureHeight)
            assertEquals(1024, firstFrames[hudId]!!.frame.textureWidth)
            assertEquals(512, firstFrames[hudId]!!.frame.textureHeight)

            // After 150ms: HUD captures again (>= 125ms), unfocused in-world prim stays throttled (< 500ms).
            nowMs += 150L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(listOf(hudId), session.drainMediaFrames().map { it.objectId })

            // After 500ms total since initial capture: unfocused in-world prim captures again.
            nowMs += 350L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(setOf(hudId, worldId), session.drainMediaFrames().map { it.objectId }.toSet())

            // Focusing the in-world prim upgrades it to full 1024x512 and fast 125ms cadence.
            session.focusObjectMedia(worldId, 0)
            nowMs += 50L
            assertEquals(1, producer.pollAndProduce())
            val focusedFrame = session.drainMediaFrames().single()
            assertEquals(worldId, focusedFrame.objectId)
            assertEquals(1024, focusedFrame.frame.textureWidth)
            assertEquals(512, focusedFrame.frame.textureHeight)

            nowMs += 125L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(setOf(hudId, worldId), session.drainMediaFrames().map { it.objectId }.toSet())

            // Clearing focus scales the in-world prim back down to 256x128.
            session.clearObjectMediaFocus()
            nowMs += 125L
            assertEquals(2, producer.pollAndProduce())
            val downgradedFrames = session.drainMediaFrames().associateBy { it.objectId }
            assertEquals(256, downgradedFrames[worldId]!!.frame.textureWidth)
            assertEquals(128, downgradedFrames[worldId]!!.frame.textureHeight)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun nonAutoplayInWorldPrimStaysIdleUntilFocusedThenRenders() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val primId = UUID.randomUUID()
            val entry = MediaEntry(
                homeUrl = "https://example.com/inworld-manual-kiosk",
                currentUrl = "",
                autoPlay = false,
                firstClickInteract = false,
                widthPx = 512,
                heightPx = 256,
            )
            session.scene.putForTest(
                SimObject(
                    localId = 830L,
                    fullId = primId,
                    attachmentPoint = 0,
                    position = Vec3(130f, 128f, 25f),
                    mediaEntries = listOf(entry),
                    mediaTextureIds = listOf(UUID.randomUUID()),
                ),
            )

            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 3_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                referencePositionProvider = { Vec3(128f, 128f, 25f) },
            )

            // Non-autoplay prim remains idle until focused.
            assertEquals(0, producer.pollAndProduce())
            assertTrue(createdSurfaces.isEmpty())

            // Focusing loads the face at full tier resolution.
            session.focusObjectMedia(primId, 0)
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, createdSurfaces.size)
            assertEquals(512, createdSurfaces.single().width)
            assertEquals(256, createdSurfaces.single().height)
            assertEquals("https://example.com/inworld-manual-kiosk", createdSurfaces.single().loadedUrl)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun enforcesGlobalMediaToggleMuteStateWhitelistAndDomainFilterOnInWorldPrims() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val cameraPos = Vec3(128f, 128f, 25f)
            val allowedId = seedMediaPrim(
                session = session,
                localId = 840L,
                attachmentPoint = 0,
                position = Vec3(130f, 128f, 25f),
                url = "https://allowed.example/screen",
                widthPx = 128,
                heightPx = 128,
                whitelistEnable = true,
                whitelist = listOf("https://allowed.example/"),
            )
            val blockedWhitelistId = seedMediaPrim(
                session = session,
                localId = 841L,
                attachmentPoint = 0,
                position = Vec3(131f, 128f, 25f),
                url = "https://other.example/screen",
                widthPx = 128,
                heightPx = 128,
                whitelistEnable = true,
                whitelist = listOf("https://allowed.example/"),
            )
            val blockedDomainId = seedMediaPrim(
                session = session,
                localId = 842L,
                attachmentPoint = 0,
                position = Vec3(132f, 128f, 25f),
                url = "https://blocked.example/screen",
                widthPx = 128,
                heightPx = 128,
            )

            val filterStore = MediaDomainFilterStore(
                initialRules = MediaFilterRules(
                    allowedDomains = listOf("allowed.example"),
                    blockedDomains = listOf("blocked.example"),
                ),
            )
            var mediaEnabled = true
            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 4_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                domainFilterCheck = { url -> filterStore.evaluateUrl(url, filterEnabled = true) },
                referencePositionProvider = { cameraPos },
                mediaEnabledProvider = { mediaEnabled },
            )

            // Only allowedId passes whitelist + domain filter; offscreen texture producer stays muted.
            assertEquals(1, producer.pollAndProduce())
            assertEquals(setOf(HudSharedMediaFaceKey(allowedId, 0)), producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(blockedWhitelistId, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(blockedDomainId, 0) in producer.activeFaceKeys)
            assertTrue(createdSurfaces.single().isMuted)
            val _ = session.drainMediaFrames()

            // Focusing upgrades texture priority, but cannot grant Android audio focus.
            session.focusObjectMedia(allowedId, 0)
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertTrue(createdSurfaces.single().isMuted)
            val _ = session.drainMediaFrames()

            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertTrue(createdSurfaces.single().isMuted)
            assertTrue(createdSurfaces.single().muteHistory.all { it })
            val _ = session.drainMediaFrames()

            // Disabling the global media toggle immediately clears and destroys all active in-world slots.
            mediaEnabled = false
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.single().isDestroyed)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun trimMemoryModerateEvictsUnfocusedInWorldSlotsWhileKeepingFocusedAndHudSlots() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val cameraPos = Vec3(128f, 128f, 25f)
            val focusedWorldId = seedMediaPrim(
                session = session,
                localId = 900L,
                fullId = UUID(0L, 900L),
                attachmentPoint = 0,
                position = Vec3(132f, 128f, 25f),
                url = "https://example.com/focused-world",
                widthPx = 128,
                heightPx = 128,
                clearFocusAfterSeed = false,
            )
            val hudId = seedMediaPrim(
                session = session,
                localId = 901L,
                fullId = UUID(0L, 901L),
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud",
                widthPx = 128,
                heightPx = 128,
                clearFocusAfterSeed = false,
            )
            val unfocusedWorldId = seedMediaPrim(
                session = session,
                localId = 902L,
                fullId = UUID(0L, 902L),
                attachmentPoint = 0,
                position = Vec3(134f, 128f, 25f),
                url = "https://example.com/unfocused-world",
                widthPx = 128,
                heightPx = 128,
                clearFocusAfterSeed = false,
            )
            // Keep focusedWorldId as the focused face.
            session.focusObjectMedia(focusedWorldId, 0)

            val surfacesByUrl = mutableMapOf<String, FakeSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.HIGH_END },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash)
                },
                faceSurfaceFactory = { _, w, h, _, onCrash ->
                    FakeSurface(w, h, onCrash).also { surface ->
                        surfacesByUrl["slot-${surfacesByUrl.size}"] = surface
                    }
                },
                clockMs = { nowMs },
                referencePositionProvider = { cameraPos },
            )

            assertEquals(3, producer.pollAndProduce())
            assertEquals(3, producer.activePoolSize)
            val _ = session.drainMediaFrames()

            producer.trimMemory(MemoryTrimTier.MODERATE)

            assertEquals(
                setOf(
                    HudSharedMediaFaceKey(focusedWorldId, 0),
                    HudSharedMediaFaceKey(hudId, 0),
                ),
                producer.activeFaceKeys,
            )
            assertFalse(HudSharedMediaFaceKey(unfocusedWorldId, 0) in producer.activeFaceKeys)
            assertEquals(1, surfacesByUrl.values.count { it.isDestroyed })
            assertEquals(2, surfacesByUrl.values.count { !it.isDestroyed })
            assertFalse(producer.isInTrimCooldown(nowMs))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun trimMemoryNormalCapsPoolToSingleFocusedOrHudSlot() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val cameraPos = Vec3(128f, 128f, 25f)
            val hudA = seedMediaPrim(
                session = session,
                localId = 910L,
                fullId = UUID(0L, 910L),
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-a",
                widthPx = 64,
                heightPx = 64,
            )
            val hudB = seedMediaPrim(
                session = session,
                localId = 911L,
                fullId = UUID(0L, 911L),
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://example.com/hud-b",
                widthPx = 64,
                heightPx = 64,
            )
            val unfocusedWorld = seedMediaPrim(
                session = session,
                localId = 912L,
                fullId = UUID(0L, 912L),
                attachmentPoint = 0,
                position = Vec3(132f, 128f, 25f),
                url = "https://example.com/world-c",
                widthPx = 64,
                heightPx = 64,
            )
            session.focusObjectMedia(hudB, 0)

            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 2_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.HIGH_END },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                referencePositionProvider = { cameraPos },
            )

            assertEquals(3, producer.pollAndProduce())
            assertEquals(3, producer.activePoolSize)
            val _ = session.drainMediaFrames()

            // NORMAL trim retains only the single highest-priority focused/HUD slot (hudB).
            producer.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(setOf(HudSharedMediaFaceKey(hudB, 0)), producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(hudA, 0) in producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(unfocusedWorld, 0) in producer.activeFaceKeys)
            assertEquals(2, createdSurfaces.count { it.isDestroyed })
            assertEquals(1, createdSurfaces.count { !it.isDestroyed })

            // When only an unfocused in-world slot is pooled, NORMAL trim evicts it as well.
            session.stopObjectMedia(hudA, 0)
            session.stopObjectMedia(hudB, 0)
            session.clearObjectMediaFocus()
            nowMs += 600L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(setOf(HudSharedMediaFaceKey(unfocusedWorld, 0)), producer.activeFaceKeys)
            producer.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(0, producer.activePoolSize)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun trimMemoryAggressiveClearsPoolAndSuppressesPollingDuringCooldownWindow() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.STANDARD)
            val hudId = seedMediaPrim(
                session = session,
                localId = 920L,
                fullId = UUID(0L, 920L),
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-cooldown",
                widthPx = 64,
                heightPx = 64,
            )
            session.focusObjectMedia(hudId, 0)

            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 5_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                aggressiveTrimCooldownMs = 10_000L,
            )

            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, producer.activePoolSize)
            assertEquals(1, createdSurfaces.size)
            val _ = session.drainMediaFrames()

            // AGGRESSIVE trim clears all slots and activates cooldown.
            producer.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.single().isDestroyed)
            assertTrue(producer.isInTrimCooldown(nowMs))

            // Polling during the cooldown window must not recreate surfaces.
            nowMs += 9_999L
            assertTrue(producer.isInTrimCooldown(nowMs))
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertEquals(1, createdSurfaces.size)

            // Once the cooldown expires, polling resumes normally.
            nowMs += 1L
            assertFalse(producer.isInTrimCooldown(nowMs))
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, producer.activePoolSize)
            assertEquals(2, createdSurfaces.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun resolveSharedMediaPowerModeEnforcesThermalBatterySaverAndCellularDataSaverMatrix() {
        // Normal when no pressure signals are active on any tier.
        for (tier in DeviceTier.entries) {
            assertEquals(
                SharedMediaPowerMode.NORMAL,
                resolveSharedMediaPowerMode(
                    deviceTier = tier,
                    effectiveBatterySaver = false,
                    thermalProtectionActive = false,
                    severeThermalActive = false,
                    cellularDataSaverActive = false,
                ),
            )
        }

        // Severe thermal pauses on all tiers.
        for (tier in DeviceTier.entries) {
            assertEquals(
                SharedMediaPowerMode.PAUSED,
                resolveSharedMediaPowerMode(
                    deviceTier = tier,
                    effectiveBatterySaver = false,
                    thermalProtectionActive = true,
                    severeThermalActive = true,
                    cellularDataSaverActive = false,
                ),
            )
        }

        // CONSTRAINED pauses under Battery Saver or cellular data saver, throttles under mild thermal.
        assertEquals(
            SharedMediaPowerMode.PAUSED,
            resolveSharedMediaPowerMode(
                deviceTier = DeviceTier.CONSTRAINED,
                effectiveBatterySaver = true,
                thermalProtectionActive = false,
                severeThermalActive = false,
                cellularDataSaverActive = false,
            ),
        )
        assertEquals(
            SharedMediaPowerMode.PAUSED,
            resolveSharedMediaPowerMode(
                deviceTier = DeviceTier.CONSTRAINED,
                effectiveBatterySaver = false,
                thermalProtectionActive = false,
                severeThermalActive = false,
                cellularDataSaverActive = true,
            ),
        )
        assertEquals(
            SharedMediaPowerMode.THROTTLED,
            resolveSharedMediaPowerMode(
                deviceTier = DeviceTier.CONSTRAINED,
                effectiveBatterySaver = false,
                thermalProtectionActive = true,
                severeThermalActive = false,
                cellularDataSaverActive = false,
            ),
        )

        // Higher tiers throttle under mild thermal, Battery Saver, or cellular data saver.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            assertEquals(
                SharedMediaPowerMode.THROTTLED,
                resolveSharedMediaPowerMode(
                    deviceTier = tier,
                    effectiveBatterySaver = true,
                    thermalProtectionActive = false,
                    severeThermalActive = false,
                    cellularDataSaverActive = false,
                ),
            )
            assertEquals(
                SharedMediaPowerMode.THROTTLED,
                resolveSharedMediaPowerMode(
                    deviceTier = tier,
                    effectiveBatterySaver = false,
                    thermalProtectionActive = true,
                    severeThermalActive = false,
                    cellularDataSaverActive = false,
                ),
            )
            assertEquals(
                SharedMediaPowerMode.THROTTLED,
                resolveSharedMediaPowerMode(
                    deviceTier = tier,
                    effectiveBatterySaver = false,
                    thermalProtectionActive = false,
                    severeThermalActive = false,
                    cellularDataSaverActive = true,
                ),
            )
        }
    }

    @Test
    fun powerModePausedClearsPoolAndThrottledCapsPoolSizeAndSlowsCadence() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val hudA = seedMediaPrim(
                session = session,
                localId = 930L,
                fullId = UUID(0L, 930L),
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-power-a",
                widthPx = 64,
                heightPx = 64,
            )
            val hudB = seedMediaPrim(
                session = session,
                localId = 931L,
                fullId = UUID(0L, 931L),
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://example.com/hud-power-b",
                widthPx = 64,
                heightPx = 64,
            )
            session.focusObjectMedia(hudA, 0)

            var powerMode = SharedMediaPowerMode.NORMAL
            val createdSurfaces = mutableListOf<FakeSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.HIGH_END },
                surfaceFactory = { w, h, onCrash ->
                    FakeSurface(w, h, onCrash).also { createdSurfaces += it }
                },
                clockMs = { nowMs },
                powerModeProvider = { powerMode },
            )

            // NORMAL mode runs both HUDs at 125ms cadence.
            assertEquals(HudSharedMediaWebViewProducer.DEFAULT_CAPTURE_INTERVAL_MS, producer.currentCaptureIntervalMs())
            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, producer.activePoolSize)
            val _ = session.drainMediaFrames()

            // THROTTLED mode caps pool to 1 (keeping focused hudA) and slows cadence to 500ms.
            powerMode = SharedMediaPowerMode.THROTTLED
            assertEquals(HudSharedMediaWebViewProducer.THROTTLED_CAPTURE_INTERVAL_MS, producer.currentCaptureIntervalMs())
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(setOf(HudSharedMediaFaceKey(hudA, 0)), producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(hudB, 0) in producer.activeFaceKeys)
            assertEquals(1, createdSurfaces.count { it.isDestroyed })

            // At 500ms elapsed since last capture, throttled capture succeeds.
            nowMs += 300L
            assertEquals(1, producer.pollAndProduce())
            val _ = session.drainMediaFrames()

            // PAUSED mode clears remaining slots immediately and pauses polling.
            powerMode = SharedMediaPowerMode.PAUSED
            nowMs += 1_000L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(0, producer.activePoolSize)
            assertTrue(createdSurfaces.all { it.isDestroyed })

            // Recovery back to NORMAL resumes both slots.
            powerMode = SharedMediaPowerMode.NORMAL
            nowMs += 1_000L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, producer.activePoolSize)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun laysOutNonPotMediaAtLogicalContentDimensionsAndSubmitsSubRectInsidePotTexture() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val hudId = seedMediaPrim(
                session = session,
                localId = 940L,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                url = "https://example.com/non-pot",
                widthPx = 1000,
                heightPx = 500,
                autoScale = true,
            )

            val surfaces = mutableListOf<FakeSurface>()
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.HIGH_END },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash).also { surfaces += it } },
                clockMs = { nowMs },
            )

            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, surfaces.size)
            assertEquals(1000, surfaces.single().width)
            assertEquals(500, surfaces.single().height)

            val event = session.drainMediaFrames().single()
            assertEquals(hudId, event.objectId)
            assertEquals(1024, event.frame.textureWidth)
            assertEquals(512, event.frame.textureHeight)
            assertEquals(0, event.frame.dirtyX)
            assertEquals(0, event.frame.dirtyY)
            assertEquals(1000, event.frame.dirtyWidth)
            assertEquals(500, event.frame.dirtyHeight)
            assertEquals(1000 * 500 * 4, event.frame.rgba.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun constrainedTierCapsPoolAtOneAndReducesCaptureCadenceBelowEightHz() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.CONSTRAINED)
            val hudA = seedMediaPrim(
                session = session,
                localId = 940L,
                fullId = UUID(0L, 940L),
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-tier-a",
                widthPx = 64,
                heightPx = 64,
            )
            val hudB = seedMediaPrim(
                session = session,
                localId = 941L,
                fullId = UUID(0L, 941L),
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://example.com/hud-tier-b",
                widthPx = 64,
                heightPx = 64,
            )
            session.focusObjectMedia(hudB, 0)

            var tier = DeviceTier.CONSTRAINED
            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { tier },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash) },
                clockMs = { nowMs },
            )

            // CONSTRAINED caps pool at 1 (focused hudB) and slows cadence to 200ms (5 Hz < 8 Hz).
            assertEquals(1, HudSharedMediaWebViewProducer.CONSTRAINED_MAX_WEBVIEW_POOL_SIZE)
            assertEquals(
                HudSharedMediaWebViewProducer.CONSTRAINED_CAPTURE_INTERVAL_MS,
                producer.currentCaptureIntervalMs(lowPriority = false),
            )
            assertTrue(
                producer.currentCaptureIntervalMs(lowPriority = false) >
                    HudSharedMediaWebViewProducer.DEFAULT_CAPTURE_INTERVAL_MS,
            )
            assertEquals(
                HudSharedMediaWebViewProducer.CONSTRAINED_LOW_PRIORITY_CAPTURE_INTERVAL_MS,
                producer.currentCaptureIntervalMs(lowPriority = true),
            )

            assertEquals(1, producer.pollAndProduce())
            assertEquals(setOf(HudSharedMediaFaceKey(hudB, 0)), producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(hudA, 0) in producer.activeFaceKeys)
            val _ = session.drainMediaFrames()

            // At 125ms elapsed (8 Hz), CONSTRAINED must still throttle.
            nowMs += 125L
            assertEquals(0, producer.pollAndProduce())

            // At 200ms elapsed (5 Hz), CONSTRAINED captures again.
            nowMs += 75L
            assertEquals(1, producer.pollAndProduce())
            val _ = session.drainMediaFrames()

            // STANDARD restores 125ms (8 Hz) cadence and admits both HUDs.
            tier = DeviceTier.STANDARD
            assertEquals(
                HudSharedMediaWebViewProducer.DEFAULT_CAPTURE_INTERVAL_MS,
                producer.currentCaptureIntervalMs(lowPriority = false),
            )
            nowMs += 125L
            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, producer.activePoolSize)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun lowPriorityNonPotMediaScalesProportionallyAndAutoScaleFalseStillUsesContentSubRect() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val worldId = seedMediaPrim(
                session = session,
                localId = 941L,
                attachmentPoint = 0,
                position = Vec3(128f, 128f, 25f),
                url = "https://example.com/world-non-pot",
                widthPx = 1000,
                heightPx = 600,
                autoScale = false,
            )

            val surfaces = mutableListOf<FakeSurface>()
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.HIGH_END },
                referencePositionProvider = { Vec3(128f, 148f, 25f) }, // 20m away -> lowPriority
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash).also { surfaces += it } },
                clockMs = { 1_000L },
            )

            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, surfaces.size)
            // 1000x600 scaled proportionally into LOW_PRIORITY_MAX_SIZE (256) -> 256x154 inside 256x256 PoT texture.
            assertEquals(256, surfaces.single().width)
            assertEquals(154, surfaces.single().height)

            val event = session.drainMediaFrames().single()
            assertEquals(worldId, event.objectId)
            assertEquals(256, event.frame.textureWidth)
            assertEquals(256, event.frame.textureHeight)
            assertEquals(0, event.frame.dirtyX)
            assertEquals(0, event.frame.dirtyY)
            assertEquals(256, event.frame.dirtyWidth)
            assertEquals(154, event.frame.dirtyHeight)
            assertEquals(256 * 154 * 4, event.frame.rgba.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun trimMemoryNormalHoldsOneSlotCapAndThrottledCadenceUntilWindowExpires() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = ViewerSession(stubHttp(), scope, deviceTier = DeviceTier.HIGH_END)
            val hudA = seedMediaPrim(
                session = session,
                localId = 950L,
                fullId = UUID(0L, 950L),
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-normal-a",
                widthPx = 64,
                heightPx = 64,
            )
            val hudB = seedMediaPrim(
                session = session,
                localId = 951L,
                fullId = UUID(0L, 951L),
                attachmentPoint = AttachmentPoint.HUD_BOTTOM,
                url = "https://example.com/hud-normal-b",
                widthPx = 64,
                heightPx = 64,
            )
            session.focusObjectMedia(hudA, 0)

            var nowMs = 5_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.HIGH_END },
                surfaceFactory = { w, h, onCrash -> FakeSurface(w, h, onCrash) },
                clockMs = { nowMs },
                normalTrimThrottleMs = 10_000L,
            )

            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, producer.activePoolSize)
            val _ = session.drainMediaFrames()

            // NORMAL trim shrinks to 1 focused slot and enters the throttle window.
            producer.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(setOf(HudSharedMediaFaceKey(hudA, 0)), producer.activeFaceKeys)
            assertFalse(HudSharedMediaFaceKey(hudB, 0) in producer.activeFaceKeys)
            assertTrue(producer.isInNormalTrimThrottle(nowMs))
            assertEquals(
                HudSharedMediaWebViewProducer.THROTTLED_CAPTURE_INTERVAL_MS,
                producer.currentCaptureIntervalMs(lowPriority = false, nowMs = nowMs),
            )

            // Polling 200ms later must NOT respawn hudB and must throttle hudA (< 500ms).
            nowMs += 200L
            assertEquals(0, producer.pollAndProduce())
            assertEquals(setOf(HudSharedMediaFaceKey(hudA, 0)), producer.activeFaceKeys)

            // Polling at 500ms elapsed captures focused hudA only while staying capped at 1 slot.
            nowMs += 300L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(setOf(HudSharedMediaFaceKey(hudA, 0)), producer.activeFaceKeys)
            val _ = session.drainMediaFrames()

            // Once the NORMAL trim throttle window expires, both HUDs and 125ms cadence resume.
            nowMs += 9_500L
            assertFalse(producer.isInNormalTrimThrottle(nowMs))
            assertEquals(
                HudSharedMediaWebViewProducer.DEFAULT_CAPTURE_INTERVAL_MS,
                producer.currentCaptureIntervalMs(lowPriority = false, nowMs = nowMs),
            )
            assertEquals(2, producer.pollAndProduce())
            assertEquals(2, producer.activePoolSize)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun boundedRgbaBufferPoolReusesReleasedBuffersWithoutOverwritingQueuedFramesAndRecyclesOnOverflow() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // Queue budget fits exactly 2 frames of 16x16x4 = 1024 bytes so the 3rd queued frame drops the 1st.
            val frameBytes = 16 * 16 * 4
            val session = ViewerSession(
                http = stubHttp(),
                scope = scope,
                deviceTier = DeviceTier.STANDARD,
                maxMediaFrameQueueBytes = frameBytes.toLong() * 2L,
            )
            val hudId = seedMediaPrim(
                session = session,
                localId = 960L,
                fullId = UUID(0L, 960L),
                attachmentPoint = AttachmentPoint.HUD_TOP,
                url = "https://example.com/hud-pooled",
                widthPx = 16,
                heightPx = 16,
            )
            session.focusObjectMedia(hudId, 0)

            val pool = BoundedRgbaBufferPool(maxPooledBuffers = 2)
            var nextFillByte = 1
            val pooledSurface = object : HudSharedMediaSurface {
                override var width: Int = 16
                override var height: Int = 16
                override var loadedUrl: String? = null
                override var isDestroyed: Boolean = false

                override fun resize(width: Int, height: Int) {
                    this.width = width
                    this.height = height
                    pool.clear()
                }

                override fun loadUrl(url: String) {
                    loadedUrl = url
                }

                override fun captureRgba(backgroundColorArgb: Int): ByteArray? = captureRgbaFrame(backgroundColorArgb)?.rgba

                override fun captureRgbaFrame(backgroundColorArgb: Int): CapturedRgbaFrame? {
                    if (isDestroyed) return null
                    val lease = pool.acquire(width * height * 4) ?: return null
                    lease.bytes.fill((nextFillByte++).toByte())
                    return CapturedRgbaFrame(
                        rgba = lease.bytes,
                        onRelease = { bytes -> pool.release(bytes, lease.generation) },
                    )
                }

                override fun destroy() {
                    isDestroyed = true
                    pool.close()
                }
            }

            var nowMs = 1_000L
            val producer = HudSharedMediaWebViewProducer(
                session = session,
                deviceTierProvider = { DeviceTier.STANDARD },
                surfaceFactory = { _, _, _ -> pooledSurface },
                clockMs = { nowMs },
            )

            // Tick 1: allocates first buffer, drain + release returns it to the pool.
            assertEquals(1, producer.pollAndProduce())
            assertEquals(0, pool.idleCount)
            val firstEvent = session.drainMediaFrames().single()
            val firstBuffer = firstEvent.frame.rgba
            assertEquals(1.toByte(), firstBuffer[0])
            firstEvent.frame.release()
            assertEquals(1, pool.idleCount)
            // Calling release() a second time is idempotent and does not duplicate the buffer in the pool.
            firstEvent.frame.release()
            assertEquals(1, pool.idleCount)

            // Tick 2: reuses the exact same ByteArray instance (zero allocation).
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(0, pool.idleCount)

            // Tick 3 while Tick 2 is still queued: allocates a distinct buffer so Tick 2 is never overwritten.
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(0, pool.idleCount)

            // Tick 4 overflows the 2-frame queue budget -> Tick 2's oldest frame is dropped and returned to pool!
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            assertEquals(1, pool.idleCount)

            // Verify the 2 surviving queued frames (Tick 3 and Tick 4) have distinct buffers and intact pixels.
            val queued = session.drainMediaFrames()
            assertEquals(2, queued.size)
            assertTrue(queued[0].frame.rgba !== queued[1].frame.rgba)
            assertEquals(3.toByte(), queued[0].frame.rgba[0])
            assertEquals(4.toByte(), queued[1].frame.rgba[0])

            // Releasing both surviving frames respects maxPooledBuffers = 2 (1 already idle + 1 accepted, 1 discarded).
            queued[0].frame.release()
            queued[1].frame.release()
            assertEquals(2, pool.idleCount)

            // Capture one frame, then resize -> clears idle pool and rejects the stale in-flight buffer on release.
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val preResizeEvent = session.drainMediaFrames().single()
            pooledSurface.resize(8, 8)
            assertEquals(0, pool.idleCount)
            preResizeEvent.frame.release()
            assertEquals(0, pool.idleCount)

            // Dispose closes the pool and rejects any subsequent returns.
            nowMs += 200L
            assertEquals(1, producer.pollAndProduce())
            val preDisposeEvent = session.drainMediaFrames().single()
            producer.dispose()
            assertEquals(0, pool.idleCount)
            preDisposeEvent.frame.release()
            assertEquals(0, pool.idleCount)
        } finally {
            scope.cancel()
        }
    }
}
