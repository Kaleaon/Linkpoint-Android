package app.linkpoint.core.image

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitIdle
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MaterialWriter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class LocalTextureRegistryTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun `sanitizeForSimulator strips disallowed bundled texture UUIDs with server fallback or NIL_UUID`() {
        val registry = LocalTextureRegistry()
        val (localEntry, _) = registry.register(
            displayName = "Fallback Anchor",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16),
            hasAlpha = false,
            pngBytes = byteArrayOf(1, 2, 3),
        )
        val bundledDefaultId = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val bundledBoundFaceId = UUID.fromString("44444444-5555-4666-8777-888888888888")
        val bundledUnboundFaceId = UUID.fromString("55555555-6666-4777-8888-999999999999")
        val recordedServerFace0Id = UUID.fromString("12121212-3434-4565-8787-909090909090")
        val allowedGridFace2Id = UUID.fromString("abcdef01-2345-4678-89ab-cdef01234567")
        val localId = 77L

        assertTrue(registry.bindFace(localId, 0, localEntry.id, recordedServerFace0Id))

        val textureEntry = TextureEntry(
            default = FaceAppearance(
                textureId = bundledDefaultId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            ),
            faces = mapOf(
                0 to FaceAppearance(
                    textureId = bundledBoundFaceId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 2f,
                    repeatV = 2f,
                    glow = 0f,
                ),
                1 to FaceAppearance(
                    textureId = bundledUnboundFaceId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                2 to FaceAppearance(
                    textureId = allowedGridFace2Id,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
            ),
        )

        val disallowed = setOf(bundledDefaultId, bundledBoundFaceId, bundledUnboundFaceId)
        val sanitized = registry.sanitizeForSimulator(localId, textureEntry, disallowedIds = disallowed)

        // Default had no binding on face -1, so it falls back to face 0's recorded server ID.
        assertEquals(recordedServerFace0Id, sanitized.default.textureId)
        assertEquals(recordedServerFace0Id, sanitized.face(0).textureId)
        assertEquals(recordedServerFace0Id, sanitized.face(1).textureId)
        assertEquals(allowedGridFace2Id, sanitized.face(2).textureId)
        assertEquals(2f, sanitized.face(0).repeatU, 0.001f)

        // Without any face bindings, disallowed default and explicit faces fall back to NIL_UUID.
        val unboundSanitized = registry.sanitizeForSimulator(99L, textureEntry, disallowedIds = disallowed)
        assertEquals(Llsd.NIL_UUID, unboundSanitized.default.textureId)
        assertEquals(Llsd.NIL_UUID, unboundSanitized.face(0).textureId)
        assertEquals(Llsd.NIL_UUID, unboundSanitized.face(1).textureId)
        assertEquals(allowedGridFace2Id, unboundSanitized.face(2).textureId)
    }

    @Test
    fun `sanitizeForSimulator never reintroduces a disallowed recorded fallback`() {
        val registry = LocalTextureRegistry()
        val (entry, _) = registry.register("Preview", 16, 16, solidRgba(16, 16), false, byteArrayOf(1))
        val blocked = UUID.fromString("33333333-4444-4555-8666-777777777777")
        val blockedFallback = UUID.fromString("33333333-4444-4555-8666-777777777778")
        val safeFallback = UUID.fromString("33333333-4444-4555-8666-777777777779")
        val genuine = UUID.fromString("33333333-4444-4555-8666-777777777780")
        val disallowed = setOf(blocked, blockedFallback)
        val face = FaceAppearance(blocked, floatArrayOf(1f, 1f, 1f, 1f), 2f, 3f, 0.25f)
        val te = TextureEntry(face, mapOf(0 to face, 1 to face.copy(textureId = entry.id), 2 to face.copy(textureId = genuine)))

        // Original server IDs are not synthetic but are now known to the caller as bundled/local.
        // Skip a forbidden default/explicit fallback, while retaining the next valid candidate.
        assertTrue(registry.bindFace(100L, -1, entry.id, blockedFallback))
        assertTrue(registry.bindFace(100L, 0, entry.id, safeFallback))
        assertTrue(registry.bindFace(100L, 1, entry.id, blockedFallback))
        val safe = registry.sanitizeForSimulator(100L, te, disallowed)
        assertEquals(safeFallback, safe.default.textureId)
        assertEquals(safeFallback, safe.face(0).textureId)
        assertEquals(safeFallback, safe.face(1).textureId)
        assertEquals(genuine, safe.face(2).textureId)
        assertEquals(3f, safe.face(1).repeatV, 0.001f)
        assertEquals(0.25f, safe.face(1).glow, 0.001f)

        // No permitted fallback anywhere: never substitute another disallowed ID.
        assertTrue(registry.bindFace(101L, -1, entry.id, blockedFallback))
        assertTrue(registry.bindFace(101L, 0, entry.id, blocked))
        assertTrue(registry.bindFace(101L, 1, entry.id, blockedFallback))
        val nil = registry.sanitizeForSimulator(101L, te, disallowed)
        assertEquals(Llsd.NIL_UUID, nil.default.textureId)
        assertEquals(Llsd.NIL_UUID, nil.face(0).textureId)
        assertEquals(Llsd.NIL_UUID, nil.face(1).textureId)
        assertEquals(genuine, nil.face(2).textureId)
        assertTrue(nil.explicitFaces.none { nil.face(it).textureId in disallowed })
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(nil))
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
    fun `ViewerSession configures LocalTextureRegistry caps from DeviceTier and scales 1024px to 256px on CONSTRAINED`() = runTest {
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
            val constrainedSession = app.linkpoint.core.createTestViewerSession(
                http = http,
                scope = scope,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertEquals(256, constrainedSession.localTextures.maxDimension)
            assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_ENTRIES, constrainedSession.localTextures.maxEntries)
            assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES, constrainedSession.localTextures.maxTotalBytes)

            val (scaledEntry, _) = constrainedSession.localTextures.register(
                displayName = "Large Photo",
                width = 1024,
                height = 1024,
                rgbaBottomUp = solidRgba(1024, 1024),
                hasAlpha = false,
            )
            assertEquals(256, scaledEntry.width)
            assertEquals(256, scaledEntry.height)
            assertEquals(256, scaledEntry.textureData.width)
            assertEquals(256, scaledEntry.textureData.height)
            assertTrue(
                "Constrained totalResidentBytes (${constrainedSession.localTextures.totalResidentBytes}) must stay <= 4 MiB",
                constrainedSession.localTextures.totalResidentBytes <= LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES,
            )

            val standardSession = app.linkpoint.core.createTestViewerSession(
                http = http,
                scope = scope,
                deviceTier = DeviceTier.STANDARD,
            )
            assertEquals(1024, standardSession.localTextures.maxDimension)
            assertEquals(LocalTextureRegistry.DEFAULT_MAX_ENTRIES, standardSession.localTextures.maxEntries)
            assertEquals(LocalTextureRegistry.DEFAULT_MAX_TOTAL_BYTES, standardSession.localTextures.maxTotalBytes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `residentBytes includes pngBytes and triggers eviction when budget is exceeded`() {
        val maxBytes = 100_000L
        val registry = LocalTextureRegistry(
            maxEntries = 16,
            maxTotalPixelBytes = maxBytes,
            maxDimension = 256,
        )
        val largePng = ByteArray(60_000) { 0x2A }
        val (first, evicted1) = registry.register(
            displayName = "First",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16),
            hasAlpha = false,
            pngBytes = largePng,
        )
        assertTrue(evicted1.isEmpty())
        assertEquals(first.pixelBytes + largePng.size.toLong(), first.residentBytes)
        assertEquals(first.residentBytes, registry.totalResidentBytes)

        val (second, evicted2) = registry.register(
            displayName = "Second",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16),
            hasAlpha = false,
            pngBytes = largePng,
        )
        assertEquals(listOf(first.id), evicted2)
        assertEquals(1, registry.size)
        assertNotNull(registry.get(second.id))
        assertTrue(
            "Total resident bytes (${registry.totalResidentBytes}) must stay <= $maxBytes",
            registry.totalResidentBytes <= maxBytes,
        )
    }

    @Test
    fun `trimMemory normal halves budget and aggressive clears all while restoring bound faces locally`() = runTest {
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
            val session = app.linkpoint.core.createTestViewerSession(
                http = http,
                scope = scope,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            val originalServerTex = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
            val primLocalId = 777L
            val initialTe = TextureEntry(
                default = FaceAppearance(originalServerTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                faces = mapOf(
                    0 to FaceAppearance(originalServerTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    1 to FaceAppearance(originalServerTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                ),
            )
            session.scene.putForTest(
                SimObject(
                    localId = primLocalId,
                    fullId = UUID.randomUUID(),
                    parentId = 0L,
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(1f, 1f, 1f),
                    textures = initialTe,
                ),
            )

            // Register 6 entries (CONSTRAINED maxEntries = 8 -> normal trim halves to 4 entries).
            val entries = (0 until 6).map { idx ->
                val (e, _) = session.localTextures.register(
                    displayName = "Tex $idx",
                    width = 64,
                    height = 64,
                    rgbaBottomUp = solidRgba(64, 64),
                    hasAlpha = false,
                )
                e
            }
            // Bind oldest entry to face 0 and newest entry to face 1.
            assertTrue(session.localTextures.bindFace(primLocalId, 0, entries.first().id, originalServerTex))
            assertTrue(session.localTextures.bindFace(primLocalId, 1, entries.last().id, originalServerTex))
            session.scene.updateObjectLocal(primLocalId) { obj ->
                val te = obj.textures!!
                obj.copy(
                    textures = te
                        .withFace(0, te.face(0).copy(textureId = entries.first().id))
                        .withFace(1, te.face(1).copy(textureId = entries.last().id)),
                )
            }

            // Normal trim halves maxEntries (8 -> 4), evicting the 2 oldest entries and restoring face 0.
            val normalEvicted = session.trimLocalTextures(aggressive = false)
            assertEquals(listOf(entries[0].id, entries[1].id), normalEvicted)
            assertEquals(4, session.localTextures.size)
            assertEquals(originalServerTex, session.scene.get(primLocalId)!!.textures!!.face(0).textureId)
            assertEquals(entries.last().id, session.scene.get(primLocalId)!!.textures!!.face(1).textureId)

            // Aggressive trim clears all remaining local textures and restores face 1 locally.
            val aggressiveEvicted = session.trimLocalTextures(aggressive = true)
            assertEquals(4, aggressiveEvicted.size)
            assertEquals(0, session.localTextures.size)
            assertEquals(originalServerTex, session.scene.get(primLocalId)!!.textures!!.face(1).textureId)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun awaitLocalPeek(
        scope: CoroutineScope,
        fetcher: TextureFetcher,
        id: UUID,
        usage: TextureUsage = TextureUsage.SRGB_COLOR,
    ): TextureData {
        scope.awaitIdle(timeoutMs = 5_000L, what = "local texture $id")
        return checkNotNull(fetcher.peek(id, usage)) { "Expected prepared local texture for $id" }
    }

    @Test
    fun `TextureFetcher prepares capped compressed local textures asynchronously and retains them across release`() = runBlocking {
        val registry = LocalTextureRegistry()
        val (localEntry, _) = registry.register(
            displayName = "HiRes Brick",
            width = 512,
            height = 512,
            rgbaBottomUp = solidRgba(512, 512),
            hasAlpha = false,
        )
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                error("Should never fetch local texture over HTTP")
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                error("Should never POST local texture over HTTP")
            }
        }
        val compressCalls = AtomicInteger(0)
        val lastCompressedWidth = AtomicInteger(0)
        val compressThread = AtomicReference<Thread?>(null)
        val releaseCompressorGate = CountDownLatch(1)
        val compressorEntered = CountDownLatch(1)
        val fakeCompressor = TextureBlockCompressor { _, width, height, _, _ ->
            val _ = compressCalls.incrementAndGet()
            lastCompressedWidth.set(width)
            compressThread.set(Thread.currentThread())
            compressorEntered.countDown()
            val _ = releaseCompressorGate.await(5, TimeUnit.SECONDS)
            listOf(ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 8))
        }
        val callerThread = Thread.currentThread()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/gettexture" },
                maxDimension = 256,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ETC2_RGB8,
                    alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
                ),
                blockCompressor = fakeCompressor,
                localTextureResolver = registry::resolveTextureData,
            )
            // peek must never run compression synchronously and returns null until requestForDistance finishes.
            assertNull(fetcher.peek(localEntry.id, TextureUsage.SRGB_COLOR))
            assertEquals(0, compressCalls.get())

            // Concurrent requestForDistance calls deduplicate into a single background job.
            assertTrue(fetcher.requestForDistance(localEntry.id, targetMaxDimension = 256, usage = TextureUsage.SRGB_COLOR))
            assertTrue(compressorEntered.await(5, TimeUnit.SECONDS))
            assertTrue(fetcher.requestForDistance(localEntry.id, targetMaxDimension = 256, usage = TextureUsage.SRGB_COLOR))
            assertNull(fetcher.peek(localEntry.id, TextureUsage.SRGB_COLOR))

            releaseCompressorGate.countDown()
            val resolved = awaitLocalPeek(scope, fetcher, localEntry.id, TextureUsage.SRGB_COLOR)
            assertEquals(256, resolved.width)
            assertEquals(256, resolved.height)
            assertEquals(TexturePixelFormat.ETC2_RGB8, resolved.pixelFormat)
            assertTrue(resolved.isTopDown)
            assertEquals(256, lastCompressedWidth.get())
            assertEquals(1, compressCalls.get())
            assertNotEquals("Compression must run on Dispatchers.Default, not caller thread", callerThread, compressThread.get())
            assertEquals(0, httpCalls.get())

            // Repeated peek hits prepared cache without re-compressing.
            val resolvedAgain = fetcher.peek(localEntry.id, TextureUsage.SRGB_COLOR)
            assertSame(resolved, resolvedAgain)
            assertEquals(1, compressCalls.get())

            // Calling release after GPU upload retains the prepared local entry for fast re-upload.
            fetcher.release(localEntry.id, TextureUsage.SRGB_COLOR)
            val afterRelease = fetcher.peek(localEntry.id, TextureUsage.SRGB_COLOR)
            assertSame(resolved, afterRelease)
            assertEquals(1, compressCalls.get())
        } finally {
            releaseCompressorGate.countDown()
            scope.cancel()
        }
    }

    @Test
    fun `TextureFetcher invalidates prepared local entries on trim, compression change, cap change, source swap, and eviction`() = runBlocking {
        val localId = LocalTextureRegistry().register(
            displayName = "Live Reload",
            width = 128,
            height = 128,
            rgbaBottomUp = solidRgba(128, 128),
            hasAlpha = false,
        ).first.id
        fun makeRaw(dim: Int, fill: Int): TextureData = TextureData(
            width = dim,
            height = dim,
            hasAlpha = false,
            levels = TextureOps.mipChain(solidRgba(dim, dim, r = fill), dim, dim),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = dim,
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = false,
        )
        val activeSource = AtomicReference<TextureData?>(makeRaw(256, 100))
        val httpCalls = AtomicInteger(0)
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                error("Should never fetch local texture over HTTP")
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpCalls.incrementAndGet()
                error("Should never POST local texture over HTTP")
            }
        }
        val compressCalls = AtomicInteger(0)
        val fakeCompressor = TextureBlockCompressor { _, width, height, _, _ ->
            val _ = compressCalls.incrementAndGet()
            listOf(ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 8))
        }
        val etc2Profile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ETC2_RGB8,
            alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
        )
        val astcProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        val scope = liveIoTestScope()
        try {
            val fetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { "https://sim.example/gettexture" },
                maxDimension = 256,
                initialCompressionProfile = etc2Profile,
                blockCompressor = fakeCompressor,
                localTextureResolver = { id -> if (id == localId) activeSource.get() else null },
            )
            assertTrue(fetcher.requestForDistance(localId, targetMaxDimension = 256, usage = TextureUsage.SRGB_COLOR))
            val first = awaitLocalPeek(scope, fetcher, localId, TextureUsage.SRGB_COLOR)
            assertEquals(TexturePixelFormat.ETC2_RGB8, first.pixelFormat)
            assertEquals(1, compressCalls.get())

            // trimMemory clears prepared entry.
            fetcher.trimMemory()
            assertNull(fetcher.peek(localId, TextureUsage.SRGB_COLOR))
            assertTrue(fetcher.requestForDistance(localId, targetMaxDimension = 256, usage = TextureUsage.SRGB_COLOR))
            val _ = awaitLocalPeek(scope, fetcher, localId, TextureUsage.SRGB_COLOR)
            assertEquals(2, compressCalls.get())

            // configureCompression clears prepared entry.
            fetcher.configureCompression(astcProfile, fakeCompressor)
            assertNull(fetcher.peek(localId, TextureUsage.SRGB_COLOR))
            assertTrue(fetcher.requestForDistance(localId, targetMaxDimension = 256, usage = TextureUsage.SRGB_COLOR))
            val astcPrepared = awaitLocalPeek(scope, fetcher, localId, TextureUsage.SRGB_COLOR)
            assertEquals(TexturePixelFormat.ASTC_4X4, astcPrepared.pixelFormat)
            assertEquals(3, compressCalls.get())

            // updateMaxDimension (reconcileCachesForCapChange) clears prepared entry.
            fetcher.updateMaxDimension(128)
            assertNull(fetcher.peek(localId, TextureUsage.SRGB_COLOR))
            assertTrue(fetcher.requestForDistance(localId, targetMaxDimension = 128, usage = TextureUsage.SRGB_COLOR))
            val cappedPrepared = awaitLocalPeek(scope, fetcher, localId, TextureUsage.SRGB_COLOR)
            assertEquals(128, cappedPrepared.width)
            assertEquals(4, compressCalls.get())

            // Source TextureData replacement invalidates stale entry on peek and re-prepares on request.
            activeSource.set(makeRaw(256, 220))
            assertNull(fetcher.peek(localId, TextureUsage.SRGB_COLOR))
            assertTrue(fetcher.requestForDistance(localId, targetMaxDimension = 128, usage = TextureUsage.SRGB_COLOR))
            val reloaded = awaitLocalPeek(scope, fetcher, localId, TextureUsage.SRGB_COLOR)
            assertEquals(128, reloaded.width)
            assertEquals(5, compressCalls.get())

            // Explicit removal clears prepared entry and returns false with zero HTTP calls.
            activeSource.set(null)
            assertNull(fetcher.peek(localId, TextureUsage.SRGB_COLOR))
            assertFalse(fetcher.requestForDistance(localId, targetMaxDimension = 128, usage = TextureUsage.SRGB_COLOR))
            assertEquals(0, httpCalls.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `TextureFetcher enforces tier-aligned bounded LRU limits on retained local prepared cache`() = runBlocking {
        val registry = LocalTextureRegistry()
        val entries = (0 until 3).map { idx ->
            registry.register(
                displayName = "Tex $idx",
                width = 64,
                height = 64,
                rgbaBottomUp = solidRgba(64, 64, r = 40 + idx * 40),
                hasAlpha = false,
            ).first
        }
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = error("No HTTP expected")

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = error("No HTTP expected")
        }
        val fakeCompressor = TextureBlockCompressor { _, width, height, _, _ ->
            listOf(ByteArray(((width + 3) / 4) * ((height + 3) / 4) * 8))
        }
        val scope = liveIoTestScope()
        try {
            val constrainedFetcher = TextureFetcher.forMemoryTier(
                tier = TextureMemoryTier.CONSTRAINED,
                http = http,
                scope = scope,
                capability = { null },
                localTextureResolver = registry::resolveTextureData,
            )
            assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_ENTRIES, constrainedFetcher.maxLocalPreparedEntries)
            assertEquals(LocalTextureRegistry.CONSTRAINED_MAX_TOTAL_BYTES, constrainedFetcher.maxLocalPreparedBytes)

            val boundedFetcher = TextureFetcher(
                http = http,
                scope = scope,
                capability = { null },
                maxDimension = 64,
                initialCompressionProfile = TextureCompressionProfile(
                    opaqueFormat = TexturePixelFormat.ETC2_RGB8,
                    alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
                ),
                blockCompressor = fakeCompressor,
                localTextureResolver = registry::resolveTextureData,
                maxLocalPreparedEntries = 2,
                maxLocalPreparedBytes = 4096L,
            )
            for (entry in entries) {
                assertTrue(boundedFetcher.requestForDistance(entry.id, targetMaxDimension = 64, usage = TextureUsage.SRGB_COLOR))
                val _ = awaitLocalPeek(scope, boundedFetcher, entry.id, TextureUsage.SRGB_COLOR)
            }
            assertEquals(2, boundedFetcher.localPreparedEntryCount)
            assertTrue(boundedFetcher.localPreparedCacheBytes <= 4096L)
            assertNull("Oldest prepared local entry should be evicted by LRU entry cap", boundedFetcher.peek(entries[0].id, TextureUsage.SRGB_COLOR))
            assertNotNull(boundedFetcher.peek(entries[1].id, TextureUsage.SRGB_COLOR))
            assertNotNull(boundedFetcher.peek(entries[2].id, TextureUsage.SRGB_COLOR))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `registerPbrMaterial resolves through MaterialFetcher locally and enforces CONSTRAINED budget`() = runTest {
        val registry = LocalTextureRegistry.forDeviceTier(DeviceTier.CONSTRAINED)
        val src = solidRgba(512, 512)
        val maps = PbrMaterialSynthesizer.synthesize(
            rgbaBottomUp = src,
            size = 512,
            params = PbrSynthesisParams(),
        )
        val (entry, _) = registry.registerPbrMaterial("Scanned Brick", maps)

        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.id))
        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.baseColorTextureId))
        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.normalTextureId))
        assertTrue(LocalTextureRegistry.isLocalTextureId(entry.ormTextureId))
        assertEquals(256, registry.get(entry.baseColorTextureId)?.width)
        assertEquals(256, registry.get(entry.normalTextureId)?.width)
        assertEquals(256, registry.get(entry.ormTextureId)?.width)
        assertTrue(
            "Constrained PBR pack resident bytes (${registry.totalResidentBytes}) must stay <= ${registry.maxTotalBytes}",
            registry.totalResidentBytes <= registry.maxTotalBytes,
        )

        var httpCalls = 0
        val http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls++
                error("Synthetic local PBR material must never trigger HTTP GET")
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                httpCalls++
                error("Synthetic local PBR material must never trigger HTTP POST")
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val materialFetcher = app.linkpoint.core.scene.MaterialFetcher(
                http = http,
                scope = scope,
                capability = { "https://example.invalid/cap" },
                localMaterialResolver = registry::resolvePbrMaterial,
            )
            val resolved = materialFetcher.peek(entry.id)
            assertNotNull("MaterialFetcher.peek must resolve local PBR material", resolved)
            assertEquals(entry.baseColorTextureId, resolved?.textures?.get(app.linkpoint.core.scene.TextureSlot.BASE_COLOR))
            assertEquals(entry.normalTextureId, resolved?.textures?.get(app.linkpoint.core.scene.TextureSlot.NORMAL))
            assertEquals(entry.ormTextureId, resolved?.textures?.get(app.linkpoint.core.scene.TextureSlot.METALLIC_ROUGHNESS))
            assertEquals(entry.ormTextureId, resolved?.textures?.get(app.linkpoint.core.scene.TextureSlot.OCCLUSION))
            assertNull("MaterialFetcher.request must not start network fetch for local material", materialFetcher.request(entry.id))
            assertEquals(0, httpCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ViewerSession local PBR preview applies locally, reverts cleanly, and blocks synthetic UUIDs outbound`() = runTest {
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
                httpPosts++
                return HttpResponse(200, ByteArray(0), emptyMap())
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = app.linkpoint.core.createTestViewerSession(http = http, scope = scope)
            val origMatId = UUID.fromString("11111111-2222-3333-4444-555555555555")
            val primId = 909L
            val fullId = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = primId,
                    fullId = fullId,
                    parentId = 0L,
                    position = Vec3(128f, 128f, 25f),
                    scale = Vec3(1f, 1f, 1f),
                    materialIds = listOf(origMatId),
                ),
            )
            val maps = PbrMaterialSynthesizer.synthesize(
                size = 32,
                rgbaBottomUp = solidRgba(32, 32),
                params = PbrSynthesisParams(),
            )
            val (pbrEntry, _) = session.localTextures.registerPbrMaterial("Stone", maps)

            assertTrue(session.applyLocalPbrMaterialOverride(primId, 0, pbrEntry.id))
            assertEquals(pbrEntry.id, session.scene.get(primId)?.materialIds?.getOrNull(0))

            // Outbound simulator calls must refuse synthetic local material and texture UUIDs
            assertFalse(session.queueFaceMaterialApply(fullId, 0, pbrEntry.id))
            assertFalse(session.queueFaceMaterialModify(fullId, 0, pbrEntry.material))
            assertFalse(session.commitFacesMaterialEdit(fullId, listOf(0), pbrEntry.material))
            assertTrue(LocalTextureRegistry.containsSyntheticUuid(pbrEntry.material))
            assertFalse(LocalTextureRegistry.containsSyntheticUuid(LocalTextureRegistry.stripSyntheticTextures(pbrEntry.material)))
            assertEquals(0, httpPosts)

            // Reverting restores the original server material UUID
            session.clearLocalPbrMaterialOverride(primId, 0)
            assertEquals(origMatId, session.scene.get(primId)?.materialIds?.getOrNull(0))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `isFullyTransparent is computed from finalRgba alpha bytes across transparent, partial, opaque, and downsampled buffers`() {
        val registry = LocalTextureRegistry(maxDimension = 32)

        // All-zero-alpha with hasAlpha = true (classic alpha wearable BoM composite) -> fully transparent.
        val (clearAlphaEntry, _) = registry.register(
            displayName = "Clear Alpha BoM",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16, r = 210, g = 160, b = 130, a = 0),
            hasAlpha = true,
            pngBytes = ByteArray(0),
        )
        assertTrue(clearAlphaEntry.textureData.hasAlpha)
        assertTrue(clearAlphaEntry.textureData.isFullyTransparent)

        // All-zero-alpha with hasAlpha = false -> must remain false.
        val (noAlphaFlagEntry, _) = registry.register(
            displayName = "Opaque Flagged Zero Alpha",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16, r = 210, g = 160, b = 130, a = 0),
            hasAlpha = false,
            pngBytes = ByteArray(0),
        )
        assertFalse(noAlphaFlagEntry.textureData.hasAlpha)
        assertFalse(noAlphaFlagEntry.textureData.isFullyTransparent)

        // Partially transparent (single pixel with non-zero alpha) -> must remain false for BLEND eyelashes/makeup.
        val partialRgba = solidRgba(16, 16, r = 210, g = 160, b = 130, a = 0)
        partialRgba[(16 * 16 - 1) * 4 + 3] = 128.toByte()
        val (partialEntry, _) = registry.register(
            displayName = "Partial Alpha",
            width = 16,
            height = 16,
            rgbaBottomUp = partialRgba,
            hasAlpha = true,
            pngBytes = ByteArray(0),
        )
        assertTrue(partialEntry.textureData.hasAlpha)
        assertFalse(partialEntry.textureData.isFullyTransparent)

        // Opaque buffer -> false regardless of hasAlpha flag.
        val (opaqueEntry, _) = registry.register(
            displayName = "Opaque Skin",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16, r = 210, g = 160, b = 130, a = 255),
            hasAlpha = true,
            pngBytes = ByteArray(0),
        )
        assertFalse(opaqueEntry.textureData.isFullyTransparent)

        // Downsampled oversized all-zero-alpha buffer -> scanned after downsampling and marked fully transparent.
        val (downsampledEntry, _) = registry.register(
            displayName = "Downsampled Clear Alpha",
            width = 64,
            height = 64,
            rgbaBottomUp = solidRgba(64, 64, r = 180, g = 120, b = 90, a = 0),
            hasAlpha = true,
            pngBytes = ByteArray(0),
        )
        assertEquals(32, downsampledEntry.textureData.width)
        assertEquals(32, downsampledEntry.textureData.height)
        assertTrue(downsampledEntry.textureData.isFullyTransparent)
    }

    @Test
    fun `updatePixels hot-reload recomputes isFullyTransparent across transitions`() {
        val registry = LocalTextureRegistry()
        val (initial, _) = registry.register(
            displayName = "Live BoM Slot",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16, a = 255),
            hasAlpha = false,
            pngBytes = ByteArray(0),
        )
        assertFalse(initial.textureData.isFullyTransparent)

        // Transition to alpha-cleared BoM preview.
        val clearResult = registry.updatePixels(
            localTextureId = initial.id,
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16, a = 0),
            hasAlpha = true,
        )
        assertNotNull(clearResult)
        assertTrue(clearResult!!.first.textureData.isFullyTransparent)
        assertTrue(registry.resolveTextureData(initial.id)!!.isFullyTransparent)

        // Transition to semi-transparent makeup/eyelash layer.
        val partialRgba = solidRgba(16, 16, a = 0)
        partialRgba[3] = 64.toByte()
        val partialResult = registry.updatePixels(
            localTextureId = initial.id,
            width = 16,
            height = 16,
            rgbaBottomUp = partialRgba,
            hasAlpha = true,
        )
        assertNotNull(partialResult)
        assertFalse(partialResult!!.first.textureData.isFullyTransparent)
        assertFalse(registry.resolveTextureData(initial.id)!!.isFullyTransparent)

        // Transition with hasAlpha = false even if alpha bytes are zero.
        val opaqueFlaggedResult = registry.updatePixels(
            localTextureId = initial.id,
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16, a = 0),
            hasAlpha = false,
        )
        assertNotNull(opaqueFlaggedResult)
        assertFalse(opaqueFlaggedResult!!.first.textureData.isFullyTransparent)
    }
}
