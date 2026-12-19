package app.linkpoint.core.image

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MaterialWriter
import app.linkpoint.core.scene.TextureEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LocalTextureRegistryTest {

    private fun solidRgba(width: Int, height: Int, r: Int = 200, g: Int = 100, b: Int = 50, a: Int = 255): ByteArray {
        val out = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            val base = i * 4
            out[base] = r.toByte()
            out[base + 1] = g.toByte()
            out[base + 2] = b.toByte()
            out[base + 3] = a.toByte()
        }
        return out
    }

    @Test
    fun `synthetic local texture UUIDs are recognized statelessly and enforce power-of-two caps`() {
        val registry = LocalTextureRegistry()
        val (entry, evicted) = registry.register(
            displayName = "Brick Wall",
            width = 64,
            height = 64,
            rgbaBottomUp = solidRgba(64, 64),
            hasAlpha = false,
            pngBytes = byteArrayOf(1, 2, 3, 4),
        )
        assertTrue(evicted.isEmpty())
        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.id))
        assertFalse(LocalTextureRegistry.isLocalTextureId(UUID.randomUUID()))
        assertNotNull(registry.resolveTextureData(entry.id))
        assertEquals(64, entry.textureData.width)
        assertEquals(64, entry.textureData.height)
        assertFalse(entry.textureData.isTopDown)
        assertTrue(entry.textureData.levels.size > 1)

        // Non-power-of-two and > 1024 px are rejected.
        var threwNonPot = false
        try {
            val _ = registry.register("Bad", 100, 100, solidRgba(100, 100), false, ByteArray(0))
        } catch (_: IllegalArgumentException) {
            threwNonPot = true
        }
        assertTrue("Non-power-of-two dimensions must be rejected", threwNonPot)

        var threwOversized = false
        try {
            val _ = registry.register("Huge", 2048, 2048, ByteArray(2048 * 2048 * 4), false, ByteArray(0))
        } catch (_: IllegalArgumentException) {
            threwOversized = true
        }
        assertTrue("Dimensions above 1024 px must be rejected", threwOversized)
    }

    @Test
    fun `sanitizeForSimulator strips synthetic local texture UUIDs from ObjectImage TextureEntry`() {
        val registry = LocalTextureRegistry()
        val (localEntry, _) = registry.register(
            displayName = "Test Tile",
            width = 32,
            height = 32,
            rgbaBottomUp = solidRgba(32, 32),
            hasAlpha = false,
            pngBytes = byteArrayOf(9, 8, 7),
        )
        val serverDefaultId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val serverFace2Id = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
        val localId = 42L

        assertTrue(registry.bindFace(localId, 2, localEntry.id, serverFace2Id))

        val localTextureEntry = TextureEntry(
            default = FaceAppearance(
                textureId = serverDefaultId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = mapOf(
                2 to FaceAppearance(
                    textureId = localEntry.id,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 3f,
                    repeatV = 2f,
                    glow = 0f,
                    offsetU = 0.25f,
                ),
            ),
        )
        assertTrue(LocalTextureRegistry.containsSyntheticUuid(localTextureEntry))

        val sanitized = registry.sanitizeForSimulator(localId, localTextureEntry)
        assertFalse(
            "Sanitized ObjectImage TextureEntry must never contain synthetic local UUIDs",
            LocalTextureRegistry.containsSyntheticUuid(sanitized),
        )
        assertEquals(serverDefaultId, sanitized.default.textureId)
        assertEquals(serverFace2Id, sanitized.face(2).textureId)
        // Non-texture face edits (repeat/offset) are preserved for the simulator.
        assertEquals(3f, sanitized.face(2).repeatU, 0.001f)
        assertEquals(0.25f, sanitized.face(2).offsetU, 0.001f)
    }

    @Test
    fun `MaterialWriter rejects synthetic local texture UUIDs in ModifyMaterialParams`() {
        val registry = LocalTextureRegistry()
        val (localEntry, _) = registry.register(
            displayName = "PBR Test",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16),
            hasAlpha = false,
            pngBytes = byteArrayOf(1),
        )
        var httpPosts = 0
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0), emptyMap())

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpPosts += 1
                return HttpResponse(200, ByteArray(0), emptyMap())
            }
        }
        val writer = MaterialWriter(http = http, capability = { "https://sim.example/cap" })
        val objId = UUID.randomUUID()

        assertFalse(
            "MaterialWriter.queueApply must reject synthetic local UUID",
            writer.queueApply(objId, 0, localEntry.id),
        )
        assertFalse(
            "MaterialWriter.queueModify must reject glTF JSON embedding a synthetic local UUID",
            writer.queueModify(objId, 0, """{"images":[{"uri":"${localEntry.id}"}]}"""),
        )
        assertEquals(0, writer.pendingCount)
        assertTrue(writer.queueApply(objId, 0, UUID.randomUUID()))
        assertEquals(1, writer.pendingCount)
        assertEquals(0, httpPosts)
    }

    @Test
    fun `TextureFetcher resolves synthetic local texture UUIDs without network calls`() {
        val registry = LocalTextureRegistry()
        val (localEntry, _) = registry.register(
            displayName = "Stone",
            width = 32,
            height = 32,
            rgbaBottomUp = solidRgba(32, 32),
            hasAlpha = false,
            pngBytes = byteArrayOf(1, 2),
        )
        var httpCalls = 0
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls += 1
                error("Should never fetch synthetic local texture over HTTP")
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls += 1
                error("Should never POST for synthetic local texture")
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/gettexture" },
                localTextureResolver = registry::resolveTextureData,
            )
            assertTrue(fetcher.request(localEntry.id, usage = TextureUsage.SRGB_COLOR))
            assertTrue(fetcher.hasAny(localEntry.id))
            val resolved = fetcher.peek(localEntry.id, TextureUsage.SRGB_COLOR)
            assertNotNull(resolved)
            assertEquals(32, resolved!!.width)
            assertFalse(fetcher.requestMip(localEntry.id))
            assertEquals(0, httpCalls)

            // Evict / clear: subsequent lookup returns null without network calls.
            val cleared = registry.clear()
            assertTrue(localEntry.id in cleared)
            assertNull(fetcher.peek(localEntry.id))
            assertFalse(fetcher.request(localEntry.id))
            assertEquals(0, httpCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `promoteTexture removes local override and returns affected prim faces`() {
        val registry = LocalTextureRegistry()
        val (localEntry, _) = registry.register(
            displayName = "Wood",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16),
            hasAlpha = false,
            pngBytes = byteArrayOf(4, 5, 6),
        )
        val origId = UUID.randomUUID()
        val serverAssetId = UUID.randomUUID()
        assertTrue(registry.bindFace(101L, 0, localEntry.id, origId))
        assertTrue(registry.bindFace(101L, 1, localEntry.id, origId))

        val promoted = registry.promoteTexture(localEntry.id, serverAssetId)
        assertEquals(2, promoted.size)
        assertTrue(promoted.all { it.localId == 101L && it.serverAssetId == serverAssetId })
        assertNull(registry.get(localEntry.id))
        assertNull(registry.bindingForFace(101L, 0))
    }

    @Test
    fun `ViewerSession clears local textures on disconnect logout`() = runTest {
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0), emptyMap())

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, ByteArray(0), emptyMap())
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = app.linkpoint.core.createTestViewerSession(http = http, scope = scope)
            val (entry, _) = session.localTextures.register(
                displayName = "Session Local",
                width = 16,
                height = 16,
                rgbaBottomUp = solidRgba(16, 16),
                hasAlpha = false,
                pngBytes = byteArrayOf(7),
            )
            assertEquals(1, session.localTextures.size)
            assertTrue(session.localTextures.bindFace(55L, 0, entry.id, Llsd.NIL_UUID))

            val cleared = session.clearLocalTextures()
            assertTrue(entry.id in cleared)
            assertEquals(0, session.localTextures.size)
            assertNull(session.localTextures.bindingForFace(55L, 0))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `LocalTextureEntry byte accounting includes mip levels and pngBytes and triggers accurate eviction`() {
        val mipBytes16 = TextureOps.mipChain(solidRgba(16, 16), 16, 16).sumOf { it.size.toLong() }
        val pngPayloadSize = 10_000
        val singleEntryTotal = mipBytes16 + pngPayloadSize.toLong()
        // Allow 1 entry plus a tiny margin, so adding a second entry with large pngBytes triggers eviction.
        val registry = LocalTextureRegistry(
            maxEntries = 8,
            maxTotalPixelBytes = singleEntryTotal + 512L,
        )

        val (first, evicted1) = registry.register(
            displayName = "First",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16),
            hasAlpha = false,
            pngBytes = ByteArray(pngPayloadSize) { 1 },
        )
        assertTrue(evicted1.isEmpty())
        assertEquals(mipBytes16, first.mipPixelBytes)
        assertEquals(pngPayloadSize.toLong(), first.pngByteCount)
        assertEquals(singleEntryTotal, first.totalBytes)
        assertEquals(singleEntryTotal, first.pixelBytes)
        assertEquals(singleEntryTotal, registry.totalBytes)

        val (second, evicted2) = registry.register(
            displayName = "Second",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16),
            hasAlpha = false,
            pngBytes = ByteArray(pngPayloadSize) { 2 },
        )
        assertEquals(listOf(first.id), evicted2)
        assertEquals(1, registry.size)
        assertNull(registry.get(first.id))
        assertNotNull(registry.get(second.id))
        assertEquals(singleEntryTotal, registry.totalBytes)
    }

    @Test
    fun `CONSTRAINED tier caps LocalTextureRegistry at 256 px and reduced budgets`() {
        val registry = LocalTextureRegistry.forMemoryTier(TextureMemoryTier.CONSTRAINED)
        assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_DIMENSION, registry.maxDimension)
        assertEquals(256, registry.maxDimension)
        assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_ENTRIES, registry.maxEntries)
        assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES, registry.maxTotalBytes)

        val (okEntry, _) = registry.register(
            displayName = "256 OK",
            width = 256,
            height = 256,
            rgbaBottomUp = solidRgba(256, 256),
            hasAlpha = false,
            pngBytes = ByteArray(64) { 3 },
        )
        assertEquals(256, okEntry.width)
        assertEquals(256, okEntry.height)

        var rejected512 = false
        try {
            val _ = registry.register(
                displayName = "512 Too Big",
                width = 512,
                height = 512,
                rgbaBottomUp = solidRgba(512, 512),
                hasAlpha = false,
                pngBytes = ByteArray(64) { 4 },
            )
        } catch (_: IllegalArgumentException) {
            rejected512 = true
        }
        assertTrue("CONSTRAINED tier must reject >256 px local textures", rejected512)
    }

    @Test
    fun `updateTierLimits downgrading to CONSTRAINED evicts oversized entries and restores bound faces`() {
        val registry = LocalTextureRegistry.forMemoryTier(TextureMemoryTier.STANDARD)
        val (small, _) = registry.register("Small", 128, 128, solidRgba(128, 128), false, ByteArray(32))
        val (large, _) = registry.register("Large", 512, 512, solidRgba(512, 512), false, ByteArray(32))
        val origServerTex = UUID.randomUUID()
        assertTrue(registry.bindFace(77L, 1, large.id, origServerTex))

        val result = registry.updateTierLimits(TextureMemoryTier.CONSTRAINED)
        assertEquals(256, registry.maxDimension)
        assertTrue("Oversized 512 px entry must be evicted", large.id in result.evictedIds)
        assertFalse("128 px entry within cap should remain", small.id in result.evictedIds)
        assertNull(registry.get(large.id))
        assertNotNull(registry.get(small.id))
        assertEquals(1, result.restoredFaces.size)
        assertEquals(77L, result.restoredFaces[0].localId)
        assertEquals(1, result.restoredFaces[0].faceIndex)
        assertEquals(origServerTex, result.restoredFaces[0].originalServerTextureId)
    }

    @Test
    fun `trimMemory normal evicts unbound entries first while preserving bound faces and aggressive clears all`() {
        val registry = LocalTextureRegistry.forMemoryTier(TextureMemoryTier.CONSTRAINED)
        val (boundEntry, _) = registry.register("Bound", 64, 64, solidRgba(64, 64), false, ByteArray(128))
        val (unbound1, _) = registry.register("Unbound 1", 64, 64, solidRgba(64, 64), false, ByteArray(128))
        val (unbound2, _) = registry.register("Unbound 2", 64, 64, solidRgba(64, 64), false, ByteArray(128))
        val origServerTex = UUID.randomUUID()
        assertTrue(registry.bindFace(88L, 0, boundEntry.id, origServerTex))

        val normalTrim = registry.trimMemory(aggressive = false)
        assertEquals(setOf(unbound1.id, unbound2.id), normalTrim.evictedIds.toSet())
        assertTrue("NORMAL trim must preserve actively bound prim face", normalTrim.restoredFaces.isEmpty())
        assertNotNull(registry.get(boundEntry.id))
        assertNull(registry.get(unbound1.id))
        assertNull(registry.get(unbound2.id))

        val aggressiveTrim = registry.trimMemory(aggressive = true)
        assertEquals(listOf(boundEntry.id), aggressiveTrim.evictedIds)
        assertEquals(1, aggressiveTrim.restoredFaces.size)
        assertEquals(88L, aggressiveTrim.restoredFaces[0].localId)
        assertEquals(origServerTex, aggressiveTrim.restoredFaces[0].originalServerTextureId)
        assertEquals(0, registry.size)
        assertEquals(0L, registry.totalBytes)
    }
}
