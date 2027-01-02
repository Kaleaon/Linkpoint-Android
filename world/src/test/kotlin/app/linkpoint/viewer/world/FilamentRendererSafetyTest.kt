package app.linkpoint.viewer.world

import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.resolveGlesClearColor
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.OrmRepackResult
import app.linkpoint.viewer.world.shared.PackedClearcoatResult
import app.linkpoint.viewer.world.shared.PackedSheenResult
import app.linkpoint.viewer.world.shared.PackedSpecularResult
import app.linkpoint.viewer.world.shared.PackedTransmissionThicknessResult
import app.linkpoint.viewer.world.shared.SplitClearcoatKey
import app.linkpoint.viewer.world.shared.SplitSheenKey
import app.linkpoint.viewer.world.shared.SplitSpecularKey
import app.linkpoint.viewer.world.shared.SplitTransmissionThicknessKey
import com.google.android.filament.LightManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Unit tests covering the three fatal Filament 1.81.0 renderer crash paths:
 * 1. Premature `MaterialInstance` destruction while still bound to a renderable primitive
 *    (Issues #53 & #48 — `RenderableManager.getMaterialInstanceAt` returns fresh Java wrappers,
 *    so active-set matching must use native handles `Long` across all `getPrimitiveCount(ri)` slots).
 * 2. Invalid `Texture` still bound to a `MaterialInstance` on `commit()` (Issue #38 — rebinding
 *    all live and retired slots to a replacement or placeholder before `engine.destroyTexture`).
 * 3. `ArrayIndexOutOfBoundsException` in `WorldRenderer.syncSunShadows` (Issue #49 — Filament's
 *    `LightManager.ShadowOptions.setCascadeSplitPositions(float[])` always reads indices `0..2`).
 */
class FilamentRendererSafetyTest {

    private class FakeMaterialInstance(
        val label: String,
        var nativeHandle: Long,
        val params: MutableMap<String, Any> = LinkedHashMap(),
    )

    private data class FakeTexture(val name: String, var nativeHandle: Long)

    private data class FakeBoundSlot(
        val instance: FakeMaterialInstance,
        val cacheKey: String,
        val textureParam: String,
        val useFlagParam: String?,
    )

