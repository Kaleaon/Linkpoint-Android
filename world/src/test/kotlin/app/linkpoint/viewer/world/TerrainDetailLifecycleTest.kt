package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.viewer.world.gles.handleGlesTerrainDetailTextureDestroy
import app.linkpoint.viewer.world.gles.reconcileGlesTerrainDetailSlots
import app.linkpoint.viewer.world.gles.resolveGlesTerrainDetailTextureIds
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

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
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeTex(val label: String)

    private val uuidA = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val uuidB = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val uuidC = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val uuidD = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val uuidE = UUID.fromString("55555555-5555-5555-5555-555555555555")

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    @Test
    fun filamentDetailSlotsResetOnRegionTeleportAndNullId() {
        val sliceA = ByteArray(16) { 0x11 }
        val sliceE = ByteArray(16) { 0x55 }
        val state = TerrainPbrLayerState()
        val uploadedSlices = arrayOfNulls<ByteArray>(4)
        val unboundIds = mutableListOf<UUID>()
        var detailUseUpdates = 0

        val cache = mutableMapOf<UUID, ByteArray>(
            uuidA to sliceA,
        )

        fun tick(slotIds: List<UUID>) {
            val info = TerrainInfo(
                detailTextureIds = slotIds,
                startHeights = floatArrayOf(10f, 10f, 10f, 10f),
                heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            )
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = {},
                peekMaterial = { null },
                resolveDetailSlice = { cache[it] },
                resolveNormalSlice = { null },
                resolveMrSlice = { null },
                uploadDetailSlice = { slot, rgba -> uploadedSlices[slot] = rgba },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
                updateDetailUse = { detailUseUpdates++ },
                updateNormalUse = {},
                updateMrUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                onUnbindTexture = { unboundIds.add(it) },
            )
        }

        // Initial region uploads slice 0.
        tick(listOf(uuidA, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID))
        assertTrue(state.detailApplied[0])
        assertSame(sliceA, uploadedSlices[0])
        assertEquals(uuidA, state.detailIds[0])
        assertEquals(1, detailUseUpdates)
        assertTrue(unboundIds.isEmpty())

        // Region teleport: slot 0 changes to uuidE which is still downloading (not in cache yet).
        tick(listOf(uuidE, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID))
        assertFalse("Old region texture must be cleared while new UUID downloads", state.detailApplied[0])
        assertEquals(uuidE, state.detailIds[0])
        assertEquals(2, detailUseUpdates)
        assertEquals(listOf(uuidA), unboundIds)

        // New region texture finishes decoding and uploads into slice 0.
        cache[uuidE] = sliceE
        tick(listOf(uuidE, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID))
        assertTrue(state.detailApplied[0])
        assertSame(sliceE, uploadedSlices[0])
        assertEquals(uuidE, state.detailIds[0])
        assertEquals(3, detailUseUpdates)
        assertEquals(listOf(uuidA), unboundIds)

        // Slot becomes NULL_ID -> resets to fallback color.
        tick(listOf(FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID))
        assertFalse(state.detailApplied[0])
        assertNull(state.detailIds[0])
        assertEquals(4, detailUseUpdates)
        assertEquals(listOf(uuidA, uuidE), unboundIds)
    }

    @Test
    fun filamentDetailArraySlicesSkipRedundantLookupsAndReuploadAfterRelease() {
        val sliceA = ByteArray(16) { 0x11 }
        val sliceB = ByteArray(16) { 0x22 }
        val state = TerrainPbrLayerState()
        val uploadedSlots = mutableListOf<Int>()
        val lookups = mutableListOf<UUID>()

        val cache = mutableMapOf<UUID, ByteArray>(
            uuidA to sliceA,
            uuidB to sliceB,
        )

        fun tick(slotIds: List<UUID>) {
            val info = TerrainInfo(
                detailTextureIds = slotIds,
                startHeights = floatArrayOf(10f, 10f, 10f, 10f),
                heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            )
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = {},
                peekMaterial = { null },
                resolveDetailSlice = { id ->
                    lookups.add(id)
                    cache[id]
                },
                resolveNormalSlice = { null },
                resolveMrSlice = { null },
                uploadDetailSlice = { slot, _ -> uploadedSlots.add(slot) },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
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
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
            )
        }

        // Upload slices on slots 0, 1, and 2 (slots 1 and 2 share uuidB).
        val slots = listOf(uuidA, uuidB, uuidB, FaceAppearance.NULL_ID)
        tick(slots)
        assertTrue(state.detailApplied[0])
        assertTrue(state.detailApplied[1])
        assertTrue(state.detailApplied[2])
        assertFalse(state.detailApplied[3])
        assertEquals(listOf(0, 1, 2), uploadedSlots)

        // All three slots are now uploaded; next tick must not query slice cache at all.
        lookups.clear()
        uploadedSlots.clear()
        tick(slots)
        assertTrue("Uploaded detail slices should skip cache lookup", lookups.isEmpty())
        assertTrue(uploadedSlots.isEmpty())

        // Releasing the detail array clears detailApplied so the next tick re-uploads cleanly.
        releaseTerrainPbrArrays(
            state = state,
            normalArray = null,
            mrArray = null,
            rebindNormalDefault = {},
            rebindMrDefault = {},
            resetNormalUse = {},
            resetMrUse = {},
            retireTexture = {},
            detailArray = FakeTex("detail_array"),
            rebindDetailDefault = {},
            resetDetailUse = {},
        )
        assertFalse(state.detailApplied[0])
        assertFalse(state.detailApplied[1])
        assertFalse(state.detailApplied[2])

        tick(slots)
        assertEquals(listOf(0, 1, 2), uploadedSlots)
        assertTrue(state.detailApplied[0] && state.detailApplied[1] && state.detailApplied[2])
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
        val cacheSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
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

        val rendererSrc = loadPackage("world", "app.linkpoint.viewer.world.gles")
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
    fun filamentDetailTexturesUseSrgbColorSpace() {
        assertEquals(TextureColorSpace.SRGB, TERRAIN_DETAIL_COLOR_SPACE)
    }

    @Test
    fun filamentPbrLayersReconcileMaterialsTrackActiveTexturesAndHandleEviction() {
        assertEquals(TextureColorSpace.LINEAR, TERRAIN_PBR_DATA_COLOR_SPACE)

        val pbrBase0 = ByteArray(16) { 0x31 }
        val legacy1 = ByteArray(16) { 0x32 }
        val legacy3 = ByteArray(16) { 0x34 }

        val mat0Id = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
        val mat1Id = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002")
        val mat2Id = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000003")
        val mat0UpdatedId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000004")

        val baseTex0Id = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000001")
        val normalTex0Id = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002")
        val mrTex0Id = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000003")
        val emissiveTex0Id = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000004")
        val normalSlice0 = ByteArray(16) { 0x7F }
        val mrSlice0 = ByteArray(16) { 0x40 }
        val emissiveSlice0 = ByteArray(16) { 0x60 }

        val mat0 = GltfMaterial(
            baseColor = floatArrayOf(0.8f, 0.7f, 0.6f, 1f),
            metallicFactor = 0.25f,
            roughnessFactor = 0.55f,
            normalScale = 1.3f,
            occlusionStrength = 0.8f,
            emissive = floatArrayOf(0.5f, 0.25f, 0.1f),
            emissiveStrength = 2.0f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseTex0Id,
                TextureSlot.NORMAL to normalTex0Id,
                TextureSlot.METALLIC_ROUGHNESS to mrTex0Id,
                TextureSlot.OCCLUSION to mrTex0Id,
                TextureSlot.EMISSIVE to emissiveTex0Id,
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
        val detailSlices = mutableMapOf<UUID, ByteArray>(
            baseTex0Id to pbrBase0,
            uuidB to legacy1,
            uuidD to legacy3,
        )
        val normalSlices = mutableMapOf<UUID, ByteArray>(normalTex0Id to normalSlice0)
        val mrSlices = mutableMapOf<UUID, ByteArray>(mrTex0Id to mrSlice0)
        val emissiveSlices = mutableMapOf<UUID, ByteArray>(emissiveTex0Id to emissiveSlice0)

        val state = TerrainPbrLayerState()
        val uploadedDetails = arrayOfNulls<ByteArray>(4)
        val uploadedNormals = mutableListOf<Int>()
        val uploadedMrs = mutableListOf<Int>()
        val uploadedEmissives = mutableListOf<Int>()
        val lastRoughness = FloatArray(4) { TERRAIN_LEGACY_ROUGHNESS }
        val lastMetallic = FloatArray(4) { TERRAIN_LEGACY_METALLIC }
        val lastNormalScale = FloatArray(4) { 1f }
        val lastOcclusion = FloatArray(4) { 0f }
        val lastFallbacks = Array(4) { FloatArray(3) }
        val lastBaseFactors = Array(4) { floatArrayOf(1f, 1f, 1f) }
        val lastEmissiveFactors = Array(4) { floatArrayOf(0f, 0f, 0f) }
        val lastBaseXforms = Array(4) { TerrainAffineTransform.IDENTITY }
        val unboundIds = mutableListOf<UUID>()

        fun tick(info: TerrainInfo) {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = { requestedMaterials += it },
                peekMaterial = { materials[it] },
                resolveDetailSlice = { detailSlices[it] },
                resolveNormalSlice = { normalSlices[it] },
                resolveMrSlice = { mrSlices[it] },
                uploadDetailSlice = { slot, slice -> uploadedDetails[slot] = slice },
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
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                onUnbindTexture = { unboundIds += it },
                resolveEmissiveSlice = { emissiveSlices[it] },
                uploadEmissiveSlice = { slot, _ -> uploadedEmissives += slot },
                updateEmissiveFactor = { slot, r, g, b -> lastEmissiveFactors[slot] = floatArrayOf(r, g, b) },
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
        assertSame(pbrBase0, uploadedDetails[0])
        assertTrue(state.normalApplied[0])
        assertTrue(state.mrApplied[0])
        assertTrue(state.emissiveApplied[0])
        assertEquals(listOf(0), uploadedNormals)
        assertEquals(listOf(0), uploadedMrs)
        assertEquals(listOf(0), uploadedEmissives)
        assertEquals(0.55f, lastRoughness[0], 1e-6f)
        assertEquals(0.25f, lastMetallic[0], 1e-6f)
        assertEquals(1.3f, lastNormalScale[0], 1e-6f)
        assertEquals(0.8f, lastOcclusion[0], 1e-6f)
        assertArrayEquals(floatArrayOf(0.8f, 0.7f, 0.6f), lastBaseFactors[0], 1e-6f)
        assertArrayEquals(floatArrayOf(1.0f, 0.5f, 0.2f), lastEmissiveFactors[0], 1e-6f)
        assertEquals(4f * cos(0.5).toFloat(), lastBaseXforms[0].m00, 1e-5f)
        assertEquals(4f * sin(0.5).toFloat(), lastBaseXforms[0].m01, 1e-5f)
        assertEquals(-4f * sin(0.5).toFloat(), lastBaseXforms[0].m10, 1e-5f)
        assertEquals(4f * cos(0.5).toFloat(), lastBaseXforms[0].m11, 1e-5f)
        assertEquals(0.1f, lastBaseXforms[0].offsetU, 1e-6f)
        assertEquals(0.2f, lastBaseXforms[0].offsetV, 1e-6f)

        // Layer 1: mat1Id still pending -> falls back to legacy detail texture uuidB and matte defaults.
        assertSame(legacy1, uploadedDetails[1])
        assertFalse(state.normalApplied[1])
        assertFalse(state.mrApplied[1])
        assertFalse(state.emissiveApplied[1])
        assertEquals(TERRAIN_LEGACY_ROUGHNESS, lastRoughness[1], 1e-6f)
        assertEquals(TERRAIN_LEGACY_METALLIC, lastMetallic[1], 1e-6f)

        // Layer 2: solid PBR material (no baseColorTexture) -> fallback color holds linear baseColor.
        assertFalse(state.detailApplied[2])
        assertArrayEquals(floatArrayOf(0.2f, 0.4f, 0.6f), lastFallbacks[2], 1e-6f)
        assertEquals(0.15f, lastRoughness[2], 1e-6f)
        assertEquals(0.9f, lastMetallic[2], 1e-6f)

        // Layer 3: legacy layer -> preserves legacy detail texture and matte defaults.
        assertSame(legacy3, uploadedDetails[3])
        assertEquals(TERRAIN_LEGACY_ROUGHNESS, lastRoughness[3], 1e-6f)
        assertEquals(TERRAIN_LEGACY_METALLIC, lastMetallic[3], 1e-6f)

        // Active texture collector includes ALL bound PBR channels (baseColor, normal, MR, emissive) + legacy slots.
        val active = LinkedHashSet<UUID>()
        state.collectActiveTextures(active)
        assertEquals(setOf(baseTex0Id, normalTex0Id, mrTex0Id, emissiveTex0Id, uuidB, uuidD), active)

        // Estate manager updates layer 0 to a new pending material -> unbinds old normal/MR/base/emissive textures cleanly.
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
        assertFalse(state.emissiveApplied[0])
        assertTrue(normalTex0Id in unboundIds)
        assertTrue(mrTex0Id in unboundIds)
        assertTrue(baseTex0Id in unboundIds)
        assertTrue(emissiveTex0Id in unboundIds)
    }

    @Test
    fun filamentPbrTerrainOcclusionDistinguishesNonOrmPackedOrmAndSeparateSlices() {
        val matNonOrmId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000001")
        val matPackedId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000002")
        val matSeparateId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000003")
        val matStandaloneId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000004")

        val mrNonOrmTex = UUID.fromString("ffffffff-0000-0000-0000-000000000001")
        val mrPackedTex = UUID.fromString("ffffffff-0000-0000-0000-000000000002")
        val mrSeparateTex = UUID.fromString("ffffffff-0000-0000-0000-000000000003")
        val occSeparateTex = UUID.fromString("ffffffff-0000-0000-0000-000000000004")
        val occStandaloneTex = UUID.fromString("ffffffff-0000-0000-0000-000000000005")

        val slice = ByteArray(16) { 0x55 }
        val mrSlices = mapOf(
            mrNonOrmTex to slice,
            mrPackedTex to slice,
            mrSeparateTex to slice,
        )
        val occSlices = mapOf(
            occSeparateTex to slice,
            occStandaloneTex to slice,
        )

        val materials = mapOf(
            // Layer 0: non-ORM MR texture (no OCCLUSION slot) -> uOcclusionUse = 0, strength = 0.
            matNonOrmId to GltfMaterial(
                textures = mapOf(TextureSlot.METALLIC_ROUGHNESS to mrNonOrmTex),
                occlusionStrength = 0.9f,
            ),
            // Layer 1: packed ORM (same texture + transform) -> uOcclusionUse = 1, zero extra occlusion upload.
            matPackedId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.METALLIC_ROUGHNESS to mrPackedTex,
                    TextureSlot.OCCLUSION to mrPackedTex,
                ),
                occlusionStrength = 0.75f,
            ),
            // Layer 2: separate occlusionTexture -> uOcclusionUse = 2, slice uploaded to slot 2.
            matSeparateId to GltfMaterial(
                textures = mapOf(
                    TextureSlot.METALLIC_ROUGHNESS to mrSeparateTex,
                    TextureSlot.OCCLUSION to occSeparateTex,
                ),
                transforms = mapOf(TextureSlot.OCCLUSION to TextureTransform(0.25f, 0.5f, 2f, 2f, 0f)),
                occlusionStrength = 0.6f,
            ),
            // Layer 3: standalone occlusionTexture (no MR texture) -> uOcclusionUse = 2, slice uploaded to slot 3.
            matStandaloneId to GltfMaterial(
                textures = mapOf(TextureSlot.OCCLUSION to occStandaloneTex),
                occlusionStrength = 0.5f,
            ),
        )

        val state = TerrainPbrLayerState()
        val uploadedOccSlots = mutableListOf<Int>()
        val lastOccUse = FloatArray(4)
        val lastOccStrength = FloatArray(4)
        val lastOccXforms = Array(4) { TerrainAffineTransform.IDENTITY }
        val unboundIds = mutableListOf<UUID>()

        fun tick(info: TerrainInfo) {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                resolveDetailSlice = { null },
                resolveNormalSlice = { null },
                resolveMrSlice = { mrSlices[it] },
                uploadDetailSlice = { _, _ -> },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = { it.copyInto(lastOccStrength) },
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                onUnbindTexture = { unboundIds += it },
                resolveOcclusionSlice = { occSlices[it] },
                uploadOcclusionSlice = { slot, _ -> uploadedOccSlots += slot },
                updateOcclusionUse = { it.copyInto(lastOccUse) },
                updateOcclusionTransform = { slot, xf -> lastOccXforms[slot] = xf },
                updateOcclusionOffsets = {},
            )
        }

        val info = TerrainInfo(
            detailTextureIds = listOf(uuidA, uuidB, uuidC, uuidD),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(matNonOrmId, matPackedId, matSeparateId, matStandaloneId),
        )
        tick(info)

        assertEquals(0f, lastOccUse[0], 0f)
        assertEquals(0f, lastOccStrength[0], 0f)

        assertEquals(1f, lastOccUse[1], 0f)
        assertEquals(0.75f, lastOccStrength[1], 1e-6f)

        assertEquals(2f, lastOccUse[2], 0f)
        assertEquals(0.6f, lastOccStrength[2], 1e-6f)
        assertEquals(0.25f, lastOccXforms[2].offsetU, 1e-6f)
        assertEquals(0.5f, lastOccXforms[2].offsetV, 1e-6f)

        assertEquals(2f, lastOccUse[3], 0f)
        assertEquals(0.5f, lastOccStrength[3], 1e-6f)

        // Only layers 2 and 3 uploaded separate slices to uOcclusionArray.
        assertEquals(listOf(2, 3), uploadedOccSlots)

        val active = LinkedHashSet<UUID>()
        state.collectActiveTextures(active)
        assertTrue(occSeparateTex in active)
        assertTrue(occStandaloneTex in active)

        // Switching layers 2 and 3 back to legacy unbinds the separate occlusion textures.
        tick(
            TerrainInfo(
                detailTextureIds = info.detailTextureIds,
                startHeights = info.startHeights,
                heightRanges = info.heightRanges,
                materialIds = listOf(matNonOrmId, matPackedId, null, null),
            ),
        )
        assertEquals(0f, lastOccUse[2], 0f)
        assertEquals(0f, lastOccUse[3], 0f)
        assertTrue(occSeparateTex in unboundIds)
        assertTrue(occStandaloneTex in unboundIds)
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
        cache.requestOrGet(id) { loader() }?.let { return it }
        runBlocking { withTimeout(5_000L) { cache.awaitIdle() } }
        return cache.requestOrGet(id) { loader() }
    }

    @Test
    fun terrainPbrSliceCacheResetClearsReadyAndFailedAndAllowsSubsequentFetches() {
        val cache = TerrainPbrSliceCache(
            dim = 2,
            maxEntries = 4,
            clockNanos = { 10_000_000_000L },
        )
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

            // 2. Populate failure backoff for uuidB.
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
            assertEquals("Failure backoff must suppress retries before reset()", 1, uuidBCalls.get())

            // 3. Reset clears both ready entries and failure backoffs while keeping the CoroutineScope alive.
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
        val cache = TerrainPbrSliceCache(
            dim = 2,
            maxEntries = 4,
            clockNanos = { 10_000_000_000L },
        )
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

            // Both uuidA and uuidB must be fetchable cleanly after reset (no stale slice or backoff).
            val freshA = fetchAndAwaitSlice(cache, uuidA) { solidTextureData(11, 22, 33, 255) }
            assertNotNull("Fresh fetch for uuidA must succeed after stale decode finished", freshA)
            assertEquals(11.toByte(), freshA!![0])

            val freshB = fetchAndAwaitSlice(cache, uuidB) { solidTextureData(44, 55, 66, 255) }
            assertNotNull("Fresh fetch for uuidB must succeed without stale error backoff", freshB)
            assertEquals(44.toByte(), freshB!![0])
        } finally {
            cache.clear()
        }
    }

    @Test
    fun terrainPbrLayerStateClearAllForcesMaterialAndSliceReResolutionOnNextTick() {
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

        val state = TerrainPbrLayerState()
        val requestedMaterials = mutableListOf<UUID>()
        val unboundIds = mutableListOf<UUID>()
        var normalUploads = 0
        var mrUploads = 0
        var detailUploads = 0

        fun tick() {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = { requestedMaterials += it },
                peekMaterial = { if (it == matId) mat else null },
                resolveDetailSlice = { if (it == baseTexId) ByteArray(16) { 0x33 } else null },
                resolveNormalSlice = { if (it == normalTexId) ByteArray(16) { 0x7F } else null },
                resolveMrSlice = { if (it == mrTexId) ByteArray(16) { 0x40 } else null },
                uploadDetailSlice = { _, _ -> detailUploads++ },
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
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                onUnbindTexture = { unboundIds += it },
            )
        }

        tick()
        assertEquals(listOf(matId), requestedMaterials)
        assertEquals(1, detailUploads)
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
        assertEquals(2, detailUploads)
        assertEquals(2, normalUploads)
        assertEquals(2, mrUploads)
        assertTrue(state.detailApplied[0] && state.normalApplied[0] && state.mrApplied[0])
    }

    @Test
    fun renderTierPolicyDefinesPbrTerrainLimitsForAllTiers() {
        val constrained = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val standard = RenderTierPolicy.forTier(DeviceTier.STANDARD)
        val highEnd = RenderTierPolicy.forTier(DeviceTier.HIGH_END)

        assertEquals(256, constrained.terrainPbrArrayDimension)
        assertEquals(4, constrained.maxTerrainPbrSliceCacheEntries)

        assertEquals(512, standard.terrainPbrArrayDimension)
        assertEquals(8, standard.maxTerrainPbrSliceCacheEntries)

        assertEquals(512, highEnd.terrainPbrArrayDimension)
        assertEquals(8, highEnd.maxTerrainPbrSliceCacheEntries)

        // Verify 256px textures on CONSTRAINED take the zero-copy fast path without 4x upscaling.
        val src256 = ByteArray(256 * 256 * 4) { (it and 0xFF).toByte() }
        val fastPath = resampleRgba8Slice(src256, 256, 256, dstDim = constrained.terrainPbrArrayDimension)
        assertSame("256px texture on CONSTRAINED must not copy or upscale 4x", src256, fastPath)
        assertEquals(256 * 256 * 4, fastPath.size)
    }

    @Test
    fun terrainPbrArrayDimensionAndSliceCacheCapRespectDeviceTierAndTextureCap() {
        assertEquals(256, resolveTerrainPbrArrayDimension(DeviceTier.CONSTRAINED, 512))
        assertEquals(256, resolveTerrainPbrArrayDimension(DeviceTier.CONSTRAINED, 1024))
        assertEquals(256, resolveTerrainPbrArrayDimension(DeviceTier.CONSTRAINED, 256))
        assertEquals(256, resolveTerrainPbrArrayDimension(DeviceTier.STANDARD, 256))
        assertEquals(256, resolveTerrainPbrArrayDimension(DeviceTier.HIGH_END, 256))
        assertEquals(512, resolveTerrainPbrArrayDimension(DeviceTier.STANDARD, 512))
        assertEquals(512, resolveTerrainPbrArrayDimension(DeviceTier.STANDARD, 1024))
        assertEquals(512, resolveTerrainPbrArrayDimension(DeviceTier.HIGH_END, 512))
        assertEquals(512, resolveTerrainPbrArrayDimension(DeviceTier.HIGH_END, 2048))

        assertEquals(4, resolveTerrainPbrSliceCacheMaxEntries(DeviceTier.CONSTRAINED))
        assertEquals(8, resolveTerrainPbrSliceCacheMaxEntries(DeviceTier.STANDARD))
        assertEquals(8, resolveTerrainPbrSliceCacheMaxEntries(DeviceTier.HIGH_END))
    }

    @Test
    fun terrainPbrSliceCacheTrimIsNonDestructiveEnforcesTierCapAndSupportsLiveResize() {
        val cache = TerrainPbrSliceCache(
            dim = resolveTerrainPbrArrayDimension(DeviceTier.CONSTRAINED, 256),
            maxEntries = resolveTerrainPbrSliceCacheMaxEntries(DeviceTier.CONSTRAINED),
            dispatcher = Dispatchers.Unconfined,
        )
        try {
            assertEquals(256, cache.currentDim)
            assertEquals(4, cache.currentMaxEntries)

            val sample = TextureData(
                width = 4,
                height = 4,
                hasAlpha = false,
                levels = listOf(ByteArray(4 * 4 * 4) { 0x66 }),
            )
            // Insert 6 distinct slices -> cache stays bounded to 4 entries, each resampled to 256x256x4.
            val ids = List(6) { UUID.fromString("eeeeeeee-0000-0000-0000-00000000000${it + 1}") }
            for (id in ids) {
                assertNull(cache.requestOrGet(id) { sample })
            }
            assertEquals(4, cache.readyCount)
            val cachedLast = cache.requestOrGet(ids.last()) { sample }
            assertNotNull(cachedLast)
            assertEquals(256 * 256 * 4, cachedLast!!.size)

            // Record one failed fetch and one suspended in-flight fetch.
            val failId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000098")
            val inFlightId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000099")
            val pendingFetch = CompletableDeferred<TextureData?>()
            assertNull(cache.requestOrGet(failId) { null })
            assertEquals(1, cache.failedCount)
            assertNull(cache.requestOrGet(inFlightId) { pendingFetch.await() })
            assertEquals(1, cache.inFlightCount)

            // Non-destructive trim clears ready & failed, cancels in-flight without marking failed,
            // and keeps the parent CoroutineScope alive for future downloads.
            cache.trim()
            assertEquals(0, cache.readyCount)
            assertEquals(0, cache.failedCount)
            assertEquals(0, cache.inFlightCount)

            // Previously cancelled and failed IDs can download cleanly after trim().
            assertNull(cache.requestOrGet(inFlightId) { sample })
            val recoveredInFlight = cache.requestOrGet(inFlightId) { sample }
            assertNotNull("Cancelled in-flight ID must not be blacklisted by trim()", recoveredInFlight)
            assertEquals(256 * 256 * 4, recoveredInFlight!!.size)

            assertNull(cache.requestOrGet(failId) { sample })
            assertNotNull("Previously failed ID must retry cleanly after trim()", cache.requestOrGet(failId) { sample })

            // Live dimension upgrade 256 -> 512 trims old 256px slices and resamples new slices at 512px.
            assertTrue(cache.updateConfig(newDim = 512, newMaxEntries = 8))
            assertEquals(512, cache.currentDim)
            assertEquals(8, cache.currentMaxEntries)
            assertEquals(0, cache.readyCount)

            assertNull(cache.requestOrGet(ids[0]) { sample })
            val upgraded = cache.requestOrGet(ids[0]) { sample }
            assertNotNull(upgraded)
            assertEquals(512 * 512 * 4, upgraded!!.size)

            // Live cap shrink without dimension change preserves slices up to the new cap.
            for (i in 1..5) {
                assertNull(cache.requestOrGet(ids[i]) { sample })
            }
            assertEquals(6, cache.readyCount)
            assertFalse(cache.updateConfig(newDim = 512, newMaxEntries = 4))
            assertEquals(4, cache.readyCount)
        } finally {
            cache.clear()
        }
    }

    @Test
    fun releaseTerrainPbrArraysUnbindsBeforeDeferredRetirementAndReuploadsCleanly() {
        val defaultDetail = FakeTex("default_detail")
        val defaultNormal = FakeTex("default_normal")
        val defaultMr = FakeTex("default_mr")
        val defaultEmissive = FakeTex("default_emissive")
        var boundDetail = FakeTex("detail_array_512")
        var boundNormal = FakeTex("normal_array_512")
        var boundMr = FakeTex("mr_array_512")
        var boundEmissive = FakeTex("emissive_array_512")
        val events = mutableListOf<String>()
        val destroyed = mutableListOf<FakeTex>()
        val deferredQueue = DeferredTextureDestroyQueue<FakeTex>(
            frameDelay = 2,
            isAlive = { true },
            destroy = { destroyed += it },
        )

        val state = TerrainPbrLayerState()
        val matIds = List(4) { UUID.fromString("aaaaaaaa-1111-0000-0000-00000000000${it + 1}") }
        val baseIds = List(4) { UUID.fromString("dddddddd-1111-0000-0000-00000000000${it + 1}") }
        val normalIds = List(4) { UUID.fromString("bbbbbbbb-1111-0000-0000-00000000000${it + 1}") }
        val mrIds = List(4) { UUID.fromString("cccccccc-1111-0000-0000-00000000000${it + 1}") }
        val emissiveIds = List(4) { UUID.fromString("eeeeeeee-1111-0000-0000-00000000000${it + 1}") }
        val mats = matIds.indices.associate { i ->
            matIds[i] to GltfMaterial(
                emissive = floatArrayOf(1f, 1f, 1f),
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseIds[i],
                    TextureSlot.NORMAL to normalIds[i],
                    TextureSlot.METALLIC_ROUGHNESS to mrIds[i],
                    TextureSlot.EMISSIVE to emissiveIds[i],
                ),
            )
        }
        val slice = ByteArray(16) { 0x7F }
        val info = TerrainInfo(
            detailTextureIds = listOf(uuidA, uuidB, uuidC, uuidD),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = matIds,
        )

        var detailMipGens = 0
        var normalMipGens = 0
        var mrMipGens = 0
        var emissiveMipGens = 0
        var uploadedDetailSlots = 0
        var uploadedNormalSlots = 0
        var uploadedMrSlots = 0
        var uploadedEmissiveSlots = 0

        fun updatePass() {
            var detailDirty = false
            var normalDirty = false
            var mrDirty = false
            var emissiveDirty = false
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = {},
                peekMaterial = { mats[it] },
                resolveDetailSlice = { slice },
                resolveNormalSlice = { slice },
                resolveMrSlice = { slice },
                uploadDetailSlice = { _, _ ->
                    uploadedDetailSlots++
                    detailDirty = true
                },
                uploadNormalSlice = { _, _ ->
                    uploadedNormalSlots++
                    normalDirty = true
                },
                uploadMrSlice = { _, _ ->
                    uploadedMrSlots++
                    mrDirty = true
                },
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
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                resolveEmissiveSlice = { slice },
                uploadEmissiveSlice = { _, _ ->
                    uploadedEmissiveSlots++
                    emissiveDirty = true
                },
            )
            if (detailDirty) detailMipGens++
            if (normalDirty) normalMipGens++
            if (mrDirty) mrMipGens++
            if (emissiveDirty) emissiveMipGens++
        }

        // Uploading all 4 layers in one pass coalesces mipmap generation to once per array.
        updatePass()
        assertEquals(4, uploadedDetailSlots)
        assertEquals(4, uploadedNormalSlots)
        assertEquals(4, uploadedMrSlots)
        assertEquals(4, uploadedEmissiveSlots)
        assertEquals("Detail array mipmaps must coalesce to 1 call per pass", 1, detailMipGens)
        assertEquals("Normal array mipmaps must coalesce to 1 call per pass", 1, normalMipGens)
        assertEquals("MR array mipmaps must coalesce to 1 call per pass", 1, mrMipGens)
        assertEquals("Emissive array mipmaps must coalesce to 1 call per pass", 1, emissiveMipGens)
        assertTrue(state.detailApplied.all { it })
        assertTrue(state.normalApplied.all { it })
        assertTrue(state.mrApplied.all { it })
        assertTrue(state.emissiveApplied.all { it })

        // Aggressive trim / tier resize unbinds defaults & resets use uniforms BEFORE retiring arrays.
        val oldDetail = boundDetail
        val oldNormal = boundNormal
        val oldMr = boundMr
        val oldEmissive = boundEmissive
        releaseTerrainPbrArrays(
            state = state,
            normalArray = oldNormal,
            mrArray = oldMr,
            rebindNormalDefault = {
                boundNormal = defaultNormal
                events += "rebind_normal"
            },
            rebindMrDefault = {
                boundMr = defaultMr
                events += "rebind_mr"
            },
            resetNormalUse = { events += "reset_normal_use" },
            resetMrUse = { events += "reset_mr_use" },
            retireTexture = { tex ->
                events += "retire_${tex.label}"
                val _ = deferredQueue.enqueue(tex)
            },
            detailArray = oldDetail,
            rebindDetailDefault = {
                boundDetail = defaultDetail
                events += "rebind_detail"
            },
            resetDetailUse = { events += "reset_detail_use" },
            emissiveArray = oldEmissive,
            rebindEmissiveDefault = {
                boundEmissive = defaultEmissive
                events += "rebind_emissive"
            },
            resetEmissiveUse = { events += "reset_emissive_use" },
        )
        assertSame(defaultDetail, boundDetail)
        assertSame(defaultNormal, boundNormal)
        assertSame(defaultMr, boundMr)
        assertSame(defaultEmissive, boundEmissive)
        assertTrue(state.detailApplied.none { it })
        assertTrue(state.normalApplied.none { it })
        assertTrue(state.mrApplied.none { it })
        assertTrue(state.emissiveApplied.none { it })
        assertEquals(
            listOf(
                "rebind_detail",
                "rebind_normal",
                "rebind_mr",
                "rebind_emissive",
                "reset_detail_use",
                "reset_normal_use",
                "reset_mr_use",
                "reset_emissive_use",
                "retire_detail_array_512",
                "retire_normal_array_512",
                "retire_mr_array_512",
                "retire_emissive_array_512",
            ),
            events,
        )
        assertEquals(4, deferredQueue.pendingCount)
        assertTrue(destroyed.isEmpty())

        // Subsequent updateDetail cleanly re-uploads all 4 active slices with coalesced mipmaps.
        uploadedDetailSlots = 0
        uploadedNormalSlots = 0
        uploadedMrSlots = 0
        uploadedEmissiveSlots = 0
        updatePass()
        assertEquals(4, uploadedDetailSlots)
        assertEquals(4, uploadedNormalSlots)
        assertEquals(4, uploadedMrSlots)
        assertEquals(4, uploadedEmissiveSlots)
        assertEquals(2, detailMipGens)
        assertEquals(2, normalMipGens)
        assertEquals(2, mrMipGens)
        assertEquals(2, emissiveMipGens)
        assertTrue(state.detailApplied.all { it })
        assertTrue(state.normalApplied.all { it })
        assertTrue(state.mrApplied.all { it })
        assertTrue(state.emissiveApplied.all { it })

        // Deferred flush destroys only the retired old arrays.
        assertEquals(4, deferredQueue.flushAll())
        assertEquals(listOf(oldDetail, oldNormal, oldMr, oldEmissive), destroyed)
    }

    @Test
    fun reconcileTerrainPbrLayersRetriesUnresolvedMaterialUntilCapabilityReady() {
        val pbrBase = ByteArray(16) { 0x42 }
        val matId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000001")
        val baseTexId = UUID.fromString("eeeeeeee-0000-0000-0000-000000000002")
        val mat = GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            roughnessFactor = 0.35f,
            metallicFactor = 0.6f,
            textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
        )

        var capabilityReady = false
        val cache = mutableMapOf<UUID, GltfMaterial>()
        var requestCount = 0
        val state = TerrainPbrLayerState()
        val uploadedDetails = arrayOfNulls<ByteArray>(4)
        val lastRoughness = FloatArray(4) { TERRAIN_LEGACY_ROUGHNESS }

        val info = TerrainInfo(
            detailTextureIds = listOf(uuidA, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(matId, null, null, null),
        )

        fun tick() {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = { id ->
                    requestCount++
                    if (capabilityReady && id == matId) {
                        cache[id] = mat
                    }
                },
                peekMaterial = { cache[it] },
                resolveDetailSlice = { id -> if (id == baseTexId) pbrBase else null },
                resolveNormalSlice = { null },
                resolveMrSlice = { null },
                uploadDetailSlice = { slot, slice -> uploadedDetails[slot] = slice },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateRoughnessFactors = { it.copyInto(lastRoughness) },
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
            )
        }

        // While ViewerAsset capability is unavailable, every reconcile pass must keep requesting matId.
        tick()
        tick()
        assertEquals(2, requestCount)
        assertNull(state.resolvedMaterials[0])
        assertEquals(TERRAIN_LEGACY_ROUGHNESS, lastRoughness[0], 1e-6f)

        // Once capability becomes ready, the next reconcile pass requests and resolves matId.
        capabilityReady = true
        tick()
        assertEquals(3, requestCount)
        assertSame(mat, state.resolvedMaterials[0])
        assertSame(pbrBase, uploadedDetails[0])
        assertEquals(0.35f, lastRoughness[0], 1e-6f)

        // Once resolved, subsequent frames must not keep re-requesting the cached material.
        tick()
        tick()
        assertEquals(3, requestCount)
    }

    @Test
    fun sliceCacheBacksOffTransientFailuresAndRetriesAfterCooldownOrCapabilityReset() {
        val nowNanos = AtomicLong(10_000_000_000L)
        val attempts = AtomicInteger(0)
        var shouldSucceed = false
        var attemptDone = CountDownLatch(1)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val fetcher = TextureFetcher(dummyHttp, scope, { null })
        val validSliceData = TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(ByteArray(2 * 2 * 4) { 0x7A }),
            isFullyTransparent = false,
            isPreviewMip = false,
        )
        val cache = TerrainPbrSliceCache(
            dim = 2,
            maxEntries = 4,
            clockNanos = { nowNanos.get() },
            initialBackoffNanos = 1_000_000_000L,
            maxBackoffNanos = 4_000_000_000L,
            fetchTexture = { _, _, _ ->
                val count = attempts.incrementAndGet()
                if (shouldSucceed) {
                    validSliceData
                } else if (count == 2) {
                    throw IllegalStateException("transient decode failure")
                } else {
                    null
                }
            },
            onJobSettled = { attemptDone.countDown() },
        )
        try {
            // Attempt 1 fails with null -> 1s backoff (retry at 11.0s).
            assertNull(cache.requestOrGet(uuidA, fetcher))
            assertTrue(attemptDone.await(5, TimeUnit.SECONDS))
            nowNanos.set(10_500_000_000L) // +0.5s: still inside 1s cooldown
            assertNull(cache.requestOrGet(uuidA, fetcher))
            assertEquals("Must not retry while inside initial 1s backoff", 1, attempts.get())

            // Advance past 1s backoff -> attempt 2 runs and throws -> 2s backoff (retry at 13.0s).
            attemptDone = CountDownLatch(1)
            nowNanos.set(11_000_000_000L)
            assertNull(cache.requestOrGet(uuidA, fetcher))
            assertTrue(attemptDone.await(5, TimeUnit.SECONDS))
            nowNanos.set(12_500_000_000L) // +1.5s after attempt 2: still inside 2s backoff
            assertNull(cache.requestOrGet(uuidA, fetcher))
            assertEquals("Second failure must double backoff to 2s", 2, attempts.get())

            // Advance past 2s backoff -> attempt 3 fails -> 4s backoff (clamped to maxBackoffNanos, retry at 17.0s).
            attemptDone = CountDownLatch(1)
            nowNanos.set(13_000_000_000L)
            assertNull(cache.requestOrGet(uuidA, fetcher))
            assertTrue(attemptDone.await(5, TimeUnit.SECONDS))
            nowNanos.set(16_500_000_000L) // +3.5s after attempt 3: still inside 4s max backoff
            assertNull(cache.requestOrGet(uuidA, fetcher))
            assertEquals("Third failure must back off to 4s cap", 3, attempts.get())

            // Capability change resets retry backoffs immediately without waiting for cooldown.
            shouldSucceed = true
            attemptDone = CountDownLatch(1)
            cache.clearRetryBackoffs()
            assertNull(cache.requestOrGet(uuidA, fetcher))
            assertTrue(attemptDone.await(5, TimeUnit.SECONDS))

            val slice = cache.requestOrGet(uuidA, fetcher)
            assertNotNull("Slice must load once retry succeeds after capability reset", slice)
            assertEquals(2 * 2 * 4, slice!!.size)
            assertEquals(0x7A.toByte(), slice[0])
            assertEquals(4, attempts.get())
        } finally {
            cache.clear()
            scope.cancel()
        }
    }

    @Test
    fun terrainRendererExposesDeviceTierAndMemoryTrimHooks() {
        val trimMethod = TerrainRenderer::class.java.getDeclaredMethod("trimMemory", Boolean::class.javaPrimitiveType)
        assertNotNull("TerrainRenderer must expose trimMemory(Boolean)", trimMethod)

        val tierMethod = TerrainRenderer::class.java.getDeclaredMethod("updateDeviceTier", DeviceTier::class.java)
        assertNotNull("TerrainRenderer must expose updateDeviceTier(DeviceTier)", tierMethod)

        val hasTierAndDestroyerCtor = TerrainRenderer::class.java.constructors.any { ctor ->
            val types = ctor.parameterTypes.toList()
            DeviceTier::class.java in types && FilamentTextureDestroyer::class.java in types
        }
        assertTrue(
            "TerrainRenderer constructor must accept DeviceTier and FilamentTextureDestroyer",
            hasTierAndDestroyerCtor,
        )
    }

    @Test
    fun composeTerrainTransformPreservesNonCommutativeRotationWithUnequalScales() {
        fun applySingle(t: TextureTransform, u: Float, v: Float): Pair<Float, Float> {
            val su = u * t.scaleU
            val sv = v * t.scaleV
            val cs = cos(t.rotation.toDouble()).toFloat()
            val sn = sin(t.rotation.toDouble()).toFloat()
            return (su * cs + sv * sn + t.offsetU) to (-su * sn + sv * cs + t.offsetV)
        }

        // Exact Greptile counterexample: region rotation pi/2 followed by material scale (2, 1).
        val halfPi = (PI / 2.0).toFloat()
        val regionRot = TextureTransform(offsetU = 0f, offsetV = 0f, scaleU = 1f, scaleV = 1f, rotation = halfPi)
        val slotAniso = TextureTransform(offsetU = 0f, offsetV = 0f, scaleU = 2f, scaleV = 1f, rotation = 0f)
        val composedCounterexample = composeTerrainTransform(regionRot, slotAniso)
        val (u1, v1) = composedCounterexample.applyUv(1f, 0f)
        assertEquals(0f, u1, 1e-5f)
        assertEquals(-1f, v1, 1e-5f)
        val (u2, v2) = composedCounterexample.applyUv(0f, 1f)
        assertEquals(2f, u2, 1e-5f)
        assertEquals(0f, v2, 1e-5f)

        // General non-commutative composition with anisotropic scales, rotations, and offsets on both stages.
        val regionGeneral = TextureTransform(offsetU = 0.25f, offsetV = -0.4f, scaleU = 3f, scaleV = 1.5f, rotation = 0.7f)
        val slotGeneral = TextureTransform(offsetU = -0.15f, offsetV = 0.6f, scaleU = 0.5f, scaleV = 2.25f, rotation = -1.1f)
        val composed = composeTerrainTransform(regionGeneral, slotGeneral)

        for ((u, v) in listOf(0f to 0f, 1f to 0f, 0f to 1f, 0.37f to -1.82f, -2.5f to 4.1f)) {
            val (midU, midV) = applySingle(regionGeneral, u, v)
            val (expectedU, expectedV) = applySingle(slotGeneral, midU, midV)
            val (actualU, actualV) = composed.applyUv(u, v)
            assertEquals("U mismatch for ($u, $v)", expectedU, actualU, 1e-5f)
            assertEquals("V mismatch for ($u, $v)", expectedV, actualV, 1e-5f)
        }

        // Screen-space derivative Jacobian must match finite difference of composed UV transform.
        val du = 0.01f
        val dv = -0.02f
        val (baseU, baseV) = composed.applyUv(1.2f, -0.7f)
        val (shiftedU, shiftedV) = composed.applyUv(1.2f + du, -0.7f + dv)
        val (gradU, gradV) = composed.applyGrad(du, dv)
        assertEquals(shiftedU - baseU, gradU, 1e-5f)
        assertEquals(shiftedV - baseV, gradV, 1e-5f)
    }

    @Test
    fun reconcileTerrainPbrLayersFallsBackToLegacyDiffuseWhenPbrDisabled() {
        val legacyDiffuse = ByteArray(16) { 0x11 }
        val pbrBase = ByteArray(16) { 0x22 }
        val matId = UUID.fromString("ffffffff-0000-0000-0000-000000000001")
        val baseTexId = UUID.fromString("ffffffff-0000-0000-0000-000000000002")
        val mat = GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            roughnessFactor = 0.25f,
            metallicFactor = 0.75f,
            textures = mapOf(TextureSlot.BASE_COLOR to baseTexId),
        )

        val state = TerrainPbrLayerState()
        val uploadedDetails = arrayOfNulls<ByteArray>(4)
        val lastRoughness = FloatArray(4) { TERRAIN_LEGACY_ROUGHNESS }
        val lastMetallic = FloatArray(4) { TERRAIN_LEGACY_METALLIC }
        var requestedCount = 0

        val info = TerrainInfo(
            detailTextureIds = listOf(uuidA, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
            materialIds = listOf(matId, null, null, null),
        )

        fun tick(pbrEnabled: Boolean) {
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                requestMaterial = { requestedCount++ },
                peekMaterial = { if (it == matId) mat else null },
                resolveDetailSlice = { id ->
                    when (id) {
                        uuidA -> legacyDiffuse
                        baseTexId -> pbrBase
                        else -> null
                    }
                },
                resolveNormalSlice = { null },
                resolveMrSlice = { null },
                uploadDetailSlice = { slot, slice -> uploadedDetails[slot] = slice },
                uploadNormalSlice = { _, _ -> },
                uploadMrSlice = { _, _ -> },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateRoughnessFactors = { it.copyInto(lastRoughness) },
                updateMetallicFactors = { it.copyInto(lastMetallic) },
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                pbrEnabled = pbrEnabled,
            )
        }

        // Disabled from startup -> skips PBR material requests and uploads legacy diffuse slice.
        tick(pbrEnabled = false)
        assertEquals(0, requestedCount)
        assertNull(state.activeMaterialIds[0])
        assertSame(legacyDiffuse, uploadedDetails[0])
        assertEquals(TERRAIN_LEGACY_ROUGHNESS, lastRoughness[0], 1e-6f)
        assertEquals(TERRAIN_LEGACY_METALLIC, lastMetallic[0], 1e-6f)

        // Enable PBR -> requests and applies PBR base texture and factors.
        tick(pbrEnabled = true)
        assertEquals(1, requestedCount)
        assertEquals(matId, state.activeMaterialIds[0])
        assertSame(pbrBase, uploadedDetails[0])
        assertEquals(0.25f, lastRoughness[0], 1e-6f)
        assertEquals(0.75f, lastMetallic[0], 1e-6f)

        // Toggle PBR off at runtime -> cleanly reverts to legacy diffuse and resets factors.
        tick(pbrEnabled = false)
        assertEquals(1, requestedCount)
        assertNull(state.activeMaterialIds[0])
        assertSame(legacyDiffuse, uploadedDetails[0])
        assertEquals(TERRAIN_LEGACY_ROUGHNESS, lastRoughness[0], 1e-6f)
        assertEquals(TERRAIN_LEGACY_METALLIC, lastMetallic[0], 1e-6f)
    }

    @Test
    fun resolveTerrainPbrEnabledGatesOnConserveBudgetAndBatterySaver() {
        val governor = AdaptiveFrameGovernor()
        val fullBudget = governor.currentSnapshot
        val balancedBudget = governor.recordFrameTimeNanos(
            frameDurationNanos = 0L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.ELEVATED,
        )
        val conserveBudget = governor.recordFrameTimeNanos(
            frameDurationNanos = 0L,
            targetFps = 60f,
            batterySaverEnabled = false,
            thermalPressure = ThermalPressure.THROTTLING,
        )
        assertEquals(AdaptiveFrameGovernor.BudgetTier.FULL, fullBudget.tier)
        assertEquals(AdaptiveFrameGovernor.BudgetTier.BALANCED, balancedBudget.tier)
        assertEquals(AdaptiveFrameGovernor.BudgetTier.CONSERVE, conserveBudget.tier)

        assertTrue(
            "FULL budget with PBR enabled and Battery Saver off must allow terrain PBR",
            resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = true,
                allowSecondaryMaterialMaps = fullBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = false,
            ),
        )
        assertTrue(
            "Nominal BALANCED budget without thermal or GPU pressure must allow terrain PBR",
            resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = true,
                allowSecondaryMaterialMaps = balancedBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = false,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "PRE_THROTTLE thermal tier must disable terrain PBR even under BALANCED budget",
            resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = true,
                allowSecondaryMaterialMaps = balancedBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = false,
                thermalThrottling = ThermalHeadroomTier.PRE_THROTTLE != ThermalHeadroomTier.NORMAL,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "GPU overload must disable terrain PBR under FULL budget",
            resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = true,
                allowSecondaryMaterialMaps = fullBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = false,
                thermalThrottling = false,
                gpuOverloaded = true,
            ),
        )
        assertFalse(
            "GPU overload must disable terrain PBR under BALANCED budget",
            resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = true,
                allowSecondaryMaterialMaps = balancedBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = false,
                thermalThrottling = false,
                gpuOverloaded = true,
            ),
        )
        assertFalse(
            "CONSERVE budget must disable terrain PBR even when user PBR setting is true",
            resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = true,
                allowSecondaryMaterialMaps = conserveBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = false,
            ),
        )
        assertFalse(
            "Battery Saver must disable terrain PBR even under FULL budget",
            resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = true,
                allowSecondaryMaterialMaps = fullBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = true,
            ),
        )
        assertFalse(
            "User PBR disabled must keep terrain PBR off even under FULL budget",
            resolveTerrainPbrEnabled(
                pbrMaterialsEnabled = false,
                allowSecondaryMaterialMaps = fullBudget.allowSecondaryMaterialMaps,
                batterySaverEnabled = false,
            ),
        )
    }

    @Test
    fun resolveGlesTerrainTriplanarEnabledGatesOnThermalGpuOverloadAndDeviceTier() {
        assertTrue(
            "ES3 with offscreen post-processing, FULL budget, HIGH preset, and STANDARD tier must enable triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.HIGH,
                deviceTier = DeviceTier.STANDARD,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
        assertTrue(
            "HIGH_END tier on ULTRA preset without throttling must enable triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.ULTRA,
                deviceTier = DeviceTier.HIGH_END,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Thermal throttling (including PRE_THROTTLE) must disable GLES terrain triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.HIGH,
                deviceTier = DeviceTier.HIGH_END,
                thermalThrottling = ThermalHeadroomTier.PRE_THROTTLE != ThermalHeadroomTier.NORMAL,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "GPU overload must disable GLES terrain triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.HIGH,
                deviceTier = DeviceTier.HIGH_END,
                thermalThrottling = false,
                gpuOverloaded = true,
            ),
        )
        assertFalse(
            "DeviceTier.CONSTRAINED must disable GLES terrain triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.HIGH,
                deviceTier = DeviceTier.CONSTRAINED,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Battery Saver must disable GLES terrain triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.HIGH,
                deviceTier = DeviceTier.STANDARD,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Non-ES3 pipeline must disable GLES terrain triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = false,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.HIGH,
                deviceTier = DeviceTier.STANDARD,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Disabled offscreen post-processing must disable GLES terrain triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = false,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.HIGH,
                deviceTier = DeviceTier.STANDARD,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "BALANCED budget tier must disable GLES terrain triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                preset = GraphicsPreset.HIGH,
                deviceTier = DeviceTier.STANDARD,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Presets below HIGH must disable GLES terrain triplanar",
            resolveGlesTerrainTriplanarEnabled(
                es3Pipeline = true,
                allowOffscreenPostProcessing = true,
                batterySaverEnabled = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                preset = GraphicsPreset.MID,
                deviceTier = DeviceTier.HIGH_END,
                thermalThrottling = false,
                gpuOverloaded = false,
            ),
        )
    }

    @Test
    fun disablingPbrOrClearingChannelDetachesAndRetiresSecondaryArraysWhileKeepingDetailBound() {
        val dim = 4
        val sliceBytes = dim * dim * 4
        val pool = NativeBufferPool(
            minSlabBytes = 256,
            maxRetainedSlabBytes = 1024,
            maxTotalRetainedBytes = 4L * 1024L,
        )
        val defaultNormal = FakeTex("default_normal")
        val defaultMr = FakeTex("default_mr")
        val defaultEmissive = FakeTex("default_emissive")
        var boundDetail: FakeTex? = null
        var boundNormal: FakeTex = defaultNormal
        var boundMr: FakeTex = defaultMr
        var boundEmissive: FakeTex = defaultEmissive
        val events = mutableListOf<String>()
        var nextId = 1

        val uploader = TerrainPbrArrayUploader<FakeTex>(
            dim = dim,
            supportsRgba8Mipmaps = false,
            supportsSrgb8A8Mipmaps = false,
            stagingPool = pool,
            createTexture = { _, _ -> FakeTex("linear_${nextId++}") },
            createSrgbTexture = { _, _ -> FakeTex("srgb_${nextId++}") },
            bindTexture = { param, tex ->
                when (param) {
                    "uDetailArray" -> boundDetail = tex
                    "uNormalArray" -> boundNormal = tex
                    "uMrArray" -> boundMr = tex
                    "uEmissiveArray" -> boundEmissive = tex
                }
            },
            uploadSlice = { _, _, _, _, _, _, exec, cb -> exec.execute(cb) },
            generateMipmaps = {},
            destroyTexture = {},
        )

        val matId = UUID.fromString("99999999-0000-0000-0000-000000000001")
        val matNoNormalId = UUID.fromString("99999999-0000-0000-0000-000000000002")
        val baseTexId = UUID.fromString("99999999-0000-0000-0000-000000000010")
        val normTexId = UUID.fromString("99999999-0000-0000-0000-000000000011")
        val mrTexId = UUID.fromString("99999999-0000-0000-0000-000000000012")
        val emissiveTexId = UUID.fromString("99999999-0000-0000-0000-000000000013")

        val materials = mapOf(
            matId to GltfMaterial(
                emissive = floatArrayOf(1f, 1f, 1f),
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseTexId,
                    TextureSlot.NORMAL to normTexId,
                    TextureSlot.METALLIC_ROUGHNESS to mrTexId,
                    TextureSlot.EMISSIVE to emissiveTexId,
                ),
            ),
            matNoNormalId to GltfMaterial(
                emissive = floatArrayOf(1f, 1f, 1f),
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseTexId,
                    TextureSlot.METALLIC_ROUGHNESS to mrTexId,
                    TextureSlot.EMISSIVE to emissiveTexId,
                ),
            ),
        )
        val slice = ByteArray(sliceBytes) { 0x55 }
        val state = TerrainPbrLayerState()

        fun tick(materialId: UUID?, pbrEnabled: Boolean) {
            val info = TerrainInfo(
                detailTextureIds = listOf(uuidA, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID, FaceAppearance.NULL_ID),
                startHeights = floatArrayOf(10f, 10f, 10f, 10f),
                heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
                materialIds = listOf(materialId, null, null, null),
            )
            reconcileTerrainPbrLayers(
                info = info,
                state = state,
                pbrEnabled = pbrEnabled,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                resolveDetailSlice = { slice },
                resolveNormalSlice = { slice },
                resolveMrSlice = { slice },
                resolveEmissiveSlice = { slice },
                uploadDetailSlice = { slot, rgba -> uploader.uploadDetailSlice(slot, rgba) },
                uploadNormalSlice = { slot, rgba -> uploader.uploadNormalSlice(slot, rgba) },
                uploadMrSlice = { slot, rgba -> uploader.uploadMrSlice(slot, rgba) },
                uploadEmissiveSlice = { slot, rgba -> uploader.uploadEmissiveSlice(slot, rgba) },
                updateDetailUse = {},
                updateNormalUse = {},
                updateMrUse = {},
                updateEmissiveUse = {},
                updateFallbackColor = { _, _, _, _ -> },
                updateBaseColorFactor = { _, _, _, _ -> },
                updateEmissiveFactor = { _, _, _, _ -> },
                updateRoughnessFactors = {},
                updateMetallicFactors = {},
                updateNormalScales = {},
                updateOcclusionStrengths = {},
                updateBaseTransform = { _, _ -> },
                updateBaseOffsets = {},
                updateNormalTransform = { _, _ -> },
                updateNormalOffsets = {},
                updateMrTransform = { _, _ -> },
                updateMrOffsets = {},
                updateEmissiveTransform = { _, _ -> },
                updateEmissiveOffsets = {},
            )
            releaseUnusedSecondaryTerrainPbrArrays(
                state = state,
                uploader = uploader,
                pbrEnabled = pbrEnabled,
                rebindNormalDefault = {
                    boundNormal = defaultNormal
                    events += "rebind_normal"
                },
                rebindMrDefault = {
                    boundMr = defaultMr
                    events += "rebind_mr"
                },
                rebindEmissiveDefault = {
                    boundEmissive = defaultEmissive
                    events += "rebind_emissive"
                },
                resetNormalUse = { events += "reset_normal_use" },
                resetMrUse = { events += "reset_mr_use" },
                resetOcclusionUse = { events += "reset_occlusion_use" },
                resetEmissiveUse = { events += "reset_emissive_use" },
                retireTexture = { tex -> events += "retire_${tex.label}" },
            )
        }

        // 1. Full PBR active allocates all four arrays.
        tick(matId, pbrEnabled = true)
        val initialDetail = uploader.detailArrayTex!!
        val initialNormal = uploader.normalArrayTex!!
        val initialMr = uploader.mrArrayTex!!
        val initialEmissive = uploader.emissiveArrayTex!!
        assertSame(initialDetail, boundDetail)
        assertTrue(events.isEmpty())

        // 2. Clearing only the normal channel across all 4 slots releases normalArrayTex while keeping detail/MR/emissive.
        tick(matNoNormalId, pbrEnabled = true)
        assertSame("detailArrayTex must remain bound", initialDetail, uploader.detailArrayTex)
        assertNull("Cleared normal channel must detach normalArrayTex", uploader.normalArrayTex)
        assertSame(defaultNormal, boundNormal)
        assertSame("Active MR array must stay resident", initialMr, uploader.mrArrayTex)
        assertSame("Active emissive array must stay resident", initialEmissive, uploader.emissiveArrayTex)
        assertEquals(
            listOf("rebind_normal", "reset_normal_use", "retire_${initialNormal.label}"),
            events,
        )

        // 3. Disabling PBR (e.g. CONSERVE / Battery Saver) detaches & retires remaining secondary arrays in unbind-before-retire order while keeping detailArrayTex bound.
        events.clear()
        tick(matId, pbrEnabled = false)
        assertSame("detailArrayTex must stay bound when PBR disables", initialDetail, uploader.detailArrayTex)
        assertSame(initialDetail, boundDetail)
        assertNull(uploader.normalArrayTex)
        assertNull(uploader.mrArrayTex)
        assertNull(uploader.emissiveArrayTex)
        assertSame(defaultMr, boundMr)
        assertSame(defaultEmissive, boundEmissive)
        assertEquals(
            listOf(
                "rebind_mr",
                "rebind_emissive",
                "reset_mr_use",
                "reset_occlusion_use",
                "reset_emissive_use",
                "retire_${initialMr.label}",
                "retire_${initialEmissive.label}",
            ),
            events,
        )
        assertTrue(state.normalApplied.none { it })
        assertTrue(state.mrApplied.none { it })
        assertTrue(state.emissiveApplied.none { it })

        // 4. Re-enabling PBR lazily recreates fresh secondary arrays and uploads without stale applied flags.
        events.clear()
        tick(matId, pbrEnabled = true)
        assertSame(initialDetail, uploader.detailArrayTex)
        assertNotNull(uploader.normalArrayTex)
        assertNotNull(uploader.mrArrayTex)
        assertNotNull(uploader.emissiveArrayTex)
        assertTrue(uploader.normalArrayTex !== initialNormal)
        assertTrue(uploader.mrArrayTex !== initialMr)
        assertTrue(uploader.emissiveArrayTex !== initialEmissive)
        assertTrue(state.normalApplied[0])
        assertTrue(state.mrApplied[0])
        assertTrue(state.emissiveApplied[0])
        assertTrue(events.isEmpty())

        uploader.destroy()
    }

    @Test
    fun sliceCacheForwardsActiveDimensionToFetchTextureAcrossTierUpdates() {
        val observedDims = mutableListOf<Int>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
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
        val fetcher = TextureFetcher(dummyHttp, scope, { null })
        val cache = TerrainPbrSliceCache(
            dim = TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED,
            maxEntries = resolveTerrainPbrSliceCacheMaxEntries(DeviceTier.CONSTRAINED),
            dispatcher = Dispatchers.Unconfined,
            fetchTexture = { _, _, targetMaxDim ->
                observedDims += targetMaxDim
                solidTextureData(10, 20, 30, 255, dim = 2)
            },
        )
        try {
            assertNull(cache.requestOrGet(uuidA, fetcher))
            assertEquals(listOf(256), observedDims)

            val changed = cache.updateConfig(TERRAIN_PBR_ARRAY_DIMENSION, TERRAIN_PBR_SLICE_CACHE_MAX_ENTRIES)
            assertTrue(changed)
            assertNull(cache.requestOrGet(uuidB, fetcher))
            assertEquals(listOf(256, 512), observedDims)
        } finally {
            cache.clear()
            scope.cancel()
        }
    }

    private fun fakeBlockCompressor(
        recordedUsages: MutableList<TextureUsage>? = null,
        recordedInputs: MutableList<ByteArray>? = null,
    ): TextureBlockCompressor = TextureBlockCompressor { rgbaTopDown, width, height, format, usage ->
        recordedUsages?.add(usage)
        recordedInputs?.add(rgbaTopDown.copyOf())
        if (!format.isCompressed) return@TextureBlockCompressor null
        val levels = mutableListOf<ByteArray>()
        var w = width
        var h = height
        val levelCount = resolveTerrainPbrArrayMipLevels(maxOf(width, height))
        for (level in 0 until levelCount) {
            val byteCount = format.mipLevelBytes(w, h).toInt()
            val payload = ByteArray(byteCount) { idx ->
                ((level * 31 + idx + (rgbaTopDown[idx % rgbaTopDown.size].toInt() and 0xFF)) and 0xFF).toByte()
            }
            levels += payload
            w = (w / 2).coerceAtLeast(1)
            h = (h / 2).coerceAtLeast(1)
        }
        levels
    }

    @Test
    fun selectTerrainPbrArrayFormatProfilePrioritizesAstcFallsBackToEtc2AndUncompressed() {
        // 1. ASTC 4x4 + EAC_RG11 preferred when ASTC and EAC_RG11 are supported.
        val astc = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = true,
            isSupported = { fmt ->
                fmt == Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4 ||
                    fmt == Texture.InternalFormat.RGBA_ASTC_4x4 ||
                    fmt == Texture.InternalFormat.ETC2_EAC_SRGBA8 ||
                    fmt == Texture.InternalFormat.ETC2_EAC_RGBA8 ||
                    fmt == Texture.InternalFormat.EAC_RG11
            },
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, astc.srgbFormat)
        assertEquals(TexturePixelFormat.EAC_RG11, astc.normalFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, astc.mrFormat)
        assertTrue(astc.srgbHardwareDecode)
        assertTrue(astc.isAnyCompressed)

        // 2. ETC2 + EAC_RG11 GPU -> sRGB/MR use 4-channel ETC2 EAC and normal uses 2-channel EAC_RG11.
        val etc2All = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = true,
            isSupported = { fmt ->
                fmt == Texture.InternalFormat.ETC2_EAC_SRGBA8 ||
                    fmt == Texture.InternalFormat.ETC2_EAC_RGBA8 ||
                    fmt == Texture.InternalFormat.EAC_RG11
            },
            allowEtc2NormalCompression = true,
        )
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, etc2All.srgbFormat)
        assertEquals(TexturePixelFormat.EAC_RG11, etc2All.normalFormat)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, etc2All.mrFormat)
        assertTrue(etc2All.srgbHardwareDecode)

        // 3. ETC2-only GPU without EAC_RG11 support -> normal falls back to uncompressed RGBA8 while sRGB/MR stay ETC2 EAC.
        val etc2NoEacRg11 = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = true,
            isSupported = { fmt ->
                fmt == Texture.InternalFormat.ETC2_EAC_SRGBA8 ||
                    fmt == Texture.InternalFormat.ETC2_EAC_RGBA8
            },
            allowEtc2NormalCompression = false,
        )
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, etc2NoEacRg11.srgbFormat)
        assertEquals(TexturePixelFormat.RGBA8, etc2NoEacRg11.normalFormat)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, etc2NoEacRg11.mrFormat)
        assertTrue(etc2NoEacRg11.srgbHardwareDecode)

        // 4. Linear ASTC supported without sRGB ASTC or EAC_RG11 -> srgbHardwareDecode is false and normal falls back to RGBA8.
        val linearAstcOnly = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = true,
            isSupported = { fmt -> fmt == Texture.InternalFormat.RGBA_ASTC_4x4 },
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, linearAstcOnly.srgbFormat)
        assertEquals(TexturePixelFormat.RGBA8, linearAstcOnly.normalFormat)
        assertFalse(linearAstcOnly.srgbHardwareDecode)

        // 5. Compressor unavailable -> falls back to uncompressed SRGB8_A8 / RGBA8.
        val noCompressor = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = false,
            isSupported = { true },
        )
        assertEquals(TerrainPbrArrayFormatProfile.uncompressed(supportsSrgb8A8 = true), noCompressor)
        assertFalse(noCompressor.isAnyCompressed)
        assertTrue(noCompressor.srgbHardwareDecode)

        // 6. No compressed formats supported -> falls back to uncompressed RGBA8.
        val noneSupported = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = true,
            isSupported = { false },
        )
        assertEquals(TerrainPbrArrayFormatProfile.uncompressed(supportsSrgb8A8 = false), noneSupported)
    }

    @Test
    fun compressedTerrainPbrArrayByteAccountingReducesVramByFourX() {
        val levels512 = resolveTerrainPbrArrayMipLevels(512)
        val levels256 = resolveTerrainPbrArrayMipLevels(256)
        assertEquals(10, levels512)
        assertEquals(9, levels256)

        val uncompressedOneArray = computeTerrainPbrArrayTextureBytes(
            dim = 512,
            levels = levels512,
            format = TexturePixelFormat.RGBA8,
        )
        val astcOneArray = computeTerrainPbrArrayTextureBytes(
            dim = 512,
            levels = levels512,
            format = TexturePixelFormat.ASTC_4X4,
        )
        val etc2OneArray = computeTerrainPbrArrayTextureBytes(
            dim = 512,
            levels = levels512,
            format = TexturePixelFormat.ETC2_EAC_RGBA8,
        )
        val eacRg11OneArray512 = computeTerrainPbrArrayTextureBytes(
            dim = 512,
            levels = levels512,
            format = TexturePixelFormat.EAC_RG11,
        )
        val eacRg11OneArray256 = computeTerrainPbrArrayTextureBytes(
            dim = 256,
            levels = levels256,
            format = TexturePixelFormat.EAC_RG11,
        )

        // 512x512 10-mip 4-layer RGBA8 = 5,592,400 bytes per array (22,369,600 bytes / ~21.33 MiB for 4 arrays).
        assertEquals(5_592_400L, uncompressedOneArray)
        assertEquals(22_369_600L, uncompressedOneArray * 4L)

        // 512x512 10-mip 4-layer ASTC 4x4, ETC2 EAC, or EAC_RG11 = 1,398,208 bytes per array (5,592,832 bytes / ~5.33 MiB for 4 arrays).
        assertEquals(1_398_208L, astcOneArray)
        assertEquals(astcOneArray, etc2OneArray)
        assertEquals(1_398_208L, eacRg11OneArray512)
        assertEquals(349_632L, eacRg11OneArray256)
        assertEquals(5_592_832L, astcOneArray * 4L)
        assertTrue(
            "4 compressed arrays (${astcOneArray * 4L}) should be ~4x smaller than 4 uncompressed arrays (${uncompressedOneArray * 4L})",
            astcOneArray * 4L < uncompressedOneArray * 4L / 3L,
        )

        // Verify TerrainPbrArrayUploader reports exact compressed estimatedGpuBytes when all 4 arrays (including EAC_RG11 normal) are resident.
        val astcProfile = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = true,
            isSupported = { fmt ->
                fmt == Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4 ||
                    fmt == Texture.InternalFormat.RGBA_ASTC_4x4 ||
                    fmt == Texture.InternalFormat.EAC_RG11
            },
        )
        assertEquals(TexturePixelFormat.EAC_RG11, astcProfile.normalFormat)
        val nextId = AtomicInteger(0)
        val uploader = TerrainPbrArrayUploader<String>(
            dim = 512,
            supportsRgba8Mipmaps = true,
            formatProfile = astcProfile,
            createTexture = { _, _ -> error("Uncompressed createTexture must not be called when all 4 arrays are compressed") },
            createCompressedTexture = { _, _, _, _, _ -> "compressed-${nextId.incrementAndGet()}" },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, onComplete -> onComplete.run() },
            uploadCompressedSlice = { _, _, _, _, _, _, _, _, _, _, _, onComplete -> onComplete.run() },
            generateMipmaps = { error("generateMipmaps must not be called for compressed or explicit-mip arrays") },
            destroyTexture = {},
        )
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 1024 * 1024, maxTotalRetainedBytes = 4 * 1024 * 1024)
        val dummyMip = PooledMipBuffer(
            level = 0,
            width = 512,
            height = 512,
            sizeInBytes = 16,
            buffer = pool.acquire(16),
            pool = pool,
        )
        val compressedSlice = TerrainPreparedSlice.Compressed(
            CompressedTerrainSlice(
                dim = 512,
                format = TexturePixelFormat.ASTC_4X4,
                mipLevels = listOf(dummyMip),
            ),
        )
        val dummyNormalMip = PooledMipBuffer(
            level = 0,
            width = 512,
            height = 512,
            sizeInBytes = 16,
            buffer = pool.acquire(16),
            pool = pool,
        )
        val compressedNormalSlice = TerrainPreparedSlice.Compressed(
            CompressedTerrainSlice(
                dim = 512,
                format = TexturePixelFormat.EAC_RG11,
                mipLevels = listOf(dummyNormalMip),
            ),
        )
        val dummyNormalMip256 = PooledMipBuffer(
            level = 0,
            width = 256,
            height = 256,
            sizeInBytes = 16,
            buffer = pool.acquire(16),
            pool = pool,
        )
        val compressedNormalSlice256 = TerrainPreparedSlice.Compressed(
            CompressedTerrainSlice(
                dim = 256,
                format = TexturePixelFormat.EAC_RG11,
                mipLevels = listOf(dummyNormalMip256),
            ),
        )
        try {
            uploader.uploadDetailPreparedSlice(0, compressedSlice)
            assertEquals(astcOneArray, uploader.estimatedGpuBytes)
            uploader.uploadNormalPreparedSlice(0, compressedNormalSlice)
            assertEquals(astcOneArray + eacRg11OneArray512, uploader.estimatedGpuBytes)
            uploader.uploadMrPreparedSlice(0, compressedSlice)
            assertEquals(astcOneArray * 2L + eacRg11OneArray512, uploader.estimatedGpuBytes)
            uploader.uploadEmissivePreparedSlice(0, compressedSlice)
            assertEquals(astcOneArray * 3L + eacRg11OneArray512, uploader.estimatedGpuBytes)
            uploader.flushDirtyMipmaps()

            // Verify 256x256 CONSTRAINED tier normal array reports 349,632 bytes under EAC_RG11.
            uploader.destroy()
            uploader.updateDimension(256)
            uploader.uploadNormalPreparedSlice(0, compressedNormalSlice256)
            assertEquals(349_632L, uploader.estimatedGpuBytes)
        } finally {
            compressedSlice.slice.releaseAll()
            compressedNormalSlice.slice.releaseAll()
            compressedNormalSlice256.slice.releaseAll()
            uploader.destroy()
            pool.clear()
        }
    }

    @Test
    fun sliceCacheCompressesOffThreadAndCompositesMrOcclusionIntoPooledStagingBuffers() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 65536)
        val recordedUsages = mutableListOf<TextureUsage>()
        val recordedInputs = mutableListOf<ByteArray>()
        val cache = TerrainPbrSliceCache(
            dim = 8,
            maxEntries = 8,
            blockCompressor = fakeBlockCompressor(recordedUsages, recordedInputs),
            stagingPool = pool,
        )
        try {
            // 1. Compress detail slice off-thread into ASTC 4x4 full mip chain (8, 4, 2, 1 -> 4 levels).
            assertNull(
                cache.requestOrGetPrepared(
                    id = uuidA,
                    format = TexturePixelFormat.ASTC_4X4,
                    usage = TextureUsage.SRGB_COLOR,
                    fetch = { solidTextureData(200, 100, 50, 255, dim = 8) },
                ),
            )
            runBlocking { withTimeout(5_000L) { cache.awaitIdle() } }

            val preparedDetail = cache.requestOrGetPrepared(
                id = uuidA,
                format = TexturePixelFormat.ASTC_4X4,
                usage = TextureUsage.SRGB_COLOR,
                fetch = { error("Cached prepared slice must not reload") },
            )
            assertNotNull(preparedDetail)
            val compressedDetail = preparedDetail as TerrainPreparedSlice.Compressed
            assertEquals(TexturePixelFormat.ASTC_4X4, compressedDetail.slice.format)
            assertEquals(4, compressedDetail.slice.mipLevels.size)
            assertEquals(listOf(TextureUsage.SRGB_COLOR), recordedUsages)

            // Ref-count sharing across 2 layers: retaining + releasing does not recycle until cache evicts too.
            val sharedBuf = compressedDetail.slice.mipLevels[0].retainDuplicate()
            assertNotNull(sharedBuf)
            assertEquals(64, sharedBuf!!.remaining())
            assertEquals(0L, pool.pooledBytes)
            compressedDetail.slice.mipLevels[0].release()
            assertEquals(0L, pool.pooledBytes)

            // 2. Composite MR (G=180, B=40) + Occlusion (R=90) into .a channel off-thread and compress as ETC2 EAC RGBA8.
            val mrTexId = UUID.fromString("12121212-0000-0000-0000-000000000001")
            val occTexId = UUID.fromString("12121212-0000-0000-0000-000000000002")
            val mrAndOccTextures = mapOf(
                mrTexId to solidTextureData(255, 180, 40, 255, dim = 8),
                occTexId to solidTextureData(90, 12, 34, 255, dim = 8),
            )
            assertNull(
                cache.requestOrGetCompositedMr(
                    mrId = mrTexId,
                    occId = occTexId,
                    format = TexturePixelFormat.ETC2_EAC_RGBA8,
                    fetch = { id -> mrAndOccTextures[id] },
                ),
            )
            runBlocking { withTimeout(5_000L) { cache.awaitIdle() } }

            val preparedMr = cache.requestOrGetCompositedMr(
                mrId = mrTexId,
                occId = occTexId,
                format = TexturePixelFormat.ETC2_EAC_RGBA8,
                fetch = { error("Cached composited MR must not reload") },
            )
            assertNotNull(preparedMr)
            assertTrue(preparedMr is TerrainPreparedSlice.Compressed)
            assertEquals(TextureUsage.LINEAR_DATA, recordedUsages.last())

            // Verify composited input passed to the compressor has MR's G/B and Occ's R in alpha.
            val compositedInput = recordedInputs.last()
            assertEquals(8 * 8 * 4, compositedInput.size)
            assertEquals(255.toByte(), compositedInput[0])
            assertEquals(180.toByte(), compositedInput[1])
            assertEquals(40.toByte(), compositedInput[2])
            assertEquals(90.toByte(), compositedInput[3])

            // 3. Evicting prepared entries releases all pooled staging buffers back to the pool.
            cache.evictPrepared(
                setOf(
                    PreparedTerrainSliceKey(uuidA, null, TexturePixelFormat.ASTC_4X4, TextureUsage.SRGB_COLOR),
                    PreparedTerrainSliceKey(mrTexId, occTexId, TexturePixelFormat.ETC2_EAC_RGBA8, TextureUsage.LINEAR_DATA),
                ),
            )
            assertEquals(0, cache.readyPreparedCount)
            assertTrue("Evicted compressed mip buffers must be returned to NativeBufferPool", pool.pooledBytes > 0L)
        } finally {
            cache.clear()
            pool.clear()
        }
    }

    @Test
    fun terrainPbrArrayUploaderUploadsEveryCompressedMipWithoutGenerateMipmapsAndFallsBackCleanly() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 65536)
        val astcProfile = selectTerrainPbrArrayFormatProfile(
            compressorAvailable = true,
            isSupported = { fmt ->
                fmt == Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4 ||
                    fmt == Texture.InternalFormat.RGBA_ASTC_4x4
            },
        )

        data class CompressedUploadCall(
            val tex: String,
            val level: Int,
            val layer: Int,
            val width: Int,
            val height: Int,
            val format: TexturePixelFormat,
            val srgb: Boolean,
            val byteSize: Int,
        )

        val compressedCalls = mutableListOf<CompressedUploadCall>()
        val pendingCallbacks = mutableListOf<Runnable>()
        val generateMipmapCalls = mutableListOf<String>()
        val createdCompressed = mutableListOf<Triple<Int, Int, TexturePixelFormat>>()

        val uploader = TerrainPbrArrayUploader<String>(
            dim = 8,
            supportsRgba8Mipmaps = true,
            formatProfile = astcProfile,
            createTexture = { _, _ -> error("Uncompressed createTexture must not be called for ASTC profile") },
            createCompressedTexture = { dim, levels, format, _, _ ->
                createdCompressed.add(Triple(dim, levels, format))
                "tex-${createdCompressed.size}"
            },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, _ -> error("Uncompressed uploadSlice must not be called") },
            uploadCompressedSlice = { tex, layer, level, w, h, _, format, srgb, _, byteSize, _, onComplete ->
                compressedCalls.add(CompressedUploadCall(tex, level, layer, w, h, format, srgb, byteSize))
                pendingCallbacks.add(onComplete)
            },
            generateMipmaps = { tex -> generateMipmapCalls.add(tex) },
            destroyTexture = {},
        )

        val cache = TerrainPbrSliceCache(
            dim = 8,
            maxEntries = 4,
            blockCompressor = fakeBlockCompressor(),
            stagingPool = pool,
        )
        try {
            assertNull(
                cache.requestOrGetPrepared(
                    id = uuidA,
                    format = TexturePixelFormat.ASTC_4X4,
                    usage = TextureUsage.SRGB_COLOR,
                    fetch = { solidTextureData(120, 140, 160, 255, dim = 8) },
                ),
            )
            runBlocking { withTimeout(5_000L) { cache.awaitIdle() } }
            val prepared = cache.requestOrGetPrepared(
                id = uuidA,
                format = TexturePixelFormat.ASTC_4X4,
                usage = TextureUsage.SRGB_COLOR,
                fetch = { null },
            )!!

            // Upload the same prepared slice to two layers before evicting from cache.
            uploader.uploadDetailPreparedSlice(0, prepared)
            uploader.uploadDetailPreparedSlice(2, prepared)
            uploader.flushDirtyMipmaps()

            assertEquals(listOf(Triple(8, 4, TexturePixelFormat.ASTC_4X4)), createdCompressed)
            assertTrue("generateMipmaps must never be invoked on compressed arrays", generateMipmapCalls.isEmpty())
            assertEquals(8, compressedCalls.size)
            assertEquals(listOf(0, 1, 2, 3, 0, 1, 2, 3), compressedCalls.map { it.level })
            assertEquals(listOf(8, 4, 2, 1, 8, 4, 2, 1), compressedCalls.map { it.width })
            assertEquals(listOf(0, 0, 0, 0, 2, 2, 2, 2), compressedCalls.map { it.layer })
            assertTrue(compressedCalls.all { it.format == TexturePixelFormat.ASTC_4X4 && it.srgb })

            // Evict from cache while GPU upload callbacks are still in flight -> buffers stay alive until callbacks run.
            cache.evictPrepared(
                setOf(PreparedTerrainSliceKey(uuidA, null, TexturePixelFormat.ASTC_4X4, TextureUsage.SRGB_COLOR)),
            )
            assertEquals(0L, pool.pooledBytes)

            // Completing all GPU upload callbacks recycles all 4 mip staging buffers cleanly.
            for (cb in pendingCallbacks) {
                cb.run()
            }
            assertTrue("All mip staging buffers must return to pool after upload callbacks", pool.pooledBytes >= 4L * 64L)
        } finally {
            cache.clear()
            uploader.destroy()
            pool.clear()
        }

        // Uncompressed fallback: uploads RGBA8 slice and generates mipmaps on flushDirtyMipmaps().
        val uncompressedUploads = mutableListOf<Int>()
        val uncompressedMipGens = mutableListOf<String>()
        val fallbackUploader = TerrainPbrArrayUploader<String>(
            dim = 8,
            supportsRgba8Mipmaps = true,
            formatProfile = TerrainPbrArrayFormatProfile.uncompressed(supportsSrgb8A8 = true),
            createTexture = { _, _ -> "rgba8-detail" },
            bindTexture = { _, _ -> },
            uploadSlice = { _, layer, _, _, _, _, _, onComplete ->
                uncompressedUploads.add(layer)
                onComplete.run()
            },
            generateMipmaps = { tex -> uncompressedMipGens.add(tex) },
            destroyTexture = {},
        )
        try {
            fallbackUploader.uploadDetailPreparedSlice(1, TerrainPreparedSlice.Uncompressed(8, ByteArray(8 * 8 * 4)))
            fallbackUploader.flushDirtyMipmaps()
            assertEquals(listOf(0, 1, 2, 3, 1), uncompressedUploads)
            assertEquals(listOf("rgba8-detail"), uncompressedMipGens)
        } finally {
            fallbackUploader.destroy()
        }
    }
}
