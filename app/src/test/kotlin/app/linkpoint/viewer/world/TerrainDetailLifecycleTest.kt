package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.ObjectMediaPlayback.MediaFrame
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.viewer.world.gles.handleGlesTerrainDetailTextureDestroy
import app.linkpoint.viewer.world.gles.reconcileGlesTerrainDetailSlots
import app.linkpoint.viewer.world.gles.resolveGlesTerrainDetailTextureIds
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import app.linkpoint.viewer.world.shared.SharedTextureEntry
import app.linkpoint.viewer.world.shared.TextureCacheBackend
import app.linkpoint.viewer.world.shared.TextureColorSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests for UUID-tracked terrain detail texture lifecycle across both Filament ([TerrainRenderer])
 * and OpenGL ES ([app.linkpoint.viewer.world.gles.GlesEnvironmentPasses]):
 * - region teleport UUID changes (immediate fallback while pending, then bind when ready),
 * - `NULL_ID` fallback reset,
 * - preview-mip promotion (both via polling and via `onBeforeDestroyTexture` replacement),
 * - VRAM LRU eviction (`onBeforeDestroyTexture` with `null` replacement) and subsequent re-fetch,
 * - GLES pre-destroy hook ordering and wiring regression guards.
 */
class TerrainDetailLifecycleTest {

    private class FakeTex(val label: String)

    private val uuidA = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val uuidB = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val uuidC = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val uuidD = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val uuidE = UUID.fromString("55555555-5555-5555-5555-555555555555")

