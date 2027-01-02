package app.linkpoint.viewer.ui

import android.app.Application
import android.content.ClipboardManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryItemPropertiesUpdate
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.feature.inventory.TestFeatureInventoryApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class InventoryLandmarkInspectorRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fallbackStringId = FeatureInventoryR.string.world_places_slurl_copied
        ViewerResourceBridge.install(
            stringProvider = { key ->
                val id = app.resources.getIdentifier(key.name.lowercase(), "string", app.packageName)
                if (id != 0) id else fallbackStringId
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else fallbackStringId
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
    private val landmarksFolderId = UUID.fromString("00000000-0000-4000-8000-000000000902")
    private val favoritesFolderId = UUID.fromString("00000000-0000-4000-8000-000000000903")
    private val landmarkItemId = UUID.fromString("10000000-0000-4000-8000-000000000911")
    private val landmarkAssetId = UUID.fromString("20000000-0000-4000-8000-000000000911")

    private val landmarkItem = InventoryItem(
        id = landmarkItemId,
        parentId = landmarksFolderId,
        name = "Caledon Oxbridge University",
        assetType = InventoryActionLogic.ASSET_LANDMARK,
        invType = 3,
        description = "Main courtyard landing point and orientation plaza",
        assetId = landmarkAssetId,
    )

    private val resolvedEntry = ResolvedLandmark(
        itemId = landmarkItemId,
        assetId = landmarkAssetId,
        name = landmarkItem.name,
        description = landmarkItem.description,
        isFavorite = false,
        regionHandle = MapTiles.regionHandle(1000, 1001),
        regionName = "Caledon Oxbridge",
        gridX = 1000,
        gridY = 1001,
        localX = 128f,
        localY = 128f,
        localZ = 26f,
        status = ResolvedLandmark.Status.RESOLVED,
    )

    private fun buildInventory(items: List<InventoryItem> = listOf(landmarkItem)): InventoryState {
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val landmarks = InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1)
        val favorites = InventoryFolder(favoritesFolderId, rootId, "Favorites", 23, 1)
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                landmarksFolderId to landmarks,
                favoritesFolderId to favorites,
            ),
            items = mapOf(
                landmarksFolderId to items,
            ),
            loaded = setOf(rootId, landmarksFolderId, favoritesFolderId),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setStateFlow(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Any?>).value = value
    }

    @Test
    fun inspectorRendersResolvedDestinationAndHandlesShowOnMapAndCopySlurl() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        host.pendingMapDestination.value = null
        host.pendingTabNavigation.value = null
        val inv = buildInventory()
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))

        var dismissed = false
        var lastNotice: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = landmarkItem,
                    inv = inv,
                    host = host,
                    onDismiss = { dismissed = true },
                    onNotice = { lastNotice = it },
                    fetchLandmarkAssetOverride = { null },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("About Landmark").assertIsDisplayed()
        composeRule.onNodeWithText("Caledon Oxbridge University").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_landmark_inspector_region").assertTextContains("Caledon Oxbridge")
        composeRule.onNodeWithTag("inventory_landmark_inspector_coordinates").assertTextContains("128, 128, 26")
        composeRule.onNodeWithTag("inventory_landmark_inspector_slurl")
            .assertTextContains("secondlife://Caledon%20Oxbridge/128/128/26")

        composeRule.onNodeWithTag("inventory_landmark_inspector_teleport")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_landmark_inspector_show_on_map")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_landmark_inspector_copy_slurl")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_landmark_inspector_favorite")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)

        // Copy SLurl updates clipboard, label, and notice.
        composeRule.onNodeWithTag("inventory_landmark_inspector_copy_slurl")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        assertEquals(
            "secondlife://Caledon%20Oxbridge/128/128/26",
            clipboard.primaryClip?.getItemAt(0)?.text?.toString(),
        )
        assertEquals("SLurl copied to clipboard", lastNotice)
        composeRule.onNodeWithText("SLurl Copied").assertIsDisplayed()

        // Show on Map sets pendingMapDestination, switches to MAP tab, and dismisses.
        composeRule.onNodeWithTag("inventory_landmark_inspector_show_on_map")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertEquals(
            SlurlDestination(region = "Caledon Oxbridge", x = 128, y = 128, z = 26),
            host.pendingMapDestination.value,
        )
        assertEquals("MAP", host.pendingTabNavigation.value?.second)
    }

    @Test
    fun inspectorHidesFavoritesForEmbeddedNotecardLandmarkAndGuardsUnresolvedOrMissingAsset() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        val inv = buildInventory()
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", emptyMap<UUID, ResolvedLandmark>())

        val embeddedUnresolved = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000922"),
            parentId = Messages.NULL_UUID,
            name = "Mystery Embedded Spot",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = 3,
            description = "No coordinate hint",
            assetId = landmarkAssetId,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = embeddedUnresolved,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                )
            }
        }
        composeRule.waitForIdle()

        // Embedded notecard landmark hides Pin to Favorites.
        composeRule.onNodeWithTag("inventory_landmark_inspector_favorite").assertDoesNotExist()
        // Unresolved landmark keeps Teleport enabled (assetId != null) but disables map & SLurl copy.
        composeRule.onNodeWithTag("inventory_landmark_inspector_teleport").assertIsEnabled()
        composeRule.onNodeWithTag("inventory_landmark_inspector_show_on_map").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_landmark_inspector_copy_slurl").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_landmark_inspector_region").assertTextContains("—")
        composeRule.onNodeWithTag("inventory_landmark_inspector_unresolved").assertIsDisplayed()
    }

    @Test
    fun inspectorDisablesTeleportWhenAssetIdIsMissing() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        val missingAssetLandmark = landmarkItem.copy(assetId = null, description = "")
        val inv = buildInventory(listOf(missingAssetLandmark))
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", emptyMap<UUID, ResolvedLandmark>())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = missingAssetLandmark,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_teleport").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_landmark_inspector_no_asset").assertIsDisplayed()
    }

    @Test
    fun actionBottomSheetExposesSecondaryLandmarkActionsAndFavoritesToggle() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        val inv = buildInventory()
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", listOf(landmarkItem))

        var aboutClicked: InventoryItem? = null
        var mapClicked: InventoryItem? = null
        var copyClicked: InventoryItem? = null
        var favoriteClicked: Pair<InventoryItem, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Item(landmarkItem),
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onAboutLandmark = { aboutClicked = it },
                    onShowLandmarkOnMap = { mapClicked = it },
                    onCopyLandmarkSlurl = { copyClicked = it },
                    onToggleLandmarkFavorite = { item, pinned -> favoriteClicked = item to pinned },
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_sheet_landmark_teleport").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_sheet_landmark_about")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_sheet_landmark_show_on_map")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("inventory_sheet_landmark_copy_slurl")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Unpin from Favorites").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_sheet_landmark_favorite")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(landmarkItem, aboutClicked)
        assertEquals(landmarkItem, mapClicked)
        assertEquals(landmarkItem, copyClicked)
        assertEquals(landmarkItem to true, favoriteClicked)
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("dddd0000-0000-4000-8000-000000000099")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedTextureInRamCache(host: ViewerHost, textureId: UUID) {
        val rgba = ByteArray(16 * 16 * 4) { idx -> if (idx % 4 == 3) 255.toByte() else 140.toByte() }
        val data = TextureData(width = 16, height = 16, hasAlpha = false, levels = listOf(rgba))
        val fullCacheField = TextureFetcher::class.java.getDeclaredField("fullCache").apply {
            isAccessible = true
        }
        val fullCache = fullCacheField.get(host.textures) as ConcurrentHashMap<Any, Any>
        val usageCacheKeyClass = Class.forName("app.linkpoint.core.image.TextureFetcher\$UsageCacheKey")
        val ctor = usageCacheKeyClass.getDeclaredConstructor(UUID::class.java, TextureUsage::class.java).apply {
            isAccessible = true
        }
        val key = ctor.newInstance(textureId, TextureUsage.LINEAR_DATA)
        val _ = fullCache.put(key, CompletableDeferred(Result.success(data)))
    }

    @Test
    fun inspectorLoadsRemoteParcelMetadataAndOpensOwnerProfile() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        host.rlvaEnabled.value = false
        host.profileTarget.value = null

        val ownerId = UUID.fromString("40000000-0000-4000-8000-000000000944")
        val parcelId = UUID.fromString("50000000-0000-4000-8000-000000000955")
        val snapshotId = UUID.fromString("60000000-0000-4000-8000-000000000966")
        val regionId = UUID.fromString("70000000-0000-4000-8000-000000000977")
        val inv = buildInventory()

        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(
            host.session,
            "_resolvedLandmarks",
            mapOf(landmarkItemId to resolvedEntry.copy(regionId = regionId)),
        )
        setStateFlow(host.session, "_knownNames", mapOf(ownerId to "Guinevere Oxbridge"))
        seedTextureInRamCache(host, snapshotId)

        var capturedRegionId: UUID? = null
        var capturedRegionHandle: Long? = null
        var dismissed = false

        val parcelInfo = ParcelDirectoryInfo(
            parcelId = parcelId,
            ownerId = ownerId,
            name = "Caledon Oxbridge Courtyard",
            description = "Welcome to Caledon Oxbridge University orientation campus.",
            actualArea = 16_384,
            billableArea = 16_384,
            flags = 0, // General
            globalX = 1000f * 256f + 128f,
            globalY = 1001f * 256f + 128f,
            globalZ = 26f,
            simName = "Caledon Oxbridge",
            snapshotId = snapshotId,
            dwell = 4_820f,
            salePrice = 0,
            auctionId = 0,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = landmarkItem,
                    inv = inv,
                    host = host,
                    onDismiss = { dismissed = true },
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, regId, regHandle ->
                        capturedRegionId = regId
                        capturedRegionHandle = regHandle
                        parcelId
                    },
                    requestParcelInfoOverride = { requestedId ->
                        assertEquals(parcelId, requestedId)
                        parcelInfo
                    },
                )
            }
        }
        composeRule.waitForIdle()

        assertEquals(regionId, capturedRegionId)
        assertEquals(resolvedEntry.regionHandle, capturedRegionHandle)
        composeRule.onNodeWithTag("inventory_landmark_inspector_parcel_snapshot_card").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_landmark_inspector_maturity_badge").assertTextContains("General")
        composeRule.onNodeWithTag("inventory_landmark_inspector_parcel_description")
            .assertTextContains("Welcome to Caledon Oxbridge University orientation campus.")
        composeRule.onNodeWithTag("inventory_landmark_inspector_owner_value", useUnmergedTree = true)
            .assertTextContains("Guinevere Oxbridge")
        composeRule.onNodeWithTag("inventory_landmark_inspector_area")
            .assertTextContains("16,384 m²")
        composeRule.onNodeWithTag("inventory_landmark_inspector_traffic")
            .assertTextContains("4,820")
        composeRule.onNodeWithTag("inventory_landmark_inspector_owner_row")
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertEquals(ownerId to "Guinevere Oxbridge", host.profileTarget.value)
    }

    @Test
    fun inspectorShowsUnavailableParcelFallbackWithoutBlockingTeleportOrLocalDetails() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        val inv = buildInventory()
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = landmarkItem,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                    requestParcelInfoOverride = { null },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_parcel_unavailable").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_landmark_inspector_region").assertTextContains("Caledon Oxbridge")
        composeRule.onNodeWithTag("inventory_landmark_inspector_coordinates").assertTextContains("128, 128, 26")
        composeRule.onNodeWithTag("inventory_landmark_inspector_teleport").assertIsEnabled()
        composeRule.onNodeWithTag("inventory_landmark_inspector_show_on_map").assertIsEnabled()
        composeRule.onNodeWithTag("inventory_landmark_inspector_copy_slurl").assertIsEnabled()
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle").assertIsDisplayed()
    }

    @Test
    fun inspectorLocksParcelSnapshotUnderRlvaViewTextureRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@viewtexture=n")

        val parcelId = UUID.fromString("51000000-0000-4000-8000-000000000951")
        val snapshotId = UUID.fromString("61000000-0000-4000-8000-000000000961")
        val inv = buildInventory()
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))
        seedTextureInRamCache(host, snapshotId)

        val parcelInfo = ParcelDirectoryInfo(
            parcelId = parcelId,
            ownerId = Messages.NULL_UUID,
            name = "Restricted Parcel",
            description = "",
            actualArea = 4096,
            billableArea = 4096,
            flags = 0x02, // Adult
            globalX = 1000f * 256f + 128f,
            globalY = 1001f * 256f + 128f,
            globalZ = 26f,
            simName = "Caledon Oxbridge",
            snapshotId = snapshotId,
            dwell = 100f,
            salePrice = 0,
            auctionId = 0,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryLandmarkInspectorSheet(
                        landmark = landmarkItem,
                        inv = inv,
                        host = host,
                        onDismiss = {},
                        fetchLandmarkAssetOverride = { null },
                        resolveRemoteParcelIdOverride = { _, _, _, _, _ -> parcelId },
                        requestParcelInfoOverride = { parcelInfo },
                    )
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_landmark_inspector_parcel_snapshot_card").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_landmark_inspector_maturity_badge").assertTextContains("Adult")
            composeRule.onNodeWithTag("inventory_landmark_inspector_parcel_snapshot_placeholder", useUnmergedTree = true)
                .assertIsDisplayed()
            assertTrue(
                "Decoded snapshot image must not render when RLVa @viewtexture=n is active",
                composeRule.onAllNodesWithTag("inventory_landmark_inspector_parcel_snapshot_image", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isEmpty(),
            )
        } finally {
            host.session.clearRlvaRestrictions()
            host.setRlvaEnabled(false)
        }
    }

    @Test
    fun inspectorSupportsInlineEditingValidatesTitleSavesAndSyncsFavoriteLink() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true

        val favoriteLinkId = UUID.fromString("80000000-0000-4000-8000-000000000988")
        val favoriteLink = InventoryItem(
            id = favoriteLinkId,
            parentId = favoritesFolderId,
            name = landmarkItem.name,
            assetType = 24, // AT_LINK
            invType = 3,
            description = landmarkItem.description,
            assetId = landmarkItemId,
        )
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val landmarks = InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1)
        val favorites = InventoryFolder(favoritesFolderId, rootId, "Favorites", 23, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                landmarksFolderId to landmarks,
                favoritesFolderId to favorites,
            ),
            items = mapOf(
                landmarksFolderId to listOf(landmarkItem),
                favoritesFolderId to listOf(favoriteLink),
            ),
            loaded = setOf(rootId, landmarksFolderId, favoritesFolderId),
        )
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", listOf(favoriteLink))
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))

        var updatedItemId: UUID? = null
        var updatedProps: InventoryItemPropertiesUpdate? = null
        val renamedLinks = mutableListOf<Pair<UUID, String>>()
        var lastNotice: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = landmarkItem,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onNotice = { lastNotice = it },
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                    renameInventoryItemOverride = { id, newName -> renamedLinks += id to newName },
                    updateInventoryItemPropertiesOverride = { id, update ->
                        updatedItemId = id
                        updatedProps = update
                    },
                )
            }
        }
        composeRule.waitForIdle()

        // Tap Edit toggle in header.
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_form").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_cancel").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_save").assertHeightIsAtLeast(48.dp)

        // Clearing title disables Save and shows validation error.
        composeRule.onNodeWithTag("inventory_landmark_inspector_name_input").performTextClearance()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("inventory_landmark_inspector_name_error").assertIsDisplayed()

        // Enter updated title and notes, then save.
        composeRule.onNodeWithTag("inventory_landmark_inspector_name_input").performTextInput("  Oxbridge Hall  ")
        composeRule.onNodeWithTag("inventory_landmark_inspector_notes_input").performTextClearance()
        composeRule.onNodeWithTag("inventory_landmark_inspector_notes_input").performTextInput("Updated campus notes")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_save")
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(landmarkItemId, updatedItemId)
        val props = requireNotNull(updatedProps)
        assertEquals("Oxbridge Hall", props.name)
        assertEquals("Updated campus notes", props.description)
        assertEquals(listOf(favoriteLinkId to "Oxbridge Hall"), renamedLinks)
        assertEquals("Updated landmark.", lastNotice)
        // Returns to read view with updated title and notes.
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_form").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_landmark_inspector_title").assertTextContains("Oxbridge Hall")
        composeRule.onNodeWithTag("inventory_landmark_inspector_notes").assertTextContains("Updated campus notes")
    }

    @Test
    fun inspectorHidesEditToggleForReadOnlyLibraryLandmarkAndWhenDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true

        val libraryRootId = UUID.fromString("90000000-0000-4000-8000-000000000990")
        val libraryItemId = UUID.fromString("91000000-0000-4000-8000-000000000991")
        val libraryItem = landmarkItem.copy(id = libraryItemId, parentId = libraryRootId, name = "Library Welcome")
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val libraryRoot = InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1)
        val inv = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to root,
                libraryRootId to libraryRoot,
            ),
            items = mapOf(
                libraryRootId to listOf(libraryItem),
            ),
            loaded = setOf(rootId, libraryRootId),
        )
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", emptyMap<UUID, ResolvedLandmark>())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = libraryItem,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                )
            }
        }
        composeRule.waitForIdle()

        // Read-only Library landmark must omit the Edit button.
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle").assertDoesNotExist()
    }

    @Test
    fun inspectorHidesEditToggleWhenSessionIsDisconnected() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        val inv = buildInventory()
        setStateFlow(host.session, "_state", ConnectionState.DISCONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = landmarkItem,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle").assertDoesNotExist()
    }

    @Test
    fun inspectorExitsEditModeAndHidesEditToggleUnderRlvaShowInvRestriction() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true
        host.setRlvaEnabled(true)
        host.session.clearRlvaRestrictions()

        val inv = buildInventory()
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryLandmarkInspectorSheet(
                        landmark = landmarkItem,
                        inv = inv,
                        host = host,
                        onDismiss = {},
                        fetchLandmarkAssetOverride = { null },
                        resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                    )
                }
            }
            composeRule.waitForIdle()

            // Enter inline edit mode while inventory is unlocked.
            composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle")
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_landmark_inspector_edit_form").assertIsDisplayed()

            // Activating RLVa @showinv=n exits edit mode and hides the edit toggle.
            applyRlvaCommand(host, "@showinv=n")
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_landmark_inspector_edit_form").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle").assertDoesNotExist()
        } finally {
            host.session.clearRlvaRestrictions()
            host.setRlvaEnabled(false)
        }
    }

    @Test
    fun inspectorHidesEditToggleForProtectedFolderLandmark() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true

        val protectedFolderId = UUID.fromString("92000000-0000-4000-8000-000000000992")
        val protectedItem = landmarkItem.copy(
            id = UUID.fromString("93000000-0000-4000-8000-000000000993"),
            parentId = protectedFolderId,
        )
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val protectedFolder = InventoryFolder(protectedFolderId, rootId, "Protected Spots", -1, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                protectedFolderId to protectedFolder,
            ),
            items = mapOf(protectedFolderId to listOf(protectedItem)),
            loaded = setOf(rootId, protectedFolderId),
            userProtectedFolderIds = setOf(protectedFolderId),
        )
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", emptyMap<UUID, ResolvedLandmark>())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = protectedItem,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle").assertDoesNotExist()
    }

    @Test
    fun inspectorHidesEditToggleForCurrentOutfitFolderLandmark() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true

        val cofFolderId = UUID.fromString("94000000-0000-4000-8000-000000000994")
        val cofItem = landmarkItem.copy(
            id = UUID.fromString("95000000-0000-4000-8000-000000000995"),
            parentId = cofFolderId,
        )
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cofFolder = InventoryFolder(cofFolderId, rootId, "Current Outfit", 46, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                cofFolderId to cofFolder,
            ),
            items = mapOf(cofFolderId to listOf(cofItem)),
            loaded = setOf(rootId, cofFolderId),
        )
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", emptyMap<UUID, ResolvedLandmark>())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = cofItem,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle").assertDoesNotExist()
    }

    @Test
    fun inspectorHidesEditToggleForNoModifyLandmark() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true

        val noModifyLandmark = landmarkItem.copy(
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val inv = buildInventory(listOf(noModifyLandmark))
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", emptyList<InventoryItem>())
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = noModifyLandmark,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun inspectorBlocksSheetDismissalWhileInlineSaveIsInFlight() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureInventoryApp>()
        val host = app.host
        host.reduceMotionEnabled.value = true

        val favoriteLinkId = UUID.fromString("96000000-0000-4000-8000-000000000996")
        val favoriteLink = InventoryItem(
            id = favoriteLinkId,
            parentId = favoritesFolderId,
            name = landmarkItem.name,
            assetType = 24, // AT_LINK
            invType = 3,
            description = landmarkItem.description,
            assetId = landmarkItemId,
        )
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val landmarks = InventoryFolder(landmarksFolderId, rootId, "Landmarks", 3, 1)
        val favorites = InventoryFolder(favoritesFolderId, rootId, "Favorites", 23, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                landmarksFolderId to landmarks,
                favoritesFolderId to favorites,
            ),
            items = mapOf(
                landmarksFolderId to listOf(landmarkItem),
                favoritesFolderId to listOf(favoriteLink),
            ),
            loaded = setOf(rootId, landmarksFolderId, favoritesFolderId),
        )
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.session, "_inventory", inv)
        setStateFlow(host.session, "_favoriteLandmarks", listOf(favoriteLink))
        setStateFlow(host.session, "_resolvedLandmarks", mapOf(landmarkItemId to resolvedEntry))

        val saveGate = CompletableDeferred<Unit>()
        val renamedLinks = mutableListOf<Pair<UUID, String>>()
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryLandmarkInspectorSheet(
                    landmark = landmarkItem,
                    inv = inv,
                    host = host,
                    onDismiss = { dismissCount++ },
                    fetchLandmarkAssetOverride = { null },
                    resolveRemoteParcelIdOverride = { _, _, _, _, _ -> null },
                    renameInventoryItemOverride = { id, newName -> renamedLinks += id to newName },
                    updateInventoryItemPropertiesOverride = { _, _ -> saveGate.await() },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_toggle")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_landmark_inspector_name_input").performTextClearance()
        composeRule.onNodeWithTag("inventory_landmark_inspector_name_input").performTextInput("Saved Hall")
        composeRule.onNodeWithTag("inventory_landmark_inspector_notes_input").performTextClearance()
        composeRule.onNodeWithTag("inventory_landmark_inspector_notes_input").performTextInput("Updated notes")
        composeRule.waitForIdle()

        // Start save while updateInventoryItemPropertiesOverride is suspended.
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_save")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        // Header Close button is disabled, and scrim tap + Escape key are blocked while save is in flight.
        composeRule.onNodeWithTag("tool_panel_close").assertIsNotEnabled()
        composeRule.onNodeWithContentDescription("Close sheet")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        composeRule.onNode(isFocused()).performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertEquals(0, dismissCount)
        composeRule.onNodeWithTag("inventory_landmark_confirm_dialog").assertIsDisplayed()

        // Release save gate and verify target save + favorite link rename finish cleanly.
        val _ = saveGate.complete(Unit)
        composeRule.waitForIdle()

        assertEquals(listOf(favoriteLinkId to "Saved Hall"), renamedLinks)
        composeRule.onNodeWithTag("inventory_landmark_inspector_edit_form").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_landmark_inspector_title").assertTextContains("Saved Hall")

        // Once save finishes, dismissal is re-enabled.
        composeRule.onNodeWithTag("tool_panel_close")
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }
}
