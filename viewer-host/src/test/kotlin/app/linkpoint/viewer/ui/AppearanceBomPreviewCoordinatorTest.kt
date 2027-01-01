package app.linkpoint.viewer.ui

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarAppearanceState
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AppearanceBomPreviewCoordinatorTest {
    private val managedScopes = ArrayList<CoroutineScope>()

    @After
    fun tearDownManagedScopes() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    private fun solidBottomUpTexture(
        size: Int,
        r: Int,
        g: Int,
        b: Int,
        a: Int = 255,
    ): TextureData {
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

    private fun twoRowTopBottomTexture(
        topRgba: IntArray,
        bottomRgba: IntArray,
    ): TextureData {
        // TextureData with isTopDown = false stores row 0 as the bottom row and row 1 as the top row.
        val pixels = ByteArray(2 * 2 * 4)
        for (x in 0 until 2) {
            val bIdx = x * 4
            pixels[bIdx] = bottomRgba[0].toByte()
            pixels[bIdx + 1] = bottomRgba[1].toByte()
            pixels[bIdx + 2] = bottomRgba[2].toByte()
            pixels[bIdx + 3] = bottomRgba[3].toByte()

            val tIdx = (2 + x) * 4
            pixels[tIdx] = topRgba[0].toByte()
            pixels[tIdx + 1] = topRgba[1].toByte()
            pixels[tIdx + 2] = topRgba[2].toByte()
            pixels[tIdx + 3] = topRgba[3].toByte()
        }
        return TextureData(
            width = 2,
            height = 2,
            hasAlpha = false,
            levels = listOf(pixels),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )
    }

    @Test
    fun all34WearableSlotsResolveAndBindClientOnlyBomOverrideWithoutMutatingAuthoritativeState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 32)
        val texturesById = HashMap<UUID, TextureData>()
        var wornMap: Map<WearableType, List<WornWearable>> = emptyMap()
        var editorState = BodyShapeEditorState()
        val appliedOverrides = ArrayList<Pair<Int, UUID>>()
        val clearedOverrides = ArrayList<Int>()
        val serverBakedId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { bakedSlot, localId ->
                val _ = appliedOverrides.add(bakedSlot to localId)
                localTextures.bindBomChannel(bakedSlot, localId)
            },
            clearLocalBomOverride = { bakedSlot ->
                val _ = clearedOverrides.add(bakedSlot)
                localTextures.unbindBomChannel(bakedSlot)
            },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id ->
                val _ = localTextures.removeTexture(id)
            },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { id, _ -> texturesById[id] },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        assertEquals(34, AvatarTextureSlots.WEARABLE_SLOTS.size)
        for ((index, slotEntry) in AvatarTextureSlots.WEARABLE_SLOTS.withIndex()) {
            val itemId = UUID(0x1000L, index.toLong() + 1L)
            val assetId = UUID(0x2000L, index.toLong() + 1L)
            val texId = UUID(0x3000L, index.toLong() + 1L)
            texturesById[texId] = solidBottomUpTexture(16, r = (index * 7) % 255, g = 140, b = 200)
            wornMap = mapOf(
                slotEntry.wearableType to listOf(
                    WornWearable(
                        wearableType = slotEntry.wearableType,
                        itemId = itemId,
                        assetId = assetId,
                        name = slotEntry.label,
                    ),
                ),
            )
            val wearable = LLWearable.createDefault(slotEntry.wearableType, slotEntry.label)
                .withTexture(slotEntry.teIndex, texId)
            editorState = BodyShapeEditorState(
                draftWearables = mapOf((slotEntry.wearableType to itemId) to wearable),
                dirtySlots = setOf(slotEntry.wearableType to itemId),
            )

            coordinator.previewTextureSlotEdit(slotEntry.teIndex)
            advanceUntilIdle()

            val expectedBakedSlot = AvatarTextureSlots.bakedIndexToSlot(slotEntry.bakedIndex)
            assertNotNull("Expected baked slot for ${slotEntry.label}", expectedBakedSlot)
            val overrideId = localTextures.resolveBomOverride(expectedBakedSlot!!)
            assertNotNull("Expected BoM override for ${slotEntry.label}", overrideId)
            assertTrue("Override UUID must be synthetic local UUID", LocalTextureRegistry.isLocalTextureId(overrideId!!))

            val defaultFace = FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            )
            val authState = AvatarAppearanceState(
                avatarId = UUID(0x9999L, 1L),
                textures = TextureEntry(
                    default = defaultFace,
                    faces = mapOf(expectedBakedSlot to defaultFace.copy(textureId = serverBakedId)),
                ),
                authoritativeTexturesReceived = true,
            )
            val resolved = AvatarAppearanceResolver.bakedTextureFor(
                slot = expectedBakedSlot,
                state = authState,
                avatarObjectTextures = null,
                localBomOverride = localTextures::resolveBomOverride,
            )
            assertEquals("Resolver must prefer client-only preview override", overrideId, resolved)
            assertEquals(
                "Authoritative AvatarAppearanceState must remain unmodified",
                serverBakedId,
                authState.textures?.face(expectedBakedSlot)?.textureId,
            )
        }

        coordinator.clearAll()
        assertTrue("All owned preview IDs should be cleared", coordinator.ownedPreviewTextureIds().isEmpty())
        assertEquals("All synthetic preview textures should be evicted", 0, localTextures.size)
        for (bakedSlot in AvatarTextureSlots.BAKED_INDEX_TO_SLOT) {
            assertNull("No BoM override should remain on slot $bakedSlot", localTextures.resolveBomOverride(bakedSlot))
        }
        assertTrue(appliedOverrides.isNotEmpty())
        assertTrue(clearedOverrides.isNotEmpty())
    }

    @Test
    fun multiLayerTattooAndAlphaMaskCompositeOverWornSkinInCanonicalOrderAndOrientation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val skinItemId = UUID.fromString("11111111-1111-4111-8111-111111111101")
        val tattooItemId = UUID.fromString("11111111-1111-4111-8111-111111111102")
        val alphaItemId = UUID.fromString("11111111-1111-4111-8111-111111111103")
        val skinTexId = UUID.fromString("22222222-2222-4222-8222-222222222201")
        val tattooTexId = UUID.fromString("22222222-2222-4222-8222-222222222202")
        val alphaTexId = UUID.fromString("22222222-2222-4222-8222-222222222203")

        val skinWearable = LLWearable.createDefault(WearableType.SKIN, "Base Skin")
            .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, skinTexId)
        val tattooWearable = LLWearable.createDefault(WearableType.TATTOO, "Chest Tattoo")
            .withTexture(AvatarTextureSlots.UPPER_TATTOO, tattooTexId)
        val alphaWearable = LLWearable.createDefault(WearableType.ALPHA, "Torso Alpha")
            .withTexture(AvatarTextureSlots.UPPER_ALPHA, alphaTexId)

        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Base Skin")),
            WearableType.TATTOO to listOf(WornWearable(WearableType.TATTOO, tattooItemId, UUID.randomUUID(), "Chest Tattoo")),
            WearableType.ALPHA to listOf(WornWearable(WearableType.ALPHA, alphaItemId, UUID.randomUUID(), "Torso Alpha")),
        )
        // Skin and Alpha are NOT in editorState yet — they must be fetched via fetchWornWearable.
        // Tattoo IS in editorState as the edited draft.
        val editorState = BodyShapeEditorState(
            draftWearables = mapOf((WearableType.TATTOO to tattooItemId) to tattooWearable),
            dirtySlots = setOf(WearableType.TATTOO to tattooItemId),
        )

        val texturesById = mapOf(
            // Skin: top half red (200, 0, 0, 255), bottom half blue (0, 0, 200, 255)
            skinTexId to twoRowTopBottomTexture(
                topRgba = intArrayOf(200, 0, 0, 255),
                bottomRgba = intArrayOf(0, 0, 200, 255),
            ),
            // Tattoo: semi-transparent green (0, 200, 0, 128)
            tattooTexId to solidBottomUpTexture(16, r = 0, g = 200, b = 0, a = 128),
            // Alpha mask: 50% alpha (128)
            alphaTexId to solidBottomUpTexture(16, r = 255, g = 255, b = 255, a = 128),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { type, _ ->
                when (type) {
                    WearableType.SKIN -> skinWearable
                    WearableType.ALPHA -> alphaWearable
                    else -> null
                }
            },
            awaitTexture = { id, _ -> texturesById[id] },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_TATTOO)
        advanceUntilIdle()

        val overrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(overrideId)
        val entry = localTextures.get(overrideId!!)
        assertNotNull(entry)
        assertTrue("Alpha mask should mark composite entry as hasAlpha=true", entry!!.hasAlpha)

        val level0 = entry.textureData.levels.first()
        // Bottom row (row 0 in bottom-up GPU layout) should have blue skin + green tattoo + ~128 alpha.
        val bottomR = level0[0].toInt() and 0xFF
        val bottomG = level0[1].toInt() and 0xFF
        val bottomB = level0[2].toInt() and 0xFF
        val bottomA = level0[3].toInt() and 0xFF
        assertEquals(0, bottomR)
        assertTrue("Bottom row should contain green tattoo blend, got $bottomG", bottomG in 140..155)
        assertTrue("Bottom row should contain blue skin blend, got $bottomB", bottomB in 140..155)
        assertTrue("Bottom row alpha should be masked to ~128, got $bottomA", bottomA in 120..136)

        // Top row (row 15 in bottom-up GPU layout) should have red skin + green tattoo + ~128 alpha.
        val topOffset = 15 * 16 * 4
        val topR = level0[topOffset].toInt() and 0xFF
        val topG = level0[topOffset + 1].toInt() and 0xFF
        val topB = level0[topOffset + 2].toInt() and 0xFF
        val topA = level0[topOffset + 3].toInt() and 0xFF
        assertTrue("Top row should contain red skin blend, got $topR", topR in 140..155)
        assertTrue("Top row should contain green tattoo blend, got $topG", topG in 140..155)
        assertEquals(0, topB)
        assertTrue("Top row alpha should be masked to ~128, got $topA", topA in 120..136)
    }

    @Test
    fun staleCompositeJobIsCancelledWhenNewTextureSelectedBeforeDecodeCompletes() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val shirtItemId = UUID.fromString("33333333-3333-4333-8333-333333333301")
        val slowTexId = UUID.fromString("44444444-4444-4444-8444-444444444401")
        val fastTexId = UUID.fromString("44444444-4444-4444-8444-444444444402")
        val slowGate = CompletableDeferred<TextureData>()

        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        var editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, slowTexId),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { id, _ ->
                if (id == slowTexId) {
                    slowGate.await()
                } else {
                    solidBottomUpTexture(16, r = 0, g = 250, b = 10)
                }
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // Start slow texture edit — loading indicator should be active.
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        assertTrue(AvatarTextureSlots.UPPER_SHIRT in coordinator.loadingTextureSlots.value)

        // Before slowGate completes, select fastTexId instead.
        editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, fastTexId),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        advanceUntilIdle()

        // Complete the stale gate afterward — it must NOT overwrite the fastTexId composite.
        val _ = slowGate.complete(solidBottomUpTexture(16, r = 250, g = 0, b = 0))
        advanceUntilIdle()

        assertFalse(AvatarTextureSlots.UPPER_SHIRT in coordinator.loadingTextureSlots.value)
        val overrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(overrideId)
        val level0 = localTextures.get(overrideId!!)!!.textureData.levels.first()
        val r = level0[0].toInt() and 0xFF
        val g = level0[1].toInt() and 0xFF
        assertEquals("Fast texture green channel must win over cancelled slow decode", 250, g)
        assertEquals("Cancelled slow red texture must not overwrite newer preview", 0, r)
    }

    @Test
    fun preservesUserManagedStudioBomBindingAndNeverDeletesItOnPreviewOrClear() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val (studioEntry, _) = localTextures.register(
            displayName = "user_studio_upper",
            width = 16,
            height = 16,
            rgbaBottomUp = solidBottomUpTexture(16, r = 42, g = 84, b = 126).levels.first(),
            hasAlpha = false,
        )
        assertTrue(localTextures.bindBomChannel(AvatarTextureSlots.UPPER_BAKED, studioEntry.id))

        val shirtItemId = UUID.fromString("55555555-5555-4555-8555-555555555501")
        val shirtTexId = UUID.fromString("66666666-6666-4666-8666-666666666601")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        val editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ -> solidBottomUpTexture(16, r = 200, g = 10, b = 10) },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        advanceUntilIdle()
        assertEquals(
            "Studio BoM binding must not be overwritten by appearance preview",
            studioEntry.id,
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertEquals("No extra preview texture should be registered for Studio-bound slot", 1, localTextures.size)

        coordinator.clearForWearableType(WearableType.SHIRT)
        coordinator.clearAll()
        assertEquals(
            "Studio BoM binding must survive appearance preview clearAll()",
            studioEntry.id,
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertNotNull("Studio local texture entry must remain registered", localTextures.get(studioEntry.id))
    }

    @Test
    fun clearingTextureUpdatesPreviewAndClearForWearableTypeRestoresServerBaked() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val shirtItemId = UUID.fromString("77777777-7777-4777-8777-777777777701")
        val shirtTexId = UUID.fromString("88888888-8888-4888-8888-888888888801")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        var editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ -> solidBottomUpTexture(16, r = 10, g = 20, b = 240) },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        advanceUntilIdle()
        val firstOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(firstOverrideId)

        // Clear the shirt texture to IMG_DEFAULT_AVATAR — preview updates in-place with base skin RGBA.
        editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, AvatarTextureSlots.IMG_DEFAULT_AVATAR),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        advanceUntilIdle()

        val reloadedId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertEquals("Subsequent preview on same baked slot should hot-reload in place", firstOverrideId, reloadedId)
        val level0 = localTextures.get(reloadedId!!)!!.textureData.levels.first()
        assertEquals(BakedTextureLayer.UPPER.baseRgba[0], level0[0].toInt() and 0xFF)
        assertEquals(BakedTextureLayer.UPPER.baseRgba[1], level0[1].toInt() and 0xFF)
        assertEquals(BakedTextureLayer.UPPER.baseRgba[2], level0[2].toInt() and 0xFF)

        // Saving/discarding clears the override and evicts the synthetic entry.
        coordinator.clearForWearableType(WearableType.SHIRT)
        assertNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        assertEquals(0, localTextures.size)
    }

    @Test
    fun partialSaveEvictsSavedWearableCacheAndRecompositesSharedBakedSlotForRemainingDirtyWearable() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val skinItemId = UUID.fromString("99999999-1111-4111-8111-111111111101")
        val shirtItemId = UUID.fromString("99999999-1111-4111-8111-111111111102")
        val oldSkinTexId = UUID.fromString("99999999-2222-4222-8222-222222222201")
        val savedSkinTexId = UUID.fromString("99999999-2222-4222-8222-222222222202")
        val shirtTexId = UUID.fromString("99999999-2222-4222-8222-222222222203")

        val oldSkinWearable = LLWearable.createDefault(WearableType.SKIN, "Base Skin")
            .withTexture(AvatarTextureSlots.HEAD_BODYPAINT, oldSkinTexId)
            .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, oldSkinTexId)
        val savedSkinWearable = LLWearable.createDefault(WearableType.SKIN, "Base Skin")
            .withTexture(AvatarTextureSlots.HEAD_BODYPAINT, savedSkinTexId)
            .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, savedSkinTexId)
        val shirtWearable = LLWearable.createDefault(WearableType.SHIRT, "Dirty Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)

        var serverSkinWearable = oldSkinWearable
        var skinFetchCount = 0
        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Base Skin")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Dirty Shirt")),
        )
        // Only SHIRT is in editorState as a dirty draft; SKIN is fetched via fetchWornWearable.
        val editorState = BodyShapeEditorState(
            draftWearables = mapOf((WearableType.SHIRT to shirtItemId) to shirtWearable),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        val texturesById = mapOf(
            oldSkinTexId to solidBottomUpTexture(16, r = 200, g = 0, b = 0, a = 255),
            savedSkinTexId to solidBottomUpTexture(16, r = 0, g = 0, b = 200, a = 255),
            shirtTexId to solidBottomUpTexture(16, r = 0, g = 200, b = 0, a = 128),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { type, _ ->
                if (type == WearableType.SKIN) {
                    skinFetchCount += 1
                    serverSkinWearable
                } else {
                    null
                }
            },
            awaitTexture = { id, _ -> texturesById[id] },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // Populate HEAD_BAKED and UPPER_BAKED previews and warm fetchedWearableCache for SKIN.
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.HEAD_BODYPAINT)
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        advanceUntilIdle()

        assertEquals(1, skinFetchCount)
        assertNotNull(localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
        val initialUpperId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(initialUpperId)
        val initialUpperPx = localTextures.get(initialUpperId!!)!!.textureData.levels.first()
        assertTrue("Initial upper preview should include red skin", (initialUpperPx[0].toInt() and 0xFF) in 140..155)
        assertEquals(0, initialUpperPx[2].toInt() and 0xFF)

        // Simulate saving SKIN with a new blue texture while SHIRT remains dirty.
        serverSkinWearable = savedSkinWearable
        coordinator.clearForWearableType(WearableType.SKIN, recompositeRemainingDirty = true)
        advanceUntilIdle()

        assertNull(
            "Non-shared HEAD_BAKED slot with no remaining dirty wearable should be cleared",
            localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED),
        )
        assertEquals(
            "Saving SKIN must evict fetchedWearableCache so recomposite fetches the saved wearable",
            2,
            skinFetchCount,
        )
        val updatedUpperId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull("Shared UPPER_BAKED slot must be re-composited for remaining dirty SHIRT", updatedUpperId)
        val updatedUpperPx = localTextures.get(updatedUpperId!!)!!.textureData.levels.first()
        val r = updatedUpperPx[0].toInt() and 0xFF
        val g = updatedUpperPx[1].toInt() and 0xFF
        val b = updatedUpperPx[2].toInt() and 0xFF
        assertEquals("Stale red skin should no longer be present after cache eviction", 0, r)
        assertTrue("Remaining dirty green shirt should still be composited, got $g", g in 140..155)
        assertTrue("Newly saved blue skin should be composited, got $b", b in 140..155)
    }

    @Test
    fun previewWearableChannelsDeduplicatesSharedBakedLayersAndPreservesExternalStudioOverride() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val (studioHeadEntry, _) = localTextures.register(
            displayName = "user_studio_head",
            width = 16,
            height = 16,
            rgbaBottomUp = solidBottomUpTexture(16, r = 10, g = 20, b = 30).levels.first(),
            hasAlpha = false,
        )
        assertTrue(localTextures.bindBomChannel(AvatarTextureSlots.HEAD_BAKED, studioHeadEntry.id))

        val skinItemId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111101")
        val shirtItemId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111102")
        val skinUpperTexId = UUID.fromString("bbbbbbbb-1111-4111-8111-111111111101")
        val shirtUpperTexId = UUID.fromString("bbbbbbbb-1111-4111-8111-111111111102")

        val skinWearable = LLWearable.createDefault(WearableType.SKIN, "Dirty Skin")
            .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, skinUpperTexId)
        val shirtWearable = LLWearable.createDefault(WearableType.SHIRT, "Dirty Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtUpperTexId)

        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Dirty Skin")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Dirty Shirt")),
        )
        val editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SKIN to skinItemId) to skinWearable,
                (WearableType.SHIRT to shirtItemId) to shirtWearable,
            ),
            dirtySlots = setOf(
                WearableType.SKIN to skinItemId,
                WearableType.SHIRT to shirtItemId,
            ),
        )
        var shirtDecodeCount = 0
        val texturesById = mapOf(
            skinUpperTexId to solidBottomUpTexture(16, r = 200, g = 0, b = 0, a = 255),
            shirtUpperTexId to solidBottomUpTexture(16, r = 0, g = 200, b = 0, a = 128),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { id, _ ->
                if (id == shirtUpperTexId) {
                    shirtDecodeCount += 1
                }
                texturesById[id]
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.previewWearableChannels(listOf(WearableType.SKIN, WearableType.SHIRT))
        val loadingNow = coordinator.loadingTextureSlots.value
        assertTrue(AvatarTextureSlots.UPPER_BODYPAINT in loadingNow)
        assertTrue(AvatarTextureSlots.UPPER_SHIRT in loadingNow)
        assertFalse(AvatarTextureSlots.HEAD_BODYPAINT in loadingNow)

        advanceUntilIdle()

        assertEquals(
            "Shared UPPER_BAKED channel should be scheduled once across multiple dirty wearables",
            1,
            shirtDecodeCount,
        )
        assertNotNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        assertEquals(
            "External Studio BoM override on HEAD_BAKED must remain untouched",
            studioHeadEntry.id,
            localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED),
        )
    }

    @Test
    fun previewWearableChannelsRecompositiesAffectedChannelsWithUpdatedDraftTint() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val shirtItemId = UUID.fromString("99999999-1111-4111-8111-111111111101")
        val shirtTexId = UUID.fromString("99999999-2222-4222-8222-222222222201")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Tinted Shirt")),
        )
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Tinted Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
        var editorState = BodyShapeEditorState(
            draftWearables = mapOf((WearableType.SHIRT to shirtItemId) to baseShirt),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ -> solidBottomUpTexture(16, r = 200, g = 200, b = 200) },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // Initial untinted preview should preserve the neutral white shirt texture.
        coordinator.previewWearableChannels(WearableType.SHIRT)
        advanceUntilIdle()
        val firstOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(firstOverrideId)
        val initialPixels = localTextures.get(firstOverrideId!!)!!.textureData.levels.first()
        assertEquals(200, initialPixels[0].toInt() and 0xFF)
        assertEquals(200, initialPixels[1].toInt() and 0xFF)
        assertEquals(200, initialPixels[2].toInt() and 0xFF)

        // Update draft RGB tint parameters (Shirt R=803, G=804, B=805) and re-preview.
        val tintedShirt = baseShirt
            .withParameter(803, 1.0f)
            .withParameter(804, 0.25f)
            .withParameter(805, 0.5f)
        editorState = BodyShapeEditorState(
            draftWearables = mapOf((WearableType.SHIRT to shirtItemId) to tintedShirt),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        coordinator.previewWearableChannels(WearableType.SHIRT)
        advanceUntilIdle()

        val reloadedId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertEquals("Tint update should hot-reload the existing preview texture in place", firstOverrideId, reloadedId)
        val tintedPixels = localTextures.get(reloadedId!!)!!.textureData.levels.first()
        assertEquals(200, tintedPixels[0].toInt() and 0xFF)
        assertTrue("Green channel should be tinted to ~50, got ${tintedPixels[1].toInt() and 0xFF}", (tintedPixels[1].toInt() and 0xFF) in 48..52)
        assertTrue("Blue channel should be tinted to ~100, got ${tintedPixels[2].toInt() and 0xFF}", (tintedPixels[2].toInt() and 0xFF) in 98..102)
    }

    @Test
    fun debouncedPreviewWearableChannelsCoalescesRapidTintDragsAndCancelsOnClear() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val shirtItemId = UUID.fromString("99999999-3333-4333-8333-333333333301")
        val shirtTexId = UUID.fromString("99999999-4444-4444-8444-444444444401")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
        var editorState = BodyShapeEditorState(
            draftWearables = mapOf((WearableType.SHIRT to shirtItemId) to baseShirt),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        var decodeCalls = 0

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ ->
                decodeCalls++
                solidBottomUpTexture(16, r = 200, g = 200, b = 200)
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // Emit three rapid tint drag updates within the debounce window.
        for (tintRed in listOf(0.2f, 0.5f, 0.9f)) {
            editorState = BodyShapeEditorState(
                draftWearables = mapOf((WearableType.SHIRT to shirtItemId) to baseShirt.withParameter(803, tintRed)),
                dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
            )
            coordinator.previewWearableChannels(
                wearableType = WearableType.SHIRT,
                debounceMs = AppearanceBomPreviewCoordinator.TINT_PREVIEW_DEBOUNCE_MS,
            )
            advanceTimeBy(10L)
            runCurrent()
        }

        assertEquals("Rapid consecutive tint drags should not decode before debounce expires", 0, decodeCalls)
        advanceUntilIdle()
        assertEquals("Coalesced rapid tint drags should composite once", 1, decodeCalls)

        val overrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(overrideId)
        val pixels = localTextures.get(overrideId!!)!!.textureData.levels.first()
        val red = pixels[0].toInt() and 0xFF
        assertTrue("Final red tint 0.9f should apply (~180), got $red", red in 176..184)

        // Discarding while a debounced tint edit is pending cancels it without extra work.
        coordinator.previewWearableChannels(
            wearableType = WearableType.SHIRT,
            debounceMs = AppearanceBomPreviewCoordinator.TINT_PREVIEW_DEBOUNCE_MS,
        )
        advanceTimeBy(10L)
        runCurrent()
        coordinator.clearForWearableType(WearableType.SHIRT)
        advanceUntilIdle()
        assertEquals("Cancelled pending debounced job should not decode", 1, decodeCalls)
        assertNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
    }

    @Test
    fun reconcileMissingPreviewsSkipsActiveOwnedChannelsAndRestoresExternallyEvictedChannels() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val (studioHeadEntry, _) = localTextures.register(
            displayName = "user_studio_head",
            width = 16,
            height = 16,
            rgbaBottomUp = solidBottomUpTexture(16, r = 10, g = 20, b = 30).levels.first(),
            hasAlpha = false,
        )
        assertTrue(localTextures.bindBomChannel(AvatarTextureSlots.HEAD_BAKED, studioHeadEntry.id))

        val shirtItemId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111101")
        val shirtTexId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111101")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        val shirtWearable = LLWearable.createDefault(WearableType.SHIRT, "Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
        val editorState = BodyShapeEditorState(
            draftWearables = mapOf((WearableType.SHIRT to shirtItemId) to shirtWearable),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        var decodeCount = 0

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ ->
                decodeCount += 1
                solidBottomUpTexture(16, r = 180, g = 60, b = 90)
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // Initial preview binds UPPER_BAKED.
        coordinator.previewWearableChannels(WearableType.SHIRT)
        advanceUntilIdle()
        val initialOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(initialOverrideId)
        assertEquals(1, decodeCount)

        // Reconciling while the owned preview is still active must NOT re-decode or re-composite.
        coordinator.reconcileMissingPreviews(listOf(WearableType.SHIRT, WearableType.SKIN))
        advanceUntilIdle()
        assertEquals("Active owned UPPER_BAKED preview must not be redundantly re-composited", 1, decodeCount)
        assertEquals(initialOverrideId, localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        assertEquals(
            "External Studio BoM override on HEAD_BAKED must remain untouched",
            studioHeadEntry.id,
            localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED),
        )

        // Externally evicting the synthetic preview texture causes reconcileMissingPreviews to restore it.
        val _ = localTextures.removeTexture(initialOverrideId!!)
        assertNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        coordinator.reconcileMissingPreviews(listOf(WearableType.SHIRT))
        advanceUntilIdle()
        assertEquals("Evicted UPPER_BAKED preview must be restored on reconcile", 2, decodeCount)
        assertNotNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
    }

    @Test
    fun draftLifecycleObserverClearsOwnedPreviewsWhenDirtySlotsBecomeEmptyOrSelfIdChanges() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val (studioHeadEntry, _) = localTextures.register(
            displayName = "user_studio_head",
            width = 16,
            height = 16,
            rgbaBottomUp = solidBottomUpTexture(16, r = 10, g = 20, b = 30).levels.first(),
            hasAlpha = false,
        )
        assertTrue(localTextures.bindBomChannel(AvatarTextureSlots.HEAD_BAKED, studioHeadEntry.id))

        val initialSelfId = UUID.fromString("cccccccc-0001-4001-8001-000000000001")
        val nextSelfId = UUID.fromString("cccccccc-0002-4002-8002-000000000002")
        val shirtItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val shirtTexId = UUID.fromString("cccccccc-2222-4222-8222-222222222201")
        val draftController = AppearanceDraftController()
        draftController.bindSelfId(initialSelfId, appearance = null)
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Shirt")
        draftController.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId)
        val editedShirt = baseShirt.withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
        val _ = draftController.onWearableEdited(
            WearableType.SHIRT,
            editedShirt,
            draftController.state.value.params,
            shirtItemId,
        )
        assertTrue(draftController.state.value.dirtySlots.isNotEmpty())

        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { draftController.state.value },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ -> solidBottomUpTexture(16, r = 50, g = 180, b = 90) },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )
        coordinator.attachDraftLifecycleObserver(draftController.state)

        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        advanceUntilIdle()
        assertNotNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        assertTrue(coordinator.hasOwnedPreviews())

        // Changing selfId resets AppearanceDraftController to zero dirty slots, which must clear owned previews.
        draftController.bindSelfId(nextSelfId, appearance = null)
        advanceUntilIdle()

        assertTrue(draftController.state.value.dirtySlots.isEmpty())
        assertFalse(coordinator.hasOwnedPreviews())
        assertNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        assertEquals(
            "User-managed Studio BoM override must remain untouched on draft reset cleanup",
            studioHeadEntry.id,
            localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED),
        )
        assertEquals(1, localTextures.size)
    }

    @Test
    fun failedWearableFetchAbortsCompositeWithoutOverwritingServerBakedOrPriorPreview() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val skinItemId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111101")
        val shirtItemId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111102")
        val shirtTexId = UUID.fromString("bbbbbbbb-2222-4222-8222-111111111102")
        var applyOverrideCalls = 0
        var hotReloadCalls = 0

        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Base Skin")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        val editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id ->
                applyOverrideCalls += 1
                localTextures.bindBomChannel(slot, id)
            },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                hotReloadCalls += 1
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ -> solidBottomUpTexture(16, r = 10, g = 200, b = 30) },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        assertTrue(AvatarTextureSlots.UPPER_SHIRT in coordinator.loadingTextureSlots.value)
        advanceUntilIdle()

        assertTrue(
            "loadingTextureSlots must be empty after aborted wearable fetch",
            coordinator.loadingTextureSlots.value.isEmpty(),
        )
        assertNull(
            "Server-baked slot must not be overwritten when worn wearable fetch returns null",
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertEquals("No preview texture should be registered on wearable fetch failure", 0, localTextures.size)
        assertEquals(0, applyOverrideCalls)
        assertEquals(0, hotReloadCalls)

        // Establish a valid preview with SKIN resolvable, then fail a subsequent worn wearable fetch.
        var allowSkinFetch = true
        val skinWearable = LLWearable.createDefault(WearableType.SKIN, "Base Skin")
        val secondSkinItemId = UUID.fromString("aaaaaaaa-2222-4222-8222-111111111103")
        var dynamicWornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Base Skin")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        val priorPreviewCoordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id ->
                applyOverrideCalls += 1
                localTextures.bindBomChannel(slot, id)
            },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                hotReloadCalls += 1
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { dynamicWornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { type, itemId ->
                if (allowSkinFetch && type == WearableType.SKIN && itemId == skinItemId) skinWearable else null
            },
            awaitTexture = { _, _ -> solidBottomUpTexture(16, r = 10, g = 200, b = 30) },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        priorPreviewCoordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        advanceUntilIdle()
        val priorOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(priorOverrideId)
        assertEquals(1, localTextures.size)

        // Switch to an uncached worn skin whose fetch returns null — prior valid preview must remain intact.
        allowSkinFetch = false
        dynamicWornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, secondSkinItemId, UUID.randomUUID(), "Missing Skin")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        priorPreviewCoordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        assertTrue(AvatarTextureSlots.UPPER_SHIRT in priorPreviewCoordinator.loadingTextureSlots.value)
        advanceUntilIdle()

        assertTrue(priorPreviewCoordinator.loadingTextureSlots.value.isEmpty())
        assertEquals(
            "Prior valid preview override must remain intact when wearable fetch returns null",
            priorOverrideId,
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertEquals(1, localTextures.size)
        assertEquals(1, applyOverrideCalls)
        assertEquals(0, hotReloadCalls)
    }

    @Test
    fun failedTextureFetchAbortsCompositeAndPreservesPriorValidPreview() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val shirtItemId = UUID.fromString("cccccccc-1111-4111-8111-111111111101")
        val validTexId = UUID.fromString("dddddddd-1111-4111-8111-111111111101")
        val missingTexId = UUID.fromString("dddddddd-1111-4111-8111-111111111102")
        var applyOverrideCalls = 0
        var hotReloadCalls = 0

        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        var editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, validTexId),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id ->
                applyOverrideCalls += 1
                localTextures.bindBomChannel(slot, id)
            },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                hotReloadCalls += 1
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { id, _ ->
                if (id == validTexId) solidBottomUpTexture(16, r = 30, g = 180, b = 90) else null
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // First edit succeeds and binds a valid preview.
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        advanceUntilIdle()
        val initialOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(initialOverrideId)
        assertEquals(1, localTextures.size)
        assertEquals(1, applyOverrideCalls)

        // Subsequent edit references a texture that fails to download (awaitTexture returns null).
        editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, missingTexId),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        assertTrue(AvatarTextureSlots.UPPER_SHIRT in coordinator.loadingTextureSlots.value)
        advanceUntilIdle()

        assertTrue(
            "loadingTextureSlots must be empty after aborted texture fetch",
            coordinator.loadingTextureSlots.value.isEmpty(),
        )
        assertEquals(
            "Prior valid preview override must remain bound on texture fetch failure",
            initialOverrideId,
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertEquals("No extra preview texture should be registered on texture fetch failure", 1, localTextures.size)
        assertEquals("Commit must be skipped on texture fetch failure", 1, applyOverrideCalls)
        assertEquals("Hot reload must not be called on texture fetch failure", 0, hotReloadCalls)

        val preservedPixels = localTextures.get(initialOverrideId!!)!!.textureData.levels.first()
        assertEquals(30, preservedPixels[0].toInt() and 0xFF)
        assertEquals(180, preservedPixels[1].toInt() and 0xFF)
        assertEquals(90, preservedPixels[2].toInt() and 0xFF)
    }

    @Test
    fun invalidTextureDataConversionAbortsCompositeAndPreservesExistingState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val shirtItemId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111101")
        val corruptTexId = UUID.fromString("ffffffff-1111-4111-8111-111111111101")
        var applyOverrideCalls = 0
        var hotReloadCalls = 0

        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        val editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.SHIRT to shirtItemId) to LLWearable.createDefault(WearableType.SHIRT, "Shirt")
                    .withTexture(AvatarTextureSlots.UPPER_SHIRT, corruptTexId),
            ),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        // Truncated mip buffer causes textureDataToTopDownJ2kImage to return null.
        val invalidTextureData = TextureData(
            width = 16,
            height = 16,
            hasAlpha = false,
            levels = listOf(ByteArray(4)),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id ->
                applyOverrideCalls += 1
                localTextures.bindBomChannel(slot, id)
            },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                hotReloadCalls += 1
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ -> invalidTextureData },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_SHIRT)
        assertTrue(AvatarTextureSlots.UPPER_SHIRT in coordinator.loadingTextureSlots.value)
        advanceUntilIdle()

        assertTrue(
            "loadingTextureSlots must be empty after aborted texture conversion",
            coordinator.loadingTextureSlots.value.isEmpty(),
        )
        assertNull(
            "Server-baked slot must remain intact when TextureData conversion returns null",
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertEquals("No preview texture should be registered on conversion failure", 0, localTextures.size)
        assertEquals(0, applyOverrideCalls)
        assertEquals(0, hotReloadCalls)
    }

    @Test
    fun previewWearableChannelsClearsOwnedPreviewWhenDirtySlotsAreEmpty() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val shirtItemId = UUID.fromString("12121212-1111-4111-8111-111111111101")
        val shirtTexId = UUID.fromString("12121212-2222-4222-8222-222222222201")
        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
        val tintedShirt = baseShirt.withTint(1.0f, 0.25f, 1.0f)
        var editorState = BodyShapeEditorState(
            savedWearables = mapOf((WearableType.SHIRT to shirtItemId) to baseShirt),
            draftWearables = mapOf((WearableType.SHIRT to shirtItemId) to tintedShirt),
            dirtySlots = setOf(WearableType.SHIRT to shirtItemId),
        )
        var decodeCalls = 0

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ ->
                decodeCalls += 1
                solidBottomUpTexture(16, r = 200, g = 200, b = 200)
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.previewWearableChannels(WearableType.SHIRT)
        advanceUntilIdle()
        assertNotNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        assertEquals(1, decodeCalls)

        // Reset tint back to clean saved baseline (dirtySlots empty) and invoke previewWearableChannels.
        editorState = editorState.copy(
            draftWearables = mapOf((WearableType.SHIRT to shirtItemId) to baseShirt),
            dirtySlots = emptySet(),
        )
        coordinator.previewWearableChannels(WearableType.SHIRT)
        advanceUntilIdle()

        assertNull(
            "Clean slot with empty dirtySlots must clear UPPER_BAKED override",
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertFalse(coordinator.hasOwnedPreviews())
        assertEquals("Clean slot must not schedule a new composite decode", 1, decodeCalls)
        assertEquals("Synthetic preview texture should be evicted", 0, localTextures.size)
    }

    @Test
    fun cleanTintResetWhileShapeStaysDirtyPrunesOwnedPreviewCancelsJobAndPreservesStudioOverride() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val (studioHeadEntry, _) = localTextures.register(
            displayName = "user_studio_head",
            width = 16,
            height = 16,
            rgbaBottomUp = solidBottomUpTexture(16, r = 12, g = 34, b = 56).levels.first(),
            hasAlpha = false,
        )
        assertTrue(localTextures.bindBomChannel(AvatarTextureSlots.HEAD_BAKED, studioHeadEntry.id))

        val selfId = UUID.fromString("34343434-0001-4001-8001-000000000001")
        val shapeItemId = UUID.fromString("34343434-1111-4111-8111-111111111101")
        val shirtItemId = UUID.fromString("34343434-1111-4111-8111-111111111102")
        val shirtTexId = UUID.fromString("34343434-2222-4222-8222-222222222201")

        val draftController = AppearanceDraftController()
        draftController.bindSelfId(selfId, appearance = null)
        val baseShape = LLWearable.createDefault(WearableType.SHAPE, "Shape")
        val editedShape = baseShape.withParameter(33, 0.75f)
        draftController.onWearableLoaded(WearableType.SHAPE, baseShape, shapeItemId)
        val _ = draftController.onWearableEdited(
            WearableType.SHAPE,
            editedShape,
            draftController.state.value.params,
            shapeItemId,
        )
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
        draftController.onWearableLoaded(WearableType.SHIRT, baseShirt, shirtItemId, listOf(shirtItemId))
        val _ = draftController.onWearableTintChanged(WearableType.SHIRT, 1.0f, 0.25f, 1.0f, shirtItemId)

        val wornMap = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        var pendingGate: CompletableDeferred<TextureData>? = null
        var decodeCalls = 0
        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { draftController.state.value },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { _, _ ->
                decodeCalls += 1
                pendingGate?.await() ?: solidBottomUpTexture(16, r = 200, g = 200, b = 200)
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )
        coordinator.attachDraftLifecycleObserver(draftController.state)

        // Bind owned UPPER_BAKED preview while both SHAPE and SHIRT are dirty.
        coordinator.previewWearableChannels(WearableType.SHIRT)
        advanceUntilIdle()
        assertNotNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        assertEquals(1, decodeCalls)

        // Reset SHIRT tint to clean baseline while SHAPE stays dirty: observer must prune UPPER_BAKED.
        val afterReset = draftController.onResetWearableTint(WearableType.SHIRT, shirtItemId)
        assertFalse(afterReset.isSlotDirty(WearableType.SHIRT, shirtItemId))
        assertTrue(afterReset.isSlotDirty(WearableType.SHAPE, shapeItemId))
        advanceUntilIdle()

        assertNull(
            "Observer must prune UPPER_BAKED even while unrelated SHAPE slot stays dirty",
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertFalse(coordinator.hasOwnedPreviews())
        assertEquals(
            "User-managed Studio BoM override on HEAD_BAKED must remain intact",
            studioHeadEntry.id,
            localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED),
        )
        assertEquals(1, localTextures.size)

        // Calling previewWearableChannels on clean SHIRT while SHAPE is dirty must not schedule a composite.
        coordinator.previewWearableChannels(WearableType.SHIRT)
        advanceUntilIdle()
        assertNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))
        assertEquals(1, decodeCalls)

        // An in-flight composite job for SHIRT must also be cancelled when SHIRT becomes clean while SHAPE stays dirty.
        val _ = draftController.onWearableTintChanged(WearableType.SHIRT, 0.5f, 0.5f, 1.0f, shirtItemId)
        val slowGate = CompletableDeferred<TextureData>()
        pendingGate = slowGate
        coordinator.previewWearableChannels(WearableType.SHIRT)
        runCurrent()
        assertTrue(AvatarTextureSlots.UPPER_SHIRT in coordinator.loadingTextureSlots.value)

        val _ = draftController.onResetWearableTint(WearableType.SHIRT, shirtItemId)
        advanceUntilIdle()
        val _ = slowGate.complete(solidBottomUpTexture(16, r = 200, g = 200, b = 200))
        advanceUntilIdle()

        assertNull(
            "Cancelled in-flight preview must not bind UPPER_BAKED after SHIRT becomes clean",
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
        assertTrue(coordinator.loadingTextureSlots.value.isEmpty())
        assertFalse(coordinator.hasOwnedPreviews())
        assertEquals(studioHeadEntry.id, localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
    }

    @Test
    fun cleanTintResetOnSharedBakedChannelRecompositesWhenAnotherWearableStaysDirty() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val skinItemId = UUID.fromString("56565656-1111-4111-8111-111111111101")
        val shirtItemId = UUID.fromString("56565656-1111-4111-8111-111111111102")
        val skinTexId = UUID.fromString("56565656-2222-4222-8222-222222222201")
        val shirtTexId = UUID.fromString("56565656-2222-4222-8222-222222222202")

        val dirtySkin = LLWearable.createDefault(WearableType.SKIN, "Dirty Skin")
            .withTexture(AvatarTextureSlots.UPPER_BODYPAINT, skinTexId)
        val baseShirt = LLWearable.createDefault(WearableType.SHIRT, "Shirt")
            .withTexture(AvatarTextureSlots.UPPER_SHIRT, shirtTexId)
        val tintedShirt = baseShirt.withTint(1.0f, 0.25f, 0.25f)

        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Dirty Skin")),
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, shirtItemId, UUID.randomUUID(), "Shirt")),
        )
        var editorState = BodyShapeEditorState(
            savedWearables = mapOf((WearableType.SHIRT to shirtItemId) to baseShirt),
            draftWearables = mapOf(
                (WearableType.SKIN to skinItemId) to dirtySkin,
                (WearableType.SHIRT to shirtItemId) to tintedShirt,
            ),
            dirtySlots = setOf(
                WearableType.SKIN to skinItemId,
                WearableType.SHIRT to shirtItemId,
            ),
        )
        val texturesById = mapOf(
            skinTexId to solidBottomUpTexture(16, r = 0, g = 0, b = 200, a = 255),
            shirtTexId to solidBottomUpTexture(16, r = 200, g = 200, b = 200, a = 255),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { id, _ -> texturesById[id] },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        coordinator.previewWearableChannels(WearableType.SHIRT)
        advanceUntilIdle()
        val initialOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(initialOverrideId)
        val initialPixels = localTextures.get(initialOverrideId!!)!!.textureData.levels.first()
        assertTrue("Initial tinted shirt green channel should be ~50", (initialPixels[1].toInt() and 0xFF) in 48..52)

        // SHIRT becomes clean white while SKIN remains dirty on the shared UPPER_BAKED channel.
        editorState = editorState.copy(
            draftWearables = mapOf(
                (WearableType.SKIN to skinItemId) to dirtySkin,
                (WearableType.SHIRT to shirtItemId) to baseShirt,
            ),
            dirtySlots = setOf(WearableType.SKIN to skinItemId),
        )
        coordinator.clearForWearableType(WearableType.SHIRT, recompositeRemainingDirty = true)
        advanceUntilIdle()

        val updatedOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull("Shared UPPER_BAKED channel must remain bound while SKIN is dirty", updatedOverrideId)
        val updatedPixels = localTextures.get(updatedOverrideId!!)!!.textureData.levels.first()
        assertEquals("Recomposited clean white shirt red channel should be 200", 200, updatedPixels[0].toInt() and 0xFF)
        assertEquals("Recomposited clean white shirt green channel should be 200", 200, updatedPixels[1].toInt() and 0xFF)
        assertEquals("Recomposited clean white shirt blue channel should be 200", 200, updatedPixels[2].toInt() and 0xFF)
    }

    @Test
    fun recompositeOwnedPreviewsForWearableTypesRecompositesOwnedChannelInNewOrderAndSkipsCleanChannels() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val tattoo1Id = UUID.fromString("11111111-aaaa-4111-8111-111111111101")
        val tattoo2Id = UUID.fromString("11111111-aaaa-4111-8111-111111111102")
        val redTexId = UUID.fromString("22222222-aaaa-4222-8222-222222222201")
        val blueTexId = UUID.fromString("22222222-aaaa-4222-8222-222222222202")

        val tattoo1 = LLWearable.createDefault(WearableType.TATTOO, "Red Tattoo")
            .withTexture(AvatarTextureSlots.UPPER_TATTOO, redTexId)
            .withTexture(AvatarTextureSlots.HEAD_TATTOO, redTexId)
        val tattoo2 = LLWearable.createDefault(WearableType.TATTOO, "Blue Tattoo")
            .withTexture(AvatarTextureSlots.UPPER_TATTOO, blueTexId)
            .withTexture(AvatarTextureSlots.HEAD_TATTOO, blueTexId)

        val worn1 = WornWearable(WearableType.TATTOO, tattoo1Id, UUID.randomUUID(), "Red Tattoo")
        val worn2 = WornWearable(WearableType.TATTOO, tattoo2Id, UUID.randomUUID(), "Blue Tattoo")
        var wornMap = mapOf(WearableType.TATTOO to listOf(worn1, worn2))

        val editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.TATTOO to tattoo1Id) to tattoo1,
                (WearableType.TATTOO to tattoo2Id) to tattoo2,
            ),
            dirtySlots = setOf(WearableType.TATTOO to tattoo1Id),
        )
        val texturesById = mapOf(
            redTexId to solidBottomUpTexture(16, r = 220, g = 10, b = 10, a = 255),
            blueTexId to solidBottomUpTexture(16, r = 10, g = 10, b = 220, a = 255),
        )

        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { id, _ -> texturesById[id] },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // Only UPPER_BAKED has an active owned preview; HEAD_BAKED and LOWER_BAKED are clean.
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_TATTOO)
        advanceUntilIdle()

        val initialOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull(initialOverrideId)
        assertNull(localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
        assertNull(localTextures.resolveBomOverride(AvatarTextureSlots.LOWER_BAKED))

        val beforePixels = localTextures.get(initialOverrideId!!)!!.textureData.levels.first()
        assertEquals("Blue tattoo should be on top initially", 10, beforePixels[0].toInt() and 0xFF)
        assertEquals("Blue tattoo should be on top initially", 220, beforePixels[2].toInt() and 0xFF)

        // Reorder [worn1, worn2] -> [worn2, worn1] and trigger targeted recomposition.
        wornMap = mapOf(WearableType.TATTOO to listOf(worn2, worn1))
        coordinator.recompositeOwnedPreviewsForWearableTypes(listOf(WearableType.TATTOO))
        advanceUntilIdle()

        val afterOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertEquals("Owned preview texture should be hot-reloaded in place", initialOverrideId, afterOverrideId)
        val afterPixels = localTextures.get(afterOverrideId!!)!!.textureData.levels.first()
        assertEquals("Red tattoo should now be on top after reorder", 220, afterPixels[0].toInt() and 0xFF)
        assertEquals("Red tattoo should now be on top after reorder", 10, afterPixels[2].toInt() and 0xFF)

        assertNull("Clean HEAD_BAKED channel must stay unbound", localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED))
        assertNull("Clean LOWER_BAKED channel must stay unbound", localTextures.resolveBomOverride(AvatarTextureSlots.LOWER_BAKED))
    }

    @Test
    fun recompositeOwnedPreviewsForWearableTypesPreservesExternalStudioBomOverrideAndRestartsInFlightJob() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val tattoo1Id = UUID.fromString("11111111-bbbb-4111-8111-111111111101")
        val tattoo2Id = UUID.fromString("11111111-bbbb-4111-8111-111111111102")
        val redTexId = UUID.fromString("22222222-bbbb-4222-8222-222222222201")
        val blueTexId = UUID.fromString("22222222-bbbb-4222-8222-222222222202")

        // Register a user-managed Studio BoM override on HEAD_BAKED.
        val (studioEntry, _) = localTextures.register(
            displayName = "studio_head_override",
            width = 16,
            height = 16,
            rgbaBottomUp = solidBottomUpTexture(16, r = 0, g = 255, b = 0, a = 255).levels.first(),
            hasAlpha = false,
        )
        assertTrue(localTextures.bindBomChannel(AvatarTextureSlots.HEAD_BAKED, studioEntry.id))

        val tattoo1 = LLWearable.createDefault(WearableType.TATTOO, "Red Tattoo")
            .withTexture(AvatarTextureSlots.UPPER_TATTOO, redTexId)
            .withTexture(AvatarTextureSlots.HEAD_TATTOO, redTexId)
        val tattoo2 = LLWearable.createDefault(WearableType.TATTOO, "Blue Tattoo")
            .withTexture(AvatarTextureSlots.UPPER_TATTOO, blueTexId)
            .withTexture(AvatarTextureSlots.HEAD_TATTOO, blueTexId)
        val worn1 = WornWearable(WearableType.TATTOO, tattoo1Id, UUID.randomUUID(), "Red Tattoo")
        val worn2 = WornWearable(WearableType.TATTOO, tattoo2Id, UUID.randomUUID(), "Blue Tattoo")
        var wornMap = mapOf(WearableType.TATTOO to listOf(worn1, worn2))
        val editorState = BodyShapeEditorState(
            draftWearables = mapOf(
                (WearableType.TATTOO to tattoo1Id) to tattoo1,
                (WearableType.TATTOO to tattoo2Id) to tattoo2,
            ),
            dirtySlots = setOf(WearableType.TATTOO to tattoo1Id),
        )
        val texturesById = mapOf(
            redTexId to solidBottomUpTexture(16, r = 220, g = 10, b = 10, a = 255),
            blueTexId to solidBottomUpTexture(16, r = 10, g = 10, b = 220, a = 255),
        )

        val firstGate = CompletableDeferred<Unit>()
        var awaitCalls = 0
        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { editorState },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { id, _ ->
                awaitCalls += 1
                if (awaitCalls == 1) {
                    firstGate.await()
                }
                texturesById[id]
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )

        // Start an in-flight job for UPPER_BAKED (blocked on firstGate).
        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_TATTOO)
        runCurrent()
        assertNull(localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED))

        // Reorder while UPPER_BAKED is in-flight -> restarts UPPER_BAKED in new order and leaves Studio HEAD_BAKED alone.
        wornMap = mapOf(WearableType.TATTOO to listOf(worn2, worn1))
        coordinator.recompositeOwnedPreviewsForWearableTypes(listOf(WearableType.TATTOO))
        val _ = firstGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(
            "External Studio BoM override on HEAD_BAKED must remain untouched",
            studioEntry.id,
            localTextures.resolveBomOverride(AvatarTextureSlots.HEAD_BAKED),
        )
        val upperOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull("In-flight UPPER_BAKED preview must complete in new order", upperOverrideId)
        val upperPixels = localTextures.get(upperOverrideId!!)!!.textureData.levels.first()
        assertEquals("Restarted job must composite red tattoo on top", 220, upperPixels[0].toInt() and 0xFF)
        assertEquals("Restarted job must composite red tattoo on top", 10, upperPixels[2].toInt() and 0xFF)
    }

    @Test
    fun draftLifecycleObserverRetainsBomPreviewAfterSliderResetOnTextureEditedBodypart() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val localTextures = LocalTextureRegistry(maxEntries = 16)
        val selfId = UUID.fromString("66666666-1111-4111-8111-111111111101")
        val skinItemId = UUID.fromString("66666666-2222-4222-8222-111111111101")
        val editedSkinTexId = UUID.fromString("66666666-3333-4333-8333-111111111101")
        val skinSpec = VisualParams.slidersFor(WearableType.SKIN).first { it.paramIndex >= 0 }
        val initialParams = VisualParams.defaultParams().also {
            it[skinSpec.paramIndex] = 85.toByte()
        }

        val draftController = AppearanceDraftController()
        draftController.bindSelfId(
            selfId,
            appearance = AvatarAppearanceState(avatarId = selfId, visualParams = initialParams, revision = 1L),
        )
        val savedSkin = LLWearable.createDefault(
            WearableType.SKIN,
            "Base Skin",
            seedVisualParams = initialParams,
        )
        draftController.onWearableLoaded(WearableType.SKIN, savedSkin, skinItemId)
        val editedSkin = savedSkin.withTexture(AvatarTextureSlots.UPPER_BODYPAINT, editedSkinTexId)
        val _ = draftController.onWearableEdited(
            WearableType.SKIN,
            editedSkin,
            draftController.state.value.params,
            skinItemId,
        )

        val wornMap = mapOf(
            WearableType.SKIN to listOf(WornWearable(WearableType.SKIN, skinItemId, UUID.randomUUID(), "Base Skin")),
        )
        val coordinatorScope = CoroutineScope(coroutineContext + SupervisorJob()).also { val _ = managedScopes.add(it) }
        val coordinator = AppearanceBomPreviewCoordinator(
            scope = coordinatorScope,
            localTextures = localTextures,
            applyLocalBomOverride = { slot, id -> localTextures.bindBomChannel(slot, id) },
            clearLocalBomOverride = { slot -> localTextures.unbindBomChannel(slot) },
            hotReloadLocalTexture = { id, w, h, rgba, hasAlpha ->
                localTextures.updatePixels(id, w, h, rgba, hasAlpha)?.first
            },
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
            evictLocalTextureIds = {},
            wornWearablesProvider = { wornMap },
            editorStateProvider = { draftController.state.value },
            fetchWornWearable = { _, _ -> null },
            awaitTexture = { id, _ ->
                if (id == editedSkinTexId) solidBottomUpTexture(16, r = 210, g = 160, b = 130) else null
            },
            computeDispatcher = dispatcher,
            previewSize = 16,
        )
        coordinator.attachDraftLifecycleObserver(draftController.state)

        coordinator.previewTextureSlotEdit(AvatarTextureSlots.UPPER_BODYPAINT)
        advanceUntilIdle()
        val previewOverrideId = localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED)
        assertNotNull("Expected BoM preview override for texture-edited SKIN", previewOverrideId)
        assertTrue(coordinator.hasOwnedPreviews())

        val afterSlider = draftController.onSliderChanged(skinSpec, 0.90f, skinItemId)
        assertTrue(afterSlider.isSlotDirty(WearableType.SKIN, skinItemId))
        val afterReset = draftController.onResetSliderToBaseline(skinSpec, skinItemId)
        advanceUntilIdle()

        assertTrue(
            "SKIN must remain dirty after slider reset when texture edit is still unsaved",
            afterReset.isSlotDirty(WearableType.SKIN, skinItemId),
        )
        assertTrue(
            "Owned BoM previews must remain active after slider reset on texture-edited bodypart",
            coordinator.hasOwnedPreviews(),
        )
        assertEquals(
            "Bound UPPER_BAKED BoM preview override must be preserved",
            previewOverrideId,
            localTextures.resolveBomOverride(AvatarTextureSlots.UPPER_BAKED),
        )
    }
}
