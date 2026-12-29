package app.linkpoint.viewer

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.tools.HopItinerary
import app.linkpoint.core.tools.HopItineraryStop
import app.linkpoint.viewer.data.HopItinerarySnapshot
import app.linkpoint.viewer.data.HopItineraryStore
import app.linkpoint.viewer.data.LindenLedgerRecord
import app.linkpoint.viewer.data.LindenLedgerStore
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.PerformanceDeckConfig
import app.linkpoint.viewer.data.PerformanceDeckStore
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.ShoppingWishlistSnapshot
import app.linkpoint.viewer.data.ShoppingWishlistStore
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.ui.AppearanceBomPreviewCoordinator
import app.linkpoint.viewer.ui.BodyShapeEditorState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

/**
 * Behavioral tests verifying on-demand disk hydration and tiered memory trim across
 * secondary feature controllers and [AppearanceBomPreviewCoordinator].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnDemandHydrationAndTieredMemoryTrimTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val managedScopes = ArrayList<CoroutineScope>()

    @After
    fun tearDown() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    private fun canonicalAccount(grid: String, hexChar: Char): String = "${grid}_${hexChar.toString().repeat(64)}"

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
    fun lindenLedgerBindIsLazyHydratesOnDemandAndRehydratesAfterAggressiveTrim() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val store = LindenLedgerStore(tempFolder.newFolder("lazy_ledger"))
        val accountA = canonicalAccount("agni", 'a')
        val accountB = canonicalAccount("agni", 'b')
        val guardrailsA = LindenSpendGuardrailConfig(
            dailyCapLinden = 600,
            mode = SpendGuardrailMode.HARD_BLOCK,
        )
        val savedGuardrails = hashMapOf(accountA to guardrailsA)

        val persistedNotice = PaymentNotice(
            id = 42L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Persisted Merchant",
            isResident = false,
            amount = 150,
            timestampMs = 1_700_000_000_000L,
        )
        val _ = store.upsert(accountA, LindenLedgerRecord.fromPaymentNotice("persisted_42", persistedNotice))

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { savedGuardrails[it] ?: LindenSpendGuardrailConfig() },
            saveGuardrails = { key, cfg -> savedGuardrails[key] = cfg },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        // bindAccount records account scope and guardrails without hydrating disk ledger entries.
        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertEquals(guardrailsA, controller.spendGuardrails.value)

        // Account switch while hydration is in-flight discards stale accountA results.
        controller.ensureHydrated()
        controller.bindAccount(accountB)
        controllerScope.advanceUntilIdle()
        assertTrue(controller.ledgerEntries.value.isEmpty())

        // Opening the Transactions panel hydrates persisted history asynchronously (idempotently).
        controller.bindAccount(accountA)
        controller.onPanelOpened()
        controller.ensureHydrated()
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.ledgerEntries.value.size)
        assertEquals("Persisted Merchant", controller.ledgerEntries.value.first().targetName)

        // AGGRESSIVE trim while panel is open preserves in-memory ledger entries.
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, controller.ledgerEntries.value.size)

        // Closing the panel and receiving AGGRESSIVE trim dehydrates entries without deleting disk or guardrails.
        controller.onPanelClosed()
        controller.trimMemory(MemoryTrimTier.MODERATE)
        assertEquals(1, controller.ledgerEntries.value.size)

        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertEquals(guardrailsA, controller.spendGuardrails.value)
        assertEquals(1, store.loadAll(accountA).size)

        // Re-opening the panel re-hydrates from disk cleanly.
        controller.onPanelOpened()
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.ledgerEntries.value.size)
        assertEquals("Persisted Merchant", controller.ledgerEntries.value.first().targetName)
    }

    @Test
    fun lindenLedgerHydratesOnIncomingSessionPaymentNotice() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val store = LindenLedgerStore(tempFolder.newFolder("event_ledger"))
        val accountA = canonicalAccount("agni", 'c')
        val persistedNotice = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Prior Merchant",
            isResident = false,
            amount = 50,
            timestampMs = 1_700_000_000_000L,
        )
        val _ = store.upsert(accountA, LindenLedgerRecord.fromPaymentNotice("prior_1", persistedNotice))

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { LindenSpendGuardrailConfig() },
            saveGuardrails = { _, _ -> },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )
        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        assertTrue(controller.ledgerEntries.value.isEmpty())

        // Background payment notice triggers on-demand hydration and merges with persisted history.
        val liveNotice = PaymentNotice(
            id = 2L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Live Tip",
            isResident = true,
            amount = 200,
            timestampMs = 1_700_000_050_000L,
        )
        controller.onSessionNoticesChanged(accountA, listOf(liveNotice))
        controllerScope.advanceUntilIdle()
        assertEquals(2, controller.ledgerEntries.value.size)
    }

    @Test
    fun performanceDeckBindIsLazyDehydratesWhenIdleAndPreservesLiveSetOrOpenPanel() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val store = PerformanceDeckStore(tempFolder.newFolder("lazy_perf_deck"))
        val accountA = canonicalAccount("agni", 'd')
        store.save(accountA, PerformanceDeckConfig(announceChannel = 7, autoAnnounceEnabled = true))

        val controller = ViewerHostPerformanceDeckController(
            store = store,
            scope = controllerScope,
            sendChatAction = { _, _ -> true },
            canSendChat = { true },
            canManageParcel = { true },
            pushParcelMusicUrlAction = { true },
            playBookmarkLocallyAction = {},
            parcelNameProvider = { "Club" },
            regionNameProvider = { "Region" },
            hideLocationProvider = { false },
            onLiveSetNotificationChanged = {},
            ioDispatcher = dispatcher,
        )

        // bindAccount does not eagerly load persisted channel 7.
        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        assertEquals(PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL, controller.state.value.config.announceChannel)

        // Opening the panel hydrates persisted config asynchronously.
        controller.onPanelOpened()
        controllerScope.advanceUntilIdle()
        assertEquals(7, controller.state.value.config.announceChannel)
        assertTrue(controller.state.value.config.autoAnnounceEnabled)

        // AGGRESSIVE trim while panel is open keeps hydrated config.
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(7, controller.state.value.config.announceChannel)

        // AGGRESSIVE trim while a live set is active (even with panel closed) preserves state.
        controller.startSet()
        controller.onPanelClosed()
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(controller.state.value.isSetActive)
        assertEquals(7, controller.state.value.config.announceChannel)

        // Ending the set allows AGGRESSIVE trim to dehydrate closed panel without deleting disk file.
        controller.endSet()
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(PerformanceDeckConfig.DEFAULT_ANNOUNCE_CHANNEL, controller.state.value.config.announceChannel)
        assertEquals(7, store.load(accountA).announceChannel)

        // Re-opening re-hydrates cleanly.
        controller.onPanelOpened()
        controllerScope.advanceUntilIdle()
        assertEquals(7, controller.state.value.config.announceChannel)
    }

    @Test
    fun hopItineraryBindIsLazyDehydratesWhenIdleAndPreservesActiveItinerary() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val store = HopItineraryStore(tempFolder.newFolder("lazy_hop"))
        val accountA = canonicalAccount("agni", 'e')
        val persistedTour = HopItinerary(
            id = "tour_1",
            name = "Weekend Hop",
            stops = listOf(
                HopItineraryStop(
                    id = "stop_1",
                    title = "First Shop",
                    slurl = "secondlife://ShopRegion/128/128/25",
                    regionName = "ShopRegion",
                    x = 128,
                    y = 128,
                    z = 25,
                ),
            ),
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
        )
        store.save(accountA, HopItinerarySnapshot(itineraries = listOf(persistedTour)))

        val controller = HopItineraryController(
            store = store,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        // bindAccount does not read disk when pendingPreLoginTours is empty.
        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        assertTrue(controller.state.value.itineraries.isEmpty())

        // Opening PlacesDrawer hydrates asynchronously.
        controller.onPanelOpened()
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.state.value.itineraries.size)
        assertEquals("Weekend Hop", controller.state.value.itineraries.first().name)

        // Active itinerary is preserved under AGGRESSIVE trim even when panel is closed.
        controller.startItinerary("tour_1")
        controller.onPanelClosed()
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals("tour_1", controller.state.value.activeItineraryId)
        assertEquals(1, controller.state.value.itineraries.size)

        // Exiting active itinerary allows AGGRESSIVE trim to dehydrate without deleting disk file.
        controller.exitActiveItinerary()
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(controller.state.value.itineraries.isEmpty())
        assertEquals(1, store.load(accountA).itineraries.size)

        // Re-opening re-hydrates from disk.
        controller.onPanelOpened()
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.state.value.itineraries.size)
    }

    @Test
    fun shoppingWishlistBindIsLazyHydratesOnOpenDrawerAndDehydratesOnAggressiveTrim() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val hopStore = HopItineraryStore(tempFolder.newFolder("lazy_wl_hop"))
        val hopController = HopItineraryController(
            store = hopStore,
            activeGridScopeProvider = { "secondlife_agni" },
            launchTeleport = {},
            cancelActiveTeleport = {},
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )
        val wishlistStore = ShoppingWishlistStore(tempFolder.newFolder("lazy_wishlist"))
        val accountA = canonicalAccount("agni", 'f')
        val persistedItem = ShoppingWishlistItem(
            id = "wish_1",
            title = "Cyber Boots",
            creatorName = "Nova",
            priceLinden = 299,
            storeSlurl = "secondlife://Mall/64/64/25",
            regionName = "Mall",
            x = 64,
            y = 64,
            z = 25,
            decision = WishlistDecision.BUY,
            createdAtMs = 1_000L,
            updatedAtMs = 1_000L,
        )
        wishlistStore.save(accountA, ShoppingWishlistSnapshot(items = listOf(persistedItem)))

        val controller = ShoppingWishlistController(
            store = wishlistStore,
            hopItineraryController = hopController,
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        // bindAccount stays lazy.
        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        assertTrue(controller.state.value.items.isEmpty())

        // openDrawer() hydrates asynchronously.
        controller.openDrawer()
        controllerScope.advanceUntilIdle()
        assertTrue(controller.state.value.drawerOpen)
        assertEquals(1, controller.state.value.items.size)

        // AGGRESSIVE trim while drawer is open preserves items.
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, controller.state.value.items.size)

        // Closing drawer + AGGRESSIVE trim dehydrates in-memory items while preserving disk file.
        controller.dismissDrawer()
        controller.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(controller.state.value.items.isEmpty())
        assertEquals(1, wishlistStore.load(accountA).items.size)

        // Re-opening drawer re-hydrates cleanly.
        controller.openDrawer()
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.state.value.items.size)
        assertEquals("Cyber Boots", controller.state.value.items.first().title)
    }

    @Test
    fun appearanceBomPreviewEvictsIdleWearableCacheAndHandlesTieredTrims() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val _ = managedScopes.add(scope)

        val localTextures = LocalTextureRegistry(maxDimension = 256)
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
            removeLocalTexture = { id -> val _ = localTextures.removeTexture(id) },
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

        val maskImage = J2kImage(width = 16, height = 16, components = 4, data = ByteArray(16 * 16 * 4) { 255.toByte() })

        // Active alpha preview session populates fetchedWearableCache and ephemeralAlphaMasks.
        coordinator.setAlphaPreviewSessionActive(true)
        coordinator.setEphemeralAlphaMaskPreviews(mapOf(AvatarTextureSlots.LOWER_ALPHA to maskImage))
        advanceUntilIdle()
        assertTrue(coordinator.fetchedWearableCacheSize() > 0)
        assertEquals(1, coordinator.ephemeralAlphaMaskCount())
        assertNotNull(localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED))

        // AGGRESSIVE trim while alpha preview session is active preserves active masks & preview override.
        coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(1, coordinator.ephemeralAlphaMaskCount())
        assertNotNull(localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED))

        // Ending alpha session without clearing masks allows AGGRESSIVE trim to reclaim idle masks & cache.
        coordinator.setAlphaPreviewSessionActive(false)
        coordinator.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(0, coordinator.ephemeralAlphaMaskCount())
        assertEquals(0, coordinator.fetchedWearableCacheSize())
        assertNull(localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED))

        // Re-populating and calling clearEphemeralAlphaMaskPreviews evicts fetchedWearableCache when idle.
        coordinator.setEphemeralAlphaMaskPreviews(mapOf(AvatarTextureSlots.LOWER_ALPHA to maskImage))
        advanceUntilIdle()
        assertTrue(coordinator.fetchedWearableCacheSize() > 0)
        coordinator.clearEphemeralAlphaMaskPreviews()
        assertEquals(0, coordinator.ephemeralAlphaMaskCount())
        assertEquals(0, coordinator.fetchedWearableCacheSize())
        assertNull(localTextures.bomBindingForSlot(AvatarTextureSlots.LOWER_BAKED))
    }
}
