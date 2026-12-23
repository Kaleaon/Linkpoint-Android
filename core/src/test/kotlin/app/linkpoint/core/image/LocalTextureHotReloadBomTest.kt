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
}