    private fun glesFile(name: String): String {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/world/gles/$name"),
            File("app/src/main/kotlin/app/linkpoint/viewer/world/gles/$name"),
        )
        val f = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("$name not found; tried: ${candidates.joinToString()}")
        return f.readText()
    }

    @Test
    fun filamentDetailSlotsResetOnRegionTeleportAndNullId() {
        val white = FakeTex("white")
        val texA = FakeTex("A")
        val texE = FakeTex("E")
        val applied = BooleanArray(4)
        val boundTex = arrayOfNulls<FakeTex>(4)
        val ids = arrayOfNulls<UUID>(4)
        val isPreview = BooleanArray(4)
        val samplerBindings = Array<FakeTex>(4) { white }
        val unboundIds = mutableListOf<UUID>()
        var detailUseUpdates = 0

        val cache = mutableMapOf<UUID, Pair<FakeTex, Boolean>>(
            uuidA to (texA to false),
        )

        fun tick(slotIds: List<UUID>) {
            reconcileTerrainDetailSlots(
                detailTextureIds = slotIds,
                detailApplied = applied,
                detailTex = boundTex,
                detailIds = ids,
                detailIsPreview = isPreview,
                fallbackTexture = white,
                resolveTexture = { cache[it] },
                bindSlot = { slot, texture -> samplerBindings[slot] = texture },
                updateDetailUse = { detailUseUpdates++ },
                onUnbindTexture = { unboundIds.add(it) },
            )
        }

        // Initial region binds slot 0.
        tick(listOf(uuidA, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID))
        assertTrue(applied[0])
        assertSame(texA, boundTex[0])
        assertSame(texA, samplerBindings[0])
        assertEquals(uuidA, ids[0])
        assertFalse(isPreview[0])
        assertEquals(1, detailUseUpdates)
        assertTrue(unboundIds.isEmpty())

        // Region teleport: slot 0 changes to uuidE which is still downloading (not in cache yet).
        tick(listOf(uuidE, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID))
        assertFalse("Old region texture must be cleared while new UUID downloads", applied[0])
        assertNull(boundTex[0])
        assertSame("Sampler must reset to fallback white texture", white, samplerBindings[0])
        assertEquals(uuidE, ids[0])
        assertEquals(2, detailUseUpdates)
        assertEquals(listOf(uuidA), unboundIds)

        // New region texture finishes uploading.
        cache[uuidE] = texE to false
        tick(listOf(uuidE, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID))
        assertTrue(applied[0])
        assertSame(texE, boundTex[0])
        assertSame(texE, samplerBindings[0])
        assertEquals(uuidE, ids[0])
        assertEquals(3, detailUseUpdates)
        assertEquals(listOf(uuidA), unboundIds)

        // Slot becomes NULL_ID -> resets to fallback.
        tick(listOf(FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID))
        assertFalse(applied[0])
        assertNull(boundTex[0])
        assertSame(white, samplerBindings[0])
        assertNull(ids[0])
        assertFalse(isPreview[0])
        assertEquals(4, detailUseUpdates)
        assertEquals(listOf(uuidA, uuidE), unboundIds)
    }

    @Test
    fun filamentDetailSlotsPromotePreviewMipsAndHandleEviction() {
        val white = FakeTex("white")
        val previewA = FakeTex("A_preview")
        val fullA = FakeTex("A_full")
        val previewB = FakeTex("B_preview")
        val fullB = FakeTex("B_full")
        val applied = BooleanArray(4)
        val boundTex = arrayOfNulls<FakeTex>(4)
        val ids = arrayOfNulls<UUID>(4)
        val isPreview = BooleanArray(4)
        val samplerBindings = Array<FakeTex>(4) { white }
        val lookups = mutableListOf<UUID>()

        val cache = mutableMapOf<UUID, Pair<FakeTex, Boolean>>(
            uuidA to (previewA to true),
            uuidB to (previewB to true),
        )

        fun tick(slotIds: List<UUID>) {
            reconcileTerrainDetailSlots(
                detailTextureIds = slotIds,
                detailApplied = applied,
                detailTex = boundTex,
                detailIds = ids,
                detailIsPreview = isPreview,
                fallbackTexture = white,
                resolveTexture = { id ->
                    lookups.add(id)
                    cache[id]
                },
                bindSlot = { slot, texture -> samplerBindings[slot] = texture },
                updateDetailUse = {},
            )
        }

        // Bind preview mips on slots 0, 1, and 2 (slots 1 and 2 share uuidB).
        val slots = listOf(uuidA, uuidB, uuidB, FaceAppearance.NULL_ID)
        tick(slots)
        assertTrue(applied[0] && isPreview[0])
        assertTrue(applied[1] && isPreview[1])
        assertTrue(applied[2] && isPreview[2])
        assertSame(previewA, samplerBindings[0])
        assertSame(previewB, samplerBindings[1])
        assertSame(previewB, samplerBindings[2])

        // Promote slot 0 via polling when cache upgrades uuidA to full-res.
        cache[uuidA] = fullA to false
        tick(slots)
        assertSame(fullA, boundTex[0])
        assertSame(fullA, samplerBindings[0])
        assertFalse("Promoted slot must clear preview flag", isPreview[0])

        // Promote slots 1 & 2 via onBeforeDestroyTexture replacement callback.
        handleTerrainDetailTextureDestroy(
            oldTexture = previewB,
            replacement = fullB,
            detailApplied = applied,
            detailTex = boundTex,
            detailIds = ids,
            detailIsPreview = isPreview,
            fallbackTexture = white,
            bindSlot = { slot, texture -> samplerBindings[slot] = texture },
            updateDetailUse = {},
        )
        assertSame(fullB, boundTex[1])
        assertSame(fullB, boundTex[2])
        assertSame(fullB, samplerBindings[1])
        assertSame(fullB, samplerBindings[2])
        assertTrue(applied[1] && applied[2])
        assertFalse(isPreview[1] || isPreview[2])
        assertEquals(uuidB, ids[1])
        assertEquals(uuidB, ids[2])

        // All three slots are now full-res; next tick must not query cache at all.
        lookups.clear()
        tick(slots)
        assertTrue("Full-res bound slots should skip cache lookup", lookups.isEmpty())

        // Evict fullA (replacement == null) -> slot 0 clears to white and null UUID.
        cache.remove(uuidA)
        handleTerrainDetailTextureDestroy(
            oldTexture = fullA,
            replacement = null,
            detailApplied = applied,
            detailTex = boundTex,
            detailIds = ids,
            detailIsPreview = isPreview,
            fallbackTexture = white,
            bindSlot = { slot, texture -> samplerBindings[slot] = texture },
            updateDetailUse = {},
        )
        assertFalse(applied[0])
        assertNull(boundTex[0])
        assertNull(ids[0])
        assertFalse(isPreview[0])
        assertSame(white, samplerBindings[0])

        // Re-uploading uuidA rebinds slot 0 on the next tick.
        val reloadedA = FakeTex("A_reloaded")
        cache[uuidA] = reloadedA to false
        tick(slots)
        assertTrue(applied[0])
        assertSame(reloadedA, boundTex[0])
        assertSame(reloadedA, samplerBindings[0])
        assertEquals(uuidA, ids[0])
    }

    @Test
    fun glesDetailSlotsHandleTeleportNullIdPreviewPromotionAndEviction() {
        val glIds = IntArray(4)
        val applied = BooleanArray(4)
        val ids = arrayOfNulls<UUID>(4)
        val isPreview = BooleanArray(4)
        val lookups = mutableListOf<UUID>()

        val cache = mutableMapOf<UUID, Pair<Int, Boolean>>(
            uuidA to (101 to true),
            uuidB to (201 to true),
            uuidC to (301 to false),
        )

        fun tick(slotIds: List<UUID>) {
            reconcileGlesTerrainDetailSlots(
                detailTextureIds = slotIds,
                detailGlIds = glIds,
                detailApplied = applied,
                detailIds = ids,
                detailIsPreview = isPreview,
                resolveTexture = { id ->
                    lookups.add(id)
                    cache[id]
                },
            )
        }

        val initialSlots = listOf(uuidA, uuidB, uuidC, FaceAppearance.NULL_ID)
        tick(initialSlots)
        assertArrayEquals(intArrayOf(101, 201, 301, 0), glIds)
        assertArrayEquals(booleanArrayOf(true, true, true, false), applied)
        assertArrayEquals(booleanArrayOf(true, true, false, false), isPreview)

        // Promote uuidA via polling.
        cache[uuidA] = 102 to false
        tick(initialSlots)
        assertEquals(102, glIds[0])
        assertTrue(applied[0])
        assertFalse(isPreview[0])

        // Promote uuidB via onBeforeDestroyTexture replacement.
        handleGlesTerrainDetailTextureDestroy(
            oldGlId = 201,
            replacementGlId = 202,
            detailGlIds = glIds,
            detailApplied = applied,
            detailIds = ids,
            detailIsPreview = isPreview,
        )
        assertEquals(202, glIds[1])
        assertTrue(applied[1])
        assertFalse(isPreview[1])
        assertEquals(uuidB, ids[1])

        // All active slots are full-res -> no redundant lookups.
        lookups.clear()
        tick(initialSlots)
        assertTrue("Full-res GLES slots should skip cache lookup", lookups.isEmpty())

        // Evict uuidC (glId 301) -> resets slot 2 to 0 / false / null.
        cache.remove(uuidC)
        handleGlesTerrainDetailTextureDestroy(
            oldGlId = 301,
            replacementGlId = null,
            detailGlIds = glIds,
            detailApplied = applied,
            detailIds = ids,
            detailIsPreview = isPreview,
        )
        assertEquals(0, glIds[2])
        assertFalse(applied[2])
        assertNull(ids[2])
        assertFalse(isPreview[2])

        // Region teleport: slot 0 changes to pending uuidD, slot 1 becomes NULL_ID.
        val teleportSlots = listOf(uuidD, FaceAppearance.NULL_ID, uuidC, FaceAppearance.NULL_ID)
        tick(teleportSlots)
        assertEquals("Pending teleport texture must clear stale GL ID", 0, glIds[0])
        assertFalse(applied[0])
        assertEquals(uuidD, ids[0])
        assertEquals("NULL_ID must clear GL ID", 0, glIds[1])
        assertFalse(applied[1])
        assertNull(ids[1])

        // Once uuidD finishes uploading, it binds cleanly.
        cache[uuidD] = 401 to false
        tick(teleportSlots)
        assertEquals(401, glIds[0])
        assertTrue(applied[0])
        assertFalse(isPreview[0])
    }

    @Test
    fun glesTextureCacheNotifiesBeforeEveryRuntimeDeleteAndWorldRendererWiresHook() {
        val cacheSrc = glesFile("GlesTextureCache.kt")
        assertTrue("GlesTextureCache declares onBeforeDestroyTexture", cacheSrc.contains("var onBeforeDestroyTexture:"))
        val hookMatches = Regex("""onBeforeDestroyTexture\?\.invoke\(""").findAll(cacheSrc).map { it.range.first }.toList()
        val deleteMatches = Regex("""deleteGlTexture\(""").findAll(cacheSrc).map { it.range.first }.toList()
        assertTrue("Expected at least 4 pre-destroy notifications in GlesTextureCache, found ${hookMatches.size}", hookMatches.size >= 4)
        assertTrue("Expected at least 4 deleteGlTexture calls in GlesTextureCache, found ${deleteMatches.size}", deleteMatches.size >= 4)
        for (i in 0 until 4) {
            assertTrue(
                "Pre-destroy notification #$i must precede deleteGlTexture #$i",
                hookMatches[i] < deleteMatches[i],
            )
        }

        val rendererSrc = glesFile("GlesWorldRenderer.kt")
        assertTrue(
            "GlesWorldRenderer wires texCache.onBeforeDestroyTexture",
            rendererSrc.contains("texCache.onBeforeDestroyTexture ="),
        )
        assertTrue(
            "GlesWorldRenderer forwards pre-destroy hook to env.onBeforeDestroyTexture",
            rendererSrc.contains("env.onBeforeDestroyTexture(oldGlId, replacementGlId)"),
        )
    }

    @Test
    fun filamentFallbackColorsPreLinearizeWithDynamicShSrgbToLinear() {
        for (layer in TerrainComposition.FALLBACK_COLORS.indices) {
            val srgb = TerrainComposition.FALLBACK_COLORS[layer]
            val linear = linearizeTerrainFallbackColor(srgb)
            assertEquals("Layer $layer fallback must have 3 channels", 3, linear.size)
            for (channel in 0..2) {
                val expected = DynamicSH.srgbToLinear(srgb[channel].toDouble()).toFloat()
                assertEquals(
                    "Layer $layer channel $channel must match DynamicSH.srgbToLinear",
                    expected,
                    linear[channel],
                    1e-6f,
                )
            }
        }
        val boundary = linearizeTerrainFallbackColor(floatArrayOf(0f, 0.04045f, 1f))
        assertEquals(0f, boundary[0], 1e-6f)
        assertEquals(DynamicSH.srgbToLinear(0.04045).toFloat(), boundary[1], 1e-6f)
        assertEquals(1f, boundary[2], 1e-6f)
    }

    @Test
    fun filamentDetailTexturesUseSrgbAndShareSingleCoordinatorUploadWithLitPrims() {
        assertEquals(TextureColorSpace.SRGB, TERRAIN_DETAIL_COLOR_SPACE)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val pool = SharedRenderResourcePool()
        try {
            val dummyHttp = object : Http {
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
            val uploads = mutableListOf<Pair<UUID, TextureColorSpace>>()
            val backend = object : TextureCacheBackend<FakeTex> {
                override fun isPreviewMip(texture: FakeTex): Boolean = false
                override fun targetMaxDimension(texture: FakeTex): Int = 16
                override fun supportsFormat(format: TexturePixelFormat): Boolean = format == TexturePixelFormat.RGBA8
                override fun estimateBytes(data: TextureData): Long = TextureEviction.gpuBytes(data)
                override fun upload(id: UUID, data: TextureData, entry: SharedTextureEntry?): FakeTex = upload(id, data, entry, TextureColorSpace.LINEAR, allowCompactRgb565 = true)

                override fun upload(
                    id: UUID,
                    data: TextureData,
                    entry: SharedTextureEntry?,
                    colorSpace: TextureColorSpace,
                    allowCompactRgb565: Boolean,
                ): FakeTex {
                    uploads += id to colorSpace
                    return FakeTex("${id}_${colorSpace}_${uploads.size}")
                }

                override fun createMediaTexture(width: Int, height: Int, backgroundColorArgb: Int): FakeTex = FakeTex("media")

                override fun uploadMediaSubRect(texture: FakeTex, frame: MediaFrame) = Unit
                override fun destroyPromotedPreview(id: UUID, oldTexture: FakeTex, replacement: FakeTex) = Unit
                override fun destroyReplacedMedia(id: UUID, oldTexture: FakeTex, replacement: FakeTex) = Unit
                override fun destroyPrunedMedia(id: UUID, oldTexture: FakeTex) = Unit
                override fun destroyEvictedTexture(id: UUID, oldTexture: FakeTex) = Unit
                override fun destroyOnTeardown(texture: FakeTex) = Unit
            }

            val fetcher = TextureFetcher(dummyHttp, scope, { null })
            val coordinator = SharedTextureCacheCoordinator(
                fetcher = fetcher,
                sharedPool = pool,
                backend = backend,
                maxUploadsPerFrame = 8,
                maxUploadTimeBudgetNs = 0L,
            )

            val sharedData = TextureData(
                width = 16,
                height = 16,
                hasAlpha = false,
                levels = listOf(ByteArray(16 * 16 * 4) { 0x80.toByte() }),
                isFullyTransparent = false,
                isPreviewMip = false,
            )
            pool.putTexture(uuidA, sharedData)

            val white = FakeTex("white")
            val applied = BooleanArray(4)
            val boundTex = arrayOfNulls<FakeTex>(4)
            val ids = arrayOfNulls<UUID>(4)
            val isPreview = BooleanArray(4)
            val samplerBindings = Array(4) { white }

            coordinator.beginFrameBudget()
            reconcileTerrainDetailSlots(
                detailTextureIds = listOf(uuidA, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
                detailApplied = applied,
                detailTex = boundTex,
                detailIds = ids,
                detailIsPreview = isPreview,
                fallbackTexture = white,
                resolveTexture = { id ->
                    coordinator.get(id, colorSpace = TERRAIN_DETAIL_COLOR_SPACE)?.let { it to false }
                },
                bindSlot = { slot, texture -> samplerBindings[slot] = texture },
                updateDetailUse = {},
            )

            val litPrimHandle = coordinator.get(uuidA, colorSpace = TextureColorSpace.SRGB)
            assertNotNull("Lit prim lookup must resolve shared SRGB handle", litPrimHandle)
            assertSame("Terrain detail and lit prim must share the exact same SRGB GPU texture", boundTex[0], litPrimHandle)
            assertEquals("Shared texture must upload only once in SRGB color space", listOf(uuidA to TextureColorSpace.SRGB), uploads)
            coordinator.destroy()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun filamentPbrLayersReconcileMaterialsTrackActiveTexturesAndHandleEviction() {
        assertEquals(TextureColorSpace.LINEAR, TERRAIN_PBR_DATA_COLOR_SPACE)

        val white = FakeTex("white")
        val pbrBase0 = FakeTex("pbr_base_0")
        val pbrBase0Full = FakeTex("pbr_base_0_full")
        val legacy1 = FakeTex("legacy_1")
        val legacy3 = FakeTex("legacy_3")

        val mat0Id = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
        val mat1Id = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002")
        val mat2Id = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000003")
        val mat0UpdatedId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000004")

        val baseTex0Id = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000001")
        val normalTex0Id = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002")
        val mrTex0Id = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000003")
        val normalSlice0 = ByteArray(16) { 0x7F }
        val mrSlice0 = ByteArray(16) { 0x40 }

        val mat0 = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.7f, 0.6f, 1f),
            metallicFactor = 0.25f,
            roughnessFactor = 0.55f,
            normalScale = 1.3f,
            occlusionStrength = 0.8f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseTex0Id,
                TextureSlot.NORMAL to normalTex0Id,
                TextureSlot.METALLIC_ROUGHNESS to mrTex0Id,
            ),
            transforms = mapOf(
                TextureSlot.BASE_COLOR to TextureTransform(0.1f, 0.2f, 2f, 2f, 0.5f),
                TextureSlot.NORMAL to TextureTransform(0f, 0f, 3f, 3f, 0f),
            ),
        )
        // Solid-color PBR material without a BASE_COLOR texture.
        val mat2 = GltfMaterial(
            baseColor = floatArrayOf(0.2f, 0.4f, 0.6f, 1f),
            metallicFactor = 0.9f,
            roughnessFactor = 0.15f,
        )

        val materials = mutableMapOf<UUID, GltfMaterial>(
            mat0Id to mat0,
            mat2Id to mat2,
        )
        val requestedMaterials = mutableListOf<UUID>()
        val gpuBaseCache = mutableMapOf<UUID, Pair<FakeTex, Boolean>>(
            baseTex0Id to (pbrBase0 to true),
            uuidB to (legacy1 to false),
            uuidD to (legacy3 to false),
        )
        val normalSlices = mutableMapOf<UUID, ByteArray>(normalTex0Id to normalSlice0)
        val mrSlices = mutableMapOf<UUID, ByteArray>(mrTex0Id to mrSlice0)

        val state = TerrainPbrLayerState(arrayOfNulls<FakeTex>(4))
        val boundDetails = Array(4) { white }
        val uploadedNormals = mutableListOf<Int>()
        val uploadedMrs = mutableListOf<Int>()
        val lastRoughness = FloatArray(4) { TERRAIN_LEGACY_ROUGHNESS }
        val lastMetallic = FloatArray(4) { TERRAIN_LEGACY_METALLIC }
        val lastNormalScale = FloatArray(4) { 1f }
        val lastOcclusion = FloatArray(4) { 0f }
        val lastFallbacks = Array(4) { FloatArray(3) }
        val lastBaseFactors = Array(4) { floatArrayOf(1f, 1f, 1f) }
        val lastBaseXforms = Array(4) { TextureTransform() }
        val unboundIds = mutableListOf<UUID>()

        fun tick(info: TerrainInfo) {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                fallbackTexture = white,
                requestMaterial = { requestedMaterials += it },
                peekMaterial = { materials[it] },
                resolveBaseColorTexture = { gpuBaseCache[it] },
                resolveNormalSlice = { normalSlices[it] },
                resolveMrSlice = { mrSlices[it] },
                bindDetailSlot = { slot, tex -> boundDetails[slot] = tex },
                uploadNormalSlice = { slot, _ -> uploadedNormals += slot },
                uploadMrSlice = { slot, _ -> uploadedMrs += slot },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateFallbackColor = { slot, r, g, b -> lastFallbacks[slot] = floatArrayOf(r, g, b) },
                updateBaseColorFactor = { slot, r, g, b -> lastBaseFactors[slot] = floatArrayOf(r, g, b) },
                updateRoughnessFactors = { it.copyInto(lastRoughness) },
                updateMetallicFactors = { it.copyInto(lastMetallic) },
                updateNormalScales = { it.copyInto(lastNormalScale) },
                updateOcclusionStrengths = { it.copyInto(lastOcclusion) },
                updateBaseTransform = { slot, xf -> lastBaseXforms[slot] = xf },
                updateBaseRotations = {},
                updateNormalTransform = { _, _ -> },
                updateNormalRotations = {},
                updateMrTransform = { _, _ -> },
                updateMrRotations = {},
                onUnbindTexture = { unboundIds += it },
            )
        }

        val info = TerrainInfo(
            detailTextureIds = listOf(uuidA, uuidB, uuidC, uuidD),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(mat0Id, mat1Id, mat2Id, null),
            materialTransforms = listOf(
                TextureTransform(0f, 0f, 2f, 2f, 0f),
                TextureTransform(),
                TextureTransform(),
                TextureTransform(),
            ),
        )

        tick(info)

        // Material requests issued for all non-null PBR material slots.
        assertEquals(listOf(mat0Id, mat1Id, mat2Id), requestedMaterials)

        // Layer 0: full PBR active.
        assertSame(pbrBase0, boundDetails[0])
        assertTrue(state.normalApplied[0])
        assertTrue(state.mrApplied[0])
        assertEquals(listOf(0), uploadedNormals)
        assertEquals(listOf(0), uploadedMrs)
        assertEquals(0.55f, lastRoughness[0], 1e-6f)
        assertEquals(0.25f, lastMetallic[0], 1e-6f)
        assertEquals(1.3f, lastNormalScale[0], 1e-6f)
        assertEquals(0.8f, lastOcclusion[0], 1e-6f)
        assertArrayEquals(floatArrayOf(0.8f, 0.7f, 0.6f), lastBaseFactors[0], 1e-6f)
        assertEquals(4f, lastBaseXforms[0].scaleU, 1e-6f)

        // Layer 1: mat1Id still pending -> falls back to legacy detail texture uuidB and matte defaults.
        assertSame(legacy1, boundDetails[1])
        assertFalse(state.normalApplied[1])
        assertFalse(state.mrApplied[1])
        assertEquals(TERRAIN_LEGACY_ROUGHNESS, lastRoughness[1], 1e-6f)
        assertEquals(TERRAIN_LEGACY_METALLIC, lastMetallic[1], 1e-6f)

        // Layer 2: solid PBR material (no baseColorTexture) -> fallback color holds linear baseColor.
        assertFalse(state.detailApplied[2])
        assertArrayEquals(floatArrayOf(0.2f, 0.4f, 0.6f), lastFallbacks[2], 1e-6f)
        assertEquals(0.15f, lastRoughness[2], 1e-6f)
        assertEquals(0.9f, lastMetallic[2], 1e-6f)

        // Layer 3: legacy layer -> preserves legacy detail texture and matte defaults.
        assertSame(legacy3, boundDetails[3])
        assertEquals(TERRAIN_LEGACY_ROUGHNESS, lastRoughness[3], 1e-6f)
        assertEquals(TERRAIN_LEGACY_METALLIC, lastMetallic[3], 1e-6f)

        // Active texture collector includes ALL bound PBR channels (baseColor, normal, MR) + legacy slots.
        val active = LinkedHashSet<UUID>()
        state.collectActiveTextures(active)
        assertEquals(setOf(baseTex0Id, normalTex0Id, mrTex0Id, uuidB, uuidD), active)

        // Texture destruction promotes preview pbrBase0 -> pbrBase0Full cleanly.
        handleTerrainDetailTextureDestroy(
            oldTexture = pbrBase0,
            replacement = pbrBase0Full,
            detailApplied = state.detailApplied,
            detailTex = state.detailTex,
            detailIds = state.detailIds,
            detailIsPreview = state.detailIsPreview,
            fallbackTexture = white,
            bindSlot = { slot, tex -> boundDetails[slot] = tex },
            updateDetailUse = {},
        )
        assertSame(pbrBase0Full, boundDetails[0])
        assertSame(pbrBase0Full, state.detailTex[0])
        assertFalse(state.detailIsPreview[0])

        // Estate manager updates layer 0 to a new pending material -> touches old normal/MR/base textures cleanly.
        val updatedInfo = TerrainInfo(
            detailTextureIds = info.detailTextureIds,
            startHeights = info.startHeights,
            heightRanges = info.heightRanges,
            materialIds = listOf(mat0UpdatedId, mat1Id, mat2Id, null),
        )
        tick(updatedInfo)
        assertTrue(mat0UpdatedId in requestedMaterials)
        assertFalse(state.normalApplied[0])
        assertFalse(state.mrApplied[0])
        assertTrue(normalTex0Id in unboundIds)
        assertTrue(mrTex0Id in unboundIds)
        assertTrue(baseTex0Id in unboundIds)
    }

    @Test
    fun glesTerrainDetailResolutionPrefersPbrBaseColorAndFallsBackToLegacy() {
        val mat0Id = UUID.fromString("cccccccc-0000-0000-0000-000000000001")
        val mat1Id = UUID.fromString("cccccccc-0000-0000-0000-000000000002")
        val pbrBase0 = UUID.fromString("dddddddd-0000-0000-0000-000000000001")
        val info = TerrainInfo(
            detailTextureIds = listOf(uuidA, uuidB, uuidC, uuidD),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(mat0Id, mat1Id, null, null),
        )
        val resolved = MutableList(4) { FaceAppearance.NULL_ID }
        resolveGlesTerrainDetailTextureIds(
            info = info,
            out = resolved,
            resolveMaterialBaseColor = { id -> if (id == mat0Id) pbrBase0 else null },
        )
        assertEquals(listOf(pbrBase0, uuidB, uuidC, uuidD), resolved)
    }

    private fun solidTextureData(r: Int, g: Int, b: Int, a: Int, dim: Int = 2): TextureData {
        val pixels = ByteArray(dim * dim * 4)
        for (i in 0 until dim * dim) {
            pixels[i * 4] = r.toByte()
            pixels[i * 4 + 1] = g.toByte()
            pixels[i * 4 + 2] = b.toByte()
            pixels[i * 4 + 3] = a.toByte()
        }
        return TextureData(
            width = dim,
            height = dim,
            hasAlpha = a != 255,
            levels = listOf(pixels),
            isFullyTransparent = false,
            isPreviewMip = false,
        )
    }

    private fun fetchAndAwaitSlice(
        cache: TerrainPbrSliceCache,
        id: UUID,
        loader: suspend () -> TextureData?,
    ): ByteArray? {
        cache.requestOrGet(id, loader)?.let { return it }
        runBlocking { withTimeout(5_000L) { cache.awaitIdle() } }
        return cache.requestOrGet(id, loader)
    }

    @Test
    fun terrainPbrSliceCacheResetClearsReadyAndFailedAndAllowsSubsequentFetches() {
        val cache = TerrainPbrSliceCache(dim = 2, maxEntries = 4)
        try {
            val uuidACalls = AtomicInteger(0)
            val uuidBCalls = AtomicInteger(0)

            // 1. Populate ready cache with uuidA.
            val initialSlice = fetchAndAwaitSlice(cache, uuidA) {
                val _ = uuidACalls.incrementAndGet()
                solidTextureData(10, 20, 30, 255)
            }
            assertNotNull("Initial fetch for uuidA must populate ready cache", initialSlice)
            assertEquals(10.toByte(), initialSlice!![0])
            assertEquals(1, uuidACalls.get())

            // 2. Populate failure tombstone for uuidB.
            assertNull(
                cache.requestOrGet(uuidB) {
                    val _ = uuidBCalls.incrementAndGet()
                    null
                },
            )
            runBlocking { withTimeout(5_000L) { cache.awaitIdle() } }
            assertNull(
                cache.requestOrGet(uuidB) {
                    val _ = uuidBCalls.incrementAndGet()
                    solidTextureData(1, 2, 3, 255)
                },
            )
            assertEquals("Failed tombstone must suppress retries before reset()", 1, uuidBCalls.get())

            // 3. Reset clears both ready entries and failure tombstones while keeping the CoroutineScope alive.
            cache.reset()
            assertNull("Cached uuidA slice must be evicted by reset()", cache.requestOrGet(uuidA, fetcher = null))

            val refreshedA = fetchAndAwaitSlice(cache, uuidA) {
                val _ = uuidACalls.incrementAndGet()
                solidTextureData(200, 210, 220, 255)
            }
            assertNotNull("Post-reset fetch for uuidA must succeed on the live scope", refreshedA)
            assertEquals(200.toByte(), refreshedA!![0])
            assertEquals(2, uuidACalls.get())

            val recoveredB = fetchAndAwaitSlice(cache, uuidB) {
                val _ = uuidBCalls.incrementAndGet()
                solidTextureData(55, 66, 77, 255)
            }
            assertNotNull("Post-reset fetch for previously failed uuidB must succeed", recoveredB)
            assertEquals(55.toByte(), recoveredB!![0])
            assertEquals(2, uuidBCalls.get())
        } finally {
            cache.clear()
        }
    }

    @Test
    fun terrainPbrSliceCacheResetIgnoresStaleInFlightDecodesAndErrors() {
        val cache = TerrainPbrSliceCache(dim = 2, maxEntries = 4)
        try {
            val staleSuccessStarted = CountDownLatch(1)
            val releaseStaleSuccess = CountDownLatch(1)
            val staleErrorStarted = CountDownLatch(1)
            val releaseStaleError = CountDownLatch(1)

            // Launch two in-flight decodes that complete in NonCancellable blocks after reset().
            assertNull(
                cache.requestOrGet(uuidA) {
                    withContext(NonCancellable) {
                        staleSuccessStarted.countDown()
                        val _ = releaseStaleSuccess.await(5, TimeUnit.SECONDS)
                        solidTextureData(99, 98, 97, 255)
                    }
                },
            )
            assertNull(
                cache.requestOrGet(uuidB) {
                    withContext(NonCancellable) {
                        staleErrorStarted.countDown()
                        val _ = releaseStaleError.await(5, TimeUnit.SECONDS)
                        throw IllegalStateException("stale decode error")
                    }
                },
            )

            assertTrue("Stale success loader must start", staleSuccessStarted.await(5, TimeUnit.SECONDS))
            assertTrue("Stale error loader must start", staleErrorStarted.await(5, TimeUnit.SECONDS))

            // Reset advances the generation before the stale decodes complete.
            cache.reset()

            releaseStaleSuccess.countDown()
            releaseStaleError.countDown()
            runBlocking { withTimeout(5_000L) { cache.awaitIdle() } }

            // Stale success must NOT have populated ready.
            assertNull("Stale in-flight decode must not write to ready after reset()", cache.requestOrGet(uuidA, fetcher = null))

            // Both uuidA and uuidB must be fetchable cleanly after reset (no stale slice or tombstone).
            val freshA = fetchAndAwaitSlice(cache, uuidA) { solidTextureData(11, 22, 33, 255) }
            assertNotNull("Fresh fetch for uuidA must succeed after stale decode finished", freshA)
            assertEquals(11.toByte(), freshA!![0])

            val freshB = fetchAndAwaitSlice(cache, uuidB) { solidTextureData(44, 55, 66, 255) }
            assertNotNull("Fresh fetch for uuidB must succeed without stale error tombstone", freshB)
            assertEquals(44.toByte(), freshB!![0])
        } finally {
            cache.clear()
        }
    }

    @Test
    fun terrainPbrLayerStateClearAllForcesMaterialAndSliceReResolutionOnNextTick() {
        val white = FakeTex("white")
        val baseTex = FakeTex("base_0")
        val matId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000001")
        val baseTexId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000002")
        val normalTexId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000003")
        val mrTexId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000004")

        val mat = GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallicFactor = 0.5f,
            roughnessFactor = 0.4f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseTexId,
                TextureSlot.NORMAL to normalTexId,
                TextureSlot.METALLIC_ROUGHNESS to mrTexId,
            ),
        )
        val info = TerrainInfo(
            detailTextureIds = listOf(uuidA, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(matId, null, null, null),
        )

        val state = TerrainPbrLayerState(arrayOfNulls<FakeTex>(4))
        val requestedMaterials = mutableListOf<UUID>()
        val unboundIds = mutableListOf<UUID>()
        var normalUploads = 0
        var mrUploads = 0
        var detailBinds = 0

        fun tick() {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                fallbackTexture = white,
                requestMaterial = { requestedMaterials += it },
                peekMaterial = { if (it == matId) mat else null },
                resolveBaseColorTexture = { if (it == baseTexId) baseTex to false else null },
                resolveNormalSlice = { if (it == normalTexId) ByteArray(16) { 0x7F } else null },
                resolveMrSlice = { if (it == mrTexId) ByteArray(16) { 0x40 } else null },
                bindDetailSlot = { _, _ -> detailBinds++ },
                uploadNormalSlice = { _, _ -> normalUploads++ },
                uploadMrSlice = { _, _ -> mrUploads++ },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseRotations = {},
                updateNormalTransform = { _, _ -> },
                updateNormalRotations = {},
                updateMrTransform = { _, _ -> },
                updateMrRotations = {},
                onUnbindTexture = { unboundIds += it },
            )
        }

        tick()
        assertEquals(listOf(matId), requestedMaterials)
        assertEquals(1, detailBinds)
        assertEquals(1, normalUploads)
        assertEquals(1, mrUploads)
        assertTrue(state.detailApplied[0] && state.normalApplied[0] && state.mrApplied[0])

        // Simulate TerrainRenderer.resetPbrCaches() clearing pbrState.
        state.clearAll { unboundIds += it }
        assertFalse(state.detailApplied[0])
        assertFalse(state.normalApplied[0])
        assertFalse(state.mrApplied[0])
        assertNull(state.activeMaterialIds[0])
        assertNull(state.resolvedMaterials[0])
        assertTrue(baseTexId in unboundIds)
        assertTrue(normalTexId in unboundIds)
        assertTrue(mrTexId in unboundIds)

        // Next tick must re-request the material and re-upload detail, normal, and MR layers.
        tick()
        assertEquals(listOf(matId, matId), requestedMaterials)
        assertEquals(2, detailBinds)
        assertEquals(2, normalUploads)
        assertEquals(2, mrUploads)
        assertTrue(state.detailApplied[0] && state.normalApplied[0] && state.mrApplied[0])
    }
}
