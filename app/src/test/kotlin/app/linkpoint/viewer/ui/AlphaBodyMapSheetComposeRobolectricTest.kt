package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.J2kDecoder
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.AppearanceSyncFailureReason
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.WearablePermissions
import app.linkpoint.core.scene.WearableSaleInfo
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.DpadCaptureActiveKey
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class AlphaBodyMapSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun testUploadQuote(uploadPrice: Int): AssetUploadQuote = AssetUploadQuote(
        assetType = "texture",
        inventoryType = "texture",
        assetTypeCode = 0,
        invTypeCode = 0,
        folderId = UUID(0L, 0L),
        name = "Alpha Mask",
        description = "",
        nextOwnerMask = 0,
        uploaderUrl = "https://example.invalid/upload",
        uploadPrice = uploadPrice,
    )

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSessionWithModifiableAlpha(
        session: ViewerSession,
        wornAlphaItemId: UUID,
        wornAlphaAssetId: UUID,
        wornAlphaName: String = "Body Alpha",
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentId = UUID.fromString("aaaaaaaa-1111-4000-8000-000000000001")
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, agentId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)

        val folderId = UUID.fromString("00000000-0000-4000-8000-000000000005")
        val invItem = InventoryItem(
            id = wornAlphaItemId,
            parentId = folderId,
            name = wornAlphaName,
            assetType = 5,
            invType = 18,
            description = "Existing alpha",
            assetId = wornAlphaAssetId,
            flags = WearableType.ALPHA.code,
            creatorId = agentId,
            ownerId = agentId,
            baseMask = InventoryItem.PERM_ALL,
            ownerMask = InventoryItem.PERM_ALL,
        )
        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        (invField.get(session) as MutableStateFlow<InventoryState>).value = InventoryState(
            items = mapOf(folderId to listOf(invItem)),
        )

        val wornStoreField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
        wornStoreField.isAccessible = true
        val store = wornStoreField.get(session)!!
        val updateMethod = store.javaClass.getDeclaredMethod(
            "applyServerUpdate",
            Long::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            Function1::class.java,
        ).apply { isAccessible = true }
        val buildWearables: (Map<WearableType, List<WornWearable>>) -> Map<WearableType, List<WornWearable>> = {
            mapOf(
                WearableType.ALPHA to listOf(
                    WornWearable(
                        wearableType = WearableType.ALPHA,
                        itemId = wornAlphaItemId,
                        assetId = wornAlphaAssetId,
                        name = wornAlphaName,
                    ),
                ),
            )
        }
        val _ = updateMethod.invoke(store, 1L, true, buildWearables)
    }

    @Test
    fun bomLayerManagerExposesBothAlphaBodyMapAndSketchpadButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BomLayerManagerTab(host = app.host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("bom_open_alpha_body_map_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("bom_open_sketchpad_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun alphaBodyMapSheetPresetsTogglesPreviewAndDismissClearWork() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()
        val clearCount = AtomicInteger(0)
        val dismissCount = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = { val _ = dismissCount.incrementAndGet() },
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = { val _ = clearCount.incrementAndGet() },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("alpha_body_map_close").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_undo").assertIsNotEnabled()
        composeRule.onNodeWithTag("alpha_body_map_redo").assertIsNotEnabled()
        composeRule.onNodeWithTag("alpha_body_map_view_front").assertIsSelected().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_view_back").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_mirror_toggle").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_reset").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("alpha_body_map_save_wear").assertIsNotEnabled().assertHeightIsAtLeast(48.dp)

        // Tap Hide Feet preset -> only LOWER_ALPHA is pushed to live preview
        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        assertEquals(setOf(AvatarTextureSlots.LOWER_ALPHA), lastPushedMasks.keys)
        composeRule.onNodeWithTag("alpha_body_map_undo").assertIsEnabled()
        composeRule.onNodeWithTag("alpha_body_map_reset").assertIsEnabled()
        composeRule.onNodeWithText("Lower Alpha", substring = true).performScrollTo().assertIsDisplayed()

        // Toggle Eyes Alpha full-channel chip -> LOWER_ALPHA + EYES_ALPHA
        composeRule.onNodeWithTag("alpha_body_map_channel_eyes").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(
            setOf(AvatarTextureSlots.LOWER_ALPHA, AvatarTextureSlots.EYES_ALPHA),
            lastPushedMasks.keys,
        )

        // Switch to Back view
        composeRule.onNodeWithTag("alpha_body_map_view_back").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_view_back").assertIsSelected()

        // Close sheet -> clears ephemeral previews and triggers onDismiss
        val clearsBeforeClose = clearCount.get()
        composeRule.onNodeWithTag("alpha_body_map_close").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected ephemeral previews to clear on close", clearCount.get() > clearsBeforeClose)
        assertEquals(1, dismissCount.get())
    }

    @Test
    fun overwriteModeFetchesExistingWearableBeforeUploadingAndMergesUntouchedChannels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa5555-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb5555-0000-4000-8000-000000000001")
        val existingUpperUuid = UUID.fromString("11111111-5555-4000-8000-000000000001")
        val uploadedLowerUuid = UUID.fromString("22222222-5555-4000-8000-000000000002")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val customPermissions = WearablePermissions(
            baseMask = 0x7fffffffL,
            ownerMask = 0x0008e000L,
            groupMask = 0x00002000L,
            everyoneMask = 0L,
            nextOwnerMask = 0x00082000L,
            creatorId = UUID.fromString("cccccccc-5555-4000-8000-000000000001"),
            ownerId = UUID.fromString("aaaaaaaa-1111-4000-8000-000000000001"),
            lastOwnerId = UUID.fromString("cccccccc-5555-4000-8000-000000000001"),
            groupId = WearablePermissions.NULL_UUID,
        )
        val customSaleInfo = WearableSaleInfo(saleType = "copy", salePrice = 50)
        val existingWearable = LLWearable(
            version = LLWearable.FORMAT_VERSION,
            name = "Body Alpha",
            description = "Original description",
            permissions = customPermissions,
            saleInfo = customSaleInfo,
            typeCode = WearableType.ALPHA.code,
            parameters = mapOf(123 to 0.5f),
            textures = mapOf(AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid),
        )

        val callOrder = mutableListOf<String>()
        var savedWearable: LLWearable? = null
        var savedItemId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    fetchWornWearableAction = { itemId ->
                        callOrder += "fetch:$itemId"
                        existingWearable
                    },
                    uploadTextureAction = { name, _ ->
                        callOrder += "upload:$name"
                        UploadedAssetResult(assetId = uploadedLowerUuid, inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableInPlaceAction = { wearable, itemId ->
                        callOrder += "saveInPlace:$itemId"
                        savedWearable = wearable
                        savedItemId = itemId
                        UUID.randomUUID()
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_mode_overwrite").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals(3, callOrder.size)
        assertEquals("fetch:$wornAlphaItemId", callOrder[0])
        assertTrue("Expected texture upload after fetch, got $callOrder", callOrder[1].startsWith("upload:"))
        assertEquals("saveInPlace:$wornAlphaItemId", callOrder[2])

        assertEquals(wornAlphaItemId, savedItemId)
        val wearable = savedWearable
        assertNotNull(wearable)
        assertEquals(customPermissions, wearable!!.permissions)
        assertEquals(customSaleInfo, wearable.saleInfo)
        assertEquals(mapOf(123 to 0.5f), wearable.parameters)
        assertEquals("Original description", wearable.description)
        assertEquals(
            mapOf(
                AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to uploadedLowerUuid,
            ),
            wearable.textures,
        )
    }

    @Test
    fun overwriteModeFailsClosedWithoutUploadingWhenFetchReturnsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa6666-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb6666-0000-4000-8000-000000000001")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val uploadCount = AtomicInteger(0)
        val saveInPlaceCount = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    fetchWornWearableAction = { null },
                    uploadTextureAction = { _, _ ->
                        val _ = uploadCount.incrementAndGet()
                        UploadedAssetResult(assetId = UUID.randomUUID(), inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableInPlaceAction = { _, _ ->
                        val _ = saveInPlaceCount.incrementAndGet()
                        UUID.randomUUID()
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_mode_overwrite").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals("Must not upload textures when worn alpha fetch fails", 0, uploadCount.get())
        assertEquals("Must not save wearable when worn alpha fetch fails", 0, saveInPlaceCount.get())
        composeRule.onNodeWithTag("alpha_body_map_error").assertIsDisplayed()
    }

    @Test
    fun newCopyModeInvokesStackingSaveAndRetryCachesUploadedChannelsWithUpdatedFeeQuote() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa7777-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb7777-0000-4000-8000-000000000001")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val upperUploadedAssetId = UUID.fromString("11111111-7777-4000-8000-000000000001")
        val lowerUploadedAssetId = UUID.fromString("22222222-7777-4000-8000-000000000002")
        val uploadedNames = mutableListOf<String>()
        var failLowerOnce = true
        var capturedReplaceExistingLayer: Boolean? = null
        var capturedWearable: LLWearable? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    uploadTextureAction = { name, _ ->
                        uploadedNames += name
                        if (name.endsWith("_lower") && failLowerOnce) {
                            failLowerOnce = false
                            throw IOException("Simulated lower channel upload failure")
                        }
                        val assetId = if (name.endsWith("_upper")) upperUploadedAssetId else lowerUploadedAssetId
                        UploadedAssetResult(assetId = assetId, inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableAsCopyAction = { wearable, newName, replaceExistingLayer ->
                        capturedWearable = wearable
                        capturedReplaceExistingLayer = replaceExistingLayer
                        WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), newName)
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Hide Torso modifies two channels: UPPER and LOWER.
        composeRule.onNodeWithTag("alpha_body_map_preset_hide_torso").performClick()
        composeRule.waitForIdle()

        // Attempt 1: dialog quotes L$20 for both channels.
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_cost", useUnmergedTree = true)
            .assertTextContains("L$20", substring = true)
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        // Upper succeeded, Lower failed -> error displayed, Upper cached.
        assertEquals(2, uploadedNames.size)
        assertTrue(uploadedNames[0].endsWith("_upper"))
        assertTrue(uploadedNames[1].endsWith("_lower"))
        composeRule.onNodeWithTag("alpha_body_map_error").assertIsDisplayed()

        // Attempt 2: dialog shows Upper already uploaded and quotes only L$10 for Lower.
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_cached_channels")
            .assertIsDisplayed()
            .assertTextContains("Upper Alpha", substring = true)
        composeRule.onNodeWithTag("alpha_body_map_confirm_cost", useUnmergedTree = true)
            .assertTextContains("L$10", substring = true)
            .assertTextContains("Lower Alpha", substring = true)

        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        // Retry uploaded ONLY lower (total 3 uploads, not 4) and reused upperUploadedAssetId.
        assertEquals(3, uploadedNames.size)
        assertTrue(uploadedNames[2].endsWith("_lower"))
        assertFalse("New Copy must request stacking mode (replaceExistingLayer = false)", capturedReplaceExistingLayer!!)
        assertEquals(
            mapOf(
                AvatarTextureSlots.UPPER_ALPHA to upperUploadedAssetId,
                AvatarTextureSlots.LOWER_ALPHA to lowerUploadedAssetId,
            ),
            capturedWearable?.textures,
        )
    }

    @Test
    fun retryAfterWearableSaveFailureReusesAllCachedChannelsWithZeroFeeQuote() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa8888-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb8888-0000-4000-8000-000000000001")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val lowerAssetId = UUID.fromString("22222222-8888-4000-8000-000000000002")
        val uploadCount = AtomicInteger(0)
        var failSaveOnce = true
        var savedWearable: LLWearable? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    uploadTextureAction = { _, _ ->
                        val _ = uploadCount.incrementAndGet()
                        UploadedAssetResult(assetId = lowerAssetId, inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableAsCopyAction = { wearable, newName, _ ->
                        if (failSaveOnce) {
                            failSaveOnce = false
                            throw IOException("Simulated wearable save failure")
                        }
                        savedWearable = wearable
                        WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), newName)
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals(1, uploadCount.get())
        composeRule.onNodeWithTag("alpha_body_map_error").assertIsDisplayed()

        // Retry: all channels are cached -> dialog quotes L$0 and performs 0 additional texture uploads.
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_cached_channels")
            .assertIsDisplayed()
            .assertTextContains("Lower Alpha", substring = true)
        composeRule.onNodeWithTag("alpha_body_map_confirm_cost", useUnmergedTree = true)
            .assertTextContains("L$0", substring = true)
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals("Retry after wearable save failure must not re-upload textures", 1, uploadCount.get())
        assertEquals(mapOf(AvatarTextureSlots.LOWER_ALPHA to lowerAssetId), savedWearable?.textures)
    }

    @Test
    fun modifyingCachedChannelInvalidatesOnlyThatChannelAndRequotesFee() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa9999-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb9999-0000-4000-8000-000000000001")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val uploadedNames = mutableListOf<String>()
        var failSaveOnce = true

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    uploadTextureAction = { name, _ ->
                        uploadedNames += name
                        UploadedAssetResult(assetId = UUID.randomUUID(), inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableAsCopyAction = { _, newName, _ ->
                        if (failSaveOnce) {
                            failSaveOnce = false
                            throw IOException("Simulated wearable save failure")
                        }
                        WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), newName)
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Hide Feet (LOWER) + Eyes (EYES), then fail wearable save so both LOWER and EYES are cached.
        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.onNodeWithTag("alpha_body_map_channel_eyes").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()
        assertEquals(2, uploadedNames.size)

        // Change LOWER mask from Hide Feet to Hide Legs -> LOWER cache is invalidated, EYES remains cached.
        composeRule.onNodeWithTag("alpha_body_map_preset_hide_legs").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_cached_channels")
            .assertIsDisplayed()
            .assertTextContains("Eyes Alpha", substring = true)
        composeRule.onNodeWithTag("alpha_body_map_confirm_cost", useUnmergedTree = true)
            .assertTextContains("L$10", substring = true)
            .assertTextContains("Lower Alpha", substring = true)

        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        // Only LOWER was re-uploaded; EYES was reused.
        assertEquals(3, uploadedNames.size)
        assertTrue(uploadedNames[2].endsWith("_lower"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun alphaBodyMapCanvasSupportsDpadCaptureZoneNavigationToggleAndBackExitWithoutDismissal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()
        val dismissCount = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = { val _ = dismissCount.incrementAndGet() },
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val canvas = composeRule.onNodeWithTag("alpha_body_map_canvas")
        val _ = canvas.requestFocus()
        composeRule.waitForIdle()
        val _ = canvas.assertIsFocused()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        val _ = canvas.assert(
            SemanticsMatcher("initial state describes Head as visible") { node ->
                val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                desc != null && desc.contains("Head, visible")
            },
        )

        // Enter D-pad capture with DirectionCenter
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, true))

        // Press DirectionCenter again to toggle HEAD -> HEAD_ALPHA pushed to preview
        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(setOf(AvatarTextureSlots.HEAD_ALPHA), lastPushedMasks.keys)
        val _ = canvas.assert(
            SemanticsMatcher("state describes Head as hidden") { node ->
                val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                desc != null && desc.contains("Head, hidden")
            },
        )

        // Move down to NECK and toggle with DirectionCenter -> HEAD_ALPHA + UPPER_ALPHA
        val _ = canvas.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = canvas.assert(
            SemanticsMatcher("state describes Neck as visible") { node ->
                val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                desc != null && desc.contains("Neck, visible")
            },
        )

        val _ = canvas.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(
            setOf(AvatarTextureSlots.HEAD_ALPHA, AvatarTextureSlots.UPPER_ALPHA),
            lastPushedMasks.keys,
        )
        val _ = canvas.assert(
            SemanticsMatcher("state describes Neck as hidden") { node ->
                val desc = node.config.getOrNull(SemanticsProperties.StateDescription)
                desc != null && desc.contains("Neck, hidden")
            },
        )

        // Press Back -> exits D-pad capture without dismissing the sheet
        val _ = canvas.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        val _ = canvas.assert(SemanticsMatcher.expectValue(DpadCaptureActiveKey, false))
        assertEquals(0, dismissCount.get())
        val _ = composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
    }

    @Test
    fun alphaBodyMapCanvasCustomAccessibilityActionsCycleAndToggleZones() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val canvasNode = composeRule.onNodeWithTag("alpha_body_map_canvas").fetchSemanticsNode()
        val nextAction = canvasNode.config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "Next body zone" }
        assertTrue("Expected 'Next body zone' custom action", nextAction != null)
        assertTrue(nextAction!!.action())
        composeRule.waitForIdle()

        val afterNextNode = composeRule.onNodeWithTag("alpha_body_map_canvas").fetchSemanticsNode()
        val toggleNeckAction = afterNextNode.config.getOrNull(SemanticsActions.CustomActions)
            ?.firstOrNull { it.label == "Toggle Neck" }
        assertTrue("Expected 'Toggle Neck' custom action after cycling from Head", toggleNeckAction != null)
        assertTrue(toggleNeckAction!!.action())
        composeRule.waitForIdle()

        assertEquals(setOf(AvatarTextureSlots.UPPER_ALPHA), lastPushedMasks.keys)
    }

    @Test
    fun alphaBodyMapSheetExposesHeadingsAccordionAndAllTwentyZoneToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var lastPushedMasks: Map<Int, J2kImage> = emptyMap()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = { masks -> lastPushedMasks = masks },
                    onClearAlphaPreviewMasks = { lastPushedMasks = emptyMap() },
                )
            }
        }
        composeRule.waitForIdle()

        // Sheet title exposes Heading semantics
        composeRule.onNodeWithTag("alpha_body_map_title")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        // Silhouette Canvas contentDescription summarizes view and hidden zone count
        val initialCanvasCd = composeRule.onNodeWithTag("alpha_body_map_canvas")
            .fetchSemanticsNode()
            .config[SemanticsProperties.ContentDescription]
            .joinToString(" ")
        assertTrue("Expected Front view in canvas description: $initialCanvasCd", initialCanvasCd.contains("Front"))
        assertTrue("Expected zero-zone summary in canvas description: $initialCanvasCd", initialCanvasCd.contains("No zones hidden"))

        // Full-channel EYES and HAIR chips expose Role.Checkbox + ToggleableState
        listOf("eyes", "hair").forEach { channel ->
            composeRule.onNodeWithTag("alpha_body_map_channel_$channel")
                .performScrollTo()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
                .assertHeightIsAtLeast(48.dp)
        }

        // Body-zone accordion starts collapsed and expands on click
        composeRule.onNodeWithTag("alpha_body_map_zones_accordion_header")
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zones_accordion_header")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))

        // Channel group labels expose Heading semantics
        listOf("head", "upper", "lower").forEach { channel ->
            composeRule.onNodeWithTag("alpha_body_map_zone_group_$channel")
                .performScrollTo()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        }

        // All 20 AlphaBodyZone entries expose Checkbox role, ToggleableState, and >= 48dp height
        assertEquals(20, AlphaBodyZone.entries.size)
        AlphaBodyZone.entries.forEach { zone ->
            composeRule.onNodeWithTag("alpha_body_map_zone_${zone.name.lowercase()}")
                .performScrollTo()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Visible"))
                .assertHeightIsAtLeast(48.dp)
        }

        // Toggle HEAD zone -> pushes HEAD_ALPHA and updates undo/redo state
        composeRule.onNodeWithTag("alpha_body_map_zone_head")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_head")
            .assertIsOn()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Hidden"))
        assertEquals(setOf(AvatarTextureSlots.HEAD_ALPHA), lastPushedMasks.keys)
        composeRule.onNodeWithTag("alpha_body_map_undo").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_head").assertIsOff()
        composeRule.onNodeWithTag("alpha_body_map_redo").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_zone_head").assertIsOn()

        // Toggle FOOT_L with Mirror L/R enabled (default) -> toggles both FOOT_L and FOOT_R
        composeRule.onNodeWithTag("alpha_body_map_zone_foot_l")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_foot_l").assertIsOn()
        composeRule.onNodeWithTag("alpha_body_map_zone_foot_r").assertIsOn()
        assertEquals(
            setOf(AvatarTextureSlots.HEAD_ALPHA, AvatarTextureSlots.LOWER_ALPHA),
            lastPushedMasks.keys,
        )

        // Disable Mirror L/R and toggle FOOT_L -> only FOOT_L turns off while FOOT_R stays on
        composeRule.onNodeWithTag("alpha_body_map_mirror_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_foot_l")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_zone_foot_l").assertIsOff()
        composeRule.onNodeWithTag("alpha_body_map_zone_foot_r").assertIsOn()
    }

    @Test
    fun alphaBodyMapSaveDialogExposesPoliteFeeLiveRegionAndRadioGroupSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val wornAlphaId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val quoteDeferred = CompletableDeferred<AssetUploadQuote?>()

        setSessionState(session, ConnectionState.CONNECTED)
        setWornWearables(
            session,
            mapOf(
                WearableType.ALPHA to listOf(
                    WornWearable(
                        wearableType = WearableType.ALPHA,
                        itemId = wornAlphaId,
                        name = "Existing Alpha",
                    ),
                ),
            ),
        )
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AlphaBodyMapSheet(
                        host = app.host,
                        onDismiss = {},
                        initialState = AlphaBodyMapState(hiddenZones = setOf(AlphaBodyZone.HEAD)),
                        previewDispatcher = Dispatchers.Unconfined,
                        onPushAlphaPreviewMasks = {},
                        onClearAlphaPreviewMasks = {},
                        requestUploadQuoteAction = { quoteDeferred.await() },
                        canOverwriteWornAlpha = { it == wornAlphaId },
                    )
                }
            }
            composeRule.waitForIdle()

            // Open the save confirmation dialog
            composeRule.onNodeWithTag("alpha_body_map_save_wear")
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()

            // Loading state: persistent fee container exposes LiveRegionMode.Polite
            composeRule.onNodeWithTag("alpha_body_map_confirm_cost_status")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            val loadingAnnouncement = composeRule.onNodeWithTag("alpha_body_map_confirm_cost_status")
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .joinToString(" ")
            assertTrue("Expected loading fee status, got: $loadingAnnouncement", loadingAnnouncement.contains("Checking upload fee"))

            // Resolve fee quote -> same persistent container remains LiveRegionMode.Polite with resolved fee
            val _ = quoteDeferred.complete(
                AssetUploadQuote(
                    assetType = "texture",
                    inventoryType = "texture",
                    assetTypeCode = 0,
                    invTypeCode = 0,
                    folderId = UUID(0L, 1L),
                    name = "alpha_mask_quote",
                    description = "",
                    nextOwnerMask = 0,
                    uploaderUrl = "https://example.invalid/upload",
                    uploadPrice = 10,
                ),
            )
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("alpha_body_map_confirm_cost_status")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            val resolvedAnnouncement = composeRule.onNodeWithTag("alpha_body_map_confirm_cost_status")
                .fetchSemanticsNode()
                .config[SemanticsProperties.ContentDescription]
                .joinToString(" ")
            assertTrue("Expected resolved fee L$10, got: $resolvedAnnouncement", resolvedAnnouncement.contains("L$10"))

            // Save-mode group exposes SelectableGroup and both chips expose Role.RadioButton
            composeRule.onNodeWithTag("alpha_body_map_save_mode_group")
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
            composeRule.onNodeWithTag("alpha_body_map_mode_new_copy")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsSelected()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("alpha_body_map_mode_overwrite")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assertIsNotSelected()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("alpha_body_map_mode_overwrite").assertIsSelected()
            composeRule.onNodeWithTag("alpha_body_map_mode_new_copy").assertIsNotSelected()
        } finally {
            setSessionState(session, ConnectionState.DISCONNECTED)
            setWornWearables(session, emptyMap())
        }
    }

    @Test
    fun overwriteModeDecodesExistingChannelTexturesAndEncodesCompositedJ2kWhilePreservingUntouchedChannels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa5556-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb5556-0000-4000-8000-000000000001")
        val existingUpperUuid = UUID.fromString("11111111-5556-4000-8000-000000000001")
        val existingLowerUuid = UUID.fromString("11111111-5556-4000-8000-000000000002")
        val uploadedLowerUuid = UUID.fromString("22222222-5556-4000-8000-000000000002")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        // Build an existing LOWER_ALPHA texture hiding FOOT_L + FOOT_R stored bottom-up at 64x64
        val existingDim = 64
        val existingFeetTopDown = AlphaMaskRasterizer.rasterizeChannelToRgbaTopDown(
            channel = AlphaMaskChannel.LOWER,
            hiddenZones = setOf(AlphaBodyZone.FOOT_L, AlphaBodyZone.FOOT_R),
            size = existingDim,
            featherPx = 0,
        )
        val existingFeetBottomUp = ByteArray(existingFeetTopDown.size)
        val rowBytes = existingDim * 4
        for (y in 0 until existingDim) {
            val _ = existingFeetTopDown.copyInto(
                destination = existingFeetBottomUp,
                destinationOffset = y * rowBytes,
                startIndex = (existingDim - 1 - y) * rowBytes,
                endIndex = (existingDim - y) * rowBytes,
            )
        }
        val existingLowerTexture = TextureData(
            width = existingDim,
            height = existingDim,
            hasAlpha = true,
            levels = listOf(existingFeetBottomUp),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = false,
        )

        val existingWearable = LLWearable(
            version = LLWearable.FORMAT_VERSION,
            name = "Body Alpha",
            description = "Original description",
            permissions = WearablePermissions.forNewOwnedCopy(WearablePermissions.NULL_UUID),
            saleInfo = WearableSaleInfo(),
            typeCode = WearableType.ALPHA.code,
            parameters = emptyMap(),
            textures = linkedMapOf(
                AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to existingLowerUuid,
            ),
        )

        val fetchedTextures = mutableListOf<Pair<UUID, Int>>()
        var uploadedBytes: ByteArray? = null
        var savedWearable: LLWearable? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    initialState = AlphaBodyMapState(
                        hiddenZones = setOf(AlphaBodyZone.CALF_L, AlphaBodyZone.CALF_R),
                        featherPx = 0,
                    ),
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    fetchWornWearableAction = { existingWearable },
                    fetchTextureAction = { textureId, targetMaxDim ->
                        fetchedTextures += textureId to targetMaxDim
                        if (textureId == existingLowerUuid) existingLowerTexture else null
                    },
                    uploadTextureAction = { _, bytes ->
                        uploadedBytes = bytes
                        UploadedAssetResult(assetId = uploadedLowerUuid, inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableInPlaceAction = { wearable, _ ->
                        savedWearable = wearable
                        UUID.randomUUID()
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_mode_overwrite").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals(
            listOf(existingLowerUuid to AlphaMaskRasterizer.DEFAULT_UPLOAD_SIZE),
            fetchedTextures,
        )
        assertNotNull("Expected composited J2K bytes to be uploaded", uploadedBytes)
        val decoded = J2kDecoder.decode(uploadedBytes!!)
        assertEquals(AlphaMaskRasterizer.DEFAULT_UPLOAD_SIZE, decoded.width)
        assertEquals(AlphaMaskRasterizer.DEFAULT_UPLOAD_SIZE, decoded.height)
        assertEquals(0, sampleAlpha(decoded.data, decoded.width, u = 0.26f, v = 0.88f)) // Existing hidden left foot
        assertEquals(0, sampleAlpha(decoded.data, decoded.width, u = 0.74f, v = 0.88f)) // Existing hidden right foot
        assertEquals(0, sampleAlpha(decoded.data, decoded.width, u = 0.36f, v = 0.66f)) // Newly hidden calf
        assertEquals(255, sampleAlpha(decoded.data, decoded.width, u = 0.26f, v = 0.16f)) // Unaffected pelvis

        assertEquals(
            mapOf(
                AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to uploadedLowerUuid,
            ),
            savedWearable?.textures,
        )
    }

    @Test
    fun overwriteModeFailsClosedWithoutUploadingWhenExistingTextureDecodeReturnsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa6667-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb6667-0000-4000-8000-000000000001")
        val existingLowerUuid = UUID.fromString("11111111-6667-4000-8000-000000000002")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val existingWearable = LLWearable(
            version = LLWearable.FORMAT_VERSION,
            name = "Body Alpha",
            description = "Original description",
            permissions = WearablePermissions.forNewOwnedCopy(WearablePermissions.NULL_UUID),
            saleInfo = WearableSaleInfo(),
            typeCode = WearableType.ALPHA.code,
            parameters = emptyMap(),
            textures = mapOf(AvatarTextureSlots.LOWER_ALPHA to existingLowerUuid),
        )

        val uploadCount = AtomicInteger(0)
        val saveInPlaceCount = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    fetchWornWearableAction = { existingWearable },
                    fetchTextureAction = { _, _ -> null },
                    uploadTextureAction = { _, _ ->
                        val _ = uploadCount.incrementAndGet()
                        UploadedAssetResult(assetId = UUID.randomUUID(), inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableInPlaceAction = { _, _ ->
                        val _ = saveInPlaceCount.incrementAndGet()
                        UUID.randomUUID()
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_mode_overwrite").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals("Must not upload textures when existing channel texture decode fails", 0, uploadCount.get())
        assertEquals("Must not save wearable when existing channel texture decode fails", 0, saveInPlaceCount.get())
        composeRule.onNodeWithTag("alpha_body_map_error").assertIsDisplayed()
    }

    @Test
    fun switchingFromNewCopyToOverwriteModeInvalidatesIncompatibleUploadCache() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa7778-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb7778-0000-4000-8000-000000000001")
        val existingUpperUuid = UUID.fromString("11111111-7778-4000-8000-000000000001")
        val existingLowerUuid = UUID.fromString("11111111-7778-4000-8000-000000000002")
        val newCopyUpperUuid = UUID.fromString("33333333-7778-4000-8000-000000000001")
        val overwriteUpperUuid = UUID.fromString("44444444-7778-4000-8000-000000000001")
        val overwriteLowerUuid = UUID.fromString("44444444-7778-4000-8000-000000000002")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val existingWearable = LLWearable(
            version = LLWearable.FORMAT_VERSION,
            name = "Body Alpha",
            description = "",
            permissions = WearablePermissions.forNewOwnedCopy(WearablePermissions.NULL_UUID),
            saleInfo = WearableSaleInfo(),
            typeCode = WearableType.ALPHA.code,
            parameters = emptyMap(),
            textures = linkedMapOf(
                AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to existingLowerUuid,
            ),
        )
        val opaqueExisting = TextureData(
            width = 64,
            height = 64,
            hasAlpha = true,
            levels = listOf(ByteArray(64 * 64 * 4) { 255.toByte() }),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = true,
        )

        val uploadedNames = mutableListOf<String>()
        var failLowerOnce = true
        var upperUploadIndex = 0
        var savedWearable: LLWearable? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    fetchWornWearableAction = { existingWearable },
                    fetchTextureAction = { _, _ -> opaqueExisting },
                    uploadTextureAction = { name, _ ->
                        uploadedNames += name
                        if (name.endsWith("_lower") && failLowerOnce) {
                            failLowerOnce = false
                            throw IOException("Simulated lower channel upload failure")
                        }
                        val assetId = if (name.endsWith("_upper")) {
                            upperUploadIndex++
                            if (upperUploadIndex == 1) newCopyUpperUuid else overwriteUpperUuid
                        } else {
                            overwriteLowerUuid
                        }
                        UploadedAssetResult(assetId = assetId, inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableInPlaceAction = { wearable, _ ->
                        savedWearable = wearable
                        UUID.randomUUID()
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Hide Torso modifies UPPER and LOWER
        composeRule.onNodeWithTag("alpha_body_map_preset_hide_torso").performClick()
        composeRule.waitForIdle()

        // Attempt 1 in new-copy mode: UPPER succeeds and is cached with baseTextureId = null; LOWER fails
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()
        assertEquals(2, uploadedNames.size)
        composeRule.onNodeWithTag("alpha_body_map_error").assertIsDisplayed()

        // Attempt 2: switch to overwrite mode -> incompatible new-copy cache entry is not reused
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_mode_overwrite").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_cached_channels").assertDoesNotExist()
        composeRule.onNodeWithTag("alpha_body_map_confirm_cost", useUnmergedTree = true)
            .assertTextContains("L$20", substring = true)

        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals(4, uploadedNames.size)
        assertEquals(
            mapOf(
                AvatarTextureSlots.UPPER_ALPHA to overwriteUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to overwriteLowerUuid,
            ),
            savedWearable?.textures,
        )
    }

    @Test
    fun overwriteModePreservesInvisibleSentinelChannelWithoutUploading() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa8889-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb8889-0000-4000-8000-000000000001")
        val existingUpperUuid = UUID.fromString("11111111-8889-4000-8000-000000000001")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val existingWearable = LLWearable(
            version = LLWearable.FORMAT_VERSION,
            name = "Body Alpha",
            description = "Invisible lower",
            permissions = WearablePermissions.forNewOwnedCopy(WearablePermissions.NULL_UUID),
            saleInfo = WearableSaleInfo(),
            typeCode = WearableType.ALPHA.code,
            parameters = emptyMap(),
            textures = linkedMapOf(
                AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to AvatarTextureSlots.IMG_INVISIBLE,
            ),
        )

        val fetchTextureCount = AtomicInteger(0)
        val uploadCount = AtomicInteger(0)
        var savedWearable: LLWearable? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    fetchWornWearableAction = { existingWearable },
                    fetchTextureAction = { _, _ ->
                        val _ = fetchTextureCount.incrementAndGet()
                        null
                    },
                    uploadTextureAction = { _, _ ->
                        val _ = uploadCount.incrementAndGet()
                        UploadedAssetResult(assetId = UUID.randomUUID(), inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableInPlaceAction = { wearable, _ ->
                        savedWearable = wearable
                        UUID.randomUUID()
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_mode_overwrite").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals("Must not fetch invisible sentinel texture", 0, fetchTextureCount.get())
        assertEquals("Must not charge extra upload for invisible sentinel channel", 0, uploadCount.get())
        assertEquals(
            mapOf(
                AvatarTextureSlots.UPPER_ALPHA to existingUpperUuid,
                AvatarTextureSlots.LOWER_ALPHA to AvatarTextureSlots.IMG_INVISIBLE,
            ),
            savedWearable?.textures,
        )
    }

    private fun sampleAlpha(rgba: ByteArray, size: Int, u: Float, v: Float): Int {
        val x = (u * size).toInt().coerceIn(0, size - 1)
        val y = (v * size).toInt().coerceIn(0, size - 1)
        return rgba[(y * size + x) * 4 + 3].toInt() and 0xFF
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornWearables(session: ViewerSession, value: Map<WearableType, List<WornWearable>>) {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
        storeField.isAccessible = true
        val store = storeField.get(session)
        val flowField = store.javaClass.getDeclaredField("_wornWearables")
        flowField.isAccessible = true
        val flow = flowField.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>
        flow.value = value
    }

    @Test
    fun viewToggleAndMirrorRowEmitAudioAndDisableWhileSaving() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionState(app.host.session, ConnectionState.CONNECTED)
        setWornWearables(app.host.session, emptyMap())

        val capturedSounds = mutableListOf<UiInteractionSound>()
        val uploadGate = CompletableDeferred<UploadedAssetResult>()

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalUiAudioFeedback provides { sound -> capturedSounds += sound }) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        AlphaBodyMapSheet(
                            host = app.host,
                            onDismiss = {},
                            previewDispatcher = Dispatchers.Unconfined,
                            onPushAlphaPreviewMasks = {},
                            onClearAlphaPreviewMasks = {},
                            requestUploadQuoteAction = { testUploadQuote(10) },
                            uploadTextureAction = { _, _ -> uploadGate.await() },
                            saveWearableInPlaceAction = { _, _ -> UUID.randomUUID() },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // View toggle emits SELECTION_TICK via themedAudioSelectable.
            capturedSounds.clear()
            composeRule.onNodeWithTag("alpha_body_map_view_back").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

            // Mirror L/R row emits TOGGLE_OFF then TOGGLE_ON via themedAudioToggleable.
            capturedSounds.clear()
            composeRule.onNodeWithTag("alpha_body_map_mirror_toggle").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), capturedSounds)

            capturedSounds.clear()
            composeRule.onNodeWithTag("alpha_body_map_mirror_toggle").assertIsEnabled().performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.TOGGLE_ON), capturedSounds)

            // Start a save so `saving = true` while uploadGate is suspended -> tabs and mirror toggle disable.
            composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("alpha_body_map_view_front").assertIsNotEnabled()
            composeRule.onNodeWithTag("alpha_body_map_view_back").assertIsNotEnabled()
            composeRule.onNodeWithTag("alpha_body_map_mirror_toggle").assertIsNotEnabled()
        } finally {
            val _ = uploadGate.complete(
                UploadedAssetResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = UUID(0L, 0L),
                ),
            )
            setSessionState(app.host.session, ConnectionState.DISCONNECTED)
            setWornWearables(app.host.session, emptyMap())
        }
    }

    @Test
    fun skeuomorphViewToggleRendersTouchTargetsSwitchesSelectionEmitsAudioAndDisablesWhileSaving() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionState(app.host.session, ConnectionState.CONNECTED)
        setWornWearables(app.host.session, emptyMap())

        val capturedSounds = mutableListOf<UiInteractionSound>()
        val uploadGate = CompletableDeferred<UploadedAssetResult>()

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalUiAudioFeedback provides { sound -> capturedSounds += sound }) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.SKEUOMORPH,
                    ) {
                        AlphaBodyMapSheet(
                            host = app.host,
                            onDismiss = {},
                            previewDispatcher = Dispatchers.Unconfined,
                            onPushAlphaPreviewMasks = {},
                            onClearAlphaPreviewMasks = {},
                            requestUploadQuoteAction = { testUploadQuote(10) },
                            uploadTextureAction = { _, _ -> uploadGate.await() },
                            saveWearableInPlaceAction = { _, _ -> UUID.randomUUID() },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("alpha_body_map_view_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("alpha_body_map_view_front")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertIsSelected()
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithTag("alpha_body_map_view_back")
                .assertIsDisplayed()
                .assertIsEnabled()
                .assertIsNotSelected()
                .assertHeightIsAtLeast(48.dp)

            capturedSounds.clear()
            composeRule.onNodeWithTag("alpha_body_map_view_back").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("alpha_body_map_view_back").assertIsSelected()
            composeRule.onNodeWithTag("alpha_body_map_view_front").assertIsNotSelected()
            assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

            capturedSounds.clear()
            composeRule.onNodeWithTag("alpha_body_map_view_front").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("alpha_body_map_view_front").assertIsSelected()
            composeRule.onNodeWithTag("alpha_body_map_view_back").assertIsNotSelected()
            assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

            composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("alpha_body_map_view_front").assertIsNotEnabled()
            composeRule.onNodeWithTag("alpha_body_map_view_back").assertIsNotEnabled()
        } finally {
            val _ = uploadGate.complete(
                UploadedAssetResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = UUID(0L, 0L),
                ),
            )
            setSessionState(app.host.session, ConnectionState.DISCONNECTED)
            setWornWearables(app.host.session, emptyMap())
        }
    }

    @Test
    fun swipeDownWhileSavingKeepsAlphaBodyMapSheetVisibleAndDoesNotDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionState(app.host.session, ConnectionState.CONNECTED)
        setWornWearables(app.host.session, emptyMap())

        val dismissCount = AtomicInteger(0)
        val uploadGate = CompletableDeferred<UploadedAssetResult>()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AlphaBodyMapSheet(
                        host = app.host,
                        onDismiss = { val _ = dismissCount.incrementAndGet() },
                        previewDispatcher = Dispatchers.Unconfined,
                        onPushAlphaPreviewMasks = {},
                        onClearAlphaPreviewMasks = {},
                        requestUploadQuoteAction = { testUploadQuote(10) },
                        uploadTextureAction = { _, _ -> uploadGate.await() },
                        saveWearableInPlaceAction = { _, _ -> UUID.randomUUID() },
                    )
                }
            }
            composeRule.waitForIdle()

            // Trigger an in-flight save (`saving = true` while uploadGate is suspended).
            composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
            composeRule.waitForIdle()

            // Attempt to swipe the sheet down while saving is active.
            composeRule.onNodeWithTag("alpha_body_map_sheet").performTouchInput {
                swipeDown(startY = top + 24f, endY = bottom + 400f)
            }
            composeRule.waitForIdle()

            assertEquals(0, dismissCount.get())
            composeRule.onNodeWithTag("alpha_body_map_sheet").assertIsDisplayed()
            composeRule.onNodeWithTag("alpha_body_map_save_wear").assertIsDisplayed()
        } finally {
            val _ = uploadGate.complete(
                UploadedAssetResult(
                    assetId = UUID.randomUUID(),
                    inventoryItemId = UUID.randomUUID(),
                    folderId = UUID(0L, 0L),
                ),
            )
            setSessionState(app.host.session, ConnectionState.DISCONNECTED)
            setWornWearables(app.host.session, emptyMap())
        }
    }

    private fun assertSideBySidePanes(leading: DpRect, trailing: DpRect, label: String) {
        assertTrue(
            "Expected $label panes side-by-side (leading=$leading, trailing=$trailing)",
            leading.right <= trailing.left + 1.dp &&
                leading.top < trailing.bottom &&
                trailing.top < leading.bottom,
        )
    }

    private fun assertStackedPanes(leading: DpRect, trailing: DpRect, label: String) {
        assertTrue(
            "Expected $label panes stacked vertically (leading=$leading, trailing=$trailing)",
            leading.bottom <= trailing.top + 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun alphaBodyMapSheetUsesWideTwoPaneLayoutOn840dpTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule
            .onNodeWithTag("adaptive_trailing_side_sheet", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected AlphaBodyMapSheet CREATIVE_STUDIO width (${sheetBounds.width}) to exceed 560.dp and stay <= 808.dp on 840x1200",
            sheetBounds.width > 560.dp && sheetBounds.width <= 808.dp + 1.dp,
        )
        val canvasPane = composeRule.onNodeWithTag("alpha_body_map_canvas_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controlsPane = composeRule.onNodeWithTag("alpha_body_map_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(canvasPane, controlsPane, "AlphaBodyMapSheet (840x1200)")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun alphaBodyMapSheetUsesWideTwoPaneLayoutOn1280dpTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val modalBounds = composeRule
            .onNodeWithTag("adaptive_centered_modal", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected AlphaBodyMapSheet CREATIVE_STUDIO modal width (${modalBounds.width}) to exceed 560.dp and stay <= 1040.dp on 1280x800",
            modalBounds.width > 560.dp && modalBounds.width <= 1040.dp + 1.dp,
        )
        val canvasPane = composeRule.onNodeWithTag("alpha_body_map_canvas_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controlsPane = composeRule.onNodeWithTag("alpha_body_map_controls_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertSideBySidePanes(canvasPane, controlsPane, "AlphaBodyMapSheet (1280x800)")
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun alphaBodyMapSheetStacksSingleColumnOnPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val canvasPane = composeRule.onNodeWithTag("alpha_body_map_canvas_pane", useUnmergedTree = true)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val controlsPane = composeRule.onNodeWithTag("alpha_body_map_controls_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(canvasPane, controlsPane, "AlphaBodyMapSheet (412x915)")
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun alphaBodyMapSheetFallsBackToSingleColumnOnCompactHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = {},
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                )
            }
        }
        composeRule.waitForIdle()

        val canvasPane = composeRule.onNodeWithTag("alpha_body_map_canvas_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val controlsPane = composeRule.onNodeWithTag("alpha_body_map_controls_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertStackedPanes(canvasPane, controlsPane, "AlphaBodyMapSheet (640x360 compact height)")
    }

    @Suppress("UNCHECKED_CAST")
    private fun setAppearanceSyncState(session: ViewerSession, state: AppearanceSyncState) {
        val syncField = ViewerSession::class.java.getDeclaredField("_appearanceSyncState")
        syncField.isAccessible = true
        (syncField.get(session) as MutableStateFlow<AppearanceSyncState>).value = state
    }

    @Test
    fun thrownCapOverflowBlocksOnSavedDismissalAndRetainsCachedChannelsForZeroFeeRetry() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa9001-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb9001-0000-4000-8000-000000000001")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        val lowerAssetId = UUID.fromString("22222222-9001-4000-8000-000000000002")
        val uploadCount = AtomicInteger(0)
        val savedCount = AtomicInteger(0)
        val dismissCount = AtomicInteger(0)
        var failCapOnce = true

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = { val _ = dismissCount.incrementAndGet() },
                    onSaved = { val _ = savedCount.incrementAndGet() },
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = {},
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    uploadTextureAction = { _, _ ->
                        val _ = uploadCount.incrementAndGet()
                        UploadedAssetResult(assetId = lowerAssetId, inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableAsCopyAction = { _, newName, _ ->
                        if (failCapOnce) {
                            failCapOnce = false
                            setAppearanceSyncState(
                                app.host.session,
                                AppearanceSyncState.Failed(
                                    failureReason = AppearanceSyncFailureReason.SaveWearableFailed(
                                        isCopy = true,
                                        detail = "Maximum 60 worn wearables reached",
                                    ),
                                    retryable = false,
                                    persisted = true,
                                ),
                            )
                            throw IllegalStateException("Maximum 60 worn wearables reached")
                        }
                        WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), newName)
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals(1, uploadCount.get())
        assertEquals("Cap overflow must not invoke onSaved", 0, savedCount.get())
        assertEquals("Cap overflow must not dismiss sheet", 0, dismissCount.get())
        composeRule.onNodeWithTag("alpha_body_map_error")
            .assertIsDisplayed()
            .assertTextContains("60", substring = true)

        // Retry after freeing a slot: cached channel is reused with L$0 fee and 0 extra uploads.
        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_cost", useUnmergedTree = true)
            .assertTextContains("L$0", substring = true)
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals("Retry after cap overflow must not re-upload textures", 1, uploadCount.get())
        assertEquals(1, savedCount.get())
        assertEquals(1, dismissCount.get())
    }

    @Test
    fun nonThrowingAppearanceSyncFailureBlocksOnSavedDismissalAndClearsPreviewWhenPersisted() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val wornAlphaItemId = UUID.fromString("aaaa9002-0000-4000-8000-000000000001")
        val wornAlphaAssetId = UUID.fromString("bbbb9002-0000-4000-8000-000000000001")
        configureConnectedSessionWithModifiableAlpha(app.host.session, wornAlphaItemId, wornAlphaAssetId, "Body Alpha")

        // Seed stale sync failure beforehand to verify clearAppearanceSyncStatus runs before save.
        setAppearanceSyncState(
            app.host.session,
            AppearanceSyncState.Failed(AppearanceSyncFailureReason.ShapeSyncFailed("Stale sync error")),
        )

        val savedCount = AtomicInteger(0)
        val dismissCount = AtomicInteger(0)
        val clearPreviewCount = AtomicInteger(0)
        var syncStateBeforeSave: AppearanceSyncState? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AlphaBodyMapSheet(
                    host = app.host,
                    onDismiss = { val _ = dismissCount.incrementAndGet() },
                    onSaved = { val _ = savedCount.incrementAndGet() },
                    previewDispatcher = Dispatchers.Unconfined,
                    onPushAlphaPreviewMasks = {},
                    onClearAlphaPreviewMasks = { val _ = clearPreviewCount.incrementAndGet() },
                    requestUploadQuoteAction = { testUploadQuote(10) },
                    uploadTextureAction = { _, _ ->
                        UploadedAssetResult(assetId = UUID.randomUUID(), inventoryItemId = UUID.randomUUID(), folderId = UUID(0L, 0L))
                    },
                    saveWearableAsCopyAction = { _, newName, _ ->
                        syncStateBeforeSave = app.host.session.appearanceSyncState.value
                        setAppearanceSyncState(
                            app.host.session,
                            AppearanceSyncState.Failed(
                                failureReason = AppearanceSyncFailureReason.GridBakeRequestFailed("Bake timed out"),
                                retryable = true,
                                persisted = true,
                            ),
                        )
                        WornWearable(WearableType.ALPHA, UUID.randomUUID(), UUID.randomUUID(), newName)
                    },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("alpha_body_map_preset_hide_feet").performClick()
        composeRule.waitForIdle()
        val clearsBeforeSave = clearPreviewCount.get()

        composeRule.onNodeWithTag("alpha_body_map_save_wear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("alpha_body_map_confirm_upload").performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Stale sync status must be cleared before saveWearableAsCopyAction runs",
            AppearanceSyncState.Idle,
            syncStateBeforeSave,
        )
        assertEquals("Non-throwing sync failure must not invoke onSaved", 0, savedCount.get())
        assertEquals("Non-throwing sync failure must not dismiss sheet", 0, dismissCount.get())
        assertTrue(
            "Post-equip persisted bake failure must clear ephemeral alpha preview masks",
            clearPreviewCount.get() > clearsBeforeSave,
        )
        composeRule.onNodeWithTag("alpha_body_map_error")
            .assertIsDisplayed()
            .assertTextContains("Bake timed out", substring = true)
    }
}
