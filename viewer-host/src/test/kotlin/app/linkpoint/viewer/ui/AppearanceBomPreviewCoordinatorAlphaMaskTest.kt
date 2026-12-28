package app.linkpoint.viewer.ui

import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AppearanceBomPreviewCoordinatorAlphaMaskTest {
    private val managedScopes = ArrayList<CoroutineScope>()

    @After
    fun tearDownManagedScopes() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    private fun solidRgbaBottomUp(size: Int, r: Int, g: Int, b: Int, a: Int = 255): TextureData {
        val pixels = ByteArray(size * size * 4)
        var i = 0
        while (i < pixels.size) {
            pixels[i] = r.toByte()
            pixels[i + 1] = g.toByte()
            pixels[i + 2] = b.toByte()
            pixels[i + 3] = a.toByte()
            i += 4
        }
        return TextureData(
            width = size,
            height = size,
            hasAlpha = a < 255,
            levels = listOf(pixels),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )
    }

    @Test
    fun ephemeralAlphaMaskCompositesOntoBakedChannelAndClearsCleanlyOnDismiss() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val _ = managedScopes.add(scope)

        val localTextures = LocalTextureRegistry(maxDimension = 256)
        val removedIds = ArrayList<UUID>()
        val skinAssetId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()

        val coordinator = AppearanceBomPreviewCoordinator(
            scope = scope,
            localTextures = localTextures,
            applyLocalBomOverride = { bakedSlot, localId -> localTextures.bindBomChannel(bakedSlot, localId) },
            clearLocalBomOverride = { bakedSlot -> localTextures.unbindBomChannel(bakedSlot) },
            hotReloadLocalTexture = { id, width, height, rgba, hasAlpha ->
                localTextures.updatePixels(id, width, height, rgba, hasAlpha, ByteArray(0))?.first
            },
            removeLocalTexture = { id ->
                val _ = removedIds.add(id)
                val _ = localTextures.removeTexture(id)
            },
            evictLocalTextureIds = {},
            wornWearablesProvider = {
                mapOf(
                    WearableType.SKIN to listOf(
                        WornWearable(
                            wearableType = WearableType.SKIN,
                            itemId = skinItemId,
                            assetId = skinAssetId,
                            name = "Default Skin",
                        ),
                    ),
                )
            },
            editorStateProvider = { BodyShapeEditorState() },
            fetchWornWearable = { _, _ ->
                LLWearable(
                    typeCode = WearableType.SKIN.code,
                    textures = mapOf(AvatarTextureSlots.LOWER_BODYPAINT to skinTexId),
                )
            },
            awaitTexture = { id, _ ->
                if (id == skinTexId) solidRgbaBottomUp(16, 200, 160, 130, 255) else null
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // Create a 16x16 alpha mask where top half is opaque white (visible) and bottom half is transparent black (hidden)
        val maskRgba = ByteArray(16 * 16 * 4)
        for (y in 0 until 16) {
            val a = if (y < 8) 255 else 0
            for (x in 0 until 16) {
                val off = (y * 16 + x) * 4
                maskRgba[off] = a.toByte()
                maskRgba[off + 1] = a.toByte()
                maskRgba[off + 2] = a.toByte()
                maskRgba[off + 3] = a.toByte()
            }
        }
        val maskImage = J2kImage(width = 16, height = 16, components = 4, data = maskRgba)

        coordinator.setEphemeralAlphaMaskPreviews(mapOf(AvatarTextureSlots.LOWER_ALPHA to maskImage))
        advanceUntilIdle()

        val boundId = localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED)?.localTextureId
        assertNotNull("Expected LOWER_BAKED preview binding", boundId)
        assertNull("UPPER_BAKED should remain untouched", localTextures.bomBindingForSlot(AvatarTextureSlots.UPPER_BAKED))

        val entry = localTextures.get(boundId!!)
        assertNotNull(entry)
        assertTrue("Composited preview must have transparency from alpha mask", entry!!.textureData.hasAlpha)

        // Dismiss sheet -> clear ephemeral previews
        coordinator.clearEphemeralAlphaMaskPreviews()
        advanceUntilIdle()

        assertNull("LOWER_BAKED binding must be cleared on dismiss", localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED))
        assertTrue("Temporary preview texture must be evicted", boundId in removedIds)
    }

    @Test
    fun ephemeralAlphaMaskNeverOverwritesUserManagedStudioBomBinding() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val _ = managedScopes.add(scope)

        val localTextures = LocalTextureRegistry(maxDimension = 256)
        val studioRgba = ByteArray(16 * 16 * 4) { (-1).toByte() }
        val (studioEntry, _) = localTextures.register(
            displayName = "user_studio_lower",
            width = 16,
            height = 16,
            rgbaBottomUp = studioRgba,
            hasAlpha = false,
            pngBytes = ByteArray(0),
        )
        val _ = localTextures.bindBomChannel(AvatarTextureSlots.LOWER_BAKED, studioEntry.id)

        val coordinator = AppearanceBomPreviewCoordinator(
            scope = scope,
            localTextures = localTextures,
            applyLocalBomOverride = { bakedSlot, localId -> localTextures.bindBomChannel(bakedSlot, localId) },
            clearLocalBomOverride = { bakedSlot -> localTextures.unbindBomChannel(bakedSlot) },
            hotReloadLocalTexture = { id, width, height, rgba, hasAlpha ->
                localTextures.updatePixels(id, width, height, rgba, hasAlpha, ByteArray(0))?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { emptyMap() },
            editorStateProvider = { BodyShapeEditorState() },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ -> null },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        val zeroMask = J2kImage(width = 16, height = 16, components = 4, data = ByteArray(16 * 16 * 4))
        coordinator.setEphemeralAlphaMaskPreviews(mapOf(AvatarTextureSlots.LOWER_ALPHA to zeroMask))
        advanceUntilIdle()

        assertEquals(
            "User-managed Studio BoM binding must not be overwritten",
            studioEntry.id,
            localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED)?.localTextureId,
        )

        coordinator.clearEphemeralAlphaMaskPreviews()
        advanceUntilIdle()

        assertEquals(
            "User-managed Studio BoM binding must remain intact after dismiss",
            studioEntry.id,
            localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED)?.localTextureId,
        )
    }

    private fun halfTransparentMask(size: Int = 16): J2kImage {
        val maskRgba = ByteArray(size * size * 4)
        val half = size / 2
        for (y in 0 until size) {
            val a = if (y < half) 255 else 0
            for (x in 0 until size) {
                val off = (y * size + x) * 4
                maskRgba[off] = a.toByte()
                maskRgba[off + 1] = a.toByte()
                maskRgba[off + 2] = a.toByte()
                maskRgba[off + 3] = a.toByte()
            }
        }
        return J2kImage(width = size, height = size, components = 4, data = maskRgba)
    }

    @Test
    fun clearForWearableTypePreservesActiveAlphaMaskWhenRecompositeRemainingDirtyIsTrue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val _ = managedScopes.add(scope)

        val localTextures = LocalTextureRegistry(maxDimension = 256)
        val removedIds = ArrayList<UUID>()
        val skinAssetId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val initialSkinTexId = UUID.randomUUID()
        val updatedSkinTexId = UUID.randomUUID()
        var activeSkinTexId = initialSkinTexId
        var fetchCount = 0

        val coordinator = AppearanceBomPreviewCoordinator(
            scope = scope,
            localTextures = localTextures,
            applyLocalBomOverride = { bakedSlot, localId -> localTextures.bindBomChannel(bakedSlot, localId) },
            clearLocalBomOverride = { bakedSlot -> localTextures.unbindBomChannel(bakedSlot) },
            hotReloadLocalTexture = { id, width, height, rgba, hasAlpha ->
                localTextures.updatePixels(id, width, height, rgba, hasAlpha, ByteArray(0))?.first
            },
            removeLocalTexture = { id ->
                val _ = removedIds.add(id)
                val _ = localTextures.removeTexture(id)
            },
            evictLocalTextureIds = {},
            wornWearablesProvider = {
                mapOf(
                    WearableType.SKIN to listOf(
                        WornWearable(
                            wearableType = WearableType.SKIN,
                            itemId = skinItemId,
                            assetId = skinAssetId,
                            name = "Default Skin",
                        ),
                    ),
                )
            },
            editorStateProvider = { BodyShapeEditorState() },
            fetchWornWearable = { _, _ ->
                fetchCount += 1
                LLWearable(
                    typeCode = WearableType.SKIN.code,
                    textures = mapOf(AvatarTextureSlots.LOWER_BODYPAINT to activeSkinTexId),
                )
            },
            awaitTexture = { id, _ ->
                when (id) {
                    initialSkinTexId -> solidRgbaBottomUp(16, 200, 160, 130, 255)
                    updatedSkinTexId -> solidRgbaBottomUp(16, 40, 120, 220, 255)
                    else -> null
                }
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.setEphemeralAlphaMaskPreviews(mapOf(AvatarTextureSlots.LOWER_ALPHA to halfTransparentMask()))
        advanceUntilIdle()

        val initialBoundId = localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED)?.localTextureId
        assertNotNull("Expected LOWER_BAKED preview binding", initialBoundId)
        assertEquals(1, fetchCount)

        // Simulate wearable update invalidating SKIN while AlphaBodyMapSheet remains open
        activeSkinTexId = updatedSkinTexId
        coordinator.clearForWearableType(WearableType.SKIN, recompositeRemainingDirty = true)
        advanceUntilIdle()

        val boundIdAfterClear = localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED)?.localTextureId
        assertNotNull("LOWER_BAKED preview must remain bound while ephemeral alpha mask is active", boundIdAfterClear)
        assertEquals("Expected worn wearable cache eviction and re-fetch", 2, fetchCount)
        assertNull("UPPER_BAKED without alpha mask should remain unbound", localTextures.bomBindingForSlot(AvatarTextureSlots.UPPER_BAKED))

        val entry = localTextures.get(boundIdAfterClear!!)
        assertNotNull(entry)
        assertTrue("Re-composited preview must preserve alpha mask transparency", entry!!.textureData.hasAlpha)
        val pixels = entry.textureData.levels.first()
        // Bottom-up layout: row 0 corresponds to top-down row 15 (masked out -> alpha 0),
        // row 15 corresponds to top-down row 0 (visible -> updated skin RGB 40, 120, 220, alpha 255).
        assertEquals(0, pixels[3].toInt() and 0xFF)
        val visibleOffset = (15 * 16) * 4
        assertEquals(40, pixels[visibleOffset].toInt() and 0xFF)
        assertEquals(120, pixels[visibleOffset + 1].toInt() and 0xFF)
        assertEquals(220, pixels[visibleOffset + 2].toInt() and 0xFF)
        assertEquals(255, pixels[visibleOffset + 3].toInt() and 0xFF)

        coordinator.clearEphemeralAlphaMaskPreviews()
        advanceUntilIdle()

        assertNull("LOWER_BAKED binding must be cleared on dismiss", localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED))
        assertTrue("Temporary preview texture must be evicted", boundIdAfterClear in removedIds)
    }

    @Test
    fun clearForWearableTypePreservesActiveAlphaMaskWhenRecompositeRemainingDirtyIsFalse() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val _ = managedScopes.add(scope)

        val localTextures = LocalTextureRegistry(maxDimension = 256)
        val removedIds = ArrayList<UUID>()
        val skinAssetId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()

        val coordinator = AppearanceBomPreviewCoordinator(
            scope = scope,
            localTextures = localTextures,
            applyLocalBomOverride = { bakedSlot, localId -> localTextures.bindBomChannel(bakedSlot, localId) },
            clearLocalBomOverride = { bakedSlot -> localTextures.unbindBomChannel(bakedSlot) },
            hotReloadLocalTexture = { id, width, height, rgba, hasAlpha ->
                localTextures.updatePixels(id, width, height, rgba, hasAlpha, ByteArray(0))?.first
            },
            removeLocalTexture = { id ->
                val _ = removedIds.add(id)
                val _ = localTextures.removeTexture(id)
            },
            evictLocalTextureIds = {},
            wornWearablesProvider = {
                mapOf(
                    WearableType.SKIN to listOf(
                        WornWearable(
                            wearableType = WearableType.SKIN,
                            itemId = skinItemId,
                            assetId = skinAssetId,
                            name = "Default Skin",
                        ),
                    ),
                )
            },
            editorStateProvider = { BodyShapeEditorState() },
            fetchWornWearable = { _, _ ->
                LLWearable(
                    typeCode = WearableType.SKIN.code,
                    textures = mapOf(AvatarTextureSlots.LOWER_BODYPAINT to skinTexId),
                )
            },
            awaitTexture = { id, _ ->
                if (id == skinTexId) solidRgbaBottomUp(16, 200, 160, 130, 255) else null
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.setEphemeralAlphaMaskPreviews(mapOf(AvatarTextureSlots.LOWER_ALPHA to halfTransparentMask()))
        advanceUntilIdle()

        coordinator.clearForWearableType(WearableType.SKIN, recompositeRemainingDirty = false)
        advanceUntilIdle()

        val boundId = localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED)?.localTextureId
        assertNotNull("LOWER_BAKED preview must stay bound when recompositeRemainingDirty is false", boundId)
        val entry = localTextures.get(boundId!!)
        assertNotNull(entry)
        assertTrue("Re-composited preview must retain transparency", entry!!.textureData.hasAlpha)

        coordinator.clearEphemeralAlphaMaskPreviews()
        advanceUntilIdle()

        assertNull("LOWER_BAKED binding must be cleared on dismiss", localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED))
        assertTrue("Temporary preview texture must be evicted", boundId in removedIds)
    }

    @Test
    fun previewWearableChannelsOnCleanWearablePreservesActiveAlphaMask() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val _ = managedScopes.add(scope)

        val localTextures = LocalTextureRegistry(maxDimension = 256)
        val removedIds = ArrayList<UUID>()
        val skinAssetId = UUID.randomUUID()
        val skinItemId = UUID.randomUUID()
        val skinTexId = UUID.randomUUID()

        val coordinator = AppearanceBomPreviewCoordinator(
            scope = scope,
            localTextures = localTextures,
            applyLocalBomOverride = { bakedSlot, localId -> localTextures.bindBomChannel(bakedSlot, localId) },
            clearLocalBomOverride = { bakedSlot -> localTextures.unbindBomChannel(bakedSlot) },
            hotReloadLocalTexture = { id, width, height, rgba, hasAlpha ->
                localTextures.updatePixels(id, width, height, rgba, hasAlpha, ByteArray(0))?.first
            },
            removeLocalTexture = { id ->
                val _ = removedIds.add(id)
                val _ = localTextures.removeTexture(id)
            },
            evictLocalTextureIds = {},
            wornWearablesProvider = {
                mapOf(
                    WearableType.SKIN to listOf(
                        WornWearable(
                            wearableType = WearableType.SKIN,
                            itemId = skinItemId,
                            assetId = skinAssetId,
                            name = "Default Skin",
                        ),
                    ),
                )
            },
            editorStateProvider = { BodyShapeEditorState() },
            fetchWornWearable = { _, _ ->
                LLWearable(
                    typeCode = WearableType.SKIN.code,
                    textures = mapOf(AvatarTextureSlots.LOWER_BODYPAINT to skinTexId),
                )
            },
            awaitTexture = { id, _ ->
                if (id == skinTexId) solidRgbaBottomUp(16, 200, 160, 130, 255) else null
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.setEphemeralAlphaMaskPreviews(mapOf(AvatarTextureSlots.LOWER_ALPHA to halfTransparentMask()))
        advanceUntilIdle()

        coordinator.previewWearableChannels(WearableType.SKIN)
        advanceUntilIdle()

        val boundId = localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED)?.localTextureId
        assertNotNull("LOWER_BAKED preview must stay bound on clean previewWearableChannels", boundId)
        assertNull("UPPER_BAKED without alpha mask should remain unbound", localTextures.bomBindingForSlot(AvatarTextureSlots.UPPER_BAKED))
        assertNull("HEAD_BAKED without alpha mask should remain unbound", localTextures.bomBindingForSlot(AvatarTextureSlots.HEAD_BAKED))
        val entry = localTextures.get(boundId!!)
        assertNotNull(entry)
        assertTrue("Re-composited preview must retain transparency", entry!!.textureData.hasAlpha)

        coordinator.clearEphemeralAlphaMaskPreviews()
        advanceUntilIdle()

        assertNull("LOWER_BAKED binding must be cleared on dismiss", localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED))
        assertTrue("Temporary preview texture must be evicted", boundId in removedIds)
    }
}
