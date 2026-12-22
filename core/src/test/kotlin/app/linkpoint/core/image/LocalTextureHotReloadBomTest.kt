package app.linkpoint.core.image

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.createTestViewerSession
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureEntry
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
    fun `ViewerSession applyLocalBomOverride and clearLocalBomOverride bump appearanceRevision client-only`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val session = createTestViewerSession(http = noopHttp(), scope = scope)
            val (entry, _) = session.localTextures.register(
                displayName = "Lower Tattoo",
                width = 32,
                height = 32,
                rgbaBottomUp = solidRgba(32, 32),
                hasAlpha = true,
                pngBytes = byteArrayOf(1, 2),
            )
            val revBefore = session.scene.appearanceRevision.value
            assertTrue(session.applyLocalBomOverride(AvatarTextureSlots.LOWER_BAKED, entry.id))
            assertTrue(session.scene.appearanceRevision.value > revBefore)
            assertEquals(entry.id, session.localTextures.resolveBomOverride(AvatarTextureSlots.LOWER_BAKED))

            val revAfterBind = session.scene.appearanceRevision.value
            assertTrue(session.clearLocalBomOverride(AvatarTextureSlots.LOWER_BAKED))
            assertTrue(session.scene.appearanceRevision.value > revAfterBind)
            assertNull(session.localTextures.resolveBomOverride(AvatarTextureSlots.LOWER_BAKED))
        } finally {
            scope.cancel()
        }
    }
}