    private fun loadPackage(moduleDir: String, packageName: String, symbolName: String? = null): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName, symbolName = symbolName)

    // ---- 1. MaterialInstance retirement & reclamation (Issues #53 & #48) -----------------------

    @Test
    fun `reclaimUnused preserves retired MaterialInstance bound to any renderable primitive index`() {
        // Simulate a multi-primitive renderable (e.g. 8 faces, indices 0..7) where index 7 holds
        // a retired prim_blend MaterialInstance (native handle 0xBEEF_0007).
        val retiredBoundAtIndex7 = FakeMaterialInstance("prim_blend#7", nativeHandle = 0xBEEF_0007L)
        val retiredBoundAtIndex0 = FakeMaterialInstance("prim_blend#0", nativeHandle = 0xBEEF_0000L)
        val retiredUnreferenced = FakeMaterialInstance("prim_blend#unused", nativeHandle = 0xDEAD_0001L)

        // Simulate Filament's RenderableManager.getMaterialInstanceAt(ri, i) returning brand-new
        // wrapper objects with the SAME native handles (different Java identity).
        val freshWrappersFromRenderable = listOf(
            FakeMaterialInstance("wrapper_idx0", nativeHandle = 0xBEEF_0000L),
            FakeMaterialInstance("wrapper_idx1", nativeHandle = 0xAAAA_0001L),
            FakeMaterialInstance("wrapper_idx2", nativeHandle = 0xAAAA_0002L),
            FakeMaterialInstance("wrapper_idx3", nativeHandle = 0xAAAA_0003L),
            FakeMaterialInstance("wrapper_idx4", nativeHandle = 0xAAAA_0004L),
            FakeMaterialInstance("wrapper_idx5", nativeHandle = 0xAAAA_0005L),
            FakeMaterialInstance("wrapper_idx6", nativeHandle = 0xAAAA_0006L),
            FakeMaterialInstance("wrapper_idx7", nativeHandle = 0xBEEF_0007L),
        )
        assertFalse(
            "Wrappers must be distinct Java objects to reproduce Filament getMaterialInstanceAt semantics",
            freshWrappersFromRenderable[7] === retiredBoundAtIndex7,
        )

        val activeHandles = freshWrappersFromRenderable.map { it.nativeHandle }.toSet()
        val retired = mutableListOf(retiredBoundAtIndex7, retiredBoundAtIndex0, retiredUnreferenced)
        val destroyed = mutableListOf<FakeMaterialInstance>()

        val reclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = activeHandles,
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed.add(it)
                true
            },
        )

        assertEquals(1, reclaimed)
        assertEquals(listOf(retiredUnreferenced), destroyed)
        assertTrue("prim_blend bound at index 7 must NOT be destroyed", retiredBoundAtIndex7 in retired)
        assertTrue("prim_blend bound at index 0 must NOT be destroyed", retiredBoundAtIndex0 in retired)
        assertFalse("Unreferenced retired instance must be removed", retiredUnreferenced in retired)
    }

    @Test
    fun `reclaimUnused purges already-destroyed zero-handle retired entries without double-destroying`() {
        val alreadyDestroyed = FakeMaterialInstance("stale", nativeHandle = 0L)
        val stillBound = FakeMaterialInstance("active", nativeHandle = 0x1234L)
        val retired = mutableListOf(alreadyDestroyed, stillBound)
        val removed = mutableListOf<FakeMaterialInstance>()
        val destroyed = mutableListOf<FakeMaterialInstance>()

        val reclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = setOf(0x1234L),
            nativeObjectOf = { it.nativeHandle },
            onRemoveRetired = { removed.add(it) },
            onDestroy = {
                destroyed.add(it)
                true
            },
        )

        assertEquals(0, reclaimed)
        assertEquals(listOf(alreadyDestroyed), removed)
        assertTrue("Already-destroyed instance must not be passed to destroyMaterialInstance", destroyed.isEmpty())
        assertEquals(listOf(stillBound), retired)
    }

    @Test
    fun `reclaimUnused keeps instance retired when native destroy is refused`() {
        // Issue #71: destroyMaterialInstance throws when the instance is still bound
        // to a renderable the active-set scan missed. The refusal must keep the
        // instance retired (and its tracking intact) for a later pass, not crash.
        val stillInUse = FakeMaterialInstance("prim_lit#in-use", nativeHandle = 0xABCD_0001L)
        val free = FakeMaterialInstance("prim_lit#free", nativeHandle = 0xABCD_0002L)
        val retired = mutableListOf(stillInUse, free)
        val removed = mutableListOf<FakeMaterialInstance>()

        val reclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = emptySet(),
            nativeObjectOf = { it.nativeHandle },
            onRemoveRetired = { removed.add(it) },
            onDestroy = { it !== stillInUse },
        )

        assertEquals(1, reclaimed)
        assertEquals(listOf(stillInUse), retired)
        assertEquals("Tracking purge runs only for instances actually destroyed", listOf(free), removed)

        // Once it detaches, the next pass destroys it.
        val secondPass = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = emptySet(),
            nativeObjectOf = { it.nativeHandle },
            onDestroy = { true },
        )
        assertEquals(1, secondPass)
        assertTrue(retired.isEmpty())
    }

    @Test
    fun `reclaimUnused protects retired materials held by preparedStaticCandidateCache until cleared`() {
        val cachedMaterial = FakeMaterialInstance("static_cached#0", nativeHandle = 0xCAFE_1001L)
        val unreferencedMaterial = FakeMaterialInstance("static_unused#1", nativeHandle = 0xCAFE_1002L)
        val cache = PreparedStaticCandidateCache<List<FakeMaterialInstance>>()
        val fp = StaticCandidateInputFingerprint(
            sig = 42,
            meshLod = "high",
            castShadows = true,
            targetDim = 512,
            allowSecondaryMaps = true,
            secondaryTargetMaxDimension = 256,
            allowLitBlend = true,
            allowTwoPassBlend = true,
            pbrMaterialVersion = 1L,
            legacyMaterialVersion = 1L,
        )
        cache.put(
            localId = 1001L,
            value = listOf(cachedMaterial),
            fingerprint = fp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )

        val activeHandles = HashSet<Long>()
        cache.forEachValue { materials ->
            for (mi in materials) {
                if (mi.nativeHandle != 0L) activeHandles.add(mi.nativeHandle)
            }
        }

        val retired = mutableListOf(cachedMaterial, unreferencedMaterial)
        val destroyed = mutableListOf<FakeMaterialInstance>()
        val firstReclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = activeHandles,
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                it.nativeHandle = 0L
                destroyed.add(it)
                true
            },
        )

        assertEquals(1, firstReclaimed)
        assertEquals(listOf(unreferencedMaterial), destroyed)
        assertEquals(listOf(cachedMaterial), retired)
        assertEquals(
            listOf(cachedMaterial),
            cache.getIfValid(1001L, fp) { list -> list.all { it.nativeHandle != 0L } },
        )

        // Clearing the cache (e.g. geometry flush or region eviction) allows reclamation on the next pass.
        cache.clear()
        val activeAfterClear = HashSet<Long>()
        cache.forEachValue { materials ->
            for (mi in materials) {
                if (mi.nativeHandle != 0L) activeAfterClear.add(mi.nativeHandle)
            }
        }
        val secondReclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = activeAfterClear,
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                it.nativeHandle = 0L
                destroyed.add(it)
                true
            },
        )

        assertEquals(1, secondReclaimed)
        assertTrue(retired.isEmpty())
        assertEquals(listOf(unreferencedMaterial, cachedMaterial), destroyed)
    }

    @Test
    fun `reclaimUnused protects live parcel overlay materials and skips entities without renderable instances`() {
        val parcelMaterial = FakeMaterialInstance("parcel_overlay#0", nativeHandle = 0xFACE_0001L)
        val unusedMaterial = FakeMaterialInstance("parcel_unused#1", nativeHandle = 0xFACE_0002L)
        val parcelOverlayEntities = listOf(10, 20, 30)
        // Entity 20 has no renderable instance (ri == 0) and must be skipped safely.
        val entityToRenderableInstance = mapOf(10 to 100, 20 to 0, 30 to 300)
        val renderablePrimitives = mapOf(
            100 to listOf(FakeMaterialInstance("wrapper_parcel#0", nativeHandle = 0xFACE_0001L)),
            300 to listOf(FakeMaterialInstance("wrapper_parcel#1", nativeHandle = 0xFACE_0099L)),
        )

        val activeHandles = HashSet<Long>()
        for (ent in parcelOverlayEntities) {
            val ri = entityToRenderableInstance[ent] ?: 0
            if (ri != 0) {
                val prims = renderablePrimitives[ri]
                    ?: error("getPrimitiveCount must not be queried for entity $ent with ri=$ri")
                for (mi in prims) {
                    if (mi.nativeHandle != 0L) activeHandles.add(mi.nativeHandle)
                }
            }
        }

        val retired = mutableListOf(parcelMaterial, unusedMaterial)
        val destroyed = mutableListOf<FakeMaterialInstance>()
        val reclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = activeHandles,
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                it.nativeHandle = 0L
                destroyed.add(it)
                true
            },
        )

        assertEquals(1, reclaimed)
        assertEquals(listOf(unusedMaterial), destroyed)
        assertEquals(listOf(parcelMaterial), retired)

        // If a cached candidate ever observes a zeroed handle, liveness validation rejects it.
        val staleCache = PreparedStaticCandidateCache<List<FakeMaterialInstance>>()
        val fp = StaticCandidateInputFingerprint(
            sig = 99,
            meshLod = null,
            castShadows = false,
            targetDim = 256,
            allowSecondaryMaps = false,
            secondaryTargetMaxDimension = 128,
            allowLitBlend = false,
            allowTwoPassBlend = false,
            pbrMaterialVersion = 0L,
            legacyMaterialVersion = 0L,
        )
        staleCache.put(
            localId = 2002L,
            value = listOf(unusedMaterial),
            fingerprint = fp,
            referencedTextures = emptySet(),
            hasPreviewMip = false,
            hasUnresolvedPbrMaterial = false,
            hasUnresolvedLegacyMaterial = false,
        )
        assertNull(
            "Stale cached material with destroyed handle must be rejected before Filament binds it",
            staleCache.getIfValid(2002L, fp) { list -> list.all { it.nativeHandle != 0L } },
        )
    }

    @Test
    fun `camera inside all-blend bounds hides, opaque and avatar never hide`() {
        // Issue #51: glass sheet containing the camera = full-screen tint overlay.
        val eye = Vec3(128f, 128f, 30f)
        val center = Vec3(128f, 128f, 30f)
        val half = Vec3(0.05f, 11f, 17.5f)
        assertTrue(CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_blend", "prim_blend"), false, eye, center, half, Quat.IDENTITY))
        assertFalse("opaque room you are inside stays visible", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_lit"), false, eye, center, half, Quat.IDENTITY))
        assertFalse("mixed opaque+blend stays visible", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_blend", "prim_lit"), false, eye, center, half, Quat.IDENTITY))
        assertFalse("avatar/attachment never hidden", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_blend"), true, eye, center, half, Quat.IDENTITY))
        assertFalse("camera outside bounds stays visible", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_blend"), false, Vec3(100f, 128f, 30f), center, half, Quat.IDENTITY))
        // Lit transparent blend faces (prim_lit_blend) must be hidden identically when camera is inside.
        assertTrue("all prim_lit_blend hides when camera is inside", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_lit_blend", "prim_lit_blend"), false, eye, center, half, Quat.IDENTITY))
        assertTrue("mixed prim_lit_blend + prim_blend + hidden hides when camera is inside", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_lit_blend", "prim_blend", "hidden"), false, eye, center, half, Quat.IDENTITY))
        assertFalse("mixed opaque + prim_lit_blend stays visible", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_lit_blend", "prim_lit"), false, eye, center, half, Quat.IDENTITY))
        assertFalse("avatar/attachment prim_lit_blend never hidden", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_lit_blend"), true, eye, center, half, Quat.IDENTITY))
        assertFalse("camera outside prim_lit_blend bounds stays visible", CameraInsideAlphaPolicy.shouldHide(arrayOf("prim_lit_blend"), false, Vec3(100f, 128f, 30f), center, half, Quat.IDENTITY))
    }

    @Test
    fun `worldRenderer and hudRenderer collect active MaterialInstance native handles across all primitives`() {
        val worldSrc = loadPackage("world", "app.linkpoint.viewer.world", "reclaimUnusedRetiredMaterials")
        val hudSrc = loadPackage("world", "app.linkpoint.viewer.world", "HudRenderer")
        val materialsSrc = loadPackage("world", "app.linkpoint.viewer.world", "reclaimUnusedRetired")

        val reclaimStart = worldSrc.indexOf("fun reclaimUnusedRetiredMaterials() {")
        val reclaimEnd = worldSrc.indexOf("private fun toDiagnosticDrawnMap()")
        assertTrue("reclaimUnusedRetiredMaterials located", reclaimStart in 0 until reclaimEnd)
        val reclaimBody = worldSrc.substring(reclaimStart, reclaimEnd)
        assertTrue("WorldRenderer collects Long native handles", reclaimBody.contains("HashSet<Long>"))
        assertTrue("WorldRenderer queries rm.getPrimitiveCount(ri)", reclaimBody.contains("rm.getPrimitiveCount(ri)"))
        assertTrue("WorldRenderer extracts native handles via safeMaterialNativeObject", reclaimBody.contains("safeMaterialNativeObject"))
        assertTrue(
            "WorldRenderer collects active handles from physicsOverlayRenderer",
            reclaimBody.contains("physicsOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)"),
        )
        assertTrue(
            "WorldRenderer collects active handles from arrayGhostOverlayRenderer",
            reclaimBody.contains("arrayGhostOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)"),
        )
        assertFalse("WorldRenderer must not use IdentityHashMap<MaterialInstance, Boolean> for active wrappers", reclaimBody.contains("IdentityHashMap<MaterialInstance"))

        val studioSrc = loadPackage("world", "app.linkpoint.viewer.world", "OfflineBuildStudioRenderer.reclaimUnusedRetiredMaterials")
        val studioStart = studioSrc.indexOf("internal fun OfflineBuildStudioRenderer.reclaimUnusedRetiredMaterials() {")
        val studioEnd = studioSrc.indexOf("internal fun OfflineBuildStudioRenderer.syncPrimTransformsInPlace()")
        assertTrue("OfflineBuildStudioRenderer.reclaimUnusedRetiredMaterials located", studioStart in 0 until studioEnd)
        val studioBody = studioSrc.substring(studioStart, studioEnd)
        assertTrue(
            "OfflineBuildStudioRenderer collects active handles from arrayGhostOverlayRenderer",
            studioBody.contains("arrayGhostOverlayRenderer.collectActiveMaterialInstances(activeNativeObjects, rm)"),
        )

        val studioRendererSrc = loadPackage("world", "app.linkpoint.viewer.world", "OfflineBuildStudioRenderer")
        val trimHostStart = studioRendererSrc.indexOf("private val trimHost: FilamentBuildStudioTrimHost<Texture>")
        val drainTrimStart = studioRendererSrc.indexOf("private fun drainPendingTrim(")
        val drainFlushStart = studioRendererSrc.indexOf("private fun drainPendingGpuCacheFlush(")
        assertTrue("OfflineBuildStudioRenderer trimHost and drainPendingTrim located", trimHostStart in 0 until drainTrimStart && drainTrimStart < drainFlushStart)
        val trimHostBody = studioRendererSrc.substring(trimHostStart, drainTrimStart)
        val drainTrimBody = studioRendererSrc.substring(drainTrimStart, drainFlushStart)
        assertTrue(
            "OfflineBuildStudioRenderer trimHost.onClearSceneGeometry clears prim scene and arrayGhostOverlayRenderer",
            trimHostBody.contains("clearPrimScene()") && trimHostBody.contains("arrayGhostOverlayRenderer.clearGpuResources(engine, it)"),
        )
        assertFalse(
            "OfflineBuildStudioRenderer drainPendingTrim must not conditionally clear arrayGhostOverlayRenderer outside trimHost",
            drainTrimBody.contains("arrayGhostOverlayRenderer.clearGpuResources"),
        )

        assertTrue("HudRenderer collects MutableSet<Long>", hudSrc.contains("fun collectActiveMaterialInstances(out: MutableSet<Long>, rm: RenderableManager)"))
        assertTrue("HudRenderer queries rm.getPrimitiveCount(ri)", hudSrc.contains("rm.getPrimitiveCount(ri)"))
        assertTrue("Materials.reclaimUnusedRetired accepts Set<Long>", materialsSrc.contains("fun reclaimUnusedRetired(activeNativeObjects: Set<Long>): Int"))
    }

    @Test
    fun `collectRetainedAndRenderableMaterialHandles protects live physics and array ghost overlays until cleared`() {
        val physicsFill = FakeMaterialInstance("physics_fill", nativeHandle = 0x5101L)
        val physicsWire = FakeMaterialInstance("physics_wire", nativeHandle = 0x5102L)
        val ghostFill = FakeMaterialInstance("ghost_fill", nativeHandle = 0x5201L)
        val ghostWire = FakeMaterialInstance("ghost_wire", nativeHandle = 0x5202L)
        val zeroHandle = FakeMaterialInstance("destroyed_zero", nativeHandle = 0L)
        val unusedRetired = FakeMaterialInstance("unused_retired", nativeHandle = 0x5999L)

        val physicsMaterials = mutableListOf(physicsFill, physicsWire, zeroHandle)
        val physicsEntities = mutableListOf(11, 12, 13)
        val ghostMaterials = mutableListOf(ghostFill, ghostWire)
        val ghostEntities = mutableListOf(21, 22)

        val instanceByEntity = mapOf(
            11 to 110,
            12 to 0, // missing renderable component must be skipped
            13 to 130,
            21 to 210,
            22 to 220,
        )
        val primitivesByInstance = mapOf(
            110 to longArrayOf(physicsFill.nativeHandle, 0L),
            130 to longArrayOf(physicsWire.nativeHandle),
            210 to longArrayOf(ghostFill.nativeHandle),
            220 to longArrayOf(ghostWire.nativeHandle),
        )

        fun collectAllOverlayHandles(): Set<Long> {
            val out = HashSet<Long>()
            collectRetainedAndRenderableMaterialHandles(
                retainedMaterials = physicsMaterials,
                entities = physicsEntities,
                out = out,
                materialNativeObjectOf = { it.nativeHandle },
                instanceOf = { ent -> instanceByEntity[ent] ?: 0 },
                primitiveCountOf = { ri -> primitivesByInstance[ri]?.size ?: 0 },
                materialHandleAt = { ri, idx -> primitivesByInstance[ri]?.get(idx) ?: 0L },
            )
            collectRetainedAndRenderableMaterialHandles(
                retainedMaterials = ghostMaterials,
                entities = ghostEntities,
                out = out,
                materialNativeObjectOf = { it.nativeHandle },
                instanceOf = { ent -> instanceByEntity[ent] ?: 0 },
                primitiveCountOf = { ri -> primitivesByInstance[ri]?.size ?: 0 },
                materialHandleAt = { ri, idx -> primitivesByInstance[ri]?.get(idx) ?: 0L },
            )
            return out
        }

        val retired = mutableListOf(physicsFill, physicsWire, ghostFill, ghostWire, unusedRetired)
        val destroyed = mutableListOf<FakeMaterialInstance>()

        val firstPass = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = collectAllOverlayHandles(),
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(1, firstPass)
        assertEquals(listOf(unusedRetired), destroyed)
        assertEquals(listOf(physicsFill, physicsWire, ghostFill, ghostWire), retired)

        // Clearing array ghost overlay releases ghost fill/wire handles while physics overlay stays protected.
        ghostEntities.clear()
        ghostMaterials.clear()
        val secondPass = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = collectAllOverlayHandles(),
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(2, secondPass)
        assertEquals(listOf(physicsFill, physicsWire), retired)

        // Clearing physics overlay releases remaining physics fill/wire handles.
        physicsEntities.clear()
        physicsMaterials.clear()
        val thirdPass = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = collectAllOverlayHandles(),
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(2, thirdPass)
        assertTrue(retired.isEmpty())
        assertEquals(listOf(unusedRetired, ghostFill, ghostWire, physicsFill, physicsWire), destroyed)
    }

    @Test
    fun `collectActiveRenderableMaterialHandles skips missing instances and zero handles across primitives`() {
        val instances = mapOf(
            10 to 1,
            20 to 0, // entity without renderable component
            30 to 3,
        )
        val primitivesByInstance = mapOf(
            1 to longArrayOf(0x1001L, 0L, 0x1002L),
            3 to longArrayOf(0x3001L),
        )
        val queriedInstances = mutableListOf<Int>()
        val activeHandles = HashSet<Long>()

        collectActiveRenderableMaterialHandles(
            entities = listOf(10, 20, 30),
            out = activeHandles,
            instanceOf = { entity -> instances[entity] ?: 0 },
            primitiveCountOf = { ri ->
                queriedInstances += ri
                primitivesByInstance[ri]?.size ?: 0
            },
            materialHandleAt = { ri, idx -> primitivesByInstance[ri]?.get(idx) ?: 0L },
        )

        assertEquals(listOf(1, 3), queriedInstances)
        assertEquals(setOf(0x1001L, 0x1002L, 0x3001L), activeHandles)
        assertFalse("Zero native handle must never be recorded", 0L in activeHandles)
    }

    @Test
    fun `offline renderer active-handle collection preserves live prim and grid materials until detached`() {
        val primRetired = FakeMaterialInstance("prim_retired", nativeHandle = 0xA001L)
        val gridRetired = FakeMaterialInstance("grid_retired", nativeHandle = 0xB001L)
        val detachedRetired = FakeMaterialInstance("detached_retired", nativeHandle = 0xC001L)
        val retired = mutableListOf(primRetired, gridRetired, detachedRetired)
        val destroyed = mutableListOf<FakeMaterialInstance>()

        val primEntities = mutableListOf(101)
        val gridEntities = listOf(201)
        val handleByEntity = mapOf(
            101 to longArrayOf(primRetired.nativeHandle),
            102 to longArrayOf(0xD001L), // replacement material after scene rebuild
            201 to longArrayOf(gridRetired.nativeHandle),
        )

        fun collectAllActive(): Set<Long> {
            val out = HashSet<Long>()
            collectActiveRenderableMaterialHandles(
                entities = primEntities,
                out = out,
                instanceOf = { it },
                primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
                materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
            )
            collectActiveRenderableMaterialHandles(
                entities = gridEntities,
                out = out,
                instanceOf = { it },
                primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
                materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
            )
            return out
        }

        // Step 1: Tier cap / unreferenced texture eviction runs while primEntities and gridEntities are live.
        val reclaimedWhileLive = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = collectAllActive(),
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(1, reclaimedWhileLive)
        assertEquals(listOf(detachedRetired), destroyed)
        assertTrue("Retired prim material must survive while bound to primEntities", primRetired in retired)
        assertTrue("Retired grid material must survive while bound to gridEntities", gridRetired in retired)

        // Step 2: Normal trim clears primEntities while gridEntities remain live.
        primEntities.clear()
        val reclaimedAfterPrimClear = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = collectAllActive(),
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(1, reclaimedAfterPrimClear)
        assertEquals(listOf(detachedRetired, primRetired), destroyed)
        assertFalse("Detached prim material must be reclaimed once primEntities are cleared", primRetired in retired)
        assertTrue("Retired grid material must still survive while bound to gridEntities", gridRetired in retired)

        // Step 3: Scene rebuild binds a new entity (102) without disturbing live gridEntities.
        primEntities += 102
        val reclaimedAfterRebuild = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = collectAllActive(),
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(0, reclaimedAfterRebuild)
        assertTrue("Retired grid material remains protected across prim rebuild", gridRetired in retired)
    }

    // ---- 2. Texture destruction safety (Issue #38) ---------------------------------------------

    @Test
    fun `texture eviction rebinds all prim_lit slots to fallback white and clears use flags before destroy`() {
        val white = FakeTexture("white", 1L)
        val evictedTex = FakeTexture("tex_evicted", 42L)
        val primLit = FakeMaterialInstance(
            "prim_lit",
            nativeHandle = 100L,
            params = linkedMapOf(
                "uTexture" to evictedTex,
                "uUseTexture" to 1f,
                "uNormalMap" to evictedTex,
                "uUseNormalMap" to 1f,
            ),
        )
        val cache = linkedMapOf("lit_key_42" to primLit)
        val retired = mutableSetOf<FakeMaterialInstance>()
        val bindings = linkedMapOf<FakeTexture, MutableList<FakeBoundSlot>>(
            evictedTex to mutableListOf(
                FakeBoundSlot(primLit, "lit_key_42", "uTexture", "uUseTexture"),
                FakeBoundSlot(primLit, "lit_key_42", "uNormalMap", "uUseNormalMap"),
            ),
        )

        val slots = bindings.remove(evictedTex)
        val rebound = TextureRebindLogic.rebindSlots(
            slots = slots,
            hasReplacement = false,
            instanceOf = { it.instance },
            isInstanceAlive = { it.nativeHandle != 0L },
            rebindSlot = { slot ->
                slot.instance.params[slot.textureParam] = white
                slot.useFlagParam?.let { slot.instance.params[it] = 0f }
            },
            trackReplacement = { error("Eviction has no replacement texture") },
            retireSlot = { slot ->
                if (cache.remove(slot.cacheKey) != null) retired.add(slot.instance)
            },
        )

        assertEquals(2, rebound)
        assertEquals(white, primLit.params["uTexture"])
        assertEquals(0f, primLit.params["uUseTexture"])
        assertEquals(white, primLit.params["uNormalMap"])
        assertEquals(0f, primLit.params["uUseNormalMap"])
        assertFalse("Evicted texture must have no remaining bindings", bindings.containsKey(evictedTex))
        assertTrue("Stale cache key must be retired", primLit in retired && cache.isEmpty())
    }

    @Test
    fun `preview mip promotion rebinds and re-tracks replacement so subsequent eviction also rebinds retired instance`() {
        val white = FakeTexture("white", 1L)
        val previewTex = FakeTexture("preview", 10L)
        val fullTex = FakeTexture("full", 20L)
        val primLit = FakeMaterialInstance(
            "prim_lit",
            nativeHandle = 200L,
            params = linkedMapOf("uTexture" to previewTex, "uUseTexture" to 1f),
        )
        val bindings = linkedMapOf<FakeTexture, MutableList<FakeBoundSlot>>(
            previewTex to mutableListOf(FakeBoundSlot(primLit, "k1", "uTexture", "uUseTexture")),
        )
        val retired = mutableSetOf<FakeMaterialInstance>()

        // Step 1: preview -> full promotion
        TextureRebindLogic.rebindSlots(
            slots = bindings.remove(previewTex),
            hasReplacement = true,
            instanceOf = { it.instance },
            isInstanceAlive = { it.nativeHandle != 0L },
            rebindSlot = { slot -> slot.instance.params[slot.textureParam] = fullTex },
            trackReplacement = { slot -> bindings.getOrPut(fullTex) { mutableListOf() }.add(slot) },
            retireSlot = { slot -> retired.add(slot.instance) },
        )
        assertEquals(fullTex, primLit.params["uTexture"])
        assertEquals(1f, primLit.params["uUseTexture"])
        assertTrue("Replacement texture must be tracked for retired instance", bindings[fullTex]?.size == 1)

        // Step 2: later eviction of fullTex while primLit is still retired & bound to a renderable
        TextureRebindLogic.rebindSlots(
            slots = bindings.remove(fullTex),
            hasReplacement = false,
            instanceOf = { it.instance },
            isInstanceAlive = { it.nativeHandle != 0L },
            rebindSlot = { slot ->
                slot.instance.params[slot.textureParam] = white
                slot.useFlagParam?.let { slot.instance.params[it] = 0f }
            },
            trackReplacement = {},
            retireSlot = {},
        )
        assertEquals(white, primLit.params["uTexture"])
        assertEquals(0f, primLit.params["uUseTexture"])
        assertTrue("No texture bindings remain after eviction", bindings.isEmpty())
    }

    @Test
    fun `texture rebind skips already-destroyed MaterialInstances safely`() {
        val deadInstance = FakeMaterialInstance("dead", nativeHandle = 0L)
        val liveInstance = FakeMaterialInstance("live", nativeHandle = 300L)
        val white = FakeTexture("white", 1L)
        val reboundInstances = mutableListOf<FakeMaterialInstance>()

        val count = TextureRebindLogic.rebindSlots(
            slots = listOf(
                FakeBoundSlot(deadInstance, "k_dead", "uTexture", "uUseTexture"),
                FakeBoundSlot(liveInstance, "k_live", "uTexture", "uUseTexture"),
            ),
            hasReplacement = false,
            instanceOf = { it.instance },
            isInstanceAlive = { it.nativeHandle != 0L },
            rebindSlot = { slot ->
                slot.instance.params[slot.textureParam] = white
                reboundInstances.add(slot.instance)
            },
            trackReplacement = {},
            retireSlot = {},
        )

        assertEquals(1, count)
        assertEquals(listOf(liveInstance), reboundInstances)
        assertTrue("Dead instance must not be mutated", deadInstance.params.isEmpty())
    }

    @Test
    fun `worldRenderer re-resolves resident textures and peekOrmRepackForFace never passes evicted handles`() {
        val mrId = UUID.randomUUID()
        val occId = UUID.randomUUID()
        val pbr = ResolvedPbr.resolve(null, null).copy(
            textures = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.OCCLUSION to occId,
            ),
            occlusionStrength = 0.85f,
        )
        val liveMrTex = FakeTexture("mr_live", nativeHandle = 0x1001L)
        val liveOccTex = FakeTexture("occ_live", nativeHandle = 0x1002L)
        val packedTex = FakeTexture("orm_packed", nativeHandle = 0x2001L)
        val destroyed = mutableListOf<FakeTexture>()

        val ormCache = FilamentOrmRepackCacheBase<FakeTexture>(
            maxEntries = 4,
            maxBytes = 1024L * 1024L,
            uploadTexture = { packed ->
                FilamentOrmRepackCacheBase.Entry(
                    texture = packedTex,
                    outputTransform = packed.outputTransform,
                    gpuBytes = packed.estimatedBytes,
                    width = packed.data.width,
                    height = packed.data.height,
                )
            },
            destroyTextureFn = { tex, _ ->
                tex.nativeHandle = 0L
                destroyed += tex
            },
        )
        val key = OrmRepackKey(mrTextureId = mrId, occlusionTextureId = occId, targetMaxDimension = 256)
        val packedResult = OrmRepackResult(
            data = TextureData(width = 2, height = 2, hasAlpha = false, levels = listOf(ByteArray(16))),
            outputTransform = TextureTransform(),
            estimatedBytes = 16L,
        )
        val uploaded = ormCache.getOrUpload(key, packedResult)
        assertSame(packedTex, uploaded?.texture)

        // While resident, peekOrmRepackSelection returns the live packed ORM texture for both MR and occlusion.
        val residentSelection = peekOrmRepackSelection(
            pbr = pbr,
            wantsExtendedPbr = true,
            mrId = mrId,
            occlusionId = occId,
            mrTex = liveMrTex,
            occlusionTex = liveOccTex,
            secondaryTargetDim = 256,
        ) { k -> ormCache.peek(k)?.let { it.texture to it.outputTransform } }
        assertTrue(residentSelection.usingPackedOrm)
        assertSame(packedTex, residentSelection.mrTexture)
        assertSame(packedTex, residentSelection.occlusionTexture)
        assertTrue(residentSelection.mrTexture!!.nativeHandle != 0L)

        // After evicting the source MR texture, neither the evicted packed handle nor an evicted MR handle is returned.
        val evictedCount = ormCache.evictBySourceTextureId(mrId)
        assertEquals(1, evictedCount)
        assertEquals(listOf(packedTex), destroyed)
        assertEquals(0L, packedTex.nativeHandle)
        assertNull(ormCache.peek(key))

        // Re-resolved liveMrTex is null after eviction; peekOrmRepackSelection must not leak packedTex or a stale MR handle.
        val postEvictSelection = peekOrmRepackSelection(
            pbr = pbr,
            wantsExtendedPbr = true,
            mrId = mrId,
            occlusionId = occId,
            mrTex = null,
            occlusionTex = liveOccTex,
            secondaryTargetDim = 256,
        ) { k -> ormCache.peek(k)?.let { it.texture to it.outputTransform } }
        assertFalse(postEvictSelection.usingPackedOrm)
        assertNull(postEvictSelection.mrTexture)
        assertSame(liveOccTex, postEvictSelection.occlusionTexture)
    }

    @Test
    fun `peekOrmRepackSelection and evictBySourceTextureId support standalone and transformed occlusion maps`() {
        val mrId = UUID.randomUUID()
        val occId = UUID.randomUUID()
        val occXform = TextureTransform(offsetU = 0.25f, scaleU = 2f, scaleV = 2f)
        val mrXform = TextureTransform(offsetV = 0.5f, scaleU = 1f, scaleV = 1f)

        val standalonePbr = ResolvedPbr.resolve(null, null).copy(
            textures = mapOf(TextureSlot.OCCLUSION to occId),
            transforms = mapOf(TextureSlot.OCCLUSION to occXform),
            occlusionStrength = 0.9f,
        )
        assertTrue(isOrmRepackEligible(standalonePbr, wantsExtendedPbr = true, mrId = null, occlusionId = occId))
        assertFalse(isOrmRepackEligible(standalonePbr, wantsExtendedPbr = false, mrId = null, occlusionId = occId))

        val mismatchedPbr = ResolvedPbr.resolve(null, null).copy(
            textures = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.OCCLUSION to occId,
            ),
            transforms = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to mrXform,
                TextureSlot.OCCLUSION to occXform,
            ),
            occlusionStrength = 0.9f,
        )
        assertTrue(isOrmRepackEligible(mismatchedPbr, wantsExtendedPbr = true, mrId = mrId, occlusionId = occId))

        val sameUuidMismatchedPbr = mismatchedPbr.copy(
            textures = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to occId,
                TextureSlot.OCCLUSION to occId,
            ),
        )
        assertTrue(isOrmRepackEligible(sameUuidMismatchedPbr, wantsExtendedPbr = true, mrId = occId, occlusionId = occId))

        val sameUuidMatchedPbr = sameUuidMismatchedPbr.copy(
            transforms = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to occXform,
                TextureSlot.OCCLUSION to occXform,
            ),
        )
        assertFalse(isOrmRepackEligible(sameUuidMatchedPbr, wantsExtendedPbr = true, mrId = occId, occlusionId = occId))

        val standalonePackedTex = FakeTexture("orm_standalone", nativeHandle = 0x3001L)
        val mismatchedPackedTex = FakeTexture("orm_mismatched", nativeHandle = 0x3002L)
        val destroyed = mutableListOf<FakeTexture>()
        var uploadIdx = 0
        val ormCache = FilamentOrmRepackCacheBase<FakeTexture>(
            maxEntries = 4,
            maxBytes = 1024L * 1024L,
            uploadTexture = { packed ->
                val tex = if (uploadIdx++ == 0) standalonePackedTex else mismatchedPackedTex
                FilamentOrmRepackCacheBase.Entry(
                    texture = tex,
                    outputTransform = packed.outputTransform,
                    gpuBytes = packed.estimatedBytes,
                    width = packed.data.width,
                    height = packed.data.height,
                )
            },
            destroyTextureFn = { tex, _ ->
                tex.nativeHandle = 0L
                destroyed += tex
            },
        )

        val standaloneKey = OrmRepackKey(
            mrTextureId = null,
            occlusionTextureId = occId,
            targetMaxDimension = 256,
            mrTransform = TextureTransform(),
            occlusionTransform = occXform,
        )
        val mismatchedKey = OrmRepackKey(
            mrTextureId = mrId,
            occlusionTextureId = occId,
            targetMaxDimension = 256,
            mrTransform = mrXform,
            occlusionTransform = occXform,
        )
        val dummyData = TextureData(width = 2, height = 2, hasAlpha = false, levels = listOf(ByteArray(16)))
        assertSame(
            standalonePackedTex,
            ormCache.getOrUpload(standaloneKey, OrmRepackResult(dummyData, occXform, 16L))?.texture,
        )
        assertSame(
            mismatchedPackedTex,
            ormCache.getOrUpload(mismatchedKey, OrmRepackResult(dummyData, TextureTransform(), 16L))?.texture,
        )

        val liveOccTex = FakeTexture("occ_live", nativeHandle = 0x1002L)
        val liveMrTex = FakeTexture("mr_live", nativeHandle = 0x1001L)

        // Standalone occlusion resolves to packed ORM preserving occXform
        val standaloneSel = peekOrmRepackSelection(
            pbr = standalonePbr,
            wantsExtendedPbr = true,
            mrId = null,
            occlusionId = occId,
            mrTex = null,
            occlusionTex = liveOccTex,
            secondaryTargetDim = 256,
        ) { k -> ormCache.peek(k)?.let { it.texture to it.outputTransform } }
        assertTrue(standaloneSel.usingPackedOrm)
        assertSame(standalonePackedTex, standaloneSel.mrTexture)
        assertSame(standalonePackedTex, standaloneSel.occlusionTexture)
        assertEquals(occXform, standaloneSel.occlusionTransform)

        // Mismatched UV transform resolves to distinct packed ORM with identity outputTransform
        val mismatchedSel = peekOrmRepackSelection(
            pbr = mismatchedPbr,
            wantsExtendedPbr = true,
            mrId = mrId,
            occlusionId = occId,
            mrTex = liveMrTex,
            occlusionTex = liveOccTex,
            secondaryTargetDim = 256,
        ) { k -> ormCache.peek(k)?.let { it.texture to it.outputTransform } }
        assertTrue(mismatchedSel.usingPackedOrm)
        assertSame(mismatchedPackedTex, mismatchedSel.mrTexture)
        assertSame(mismatchedPackedTex, mismatchedSel.occlusionTexture)
        assertEquals(TextureTransform(), mismatchedSel.occlusionTransform)

        // Evicting occlusion source texture destroys both standalone and combined GPU ORM entries
        assertEquals(2, ormCache.evictBySourceTextureId(occId))
        assertEquals(listOf(standalonePackedTex, mismatchedPackedTex), destroyed)
        assertEquals(0L, standalonePackedTex.nativeHandle)
        assertEquals(0L, mismatchedPackedTex.nativeHandle)
        assertNull(ormCache.peek(standaloneKey))
        assertNull(ormCache.peek(mismatchedKey))
    }

    // ---- 3. syncSunShadows cascade split array sizing (Issue #49) ------------------------------

    @Test
    fun `selectCascadeSplitPositions always returns 3 strictly increasing splits accepted by ShadowOptions`() {
        val candidateInputs = listOf(
            floatArrayOf(0.06f, 0.22f, 0.54f),
            floatArrayOf(0.05f, 0.20f), // short 2-element array
            floatArrayOf(0.10f), // short 1-element array
            floatArrayOf(), // empty array
            floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY),
            floatArrayOf(-0.5f, 0.0f, 2.0f), // out-of-range values
        )

        for (input in candidateInputs) {
            for (cascades in listOf(-1, 0, 1, 2, 3, 4, 5)) {
                val splits = FilamentRenderPolicy.selectCascadeSplitPositions(input, cascades)
                assertEquals(
                    "Filament ShadowOptions.setCascadeSplitPositions requires length 3 (cascades=$cascades)",
                    FilamentRenderPolicy.FILAMENT_CASCADE_SPLIT_ARRAY_LENGTH,
                    splits.size,
                )
                assertTrue("split[0] in (0, 1)", splits[0] > 0f && splits[0] < 1f)
                assertTrue("split[1] > split[0] and < 1", splits[1] > splits[0] && splits[1] < 1f)
                assertTrue("split[2] > split[1] and < 1", splits[2] > splits[1] && splits[2] < 1f)

                val shadowOptions = LightManager.ShadowOptions()
                shadowOptions.shadowCascades = cascades.coerceIn(1, 4)
                shadowOptions.setCascadeSplitPositions(splits)
                assertEquals(splits[0], shadowOptions.cascadeSplitPositions[0], 1e-6f)
                assertEquals(splits[1], shadowOptions.cascadeSplitPositions[1], 1e-6f)
                assertEquals(splits[2], shadowOptions.cascadeSplitPositions[2], 1e-6f)
            }
        }
    }

    @Test
    fun `syncSunShadows clamps cascade count and passes 3-element split array to ShadowOptions`() {
        val worldSrc = loadPackage("world", "app.linkpoint.viewer.world")
        val start = worldSrc.indexOf("fun syncSunShadows() {")
        val end = worldSrc.indexOf("fun syncStudioBackdrop(mode: StudioBackdropMode) {")
        assertTrue("syncSunShadows located", start in 0 until end)
        val body = worldSrc.substring(start, end)
        assertTrue("syncSunShadows clamps cascades to 1..4", body.contains("cascades.coerceIn(1, 4)"))
        assertTrue(
            "syncSunShadows uses selectCascadeSplitPositions",
            body.contains("FilamentRenderPolicy.selectCascadeSplitPositions(options.splitFractions, clampedCascades)"),
        )
    }

    // ---- 4. Skybox ownership, Studio Backdrop sync, and teardown detachment --------------------

    @Test
    fun `studio backdrop exit restores live reflections activeSkybox instead of stale field`() {
        val reflectionsSrc = loadPackage("world", "app.linkpoint.viewer.world", "ReflectionsManager")
        val worldSrc = loadPackage("world", "app.linkpoint.viewer.world", "WorldRenderer") +
            "\n" + loadPackage("world", "app.linkpoint.viewer.world", "WorldRendererEnvironmentDelegate")

        assertTrue(
            "ReflectionsManager exposes read-only activeSkybox",
            reflectionsSrc.contains("val activeSkybox: Skybox? get() = skybox"),
        )
        assertFalse(
            "WorldRenderer must not retain a mutable skybox field that goes stale after cubemap replacement",
            Regex("""private\s+var\s+skybox\b""").containsMatchIn(worldSrc),
        )
        assertTrue(
            "WorldRenderer.init attaches reflections.activeSkybox",
            worldSrc.contains("scene.skybox = reflections.activeSkybox"),
        )
        assertTrue(
            "WorldRenderer updates flat skybox colour via reflections.activeSkybox",
            Regex("""if\s*\(!reflections\.installed\)\s*\{?\s*reflections\.activeSkybox\?\.setColor\(lighting\.sky\[0\], lighting\.sky\[1\], lighting\.sky\[2\], 1f\)""")
                .containsMatchIn(worldSrc),
        )

        val backdropStart = worldSrc.indexOf("fun syncStudioBackdrop(mode: StudioBackdropMode) {")
        val backdropEnd = worldSrc.indexOf("fun syncGlow() {")
        assertTrue("syncStudioBackdrop located", backdropStart in 0 until backdropEnd)
        val backdropBody = worldSrc.substring(backdropStart, backdropEnd)
        val restoreIndex = backdropBody.indexOf("scene.skybox = reflections.activeSkybox")
        val destroyPrevIndex = backdropBody.lastIndexOf("if (prev != null) engine.destroySkybox(prev)")
        assertTrue(
            "syncStudioBackdrop restores reflections.activeSkybox before destroying studioSkybox",
            restoreIndex in 0 until destroyPrevIndex,
        )
    }

    @Test
    fun `environment sync guards scene skybox writes while studio backdrop overrides world sky`() {
        val reflectionsSrc = loadPackage("world", "app.linkpoint.viewer.world", "ReflectionsManager")
        val worldSrc = loadPackage("world", "app.linkpoint.viewer.world", "WorldRendererEnvironmentDelegate")

        val updateStart = reflectionsSrc.indexOf("fun update(")
        val pollStart = reflectionsSrc.indexOf("fun pollAndInstall(")
        val updateEnd = reflectionsSrc.indexOf("fun destroyRetired(")
        assertTrue("ReflectionsManager.update and pollAndInstall located", updateStart in 0 until pollStart && pollStart < updateEnd)
        val updateBody = reflectionsSrc.substring(updateStart, pollStart)
        val pollBody = reflectionsSrc.substring(pollStart, updateEnd)
        assertTrue("ReflectionsManager.update accepts attachToScene", updateBody.contains("attachToScene: Boolean = true"))
        assertTrue("ReflectionsManager.update forwards attachToScene to pollAndInstall", updateBody.contains("pollAndInstall(engine, scene, attachToScene = attachToScene)"))
        assertTrue("ReflectionsManager.pollAndInstall accepts attachToScene", pollBody.contains("attachToScene: Boolean = true"))
        assertTrue(
            "ReflectionsManager.pollAndInstall guards scene.skybox write with attachToScene",
            Regex("""if\s*\(\s*attachToScene\s*\)\s*(?:\{\s*)?scene\.skybox\s*=\s*newSkybox(?:\s*\})?""").containsMatchIn(pollBody),
        )

        val uninstallStart = reflectionsSrc.indexOf("fun uninstall(")
        val uninstallEnd = reflectionsSrc.indexOf("private fun buildTexture(")
        assertTrue("ReflectionsManager.uninstall located", uninstallStart in 0 until uninstallEnd)
        val uninstallBody = reflectionsSrc.substring(uninstallStart, uninstallEnd)
        assertTrue("ReflectionsManager.uninstall accepts attachToScene", uninstallBody.contains("attachToScene: Boolean = true"))
        assertTrue(
            "ReflectionsManager.uninstall guards scene.skybox write with attachToScene",
            Regex("""if\s*\(\s*attachToScene\s*\)\s*(?:\{\s*)?scene\.skybox\s*=\s*flat(?:\s*\})?""").containsMatchIn(uninstallBody),
        )

        val applyReadyStart = worldSrc.indexOf("fun applyReadyReflections(renderer: Renderer?) {")
        val syncEnvStart = worldSrc.indexOf("fun syncEnvironment(now: Long) {")
        val syncEnvEnd = worldSrc.indexOf("fun syncSunShadows() {")
        assertTrue("applyReadyReflections and syncEnvironment located", applyReadyStart in 0 until syncEnvStart && syncEnvStart < syncEnvEnd)
        val applyReadyBody = worldSrc.substring(applyReadyStart, syncEnvStart)
        assertTrue(
            "applyReadyReflections passes attachToScene = !appliedStudioBackdrop.overridesWorldSky to reflections.pollAndInstall",
            applyReadyBody.contains("attachToScene = !appliedStudioBackdrop.overridesWorldSky"),
        )
        val syncEnvBody = worldSrc.substring(syncEnvStart, syncEnvEnd)
        assertTrue(
            "syncEnvironment passes attachToScene = !appliedStudioBackdrop.overridesWorldSky to reflections.uninstall",
            Regex("""reflections\.uninstall\(\s*engine,\s*scene,\s*lighting\.sky,\s*attachToScene = !appliedStudioBackdrop\.overridesWorldSky,?\s*\)""")
                .containsMatchIn(syncEnvBody),
        )
        assertTrue(
            "syncEnvironment passes attachToScene = !appliedStudioBackdrop.overridesWorldSky to reflections.update",
            Regex("""reflections\.update\(\s*engine,\s*scene,\s*sample,\s*lighting\.ambient,\s*attachToScene = !appliedStudioBackdrop\.overridesWorldSky,?\s*\)""")
                .containsMatchIn(syncEnvBody),
        )
    }

    @Test
    fun `worldRenderer destroy detaches scene skybox before destroying studioSkybox`() {
        val worldSrc = loadPackage("world", "app.linkpoint.viewer.world")
        val destroyStart = worldSrc.indexOf("override fun destroy()")
        assertTrue("WorldRenderer.destroy located", destroyStart >= 0)
        val destroyBody = worldSrc.substring(destroyStart)

        val detachSkyboxAt = destroyBody.indexOf("scene.skybox = null")
        val destroyStudioAt = destroyBody.indexOf("studioSkybox?.let { engine.destroySkybox(it) }")
        val reflectionsDestroyAt = destroyBody.indexOf("reflections.destroy(engine, scene)")
        assertTrue("scene.skybox = null precedes studioSkybox destruction", detachSkyboxAt in 0 until destroyStudioAt)
        assertTrue("studioSkybox destruction precedes reflections.destroy", destroyStudioAt in 0 until reflectionsDestroyAt)
    }

    @Test
    fun `resolveStudioBackdropLinearColor decodes sRGB channels with DynamicSH srgbToLinear for every mode`() {
        for (mode in StudioBackdropMode.entries) {
            val linear = resolveStudioBackdropLinearColor(mode)
            assertEquals("linear color must have 3 RGB channels for $mode", 3, linear.size)
            assertEquals(
                "red channel mismatch for $mode",
                DynamicSH.srgbToLinear(mode.clearR.coerceIn(0f, 1f).toDouble()).toFloat(),
                linear[0],
                1e-6f,
            )
            assertEquals(
                "green channel mismatch for $mode",
                DynamicSH.srgbToLinear(mode.clearG.coerceIn(0f, 1f).toDouble()).toFloat(),
                linear[1],
                1e-6f,
            )
            assertEquals(
                "blue channel mismatch for $mode",
                DynamicSH.srgbToLinear(mode.clearB.coerceIn(0f, 1f).toDouble()).toFloat(),
                linear[2],
                1e-6f,
            )
        }
    }

    @Test
    fun `resolveStudioBackdropLinearColor matches GLES linear HDR clear color for all studio backdrops`() {
        val zeroSky = floatArrayOf(0f, 0f, 0f)
        for (mode in StudioBackdropMode.entries) {
            val filamentLinear = resolveStudioBackdropLinearColor(mode)
            val glesLinear = resolveGlesClearColor(mode, zeroSky, linearOutput = true)
            assertEquals("red parity with GLES linear HDR for $mode", glesLinear[0], filamentLinear[0], 1e-6f)
            assertEquals("green parity with GLES linear HDR for $mode", glesLinear[1], filamentLinear[1], 1e-6f)
            assertEquals("blue parity with GLES linear HDR for $mode", glesLinear[2], filamentLinear[2], 1e-6f)
        }

        val softSlate = resolveStudioBackdropLinearColor(StudioBackdropMode.SOFT_SLATE)
        assertTrue("SOFT_SLATE linear R must be darker than raw sRGB", softSlate[0] < StudioBackdropMode.SOFT_SLATE.clearR)
        assertTrue("SOFT_SLATE linear G must be darker than raw sRGB", softSlate[1] < StudioBackdropMode.SOFT_SLATE.clearG)
        assertTrue("SOFT_SLATE linear B must be darker than raw sRGB", softSlate[2] < StudioBackdropMode.SOFT_SLATE.clearB)
    }

    @Test
    fun `offline build studio single-prim rebuilds reclaim retired materials and refresh stage anchor`() {
        val studioRendererSrc = loadPackage("world", "app.linkpoint.viewer.world", "OfflineBuildStudioRenderer")
        val dirtyBranchStart = studioRendererSrc.indexOf("if (dirtyPrimGeometryIds.isNotEmpty()) {")
        val transformsBranchStart = studioRendererSrc.indexOf("if (sceneTransformsDirty) {", startIndex = dirtyBranchStart)
        val stageAnchorBranchStart = studioRendererSrc.indexOf("if (stageAnchorDirty) {", startIndex = transformsBranchStart)
        assertTrue(
            "dirtyPrimGeometryIds, sceneTransformsDirty, and stageAnchorDirty branches located",
            dirtyBranchStart in 0 until transformsBranchStart && transformsBranchStart < stageAnchorBranchStart,
        )
        val dirtyBranchBody = studioRendererSrc.substring(dirtyBranchStart, transformsBranchStart)
        assertTrue(
            "dirtyPrimGeometryIds branch must rebuild via ::rebuildSinglePrim",
            dirtyBranchBody.contains("rebuildSinglePrim = ::rebuildSinglePrim"),
        )
        assertTrue(
            "dirtyPrimGeometryIds branch must reclaim retired materials via ::reclaimUnusedRetiredMaterials",
            dirtyBranchBody.contains("reclaimRetiredMaterials = ::reclaimUnusedRetiredMaterials"),
        )
        assertTrue(
            "dirtyPrimGeometryIds branch must mark stageAnchorDirty = true",
            dirtyBranchBody.contains("stageAnchorDirty = true"),
        )
        val stageAnchorBranchEnd = studioRendererSrc.indexOf("}", startIndex = stageAnchorBranchStart)
        val stageAnchorBranchBody = studioRendererSrc.substring(stageAnchorBranchStart, stageAnchorBranchEnd)
        assertTrue(
            "stageAnchorDirty branch must invoke syncStageAnchorInPlace(updateLightingRig = true)",
            stageAnchorBranchBody.contains("syncStageAnchorInPlace(updateLightingRig = true)"),
        )

        val uploaderSrc = loadPackage("world", "app.linkpoint.viewer.world", "OfflineBuildStudioRenderer.syncPrimTransformsInPlace")
        val syncStart = uploaderSrc.indexOf("internal fun OfflineBuildStudioRenderer.syncPrimTransformsInPlace() {")
        val buildMatStart = uploaderSrc.indexOf("internal fun OfflineBuildStudioRenderer.buildMaterialInstance(", startIndex = syncStart)
        assertTrue("syncPrimTransformsInPlace located", syncStart in 0 until buildMatStart)
        val syncBody = uploaderSrc.substring(syncStart, buildMatStart)
        val rebuildFlagAt = syncBody.indexOf("rebuiltAnyPrim = true")
        val reclaimAfterSyncAt = syncBody.indexOf("reclaimUnusedRetiredMaterials()")
        assertTrue(
            "syncPrimTransformsInPlace must track fallback single-prim rebuilds and call reclaimUnusedRetiredMaterials() afterward",
            rebuildFlagAt in 0 until reclaimAfterSyncAt,
        )

        // Behavioral check: replacing a single prim's entity detaches its retired material so reclamation
        // frees it immediately while preserving another live prim and the floor grid.
        val replacedPrimRetired = FakeMaterialInstance("single_prim_old", nativeHandle = 0xE001L)
        val untouchedPrimRetired = FakeMaterialInstance("other_prim_live", nativeHandle = 0xE002L)
        val gridRetired = FakeMaterialInstance("grid_live", nativeHandle = 0xE003L)
        val retired = mutableListOf(replacedPrimRetired, untouchedPrimRetired, gridRetired)
        val destroyed = mutableListOf<FakeMaterialInstance>()

        val uploadedEntities = mutableListOf(10, 20) // entity 10 rebuilt -> replaced by 11; entity 20 untouched
        val gridEntities = listOf(30)
        val handleByEntity = mapOf(
            10 to longArrayOf(replacedPrimRetired.nativeHandle),
            11 to longArrayOf(0xE011L),
            20 to longArrayOf(untouchedPrimRetired.nativeHandle),
            30 to longArrayOf(gridRetired.nativeHandle),
        )

        // Simulate single-prim rebuild swapping entity 10 -> 11.
        uploadedEntities.remove(10)
        uploadedEntities.add(11)

        val activeHandles = HashSet<Long>()
        collectActiveRenderableMaterialHandles(
            entities = uploadedEntities,
            out = activeHandles,
            instanceOf = { it },
            primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
            materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
        )
        collectActiveRenderableMaterialHandles(
            entities = gridEntities,
            out = activeHandles,
            instanceOf = { it },
            primitiveCountOf = { ri -> handleByEntity[ri]?.size ?: 0 },
            materialHandleAt = { ri, idx -> handleByEntity[ri]?.get(idx) ?: 0L },
        )

        val reclaimed = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = activeHandles,
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(1, reclaimed)
        assertEquals(listOf(replacedPrimRetired), destroyed)
        assertEquals(listOf(untouchedPrimRetired, gridRetired), retired)
    }

    @Test
    fun `all four Filament split PBR GPU caches evict by source texture id with deferred disposal and preserve unrelated entries`() {
        val targetId = UUID.randomUUID()
        val otherA = UUID.randomUUID()
        val otherB = UUID.randomUUID()
        val xform = TextureTransform()
        val dummyData = TextureData(width = 2, height = 2, hasAlpha = true, levels = listOf(ByteArray(16)))
        val entryBytes = 16L

        // 1. FilamentSplitSpecularCacheBase
        run {
            var nextHandle = 0x5100L
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            val cache = FilamentSplitSpecularCacheBase<FakeTexture>(
                maxEntries = 8,
                maxBytes = 1024L,
                uploadTexture = { packed ->
                    val h = nextHandle++
                    FilamentSplitSpecularCacheBase.Entry(
                        texture = FakeTexture("spec#$h", nativeHandle = h),
                        requiresShaderSrgbDecode = false,
                        outputTransform = packed.outputTransform,
                        gpuBytes = packed.estimatedBytes,
                    )
                },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.name}"
                    immediateFlags += immediate
                    tex.nativeHandle = 0L
                },
            )
            cache.onBeforeDestroyTexture = { tex -> events += "before:${tex.name}" }

            val packed = PackedSpecularResult(dummyData, bakedTransforms = false, outputTransform = xform, estimatedBytes = entryBytes)
            val keyFirst = SplitSpecularKey(targetId, xform, otherA, xform, 64)
            val keySecond = SplitSpecularKey(otherA, xform, targetId, xform, 64)
            val keyBoth = SplitSpecularKey(targetId, xform, targetId, xform, 64)
            val keyKeep = SplitSpecularKey(otherA, xform, otherB, xform, 64)

            val eFirst = checkNotNull(cache.getOrUpload(keyFirst, packed))
            val eSecond = checkNotNull(cache.getOrUpload(keySecond, packed))
            val eBoth = checkNotNull(cache.getOrUpload(keyBoth, packed))
            val eKeep = checkNotNull(cache.getOrUpload(keyKeep, packed))

            assertEquals(3, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(keyFirst))
            assertNull(cache.peek(keySecond))
            assertNull(cache.peek(keyBoth))
            assertNotNull(cache.peek(keyKeep))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${eFirst.texture.name}",
                    "destroy:${eFirst.texture.name}",
                    "before:${eSecond.texture.name}",
                    "destroy:${eSecond.texture.name}",
                    "before:${eBoth.texture.name}",
                    "destroy:${eBoth.texture.name}",
                ),
                events,
            )
            assertTrue(eKeep.texture.nativeHandle != 0L)
        }

        // 2. FilamentSplitTransmissionThicknessCacheBase
        run {
            var nextHandle = 0x5200L
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            val cache = FilamentSplitTransmissionThicknessCacheBase<FakeTexture>(
                maxEntries = 8,
                maxBytes = 1024L,
                uploadTexture = { packed ->
                    val h = nextHandle++
                    FilamentSplitTransmissionThicknessCacheBase.Entry(
                        texture = FakeTexture("trans#$h", nativeHandle = h),
                        outputTransform = packed.outputTransform,
                        gpuBytes = packed.estimatedBytes,
                    )
                },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.name}"
                    immediateFlags += immediate
                    tex.nativeHandle = 0L
                },
            )
            cache.onBeforeDestroyTexture = { tex -> events += "before:${tex.name}" }

            val packed = PackedTransmissionThicknessResult(dummyData, bakedTransforms = false, outputTransform = xform, estimatedBytes = entryBytes)
            val keyFirst = SplitTransmissionThicknessKey(targetId, xform, otherA, xform, 64)
            val keySecond = SplitTransmissionThicknessKey(otherA, xform, targetId, xform, 64)
            val keyBoth = SplitTransmissionThicknessKey(targetId, xform, targetId, xform, 64)
            val keyKeep = SplitTransmissionThicknessKey(otherA, xform, otherB, xform, 64)

            val eFirst = checkNotNull(cache.getOrUpload(keyFirst, packed))
            val eSecond = checkNotNull(cache.getOrUpload(keySecond, packed))
            val eBoth = checkNotNull(cache.getOrUpload(keyBoth, packed))
            val eKeep = checkNotNull(cache.getOrUpload(keyKeep, packed))

            assertEquals(3, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(keyFirst))
            assertNull(cache.peek(keySecond))
            assertNull(cache.peek(keyBoth))
            assertNotNull(cache.peek(keyKeep))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${eFirst.texture.name}",
                    "destroy:${eFirst.texture.name}",
                    "before:${eSecond.texture.name}",
                    "destroy:${eSecond.texture.name}",
                    "before:${eBoth.texture.name}",
                    "destroy:${eBoth.texture.name}",
                ),
                events,
            )
            assertTrue(eKeep.texture.nativeHandle != 0L)
        }

        // 3. FilamentSplitClearcoatCacheBase
        run {
            var nextHandle = 0x5300L
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            val cache = FilamentSplitClearcoatCacheBase<FakeTexture>(
                maxEntries = 8,
                maxBytes = 1024L,
                uploadTexture = { packed ->
                    val h = nextHandle++
                    FilamentSplitClearcoatCacheBase.Entry(
                        texture = FakeTexture("cc#$h", nativeHandle = h),
                        outputTransform = packed.outputTransform,
                        gpuBytes = packed.estimatedBytes,
                    )
                },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.name}"
                    immediateFlags += immediate
                    tex.nativeHandle = 0L
                },
            )
            cache.onBeforeDestroyTexture = { tex -> events += "before:${tex.name}" }

            val packed = PackedClearcoatResult(dummyData, bakedTransforms = false, outputTransform = xform, estimatedBytes = entryBytes)
            val keyFirst = SplitClearcoatKey(targetId, xform, otherA, xform, 64)
            val keySecond = SplitClearcoatKey(otherA, xform, targetId, xform, 64)
            val keyBoth = SplitClearcoatKey(targetId, xform, targetId, xform, 64)
            val keyKeep = SplitClearcoatKey(otherA, xform, otherB, xform, 64)

            val eFirst = checkNotNull(cache.getOrUpload(keyFirst, packed))
            val eSecond = checkNotNull(cache.getOrUpload(keySecond, packed))
            val eBoth = checkNotNull(cache.getOrUpload(keyBoth, packed))
            val eKeep = checkNotNull(cache.getOrUpload(keyKeep, packed))

            assertEquals(3, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(keyFirst))
            assertNull(cache.peek(keySecond))
            assertNull(cache.peek(keyBoth))
            assertNotNull(cache.peek(keyKeep))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${eFirst.texture.name}",
                    "destroy:${eFirst.texture.name}",
                    "before:${eSecond.texture.name}",
                    "destroy:${eSecond.texture.name}",
                    "before:${eBoth.texture.name}",
                    "destroy:${eBoth.texture.name}",
                ),
                events,
            )
            assertTrue(eKeep.texture.nativeHandle != 0L)
        }

        // 4. FilamentSplitSheenCacheBase
        run {
            var nextHandle = 0x5400L
            val events = mutableListOf<String>()
            val immediateFlags = mutableListOf<Boolean>()
            val cache = FilamentSplitSheenCacheBase<FakeTexture>(
                maxEntries = 8,
                maxBytes = 1024L,
                uploadTexture = { packed ->
                    val h = nextHandle++
                    FilamentSplitSheenCacheBase.Entry(
                        texture = FakeTexture("sheen#$h", nativeHandle = h),
                        requiresShaderSrgbDecode = false,
                        outputTransform = packed.outputTransform,
                        gpuBytes = packed.estimatedBytes,
                    )
                },
                destroyTextureFn = { tex, immediate ->
                    events += "destroy:${tex.name}"
                    immediateFlags += immediate
                    tex.nativeHandle = 0L
                },
            )
            cache.onBeforeDestroyTexture = { tex -> events += "before:${tex.name}" }

            val packed = PackedSheenResult(dummyData, bakedTransforms = false, outputTransform = xform, estimatedBytes = entryBytes)
            val keyFirst = SplitSheenKey(targetId, xform, otherA, xform, 64)
            val keySecond = SplitSheenKey(otherA, xform, targetId, xform, 64)
            val keyBoth = SplitSheenKey(targetId, xform, targetId, xform, 64)
            val keyKeep = SplitSheenKey(otherA, xform, otherB, xform, 64)

            val eFirst = checkNotNull(cache.getOrUpload(keyFirst, packed))
            val eSecond = checkNotNull(cache.getOrUpload(keySecond, packed))
            val eBoth = checkNotNull(cache.getOrUpload(keyBoth, packed))
            val eKeep = checkNotNull(cache.getOrUpload(keyKeep, packed))

            assertEquals(3, cache.evictBySourceTextureId(targetId))
            assertNull(cache.peek(keyFirst))
            assertNull(cache.peek(keySecond))
            assertNull(cache.peek(keyBoth))
            assertNotNull(cache.peek(keyKeep))
            assertEquals(1, cache.size)
            assertEquals(entryBytes, cache.estimatedGpuBytes)
            assertEquals(listOf(false, false, false), immediateFlags)
            assertEquals(
                listOf(
                    "before:${eFirst.texture.name}",
                    "destroy:${eFirst.texture.name}",
                    "before:${eSecond.texture.name}",
                    "destroy:${eSecond.texture.name}",
                    "before:${eBoth.texture.name}",
                    "destroy:${eBoth.texture.name}",
                ),
                events,
            )
            assertTrue(eKeep.texture.nativeHandle != 0L)
        }
    }

    @Test
    fun `WorldRendererLifecycle and DiagnosticsDelegate delegate derived PBR eviction to shared Filament helpers`() {
        val lifecycleSrc = loadPackage("world", "app.linkpoint.viewer.world", "WorldRenderer.initializeWorldRenderer")
        val callbackStart = lifecycleSrc.indexOf("gpuTextures.onBeforeDestroyTexture = {")
        val nullReplacementStart = lifecycleSrc.indexOf("if (replacement == null) {", startIndex = callbackStart)
        val pooledListenerStart = lifecycleSrc.indexOf("sharedPool.textureStreamer.onTexturePooled", startIndex = nullReplacementStart)
        assertTrue(
            "gpuTextures.onBeforeDestroyTexture null-replacement branch located",
            callbackStart in 0 until nullReplacementStart && nullReplacementStart < pooledListenerStart,
        )
        val evictionBlock = lifecycleSrc.substring(nullReplacementStart, pooledListenerStart)

        val expectedLifecycleSnippets = listOf(
            "evictFilamentDerivedPbrCachesOnTextureDestroy(",
            "ormRepackGpuCacheLazy = ormRepackGpuCacheLazy",
            "ormRepackPackCache = ormRepackPackCache",
            "clearcoatIridescenceGpuCacheLazy = clearcoatIridescenceGpuCacheLazy",
            "clearcoatIridescencePackCache = clearcoatIridescencePackCache",
            "diffuseTransmissionGpuCacheLazy = diffuseTransmissionGpuCacheLazy",
            "diffuseTransmissionPackCache = diffuseTransmissionPackCache",
            "splitSpecularGpuCacheLazy = splitSpecularGpuCacheLazy",
            "splitSpecularPackCache = splitSpecularPackCache",
            "splitTransmissionThicknessGpuCacheLazy = splitTransmissionThicknessGpuCacheLazy",
            "splitTransmissionThicknessPackCache = splitTransmissionThicknessPackCache",
            "splitClearcoatGpuCacheLazy = splitClearcoatGpuCacheLazy",
            "splitClearcoatPackCache = splitClearcoatPackCache",
            "splitSheenGpuCacheLazy = splitSheenGpuCacheLazy",
            "splitSheenPackCache = splitSheenPackCache",
        )
        for (snippet in expectedLifecycleSnippets) {
            assertTrue(
                "WorldRendererLifecycle null-replacement eviction block must contain `$snippet`",
                evictionBlock.contains(snippet),
            )
        }

        val diagnosticsSrc = loadPackage("world", "app.linkpoint.viewer.world", "WorldRendererDiagnosticsDelegate")
        val drainStart = diagnosticsSrc.indexOf("fun drainPendingGpuCacheFlush()")
        val meshFlushStart = diagnosticsSrc.indexOf("val evictAllLocalMeshes =", startIndex = drainStart)
        assertTrue(
            "drainPendingGpuCacheFlush texture eviction block located",
            drainStart in 0 until meshFlushStart,
        )
        val flushBlock = diagnosticsSrc.substring(drainStart, meshFlushStart)
        assertTrue(
            "drainPendingGpuCacheFlush must directly evict local Filament derived PBR textures",
            flushBlock.contains("evictFilamentDerivedPbrLocalTextures("),
        )
        assertTrue(
            "drainPendingGpuCacheFlush must directly evict targeted Filament derived PBR textures",
            flushBlock.contains("evictFilamentDerivedPbrCachesBySourceTextureId("),
        )
    }

    @Test
    fun `OfflineBuildStudioRenderer defers split PBR texture disposal and reclaims retired materials`() {
        val rendererSrc = loadPackage("world", "app.linkpoint.viewer.world", "OfflineBuildStudioRenderer")
        val uploaderSrc = loadPackage("world", "app.linkpoint.viewer.world", "OfflineBuildStudioRenderer.launchNextTextureLoadBatch")

        // 1. textureDestroyer field wired into both split PBR GPU caches.
        assertTrue(
            "OfflineBuildStudioRenderer must own a FilamentTextureDestroyer(engine)",
            rendererSrc.contains("internal val textureDestroyer = FilamentTextureDestroyer(engine)"),
        )
        val clearcoatStart = rendererSrc.indexOf("internal val splitClearcoatGpuCache: FilamentSplitClearcoatCache")
        val sheenStart = rendererSrc.indexOf("internal val splitSheenGpuCache: FilamentSplitSheenCache")
        val attemptedStart = rendererSrc.indexOf("internal val attemptedSplitClearcoatKeys")
        assertTrue(
            "splitClearcoatGpuCache and splitSheenGpuCache declarations located",
            clearcoatStart in 0 until sheenStart && sheenStart < attemptedStart,
        )
        assertTrue(
            "splitClearcoatGpuCache must receive textureDestroyer",
            rendererSrc.substring(clearcoatStart, sheenStart).contains("textureDestroyer = textureDestroyer"),
        )
        assertTrue(
            "splitSheenGpuCache must receive textureDestroyer",
            rendererSrc.substring(sheenStart, attemptedStart).contains("textureDestroyer = textureDestroyer"),
        )

        // 2. Active frame loop advances deferred texture disposal after endFrame().
        val endFrameIdx = rendererSrc.indexOf("activeRenderer.endFrame()")
        val onFrameCompletedIdx = rendererSrc.indexOf("textureDestroyer.onFrameCompleted()", startIndex = endFrameIdx)
        assertTrue(
            "textureDestroyer.onFrameCompleted() must run after activeRenderer.endFrame()",
            endFrameIdx >= 0 && onFrameCompletedIdx in (endFrameIdx + 1)..(endFrameIdx + 120),
        )

        // 3. Bounded teardown flushes textureDestroyer; stalled-backend abandonment clears CPU-only without flushAll().
        val teardownStart = rendererSrc.indexOf("destroySceneResources = {")
        val abandonFnStart = rendererSrc.indexOf("private fun abandonBuildStudioResourcesCpuOnly()")
        val companionStart = rendererSrc.indexOf("companion object {", startIndex = abandonFnStart)
        assertTrue(
            "destroySceneResources and abandonBuildStudioResourcesCpuOnly located",
            teardownStart in 0 until abandonFnStart && abandonFnStart in 0 until companionStart,
        )
        val teardownBody = rendererSrc.substring(teardownStart, abandonFnStart)
        assertTrue(
            "bounded teardown must wire flushAllTextures = { textureDestroyer.flushAll() }",
            teardownBody.contains("flushAllTextures = { textureDestroyer.flushAll() }"),
        )
        val abandonBody = rendererSrc.substring(abandonFnStart, companionStart)
        assertFalse(
            "abandonBuildStudioResourcesCpuOnly must not call textureDestroyer.flushAll()",
            abandonBody.contains("textureDestroyer.flushAll()"),
        )
        assertTrue(
            "abandonBuildStudioResourcesCpuOnly must call textureDestroyer.clearCpuOnly()",
            abandonBody.contains("textureDestroyer.clearCpuOnly()"),
        )

        // 4. Trim host moves split GPU cache clears and textureDestroyer.flushAll() into onEvictAuxiliaryGpuTextures.
        val trimHostStart = rendererSrc.indexOf("private val trimHost: FilamentBuildStudioTrimHost<Texture>")
        val auxEvictStart = rendererSrc.indexOf("onEvictAuxiliaryGpuTextures = {", startIndex = trimHostStart)
        val reclaimHookStart = rendererSrc.indexOf("onReclaimRetiredMaterials =", startIndex = auxEvictStart)
        val sessionCachesStart = rendererSrc.indexOf("onClearSessionCaches = {", startIndex = reclaimHookStart)
        val markDirtyStart = rendererSrc.indexOf("onMarkSceneGeometryDirty =", startIndex = sessionCachesStart)
        assertTrue(
            "trimHost auxiliary eviction and session cache hooks located",
            trimHostStart in 0 until auxEvictStart &&
                auxEvictStart < reclaimHookStart &&
                reclaimHookStart < sessionCachesStart &&
                sessionCachesStart < markDirtyStart,
        )
        val auxEvictBody = rendererSrc.substring(auxEvictStart, reclaimHookStart)
        for (snippet in listOf(
            "splitClearcoatGpuCache.clear()",
            "splitSheenGpuCache.clear()",
            "attemptedSplitClearcoatKeys.clear()",
            "attemptedSplitSheenKeys.clear()",
            "textureDestroyer.flushAll()",
        )) {
            assertTrue(
                "onEvictAuxiliaryGpuTextures must contain `$snippet`",
                auxEvictBody.contains(snippet),
            )
        }
        val sessionCachesBody = rendererSrc.substring(sessionCachesStart, markDirtyStart)
        assertFalse(
            "onClearSessionCaches must not clear splitClearcoatGpuCache",
            sessionCachesBody.contains("splitClearcoatGpuCache.clear()"),
        )
        assertFalse(
            "onClearSessionCaches must not clear splitSheenGpuCache",
            sessionCachesBody.contains("splitSheenGpuCache.clear()"),
        )
        assertFalse(
            "onClearSessionCaches must not flush textureDestroyer",
            sessionCachesBody.contains("textureDestroyer.flushAll()"),
        )

        // 5. Tier downgrade reclaims retired materials after clearing split caches via applyBuildStudioTierTransitionCleanup.
        val tierCleanupStart = rendererSrc.indexOf("applyBuildStudioTierTransitionCleanup(")
        val upgradedStart = rendererSrc.indexOf("val upgraded =", startIndex = tierCleanupStart)
        assertTrue("drainPendingDeviceTier applyBuildStudioTierTransitionCleanup located", tierCleanupStart in 0 until upgradedStart)
        val tierCleanupBody = rendererSrc.substring(tierCleanupStart, upgradedStart)
        assertTrue(
            "drainPendingDeviceTier must pass reclaimRetiredMaterials = ::reclaimUnusedRetiredMaterials",
            tierCleanupBody.contains("reclaimRetiredMaterials = ::reclaimUnusedRetiredMaterials"),
        )
        assertTrue(
            "drainPendingDeviceTier must clear splitClearcoatGpuCache and splitSheenGpuCache",
            tierCleanupBody.contains("splitClearcoatGpuCache.clear()") && tierCleanupBody.contains("splitSheenGpuCache.clear()"),
        )

        // 6. Split PBR upload path reclaims retired materials in onUploadedAny after split getOrUpload.
        val splitScheduleStart = uploaderSrc.indexOf("splitExtendedPackScheduler.schedule(")
        val launchNextBatchStart = uploaderSrc.indexOf("internal fun OfflineBuildStudioRenderer.launchNextTextureLoadBatch()", startIndex = splitScheduleStart)
        assertTrue("split PBR upload scheduler block located", splitScheduleStart in 0 until launchNextBatchStart)
        val splitScheduleBody = uploaderSrc.substring(splitScheduleStart, launchNextBatchStart)
        val uploadedAnyIdx = splitScheduleBody.indexOf("onUploadedAny = {")
        val uploadReclaimIdx = splitScheduleBody.indexOf("reclaimUnusedRetiredMaterials()", startIndex = uploadedAnyIdx)
        assertTrue(
            "OfflineBuildStudioPrimUploader must call reclaimUnusedRetiredMaterials() in onUploadedAny after split getOrUpload",
            uploadedAnyIdx >= 0 && uploadReclaimIdx > uploadedAnyIdx,
        )
    }
}
