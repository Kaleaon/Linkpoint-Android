package app.linkpoint.core.image

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class TextureFetcherCompletionListenerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun solidJ2k(size: Int = 16): ByteArray {
        val pixels = ByteArray(size * size * 3) { 0x7F }
        return J2kEncoder.encodeCodestream(pixels, size, size, components = 3, levels = 1)
    }

    @Test
    fun notifiesOnFullDecodeFailureAndAsyncLocalPrepAndStopsAfterRemoval() = runBlocking {
        val scope = CoroutineScope(SupervisorJob())
        val registry = LocalTextureRegistry()
        try {
            val okId = UUID.randomUUID()
            val failId = UUID.randomUUID()
            val afterRemoveId = UUID.randomUUID()
            val j2k = solidJ2k(16)

            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = if (url.contains(failId.toString())) {
                    HttpResponse(404, ByteArray(0))
                } else {
                    HttpResponse(200, j2k)
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            val compressor = TextureBlockCompressor { _, width, height, _, _ ->
                listOf(ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 8))
            }
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/GetTexture" },
                maxDimension = 64,
                blockCompressor = compressor,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ETC2_RGB8,
                    alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
                ),
                localTextureResolver = registry::resolveTextureData,
            )

            val readyEvents = CopyOnWriteArrayList<Pair<UUID, TextureUsage>>()
            val readyPeekVisible = CopyOnWriteArrayList<Boolean>()
            val failedEvents = CopyOnWriteArrayList<Pair<UUID, TextureUsage>>()
            val failedTombstoneVisible = CopyOnWriteArrayList<Boolean>()
            val allDelivered = CompletableDeferred<Unit>()

            val listener = object : TextureFetcher.CompletionListener {
                override fun onFullReady(id: UUID, usage: TextureUsage) {
                    val _ = readyPeekVisible.add(fetcher.peek(id, usage) != null)
                    val _ = readyEvents.add(id to usage)
                    if (readyEvents.size >= 2 && failedEvents.isNotEmpty()) {
                        val _ = allDelivered.complete(Unit)
                    }
                }

                override fun onFailed(id: UUID, usage: TextureUsage) {
                    val _ = failedTombstoneVisible.add(fetcher.failure(id, usage) != null)
                    val _ = failedEvents.add(id to usage)
                    if (readyEvents.size >= 2 && failedEvents.isNotEmpty()) {
                        val _ = allDelivered.complete(Unit)
                    }
                }
            }

            fetcher.addCompletionListener(listener)
            fetcher.addCompletionListener(listener) // deduplicated
            assertEquals(1, fetcher.completionListenerCount)

            // 1. Full decode success
            assertTrue(fetcher.request(okId, usage = TextureUsage.SRGB_COLOR))
            // 2. Fetch failure tombstone
            assertTrue(fetcher.request(failId, usage = TextureUsage.LINEAR_DATA))
            // 3. Async local texture preparation (needs compression)
            val (localEntry, _) = registry.register(
                displayName = "Listener Local",
                width = 64,
                height = 64,
                rgbaBottomUp = ByteArray(64 * 64 * 4) { 0x40 },
                hasAlpha = false,
            )
            assertTrue(fetcher.request(localEntry.id, usage = TextureUsage.SRGB_COLOR))

            scope.awaitIdle(timeoutMs = 10_000L, what = "texture completion listener events")
            withTimeout(5_000L) { allDelivered.await() }

            assertTrue((okId to TextureUsage.SRGB_COLOR) in readyEvents)
            assertTrue((localEntry.id to TextureUsage.SRGB_COLOR) in readyEvents)
            assertTrue("peek() must be non-null when onFullReady fires", readyPeekVisible.all { it })
            assertEquals(listOf(failId to TextureUsage.LINEAR_DATA), failedEvents.toList())
            assertTrue("failure() must be non-null when onFailed fires", failedTombstoneVisible.all { it })

            // 4. Removing listener stops further notifications
            fetcher.removeCompletionListener(listener)
            assertEquals(0, fetcher.completionListenerCount)

            assertTrue(fetcher.request(afterRemoveId, usage = TextureUsage.LINEAR_DATA))
            scope.awaitIdle(timeoutMs = 10_000L, what = "post-removal decode")
            assertNotNull(fetcher.peek(afterRemoveId, TextureUsage.LINEAR_DATA))
            assertTrue((afterRemoveId to TextureUsage.LINEAR_DATA) !in readyEvents)
        } finally {
            scope.cancel()
        }
    }
}
