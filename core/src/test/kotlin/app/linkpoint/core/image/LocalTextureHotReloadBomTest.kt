package app.linkpoint.core.image

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class LocalTextureHotReloadBomTest {

    private fun solidRgba(
        width: Int,
        height: Int,
        r: Int = 200,
        g: Int = 100,
        b: Int = 50,
        a: Int = 255,
    ): ByteArray {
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

    private fun noopHttp(): Http = object : Http {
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

    @Test
    fun `updatePixels replaces pixels in place preserving UUID bindings and bumping contentVersion`() {
        val registry = LocalTextureRegistry()
        val (initial, _) = registry.register(
            displayName = "UV Tattoo",
            width = 32,
            height = 32,
            rgbaBottomUp = solidRgba(32, 32, r = 10, g = 20, b = 30, a = 255),
            hasAlpha = false,
            pngBytes = byteArrayOf(1, 2, 3),
        )
        assertEquals(0L, initial.contentVersion)

        val originalServerTex = UUID.randomUUID()
        assertTrue(registry.bindFace(101L, 0, initial.id, originalServerTex))
        assertTrue(registry.bindBomChannel(AvatarTextureSlots.UPPER_BAKED, initial.id))

        val updatedResult = registry.updatePixels(
            localTextureId = initial.id,
            width = 64,
            height = 64,
            rgbaBottomUp = solidRgba(64, 64, r = 240, g = 128, b = 64, a = 180),
            hasAlpha = true,
            pngBytes = byteArrayOf(9, 8, 7, 6, 5),
        )
        assertNotNull(updatedResult)
        val (updated, evicted) = updatedResult!!
        assertTrue(evicted.isEmpty())
        assertEquals(initial.id, updated.id)
        assertEquals("UV Tattoo", updated.displayName)
        assertEquals(1L, updated.contentVersion)
        assertEquals(64, updated.textureData.width)
        assertEquals(64, updated.textureData.height)
        assertTrue(updated.hasAlpha)
        assertEquals(5, updated.pngBytes.size)
        assertEquals(240.toByte(), updated.textureData.levels.first()[0])
        assertEquals(180.toByte(), updated.textureData.levels.first()[3])
        // Prim-face and BoM bindings must survive in-place hot-reload.
        assertEquals(1, registry.bindingsForTexture(initial.id).size)
        assertEquals(listOf(AvatarTextureSlots.UPPER_BAKED), registry.bomBindingsForTexture(initial.id).map { it.bakedSlot })
        assertEquals(initial.id, registry.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
    }

    @Test
    fun `updatePixels returns null for unknown or non-synthetic UUIDs and enforces dimension cap`() {
        val registry = LocalTextureRegistry()
        val constrained = LocalTextureRegistry.budgetForTier(DeviceTier.CONSTRAINED)
        val _ = registry.updateBudget(
            maxDimension = constrained.maxDimension,
            maxEntries = constrained.maxEntries,
            maxTotalBytes = constrained.maxTotalBytes,
        )
        assertNull(
            registry.updatePixels(
                localTextureId = UUID.randomUUID(),
                width = 32,
                height = 32,
                rgbaBottomUp = solidRgba(32, 32),
                hasAlpha = false,
                pngBytes = byteArrayOf(1),
            ),
        )

        val (entry, _) = registry.register(
            displayName = "Small",
            width = 64,
            height = 64,
            rgbaBottomUp = solidRgba(64, 64),
            hasAlpha = false,
            pngBytes = byteArrayOf(1),
        )
        // Inputs larger than tier maxDimension (256) are box-downsampled to fit maxDimension.
        val downsampled = registry.updatePixels(
            localTextureId = entry.id,
            width = 512,
            height = 512,
            rgbaBottomUp = solidRgba(512, 512),
            hasAlpha = false,
            pngBytes = byteArrayOf(1),
        )
        assertNotNull(downsampled)
        assertEquals(256, downsampled!!.first.textureData.width)
        assertEquals(256, downsampled.first.textureData.height)

        var threwOversized = false
        try {
            val _ = registry.updatePixels(
                localTextureId = entry.id,
                width = 2048,
                height = 2048,
                rgbaBottomUp = ByteArray(2048 * 2048 * 4),
                hasAlpha = false,
                pngBytes = byteArrayOf(1),
            )
        } catch (_: IllegalArgumentException) {
            threwOversized = true
        }
        assertTrue("Dimensions above 1024 px must be rejected", threwOversized)
    }

    @Test
    fun `BoM channel bindings resolve through AvatarAppearanceResolver without mutating appearance state`() {
        val registry = LocalTextureRegistry()
        val (entry, _) = registry.register(
            displayName = "Head Makeup",
            width = 32,
            height = 32,
            rgbaBottomUp = solidRgba(32, 32),
            hasAlpha = true,
            pngBytes = byteArrayOf(1, 2),
        )
        val serverHeadBake = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val avatarTe = TextureEntry(
            default = FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            faces = mapOf(
                AvatarTextureSlots.HEAD_BAKED to FaceAppearance(serverHeadBake, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            ),
        )
        val state = AvatarAppearanceState(avatarId = UUID.randomUUID(), textures = avatarTe)

        // Before binding, resolves to server baked texture.
        assertEquals(
            serverHeadBake,
            AvatarAppearanceResolver.resolveTexture(
                id = AvatarTextureSlots.BOM_HEAD,
                state = state,
                avatarObjectTextures = avatarTe,
                localBomOverride = registry::resolveBomOverride,
            ).textureId,
        )

        // Bind synthetic texture to HEAD_BAKED.
        assertTrue(registry.bindBomChannel(AvatarTextureSlots.HEAD_BAKED, entry.id))
        assertEquals(
            entry.id,
            AvatarAppearanceResolver.resolveTexture(
                id = AvatarTextureSlots.BOM_HEAD,
                state = state,
                avatarObjectTextures = avatarTe,
                localBomOverride = registry::resolveBomOverride,
            ).textureId,
        )
        // Server AvatarAppearanceState remains untouched and contains no synthetic UUID.
        assertEquals(serverHeadBake, state.textures?.face(AvatarTextureSlots.HEAD_BAKED)?.textureId)
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(state.textures!!))

        // Removing the local texture clears the BoM binding.
        val _ = registry.removeTexture(entry.id)
        assertNull(registry.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
        assertEquals(
            serverHeadBake,
            AvatarAppearanceResolver.resolveTexture(
                id = AvatarTextureSlots.BOM_HEAD,
                state = state,
                avatarObjectTextures = avatarTe,
                localBomOverride = registry::resolveBomOverride,
            ).textureId,
        )
    }

    @Test
    fun `sanitizeAvatarTextureEntry strips synthetic local UUIDs from default and face slots`() {
        val registry = LocalTextureRegistry()
        val (entry, _) = registry.register(
            displayName = "Sneaky Local",
            width = 16,
            height = 16,
            rgbaBottomUp = solidRgba(16, 16),
            hasAlpha = true,
            pngBytes = byteArrayOf(1),
        )
        val realId = UUID.fromString("12345678-1234-5678-1234-567812345678")
        val dirty = TextureEntry(
            default = FaceAppearance(entry.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            faces = mapOf(
                AvatarTextureSlots.HEAD_BAKED to FaceAppearance(entry.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                AvatarTextureSlots.UPPER_BAKED to FaceAppearance(realId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            ),
        )
        val clean = LocalTextureRegistry.sanitizeAvatarTextureEntry(dirty)
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(clean))
        assertEquals(AvatarTextureSlots.IMG_DEFAULT_AVATAR, clean.default.textureId)
        assertEquals(AvatarTextureSlots.IMG_DEFAULT_AVATAR, clean.face(AvatarTextureSlots.HEAD_BAKED).textureId)
        assertEquals(realId, clean.face(AvatarTextureSlots.UPPER_BAKED).textureId)
    }

    @Test
    fun `SceneStore notifyAppearanceRevision bumps appearanceRevision structuralVersion and version without mutating avatarStates`() {
        val scene = SceneStore()
        val avatarId = UUID.randomUUID()
        val serverTex = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val teBytes = TextureEntry(
            default = FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            faces = mapOf(
                AvatarTextureSlots.HEAD_BAKED to FaceAppearance(serverTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
            ),
        ).serialize()
        assertTrue(scene.applyAvatarAppearance(avatarId, teBytes, ByteArray(0), 1, 1, Vec3.ZERO))
        val stateBefore = scene.avatarAppearance(avatarId)

        val appearanceBefore = scene.appearanceRevision.value
        val structuralBefore = scene.structuralVersion
        val structuralRevBefore = scene.structuralRevision.value
        val versionBefore = scene.version

        scene.notifyAppearanceRevision()

        assertEquals(appearanceBefore + 1L, scene.appearanceRevision.value)
        assertEquals(structuralBefore + 1L, scene.structuralVersion)
        assertEquals(structuralRevBefore + 1L, scene.structuralRevision.value)
        assertEquals(versionBefore + 1L, scene.version)
        assertEquals(stateBefore, scene.avatarAppearance(avatarId))
    }

    @Test
    fun `ViewerSession local BoM bind clear remove trim clearAll and hot-reload bump appearanceRevision structuralVersion and version`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = noopHttp(), scope = scope)
            val (entry1, _) = session.localTextures.register(
                displayName = "Lower Tattoo",
                width = 32,
                height = 32,
                rgbaBottomUp = solidRgba(32, 32),
                hasAlpha = true,
                pngBytes = byteArrayOf(1, 2),
            )

            // 1. Bind local BoM override.
            val revBeforeBind = session.scene.appearanceRevision.value
            val structBeforeBind = session.scene.structuralVersion
            val verBeforeBind = session.scene.version
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.LOWER_BAKED, entry1.id))
            assertTrue(session.scene.appearanceRevision.value > revBeforeBind)
            assertTrue(session.scene.structuralVersion > structBeforeBind)
            assertTrue(session.scene.version > verBeforeBind)
            assertEquals(entry1.id, session.localTextures.resolveBomOverride(AvatarTextureSlots.LOWER_BAKED))

            // 2. Hot-reload local texture bound to BoM channel and verify FilamentRenderPolicy triggers sync at MIN_SCENE_SYNC_INTERVAL_MS.
            val lastSyncedStructural = session.scene.structuralVersion
            val syncCheckMs = 1_000L + FilamentRenderPolicy.MIN_SCENE_SYNC_INTERVAL_MS
            assertFalse(
                FilamentRenderPolicy.shouldRunSceneSync(
                    nowMs = syncCheckMs,
                    lastSyncMs = 1_000L,
                    sceneVersionChanged = session.scene.structuralVersion != lastSyncedStructural,
                    forceSync = false,
                    gpuOverloaded = false,
                    batterySaver = false,
                ),
            )
            val updated = session.localTextures.updatePixels(
                localTextureId = entry1.id,
                width = 32,
                height = 32,
                rgbaBottomUp = solidRgba(32, 32, r = 10, g = 220, b = 30, a = 255),
                hasAlpha = false,
                pngBytes = byteArrayOf(3, 4),
            )
            assertNotNull(updated)
            assertTrue(session.localTextures.bomBindingsForTexture(entry1.id).isNotEmpty())
            val revBeforeReload = session.scene.appearanceRevision.value
            val structBeforeReload = session.scene.structuralVersion
            val verBeforeReload = session.scene.version
            session.scene.notifyAppearanceRevision()
            assertTrue(session.scene.appearanceRevision.value > revBeforeReload)
            assertTrue(session.scene.structuralVersion > structBeforeReload)
            assertTrue(session.scene.version > verBeforeReload)
            assertTrue(
                "Filament must schedule immediate scene sync after local BoM hot-reload",
                FilamentRenderPolicy.shouldRunSceneSync(
                    nowMs = syncCheckMs,
                    lastSyncMs = 1_000L,
                    sceneVersionChanged = session.scene.structuralVersion != lastSyncedStructural,
                    forceSync = false,
                    gpuOverloaded = false,
                    batterySaver = false,
                ),
            )

            // 3. Clear local BoM override.
            val revBeforeClear = session.scene.appearanceRevision.value
            val structBeforeClear = session.scene.structuralVersion
            val verBeforeClear = session.scene.version
            assertTrue(session.clearLocalBomOverride(AvatarTextureSlots.LOWER_BAKED))
            assertTrue(session.scene.appearanceRevision.value > revBeforeClear)
            assertTrue(session.scene.structuralVersion > structBeforeClear)
            assertTrue(session.scene.version > verBeforeClear)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.LOWER_BAKED))

            // 4. Remove local texture bound to a BoM channel.
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, entry1.id))
            val revBeforeRemove = session.scene.appearanceRevision.value
            val structBeforeRemove = session.scene.structuralVersion
            val verBeforeRemove = session.scene.version
            session.removeLocalTexture(entry1.id)
            assertTrue(session.scene.appearanceRevision.value > revBeforeRemove)
            assertTrue(session.scene.structuralVersion > structBeforeRemove)
            assertTrue(session.scene.version > verBeforeRemove)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))

            // 5. Trim local textures aggressively when a BoM override is active.
            val (entry2, _) = session.localTextures.register(
                displayName = "Upper Tattoo",
                width = 32,
                height = 32,
                rgbaBottomUp = solidRgba(32, 32),
                hasAlpha = true,
                pngBytes = byteArrayOf(5, 6),
            )
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.UPPER_BAKED, entry2.id))
            val revBeforeTrim = session.scene.appearanceRevision.value
            val structBeforeTrim = session.scene.structuralVersion
            val verBeforeTrim = session.scene.version
            val evicted = session.trimLocalTextures(aggressive = true)
            assertTrue(entry2.id in evicted)
            assertTrue(session.scene.appearanceRevision.value > revBeforeTrim)
            assertTrue(session.scene.structuralVersion > structBeforeTrim)
            assertTrue(session.scene.version > verBeforeTrim)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))

            // 6. Clear all local textures when a BoM override is active.
            val (entry3, _) = session.localTextures.register(
                displayName = "Eyes Makeup",
                width = 32,
                height = 32,
                rgbaBottomUp = solidRgba(32, 32),
                hasAlpha = true,
                pngBytes = byteArrayOf(7, 8),
            )
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.EYES_BAKED, entry3.id))
            val revBeforeClearAll = session.scene.appearanceRevision.value
            val structBeforeClearAll = session.scene.structuralVersion
            val verBeforeClearAll = session.scene.version
            val cleared = session.clearLocalTextures()
            assertTrue(entry3.id in cleared)
            assertTrue(session.scene.appearanceRevision.value > revBeforeClearAll)
            assertTrue(session.scene.structuralVersion > structBeforeClearAll)
            assertTrue(session.scene.version > verBeforeClearAll)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.EYES_BAKED))

            // 7. Removing or clearing local textures with no BoM binding does not bump appearanceRevision or structuralVersion.
            val (unboundEntry, _) = session.localTextures.register(
                displayName = "Unbound",
                width = 16,
                height = 16,
                rgbaBottomUp = solidRgba(16, 16),
                hasAlpha = false,
                pngBytes = byteArrayOf(9),
            )
            val revUnbound = session.scene.appearanceRevision.value
            val structUnbound = session.scene.structuralVersion
            session.removeLocalTexture(unboundEntry.id)
            assertEquals(revUnbound, session.scene.appearanceRevision.value)
            assertEquals(structUnbound, session.scene.structuralVersion)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `clearFaceBindings clears bomBindings updates activeBomBindings and returns BoM UUIDs`() {
        val registry = LocalTextureRegistry()
        val (bomEntry, _) = registry.register(
            displayName = "BoM Only Skin",
            width = 32,
            height = 32,
            rgbaBottomUp = solidRgba(32, 32),
            hasAlpha = true,
            pngBytes = byteArrayOf(1, 2, 3),
        )
        val (faceEntry, _) = registry.register(
            displayName = "Prim Face Wood",
            width = 32,
            height = 32,
            rgbaBottomUp = solidRgba(32, 32),
            hasAlpha = false,
            pngBytes = byteArrayOf(4, 5, 6),
        )

        // 1. Only BoM binding active (no prim-face or PBR face bindings).
        assertTrue(registry.bindBomChannel(AvatarTextureSlots.HEAD_BAKED, bomEntry.id))
        assertEquals(1, registry.activeBomBindings.value.size)
        assertEquals(bomEntry.id, registry.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))

        val bomOnlyBoundIds = registry.clearFaceBindings()
        assertEquals(setOf(bomEntry.id), bomOnlyBoundIds)
        assertTrue(registry.activeBomBindings.value.isEmpty())
        assertNull(registry.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
        // Registered entries remain intact across clearFaceBindings().
        assertNotNull(registry.get(bomEntry.id))
        assertNotNull(registry.get(faceEntry.id))

        // 2. Both prim-face and BoM bindings active simultaneously.
        assertTrue(registry.bindFace(202L, 0, faceEntry.id, UUID.randomUUID()))
        assertTrue(registry.bindBomChannel(AvatarTextureSlots.UPPER_BAKED, bomEntry.id))
        val combinedBoundIds = registry.clearFaceBindings()
        assertEquals(setOf(faceEntry.id, bomEntry.id), combinedBoundIds)
        assertTrue(registry.activeBindings.value.isEmpty())
        assertTrue(registry.activeBomBindings.value.isEmpty())
        assertNull(registry.bindingForFace(202L, 0))
        assertNull(registry.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
    }

    @Test
    fun `ViewerSession clearLocalTextureBindings clears BoM overrides and bumps appearanceRevision only when BoM was active`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = noopHttp(), scope = scope)
            val (bomEntry, _) = session.localTextures.register(
                displayName = "Region Change Tattoo",
                width = 32,
                height = 32,
                rgbaBottomUp = solidRgba(32, 32),
                hasAlpha = true,
                pngBytes = byteArrayOf(1, 2),
            )

            // Active BoM override -> clearLocalTextureBindings clears it, returns its UUID, and bumps appearanceRevision.
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.UPPER_BAKED, bomEntry.id))
            assertEquals(bomEntry.id, session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))

            val revBefore = session.scene.appearanceRevision.value
            val structBefore = session.scene.structuralVersion
            val verBefore = session.scene.version
            val evicted = session.clearLocalTextureBindings()
            assertEquals(setOf(bomEntry.id), evicted)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
            assertTrue(session.localTextures.activeBomBindings.value.isEmpty())
            assertEquals(revBefore + 1L, session.scene.appearanceRevision.value)
            assertEquals(structBefore + 1L, session.scene.structuralVersion)
            assertEquals(verBefore + 1L, session.scene.version)

            // Subsequent call with no BoM bindings active must be a no-op on appearanceRevision and structuralVersion.
            val revIdle = session.scene.appearanceRevision.value
            val structIdle = session.scene.structuralVersion
            val secondEvicted = session.clearLocalTextureBindings()
            assertTrue(secondEvicted.isEmpty())
            assertEquals(revIdle, session.scene.appearanceRevision.value)
            assertEquals(structIdle, session.scene.structuralVersion)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `onClearedBomSlots fires outside internal lock on every clearing mutation and stays silent on prim-only mutations`() {
        val clearedEvents = ArrayList<List<Int>>()
        val executor = Executors.newSingleThreadExecutor()
        var registryRef: LocalTextureRegistry? = null
        try {
            val registry = LocalTextureRegistry(
                maxEntries = 4,
                maxTotalPixelBytes = 64L * 1024L,
                onClearedBomSlots = { slots ->
                    val reg = registryRef!!
                    // Proves LocalTextureRegistry.lock is released before invoking the callback:
                    // a different thread can acquire the lock synchronously without deadlocking.
                    val _ = executor.submit<Int> { reg.size }.get(2, TimeUnit.SECONDS)
                    for (slot in slots) {
                        assertNull(reg.resolveBomOverride(slot))
                    }
                    val _ = clearedEvents.add(slots)
                },
            )
            registryRef = registry

            // 1. register eviction of a BoM-bound texture fires onClearedBomSlots.
            val (bom1, _) = registry.register("BoM1", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.HEAD_BAKED, bom1.id))
            val (prim1, _) = registry.register("Prim1", 16, 16, solidRgba(16, 16), false)
            assertTrue(registry.bindFace(10L, 0, prim1.id, UUID.randomUUID()))
            val _ = registry.register("Pad1", 16, 16, solidRgba(16, 16), false)
            val _ = registry.register("Pad2", 16, 16, solidRgba(16, 16), false)
            assertTrue(clearedEvents.isEmpty())

            // 5th entry evicts bom1 (oldest) -> callback fires with HEAD_BAKED.
            val _ = registry.register("Pad3", 16, 16, solidRgba(16, 16), false)
            assertEquals(listOf(listOf(AvatarTextureSlots.HEAD_BAKED)), clearedEvents)

            // 6th entry evicts prim1 (prim-only, no BoM) -> callback must NOT fire.
            val _ = registry.register("Pad4", 16, 16, solidRgba(16, 16), false)
            assertEquals(1, clearedEvents.size)

            // 2. registerPbrMaterial eviction of a BoM-bound texture fires onClearedBomSlots.
            val _ = registry.clear()
            clearedEvents.clear()
            val (bomPbr, _) = registry.register("BoMPbr", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.UPPER_BAKED, bomPbr.id))
            val _ = registry.register("PadPbr", 16, 16, solidRgba(16, 16), false)
            val maps = PbrMaterialSynthesizer.synthesize(
                rgbaBottomUp = solidRgba(16, 16),
                size = 16,
                params = PbrSynthesisParams(),
            )
            // PBR adds 3 textures (total 5 > maxEntries 4) -> evicts bomPbr.
            val _ = registry.registerPbrMaterial("Brick", maps)
            assertEquals(listOf(listOf(AvatarTextureSlots.UPPER_BAKED)), clearedEvents)

            // 3. updatePixels size growth evicting a DIFFERENT BoM-bound texture fires onClearedBomSlots.
            val _ = registry.clear()
            clearedEvents.clear()
            val _ = registry.updateBudget(maxDimension = 256, maxEntries = 4, maxTotalBytes = 12L * 1024L)
            val (bomEvictedByGrow, _) = registry.register("BoMEvicted", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.LOWER_BAKED, bomEvictedByGrow.id))
            val (growing, _) = registry.register("Growing", 16, 16, solidRgba(16, 16), false)
            // Growing from 16x16 (~1.4 KB) to 64x64 (~21.8 KB) exceeds 12 KB cap and evicts bomEvictedByGrow.
            val growResult = registry.updatePixels(growing.id, 64, 64, solidRgba(64, 64), false)
            assertNotNull(growResult)
            assertTrue(bomEvictedByGrow.id in growResult!!.second)
            assertEquals(listOf(listOf(AvatarTextureSlots.LOWER_BAKED)), clearedEvents)

            // 4. updateBudget tightening evicts BoM-bound texture -> fires onClearedBomSlots.
            val _ = registry.clear()
            clearedEvents.clear()
            val _ = registry.updateBudget(maxDimension = 256, maxEntries = 4, maxTotalBytes = 64L * 1024L)
            val (bomBudget, _) = registry.register("BoMBudget", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.EYES_BAKED, bomBudget.id))
            val _ = registry.register("KeepBudget", 16, 16, solidRgba(16, 16), false)
            val budgetResult = registry.updateBudget(maxDimension = 256, maxEntries = 1, maxTotalBytes = 64L * 1024L)
            assertEquals(listOf(AvatarTextureSlots.EYES_BAKED), budgetResult.clearedBomSlots)
            assertEquals(listOf(listOf(AvatarTextureSlots.EYES_BAKED)), clearedEvents)

            // 5. trimMemory(aggressive = false) and trimMemory(aggressive = true) fire onClearedBomSlots.
            val _ = registry.clear()
            clearedEvents.clear()
            val _ = registry.updateBudget(maxDimension = 256, maxEntries = 2, maxTotalBytes = 64L * 1024L)
            val (bomTrimSoft, _) = registry.register("BoMTrimSoft", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.SKIRT_BAKED, bomTrimSoft.id))
            val (bomTrimHard, _) = registry.register("BoMTrimHard", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.HAIR_BAKED, bomTrimHard.id))
            val softTrim = registry.trimMemory(aggressive = false)
            assertEquals(listOf(AvatarTextureSlots.SKIRT_BAKED), softTrim.clearedBomSlots)
            assertEquals(listOf(listOf(AvatarTextureSlots.SKIRT_BAKED)), clearedEvents)
            val hardTrim = registry.trimMemory(aggressive = true)
            assertEquals(listOf(AvatarTextureSlots.HAIR_BAKED), hardTrim.clearedBomSlots)
            assertEquals(
                listOf(listOf(AvatarTextureSlots.SKIRT_BAKED), listOf(AvatarTextureSlots.HAIR_BAKED)),
                clearedEvents,
            )

            // 6. removeTexture and promoteTexture fire onClearedBomSlots when bound, silent when unbound.
            clearedEvents.clear()
            val _ = registry.updateBudget(maxDimension = 256, maxEntries = 4, maxTotalBytes = 64L * 1024L)
            val (bomRemove, _) = registry.register("BoMRemove", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.LEFTARM_BAKED, bomRemove.id))
            val _ = registry.removeTexture(bomRemove.id)
            assertEquals(listOf(listOf(AvatarTextureSlots.LEFTARM_BAKED)), clearedEvents)

            val (bomPromote, _) = registry.register("BoMPromote", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.LEFTLEG_BAKED, bomPromote.id))
            val promotions = registry.promoteTexture(bomPromote.id, UUID.randomUUID())
            assertTrue(promotions.isEmpty())
            assertEquals(
                listOf(listOf(AvatarTextureSlots.LEFTARM_BAKED), listOf(AvatarTextureSlots.LEFTLEG_BAKED)),
                clearedEvents,
            )

            val (primOnly, _) = registry.register("PrimOnly", 16, 16, solidRgba(16, 16), false)
            assertTrue(registry.bindFace(20L, 0, primOnly.id, UUID.randomUUID()))
            val _ = registry.promoteTexture(primOnly.id, UUID.randomUUID())
            assertEquals(2, clearedEvents.size)

            // 7. clearFaceBindings and clear fire onClearedBomSlots only when BoM bindings exist.
            clearedEvents.clear()
            val (bomClear, _) = registry.register("BoMClear", 16, 16, solidRgba(16, 16), true)
            assertTrue(registry.bindBomChannel(AvatarTextureSlots.AUX1_BAKED, bomClear.id))
            val _ = registry.clearFaceBindings()
            assertEquals(listOf(listOf(AvatarTextureSlots.AUX1_BAKED)), clearedEvents)
            // Second clearFaceBindings with no BoM bindings must be silent.
            val _ = registry.clearFaceBindings()
            assertEquals(1, clearedEvents.size)

            assertTrue(registry.bindBomChannel(AvatarTextureSlots.AUX2_BAKED, bomClear.id))
            val _ = registry.clear()
            assertEquals(
                listOf(listOf(AvatarTextureSlots.AUX1_BAKED), listOf(AvatarTextureSlots.AUX2_BAKED)),
                clearedEvents,
            )
            // Second clear with no BoM bindings must be silent.
            val _ = registry.clear()
            assertEquals(2, clearedEvents.size)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `ViewerSession increments appearanceRevision on BoM eviction from register registerPbrMaterial updateBudget applyDeviceTier and promoteLocalTextureToServerAsset`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = noopHttp(), scope = scope)

            // 1. Registering a new local texture that evicts a BoM-bound texture increments appearanceRevision.
            val _ = session.localTextures.updateBudget(maxDimension = 256, maxEntries = 2, maxTotalBytes = 64L * 1024L)
            val (bomTex1, _) = session.localTextures.register("BoM1", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, bomTex1.id))
            val _ = session.localTextures.register("Fill1", 16, 16, solidRgba(16, 16), false)

            val revBeforeRegEvict = session.scene.appearanceRevision.value
            val (_, regEvicted) = session.localTextures.register("Evictor1", 16, 16, solidRgba(16, 16), false)
            assertTrue(bomTex1.id in regEvicted)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
            assertEquals(revBeforeRegEvict + 1L, session.scene.appearanceRevision.value)

            // 2. Registering a PBR material that evicts a BoM-bound texture increments appearanceRevision.
            val _ = session.clearLocalTextures()
            val _ = session.localTextures.updateBudget(maxDimension = 256, maxEntries = 3, maxTotalBytes = 256L * 1024L)
            val (bomTex2, _) = session.localTextures.register("BoM2", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.UPPER_BAKED, bomTex2.id))
            val maps = PbrMaterialSynthesizer.synthesize(
                rgbaBottomUp = solidRgba(16, 16),
                size = 16,
                params = PbrSynthesisParams(),
            )
            val revBeforePbrEvict = session.scene.appearanceRevision.value
            val (_, pbrEvicted) = session.localTextures.registerPbrMaterial("Metal", maps)
            assertTrue(bomTex2.id in pbrEvicted)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
            assertEquals(revBeforePbrEvict + 1L, session.scene.appearanceRevision.value)

            // 3. Tightening budget via updateBudget increments appearanceRevision when BoM slot clears.
            val _ = session.clearLocalTextures()
            val _ = session.localTextures.updateBudget(maxDimension = 256, maxEntries = 4, maxTotalBytes = 256L * 1024L)
            val (bomTex3, _) = session.localTextures.register("BoM3", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.LOWER_BAKED, bomTex3.id))
            val _ = session.localTextures.register("Keep3", 16, 16, solidRgba(16, 16), false)
            val revBeforeBudget = session.scene.appearanceRevision.value
            val _ = session.localTextures.updateBudget(maxDimension = 256, maxEntries = 1, maxTotalBytes = 256L * 1024L)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.LOWER_BAKED))
            assertEquals(revBeforeBudget + 1L, session.scene.appearanceRevision.value)

            // 4. Device tier reclassification (STANDARD -> CONSTRAINED) increments appearanceRevision when BoM slot clears.
            val _ = session.clearLocalTextures()
            session.applyDeviceTier(DeviceTier.STANDARD)
            val (bomTier, _) = session.localTextures.register("BoMTier", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.EYES_BAKED, bomTier.id))
            repeat(LocalTextureRegistry.CONSTRAINED_MAX_ENTRIES) { idx ->
                val _ = session.localTextures.register("TierFill$idx", 16, 16, solidRgba(16, 16), false)
            }
            val revBeforeTierDowngrade = session.scene.appearanceRevision.value
            session.applyDeviceTier(DeviceTier.CONSTRAINED)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.EYES_BAKED))
            assertEquals(revBeforeTierDowngrade + 1L, session.scene.appearanceRevision.value)

            // 5. promoteLocalTextureToServerAsset on a BoM-only texture (zero prim faces) increments appearanceRevision.
            val _ = session.clearLocalTextures()
            val (bomOnly, _) = session.localTextures.register("BoMOnlyUpload", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, bomOnly.id))
            val revBeforePromote = session.scene.appearanceRevision.value
            val dispatch = session.promoteLocalTextureToServerAsset(bomOnly.id, UUID.randomUUID())
            assertEquals(PromotionDispatchKind.NOTHING_BOUND, dispatch.kind)
            assertEquals(0, dispatch.boundPrims)
            assertEquals(0, dispatch.dispatchedPrims)
            assertFalse(dispatch.shouldClaimPromoted)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
            assertEquals(revBeforePromote + 1L, session.scene.appearanceRevision.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `ViewerSession trim remove clearBindings and clear notify appearanceRevision exactly once per BoM clear`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = noopHttp(), scope = scope)

            // removeLocalTexture -> exactly +1
            val (t1, _) = session.localTextures.register("T1", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.HEAD_BAKED, t1.id))
            val rev1 = session.scene.appearanceRevision.value
            session.removeLocalTexture(t1.id)
            assertEquals(rev1 + 1L, session.scene.appearanceRevision.value)

            // trimLocalTextures(aggressive = true) -> exactly +1
            val (t2, _) = session.localTextures.register("T2", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.UPPER_BAKED, t2.id))
            val rev2 = session.scene.appearanceRevision.value
            val _ = session.trimLocalTextures(aggressive = true)
            assertEquals(rev2 + 1L, session.scene.appearanceRevision.value)

            // clearLocalTextureBindings -> exactly +1
            val (t3, _) = session.localTextures.register("T3", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.LOWER_BAKED, t3.id))
            val rev3 = session.scene.appearanceRevision.value
            val _ = session.clearLocalTextureBindings()
            assertEquals(rev3 + 1L, session.scene.appearanceRevision.value)

            // clearLocalTextures -> exactly +1
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.EYES_BAKED, t3.id))
            val rev4 = session.scene.appearanceRevision.value
            val _ = session.clearLocalTextures()
            assertEquals(rev4 + 1L, session.scene.appearanceRevision.value)

            // handleStudioLocalTexturesEvicted -> exactly +1
            val (t5, _) = session.localTextures.register("T5", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.HAIR_BAKED, t5.id))
            val rev5 = session.scene.appearanceRevision.value
            session.handleStudioLocalTexturesEvicted(listOf(t5.id))
            assertEquals(rev5 + 1L, session.scene.appearanceRevision.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `promotion dispatch status classifies bound versus dispatched prims`() {
        // Nothing bound: no claim, even though nothing failed.
        assertEquals(PromotionDispatchKind.NOTHING_BOUND, PromotionDispatchStatus.of(0, 0).kind)
        assertFalse(PromotionDispatchStatus.of(0, 0).shouldClaimPromoted)
        // Fully dispatched is the only claimable outcome.
        assertEquals(PromotionDispatchKind.FULLY_DISPATCHED, PromotionDispatchStatus.of(3, 3).kind)
        assertTrue(PromotionDispatchStatus.of(3, 3).shouldClaimPromoted)
        // Partial and none surface the shortfall instead of claiming promotion.
        assertEquals(PromotionDispatchKind.PARTIALLY_DISPATCHED, PromotionDispatchStatus.of(3, 1).kind)
        assertFalse(PromotionDispatchStatus.of(3, 1).shouldClaimPromoted)
        assertEquals(PromotionDispatchKind.NONE_DISPATCHED, PromotionDispatchStatus.of(2, 0).kind)
        assertFalse(PromotionDispatchStatus.of(2, 0).shouldClaimPromoted)
        // Untrusted counts are clamped to a coherent range.
        assertEquals(0, PromotionDispatchStatus.of(-1, 5).boundPrims)
        assertEquals(0, PromotionDispatchStatus.of(-1, 5).dispatchedPrims)
        assertEquals(2, PromotionDispatchStatus.of(2, 9).dispatchedPrims)
        assertEquals(0, PromotionDispatchStatus.of(2, -3).dispatchedPrims)
    }

    @Test
    fun `promoteLocalTextureToServerAsset reports bound prim missing from scene as none dispatched`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = noopHttp(), scope = scope)
            val (entry, _) = session.localTextures.register("MissingScenePrim", 16, 16, solidRgba(16, 16), true)
            assertTrue(session.localTextures.bindFace(999_001L, 0, entry.id, UUID.randomUUID()))
            val dispatch = session.promoteLocalTextureToServerAsset(entry.id, UUID.randomUUID())
            assertEquals(1, dispatch.boundPrims)
            assertEquals(0, dispatch.dispatchedPrims)
            assertEquals(PromotionDispatchKind.NONE_DISPATCHED, dispatch.kind)
            assertFalse(dispatch.shouldClaimPromoted)
        } finally {
            scope.cancel()
        }
    }
}
