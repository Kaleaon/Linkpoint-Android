package app.linkpoint.core

import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.scene.ObjectMediaPlayback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

class ParcelVideoFrameQueueTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val mediaIdA = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
    private val mediaIdB = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")

    private val noHttp = object : Http {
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

    private fun withSession(
        maxMediaFrameQueueBytes: Long = 16L * 1024L * 1024L,
        block: (ViewerSession) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(
                http = noHttp,
                scope = scope,
                maxMediaFrameQueueBytes = maxMediaFrameQueueBytes,
            )
            block(session)
        } finally {
            scope.cancel()
        }
    }

    private fun frame(
        width: Int = 4,
        height: Int = 4,
        fill: Byte = 0x7F,
        onRelease: ((ByteArray) -> Unit)? = null,
    ): ObjectMediaPlayback.MediaFrame {
        val pixels = ByteArray(width * height * 4) { fill }
        return ObjectMediaPlayback.MediaFrame(
            textureWidth = width,
            textureHeight = height,
            dirtyX = 0,
            dirtyY = 0,
            dirtyWidth = width,
            dirtyHeight = height,
            rgba = pixels,
            onRelease = onRelease,
        )
    }

    @Test
    fun `submitParcelVideoFrame queues and drains frames`() = withSession { session ->
        val f = frame(width = 4, height = 2, fill = 0x2A)

        assertTrue(session.submitParcelVideoFrame(mediaIdA, f, clearFirst = true))
        val drained = session.drainParcelVideoFrames()
        assertEquals(1, drained.size)
        assertEquals(mediaIdA, drained[0].mediaId)
        assertEquals(4, drained[0].frame.textureWidth)
        assertEquals(2, drained[0].frame.textureHeight)
        assertTrue(drained[0].clearFirst)

        assertTrue(session.drainParcelVideoFrames().isEmpty())
    }

    @Test
    fun `submitParcelVideoFrame coalesces pending frames and preserves clearFirst`() = withSession { session ->
        assertTrue(session.submitParcelVideoFrame(mediaIdA, frame(fill = 0x11), clearFirst = true))
        assertTrue(session.submitParcelVideoFrame(mediaIdA, frame(fill = 0x22), clearFirst = false))

        val drained = session.drainParcelVideoFrames()
        assertEquals(1, drained.size)
        assertTrue("clearFirst from earlier coalesced frame must be preserved", drained[0].clearFirst)
        assertEquals(0x22.toByte(), drained[0].frame.rgba[0])
    }

    @Test
    fun `submitParcelVideoFrame enforces queue byte budget`() = withSession(maxMediaFrameQueueBytes = 64L) { session ->
        // Oversized 8x8 RGBA (256 bytes) > 64B budget -> rejected
        assertFalse(session.submitParcelVideoFrame(mediaIdA, frame(width = 8, height = 8), clearFirst = true))
        // 4x4 RGBA = 64 bytes -> fits
        assertTrue(session.submitParcelVideoFrame(mediaIdA, frame(width = 4, height = 4), clearFirst = true))
        // Another 4x4 for mediaIdB -> evicts oldest (mediaIdA) to stay within 64B budget
        assertTrue(session.submitParcelVideoFrame(mediaIdB, frame(width = 4, height = 4, fill = 0x33), clearFirst = true))

        val drained = session.drainParcelVideoFrames()
        assertEquals(1, drained.size)
        assertEquals(mediaIdB, drained[0].mediaId)
        assertEquals(0x33.toByte(), drained[0].frame.rgba[0])
    }

    @Test
    fun `requestParcelVideoEviction removes queued frames and emits eviction`() = withSession { session ->
        assertTrue(session.submitParcelVideoFrame(mediaIdA, frame(), clearFirst = true))
        assertTrue(session.submitParcelVideoFrame(mediaIdB, frame(), clearFirst = true))

        session.requestParcelVideoEviction(mediaIdA)

        val evictions = session.drainParcelVideoEvictions()
        assertEquals(setOf(mediaIdA), evictions)
        assertTrue(session.drainParcelVideoEvictions().isEmpty())

        val drained = session.drainParcelVideoFrames()
        assertEquals(1, drained.size)
        assertEquals(mediaIdB, drained[0].mediaId)
    }

    @Test
    fun `parcel media STOP and UNLOAD commands queue eviction for active mediaId`() = withSession { session ->
        session._parcelMedia.value = ParcelMedia(
            url = "https://example.com/movie.mp4",
            mediaId = mediaIdA,
            autoScale = true,
            type = "video/mp4",
            description = "Cinema",
            width = 1280,
            height = 720,
            loop = false,
        )

        session.applyMediaCommand(
            Incoming.ParcelMediaCommand(flags = 0L, command = 0L, time = 0f),
        )
        assertEquals(setOf(mediaIdA), session.drainParcelVideoEvictions())

        session.applyMediaCommand(
            Incoming.ParcelMediaCommand(flags = 0L, command = 8L, time = 0f),
        )
        assertEquals(setOf(mediaIdA), session.drainParcelVideoEvictions())
    }

    @Test
    fun `submitParcelVideoFrame releases frames on zero UUID, invalid frame, budget rejection, coalescing, and eviction`() = withSession(maxMediaFrameQueueBytes = 64L) { session ->
        val zeroIdReleased = AtomicInteger(0)
        assertFalse(
            session.submitParcelVideoFrame(
                UUID(0L, 0L),
                frame(onRelease = { zeroIdReleased.incrementAndGet() }),
            ),
        )
        assertEquals(1, zeroIdReleased.get())

        val invalidReleased = AtomicInteger(0)
        val invalidFrame = ObjectMediaPlayback.MediaFrame(
            textureWidth = 4,
            textureHeight = 4,
            dirtyX = 0,
            dirtyY = 0,
            dirtyWidth = 4,
            dirtyHeight = 4,
            rgba = ByteArray(4),
            onRelease = { invalidReleased.incrementAndGet() },
        )
        assertFalse(session.submitParcelVideoFrame(mediaIdA, invalidFrame))
        assertEquals(1, invalidReleased.get())

        val oversizedReleased = AtomicInteger(0)
        assertFalse(
            session.submitParcelVideoFrame(
                mediaIdA,
                frame(width = 8, height = 8, onRelease = { oversizedReleased.incrementAndGet() }),
            ),
        )
        assertEquals(1, oversizedReleased.get())

        // Coalescing releases the superseded frame once and retains the replacement.
        val firstReleased = AtomicInteger(0)
        val secondReleased = AtomicInteger(0)
        assertTrue(
            session.submitParcelVideoFrame(
                mediaIdA,
                frame(fill = 0x11, onRelease = { firstReleased.incrementAndGet() }),
                clearFirst = true,
            ),
        )
        assertEquals(0, firstReleased.get())
        assertTrue(
            session.submitParcelVideoFrame(
                mediaIdA,
                frame(fill = 0x22, onRelease = { secondReleased.incrementAndGet() }),
                clearFirst = false,
            ),
        )
        assertEquals(1, firstReleased.get())
        assertEquals(0, secondReleased.get())

        // Budget eviction of mediaIdA when mediaIdB arrives releases mediaIdA's queued frame once.
        val thirdReleased = AtomicInteger(0)
        assertTrue(
            session.submitParcelVideoFrame(
                mediaIdB,
                frame(fill = 0x33, onRelease = { thirdReleased.incrementAndGet() }),
            ),
        )
        assertEquals(1, secondReleased.get())
        assertEquals(0, thirdReleased.get())

        // Explicit eviction releases queued frame once.
        session.requestParcelVideoEviction(mediaIdB)
        assertEquals(1, thirdReleased.get())
    }

    @Test
    fun `clearMediaFrameQueue releases queued parcel video frames`() = withSession { session ->
        val releasedA = AtomicInteger(0)
        val releasedB = AtomicInteger(0)
        assertTrue(session.submitParcelVideoFrame(mediaIdA, frame(onRelease = { releasedA.incrementAndGet() })))
        assertTrue(session.submitParcelVideoFrame(mediaIdB, frame(onRelease = { releasedB.incrementAndGet() })))

        session.clearMediaFrameQueue()

        assertEquals(1, releasedA.get())
        assertEquals(1, releasedB.get())
        assertTrue(session.drainParcelVideoFrames().isEmpty())
    }
}
