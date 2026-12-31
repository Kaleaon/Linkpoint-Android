package app.linkpoint.viewer.world.gles

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.AvatarLoadingSilhouetteMode
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedAvatarRevealCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin JVM unit tests verifying region-scoped GLES draw items, pending texture indexing,
 * incremental cache patching, scratch splicing, and root-only pass filters when root and
 * neighboring simulators assign colliding numeric `localId` values.
 */
class GlesRegionScopedDrawItemsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private companion object {
        const val ROOT_HANDLE = 0L
        const val NEIGHBOR_EAST_HANDLE = 0x0000_0100_0000_0100L
        const val NEIGHBOR_NORTH_HANDLE = 0x0000_0100_0000_0200L
        const val SHARED_LOCAL_ID = 42L
        const val WHITE_TEX = 1
    }

    private fun drawItem(
        localId: Long,
        regionHandle: Long = ROOT_HANDLE,
        mesh: String = "mesh_${regionHandle}_$localId",
        textureGlId: Int = WHITE_TEX,
        isTransparent: Boolean = false,
        transmissionFactor: Float = 0f,
        distSq: Float = 16f,
        castShadows: Boolean = regionHandle == ROOT_HANDLE,
        reflectionOnly: Boolean = false,
        isMirror: Boolean = false,
        diffuseTextureId: UUID? = null,
        diffuseAlphaPolicy: GlesDiffuseAlphaPolicy = GlesDiffuseAlphaPolicy.FIXED,
        isSilhouette: Boolean = false,
        silhouettePulsePhase: Float = 0f,
        silhouetteRevealHeight: Float = -1_000_000f,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = mesh,
        modelMatrix = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
            this[12] = 10f
            this[13] = 10f
            this[14] = 25f
        },
        textureGlId = textureGlId,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        colorA = if (isTransparent) 0.5f else 1f,
        isTransparent = isTransparent,
        distSq = distSq,
        isPbr = transmissionFactor > 0f,
        transmissionFactor = transmissionFactor,
        diffuseTextureId = diffuseTextureId,
        diffuseAlphaPolicy = diffuseAlphaPolicy,
        isMirror = isMirror,
        isSilhouette = isSilhouette,
        silhouettePulsePhase = silhouettePulsePhase,
        silhouetteRevealHeight = silhouetteRevealHeight,
        castShadows = castShadows,
        reflectionOnly = reflectionOnly,
        regionHandle = regionHandle,
    )

    @Test
    fun pendingTextureIndexTracksCollidingRootAndNeighborKeysIndependently() {
        val index = GlesPendingTextureIndex()
        val rootTex = UUID.randomUUID()
        val neighborTex = UUID.randomUUID()
        val sharedTex = UUID.randomUUID()
        val rootKey = RegionObjectKey(ROOT_HANDLE, SHARED_LOCAL_ID)
        val eastKey = RegionObjectKey(NEIGHBOR_EAST_HANDLE, SHARED_LOCAL_ID)
        val northKey = RegionObjectKey(NEIGHBOR_NORTH_HANDLE, SHARED_LOCAL_ID)

        index.record(rootTex, rootKey)
        index.record(neighborTex, eastKey)
        index.record(sharedTex, rootKey)
        index.record(sharedTex, eastKey)
        index.record(sharedTex, northKey)

        // Neighbor texture upload affects only the east neighbor key, never root.
        val affected = HashSet<RegionObjectKey>()
        assertTrue(index.collectAffectedObjects(setOf(neighborTex), affected))
        assertEquals(setOf(eastKey), affected)

        // Shared texture upload returns all three distinct region keys.
        affected.clear()
        assertTrue(index.collectAffectedObjects(setOf(sharedTex), affected))
        assertEquals(setOf(rootKey, eastKey, northKey), affected)

        // Recorded upload notifications preserve region handles.
        affected.clear()
        index.recordUploadedTexture(neighborTex)
        assertTrue(index.collectRecordedUploads(affected))
        assertEquals(setOf(eastKey), affected)

        // Clearing the root object leaves neighbor entries completely intact.
        index.clearObject(rootKey)
        affected.clear()
        assertFalse(index.collectAffectedObjects(setOf(rootTex), affected))
        assertTrue(index.collectAffectedObjects(setOf(neighborTex, sharedTex), affected))
        assertEquals(setOf(eastKey, northKey), affected)

        // Clearing one neighbor leaves the other neighbor intact.
        index.clearObject(eastKey)
        affected.clear()
        assertFalse(index.collectAffectedObjects(setOf(neighborTex), affected))
        assertTrue(index.collectAffectedObjects(setOf(sharedTex), affected))
        assertEquals(setOf(northKey), affected)
    }

    @Test
    fun replaceObjectItemsPatchesNeighborWithoutClobberingCollidingRootAcrossAllBuckets() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val rootOpaque = drawItem(localId = SHARED_LOCAL_ID, regionHandle = ROOT_HANDLE, mesh = "root_opaque", textureGlId = 100)
        val eastOpaque = drawItem(localId = SHARED_LOCAL_ID, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_opaque", textureGlId = WHITE_TEX)
        val rootTrans = drawItem(localId = SHARED_LOCAL_ID, regionHandle = ROOT_HANDLE, mesh = "root_trans", textureGlId = 101, isTransparent = true, distSq = 20f)
        val eastTrans = drawItem(localId = SHARED_LOCAL_ID, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_trans", textureGlId = 102, isTransparent = true, distSq = 30f)
        val rootGlass = drawItem(localId = SHARED_LOCAL_ID, regionHandle = ROOT_HANDLE, mesh = "root_glass", textureGlId = 103, transmissionFactor = 0.8f, distSq = 25f)
        val eastGlass = drawItem(localId = SHARED_LOCAL_ID, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_glass", textureGlId = 104, transmissionFactor = 0.8f, distSq = 35f)

        val buckets = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            listOf(rootOpaque, eastOpaque, rootTrans, eastTrans, rootGlass, eastGlass)
        }
        assertEquals(2, buckets.opaque.size)
        assertEquals(2, buckets.transmissive.size)
        assertEquals(2, buckets.transparent.size)

        // Patch neighbor object in place (texture finishes uploading, keeps castShadows = false).
        val patchedEastOpaque = eastOpaque.copy(textureGlId = 250, castShadows = false)
        val patchedEastTrans = eastTrans.copy(textureGlId = 251, castShadows = false)
        val patchedEastGlass = eastGlass.copy(textureGlId = 252, castShadows = false)
        assertTrue(
            cache.replaceObjectItems(
                RegionObjectKey(NEIGHBOR_EAST_HANDLE, SHARED_LOCAL_ID),
                listOf(patchedEastOpaque, patchedEastTrans, patchedEastGlass),
            ),
        )

        // Neighbor items updated; colliding root items completely untouched.
        assertEquals(2, buckets.opaque.size)
        assertEquals(100, buckets.opaque.single { it.regionHandle == ROOT_HANDLE }.textureGlId)
        assertTrue(buckets.opaque.single { it.regionHandle == ROOT_HANDLE }.castShadows)
        assertEquals(250, buckets.opaque.single { it.regionHandle == NEIGHBOR_EAST_HANDLE }.textureGlId)
        assertFalse(buckets.opaque.single { it.regionHandle == NEIGHBOR_EAST_HANDLE }.castShadows)

        assertEquals(101, buckets.transparent.single { it.regionHandle == ROOT_HANDLE }.textureGlId)
        assertEquals(251, buckets.transparent.single { it.regionHandle == NEIGHBOR_EAST_HANDLE }.textureGlId)

        assertEquals(103, buckets.transmissive.single { it.regionHandle == ROOT_HANDLE }.textureGlId)
        assertEquals(252, buckets.transmissive.single { it.regionHandle == NEIGHBOR_EAST_HANDLE }.textureGlId)

        // Evicting the neighbor object removes only neighbor items and texture refs, preserving root.
        assertTrue(cache.replaceObjectItems(RegionObjectKey(NEIGHBOR_EAST_HANDLE, SHARED_LOCAL_ID), emptyList()))
        assertEquals(listOf(rootOpaque), buckets.opaque)
        assertEquals(listOf(rootGlass), buckets.transmissive)
        assertEquals(listOf(rootTrans), buckets.transparent)
        assertTrue(cache.isTextureReferenced(100))
        assertTrue(cache.isTextureReferenced(101))
        assertTrue(cache.isTextureReferenced(103))
        assertFalse(cache.isTextureReferenced(250))
        assertFalse(cache.isTextureReferenced(251))
        assertFalse(cache.isTextureReferenced(252))
    }

    @Test
    fun spliceObjectItemsInScratchMatchesBothRegionHandleAndLocalId() {
        val rootItem = drawItem(localId = SHARED_LOCAL_ID, regionHandle = ROOT_HANDLE, mesh = "root", textureGlId = 10)
        val eastItem0 = drawItem(localId = SHARED_LOCAL_ID, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_0", textureGlId = WHITE_TEX)
        val eastItem1 = drawItem(localId = SHARED_LOCAL_ID, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_1", textureGlId = WHITE_TEX)
        val northItem = drawItem(localId = SHARED_LOCAL_ID, regionHandle = NEIGHBOR_NORTH_HANDLE, mesh = "north", textureGlId = 30)
        val scratch = mutableListOf(rootItem, eastItem0, eastItem1, northItem)

        val eastPatched = eastItem0.copy(mesh = "east_uploaded", textureGlId = 200, castShadows = false)
        spliceObjectItemsInScratch(
            scratchItems = scratch,
            key = RegionObjectKey(NEIGHBOR_EAST_HANDLE, SHARED_LOCAL_ID),
            newItems = listOf(eastPatched),
        )

        assertEquals(3, scratch.size)
        assertEquals(rootItem, scratch.single { it.regionHandle == ROOT_HANDLE })
        assertEquals(eastPatched, scratch.single { it.regionHandle == NEIGHBOR_EAST_HANDLE })
        assertEquals(northItem, scratch.single { it.regionHandle == NEIGHBOR_NORTH_HANDLE })
        assertFalse(scratch.single { it.regionHandle == NEIGHBOR_EAST_HANDLE }.castShadows)
    }

    @Test
    fun passFiltersScopeRootOnlyLocalIdSetsToRegionHandleZero() {
        val rootItem = drawItem(localId = SHARED_LOCAL_ID, regionHandle = ROOT_HANDLE, mesh = "root")
        val neighborItem = drawItem(localId = SHARED_LOCAL_ID, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "neighbor")
        val items = listOf(rootItem, neighborItem)
        val out = ArrayList<GlesDrawItem<String>>()

        // Main pass: root localId in reflectionOnlyLocalIds hides only the root item, never the colliding neighbor.
        val mainFiltered = filterDrawItemsForMainPass(
            items = items,
            reflectionOnlyLocalIds = setOf(SHARED_LOCAL_ID),
            out = out,
        )
        assertEquals(listOf(neighborItem), mainFiltered)

        // Water reflection pass: root localId in allReflectionOnlyLocalIds (but not water reflectionOnlyLocalIds)
        // excludes only the root item while keeping the colliding neighbor.
        val waterFiltered = filterOpaqueDrawItemsForReflectionPass(
            opaqueItems = items,
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = out,
            allReflectionOnlyLocalIds = setOf(SHARED_LOCAL_ID),
        )
        assertEquals(listOf(neighborItem), waterFiltered)

        // Planar mirror pass: root localId in allReflectionOnlyLocalIds (not planarMirrorOnlyLocalIds)
        // excludes only the root item while keeping the colliding neighbor.
        val mirrorFiltered = GlesPlanarMirrorPass.filterOpaqueDrawItemsForMirrorPass(
            opaqueItems = items,
            out = out,
            frustumCuller = null,
            allReflectionOnlyLocalIds = setOf(SHARED_LOCAL_ID),
            planarMirrorOnlyLocalIds = emptySet(),
        )
        assertEquals(listOf(neighborItem), mirrorFiltered)

        // Local reflection probe pass: root localId in allReflectionOnlyLocalIds (not localProbeOnlyLocalIds)
        // excludes only the root item while keeping the colliding neighbor.
        val probeFiltered = GlesPlanarMirrorPass.filterOpaqueDrawItemsForLocalProbePass(
            opaqueItems = items,
            out = out,
            probeVolume = null,
            allReflectionOnlyLocalIds = setOf(SHARED_LOCAL_ID),
            localProbeOnlyLocalIds = emptySet(),
        )
        assertEquals(listOf(neighborItem), probeFiltered)
    }

    @Test
    fun rebindPendingResidentTexturesScopesTransparentCallbackByRegionHandle() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val alphaTex = UUID.randomUUID()
        val rootItem = drawItem(
            localId = SHARED_LOCAL_ID,
            regionHandle = ROOT_HANDLE,
            textureGlId = WHITE_TEX,
            diffuseTextureId = alphaTex,
            diffuseAlphaPolicy = GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA,
        )
        val neighborItem = drawItem(
            localId = SHARED_LOCAL_ID,
            regionHandle = NEIGHBOR_EAST_HANDLE,
            textureGlId = WHITE_TEX,
            diffuseTextureId = alphaTex,
            diffuseAlphaPolicy = GlesDiffuseAlphaPolicy.BLEND_ON_ALPHA,
        )
        val _ = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            listOf(rootItem, neighborItem)
        }

        val rootOnlyCallbacks = ArrayList<Long>()
        val regionCallbacks = ArrayList<RegionObjectKey>()
        val requiresRebuild = cache.rebindPendingResidentTextures(
            whiteTextureId = WHITE_TEX,
            resolveBinding = { id, _ ->
                if (id == alphaTex) {
                    GlesResolvedTextureBinding(
                        glId = 500,
                        isTopDown = false,
                        hasAlpha = true,
                        isFullyTransparent = false,
                        isSrgb = true,
                    )
                } else {
                    null
                }
            },
            onItemBecameTransparent = { rootOnlyCallbacks += it },
            onRegionItemBecameTransparent = { regionHandle, localId ->
                regionCallbacks += RegionObjectKey(regionHandle, localId)
            },
        )
        assertFalse(requiresRebuild)
        assertEquals(listOf(SHARED_LOCAL_ID), rootOnlyCallbacks)
        assertEquals(
            setOf(
                RegionObjectKey(ROOT_HANDLE, SHARED_LOCAL_ID),
                RegionObjectKey(NEIGHBOR_EAST_HANDLE, SHARED_LOCAL_ID),
            ),
            regionCallbacks.toSet(),
        )
    }

    @Test
    fun neighborItemNeverReadsCollidingRootAvatarRevealSnapshot() {
        val coordinator = SharedAvatarRevealCoordinator()
        val loadingSnap = coordinator.updateAvatar(
            avatarLocalId = SHARED_LOCAL_ID,
            nowMs = 1_000L,
            worldPosZ = 25f,
            avatarScaleZ = 1.8f,
            hasPendingBodyTextures = true,
            hasPendingRiggedAttachments = false,
            isJellyDolled = false,
            mode = AvatarLoadingSilhouetteMode.FRESNEL_REVEAL,
            batterySaverEnabled = false,
            governorTier = AdaptiveFrameGovernor.BudgetTier.FULL,
        )
        assertTrue(loadingSnap.showSilhouette)

        val neighborItem = drawItem(
            localId = SHARED_LOCAL_ID,
            regionHandle = NEIGHBOR_EAST_HANDLE,
            isSilhouette = true,
            silhouettePulsePhase = 0.25f,
            silhouetteRevealHeight = 42f,
        )
        val out = FloatArray(3)
        val liveSnap = if (neighborItem.regionHandle == 0L) {
            coordinator.snapshotFor(neighborItem.localId)
        } else {
            SharedAvatarRevealCoordinator.READY_SNAPSHOT
        }
        resolveLiveGlesSilhouetteUniforms(neighborItem, liveSnap, out)
        assertEquals(0.25f, out[1], 1e-5f)
        assertEquals(42f, out[2], 1e-5f)
    }
}
