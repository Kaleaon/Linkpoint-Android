package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Behavioral Robolectric Compose UI tests verifying loading, localized error banner, retry,
 * empty-state gating, cached-item preservation, scope switching, and RLVa lock preservation
 * across [InventoryTexturePickerDialog], [InventoryAssetPickerSheet], and
 * [InventoryMaterialPickerDialog].
 */
@RunWith(RobolectricTestRunner::class)
class InventoryPickersFetchErrorRetryRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun setInventory(host: ViewerHost, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyRlvaCommand(host: ViewerHost, command: String) {
        val controllerId = UUID.fromString("cccc0000-0000-4000-8000-000000000002")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", command)
        val field = ViewerSession::class.java.getDeclaredField("_rlvaRestrictions").apply {
            isAccessible = true
        }
        val flow = field.get(host.session) as MutableStateFlow<List<RlvaRestriction>>
        flow.value = host.session.rlva.activeRestrictions()
    }

    private fun awaitNodeWithTag(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitNodeGone(tag: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
    }

    @Test
    fun texturePickerShowsLocalizedErrorHidesEmptyAndRetriesFailedFolder() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("texture_picker_error_retry_test")
        val rootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val recoveredTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesId,
            name = "Harbor Portrait",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "sunset",
            assetId = UUID.randomUUID(),
        )
        val initialInv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        setInventory(host, initialInv)

        val fetchedBatches = mutableListOf<List<UUID>>()
        var attempts = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryTexturePickerDialog(
                    host = host,
                    slot = ProfilePortraitSlot.SECOND_LIFE,
                    onSelectTexture = {},
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = { folderIds ->
                        fetchedBatches += folderIds
                        attempts++
                        if (attempts == 1) {
                            throw IOException("raw-secret-url https://cap.test/fetch")
                        }
                        setInventory(
                            host,
                            initialInv.copy(
                                items = mapOf(texturesId to listOf(recoveredTexture)),
                                loaded = setOf(rootId, texturesId),
                            ),
                        )
                    },
                )
            }
        }

        awaitNodeWithTag("profile_texture_picker_error_banner")
        assertEquals(listOf(listOf(texturesId)), fetchedBatches)
        val expectedFallback = app.getString(UiComponentsR.string.inventory_share_picker_folder_load_failed)
        val emptyCopy = app.getString(UiComponentsR.string.social_texture_picker_empty)
        val retryLabel = app.getString(UiComponentsR.string.action_retry)

        val _ = composeRule.onNodeWithTag("profile_texture_picker_error_banner")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText(expectedFallback)))
        composeRule.onNodeWithText(emptyCopy).assertDoesNotExist()

        val _ = composeRule.onNodeWithText(retryLabel)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        awaitNodeGone("profile_texture_picker_error_banner")
        awaitNodeWithTag("profile_texture_picker_item_${recoveredTexture.id}")
        assertEquals(listOf(listOf(texturesId), listOf(texturesId)), fetchedBatches)
    }

    @Test
    fun texturePickerKeepsCachedItemsSelectableWhileUnloadedSubfolderFailsAndClearsOnScopeSwitch() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("texture_picker_cached_error_test")
        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val subFolderId = UUID.randomUUID()
        val cachedTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesId,
            name = "Cached Sky",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val initialInv = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
                subFolderId to InventoryFolder(subFolderId, texturesId, "Portraits", -1, 1),
            ),
            items = mapOf(texturesId to listOf(cachedTexture)),
            loaded = setOf(rootId, libRootId, texturesId),
        )
        setInventory(host, initialInv)

        val selectedAssets = mutableListOf<UUID?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryTexturePickerDialog(
                    host = host,
                    slot = ProfilePortraitSlot.FIRST_LIFE,
                    onSelectTexture = { selectedAssets += it },
                    onDismiss = {},
                    filterDispatcher = Dispatchers.Unconfined,
                    onFetchFolders = {
                        throw InventoryFetchException("HTTP 503", statusCode = 503, retryable = true)
                    },
                )
            }
        }

        awaitNodeWithTag("profile_texture_picker_error_banner")
        awaitNodeWithTag("profile_texture_picker_item_${cachedTexture.id}")

        val serverError = app.getString(UiComponentsR.string.core_error_server_request_failed)
        val _ = composeRule.onNodeWithTag("profile_texture_picker_error_banner")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText(serverError)))

        // Cached texture remains selectable even while the subfolder error banner is visible.
        val _ = composeRule.onNodeWithTag("profile_texture_picker_item_${cachedTexture.id}")
            .assertIsDisplayed()
            .performClick()
        assertEquals(listOf(cachedTexture.assetId), selectedAssets)

        // Switching to Library clears the active personal fetch error.
        val _ = composeRule.onNodeWithTag("profile_texture_picker_scope_library").performClick()
        awaitNodeGone("profile_texture_picker_error_banner")
    }

    @Test
    fun assetPickerShowsLocalizedErrorHidesEmptyAndRetriesWithForceTrue() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("asset_picker_error_retry_test")
        val rootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val recoveredItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesId,
            name = "Brick Albedo",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val initialInv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        setInventory(host, initialInv)

        val fetchCalls = mutableListOf<Pair<UUID, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryAssetPickerSheet(
                    host = host,
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Pick Texture",
                    onSelect = { _, _ -> },
                    onDismiss = {},
                    onFetchFolder = { folderId, force ->
                        fetchCalls += folderId to force
                        if (fetchCalls.size == 1) {
                            throw IllegalStateException("Not connected to Second Life")
                        }
                        setInventory(
                            host,
                            initialInv.copy(
                                items = mapOf(texturesId to listOf(recoveredItem)),
                                loaded = setOf(rootId, texturesId),
                            ),
                        )
                    },
                )
            }
        }

        awaitNodeWithTag("inventory_picker_error_banner")
        assertEquals(listOf(texturesId to false), fetchCalls)
        val emptyCopy = app.getString(UiComponentsR.string.world_build_studio_picker_empty)
        val retryLabel = app.getString(UiComponentsR.string.action_retry)

        composeRule.onNodeWithText(emptyCopy).assertDoesNotExist()
        val _ = composeRule.onNodeWithText(retryLabel)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        awaitNodeGone("inventory_picker_error_banner")
        awaitNodeWithTag("inventory_picker_item_${recoveredItem.id}")
        assertEquals(listOf(texturesId to false, texturesId to true), fetchCalls)
    }

    @Test
    fun assetPickerClearsErrorOnFolderChangeAndRespectsRlvaLock() {
        val host = createHost("asset_picker_folder_clear_rlva_test")
        val rootId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val initialInv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        setInventory(host, initialInv)

        var fetchCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryAssetPickerSheet(
                    host = host,
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Pick Texture",
                    onSelect = { _, _ -> },
                    onDismiss = {},
                    onFetchFolder = { _, _ ->
                        fetchCount++
                        throw IOException("network error")
                    },
                )
            }
        }

        awaitNodeWithTag("inventory_picker_error_banner")
        assertEquals(1, fetchCount)

        // Navigating up to already-loaded root clears the active error banner.
        val _ = composeRule.onNodeWithTag("inventory_picker_up").performClick()
        awaitNodeGone("inventory_picker_error_banner")

        // Enabling RLVa @showinv=n locks the picker and suppresses further fetches.
        setConnectionState(host, ConnectionState.CONNECTED)
        host.setRlvaEnabled(true)
        applyRlvaCommand(host, "@showinv=n")
        awaitNodeWithTag("inventory_picker_rlva_locked")
        composeRule.onNodeWithTag("inventory_picker_error_banner").assertDoesNotExist()
        assertEquals(1, fetchCount)
    }

    @Test
    fun assetPickerPreservesNavigatedFolderAcrossCrawlUpdates() {
        val host = createHost("asset_picker_crawl_preserve_navigated_test")
        val rootId = UUID.randomUUID()
        val customFolderId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val customTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = customFolderId,
            name = "Custom Marble",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val systemTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesId,
            name = "System Wood",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val initialInv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                customFolderId to InventoryFolder(customFolderId, rootId, "Custom Folder", -1, 1),
            ),
            items = mapOf(customFolderId to listOf(customTexture)),
            loaded = setOf(rootId, customFolderId),
        )
        setInventory(host, initialInv)

        val fetchedFolders = mutableListOf<UUID>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryAssetPickerSheet(
                    host = host,
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Pick Texture",
                    onSelect = { _, _ -> },
                    onDismiss = {},
                    onFetchFolder = { folderId, _ ->
                        fetchedFolders += folderId
                    },
                )
            }
        }

        // Starts at root because the typeDefault Textures folder has not loaded yet.
        awaitNodeWithTag("inventory_picker_folder_$customFolderId")
        val _ = composeRule.onNodeWithTag("inventory_picker_folder_$customFolderId").performClick()
        awaitNodeWithTag("inventory_picker_item_${customTexture.id}")

        // Background crawl delivers the typeDefault Textures folder; picker must stay in Custom Folder.
        setInventory(
            host,
            initialInv.copy(
                folders = initialInv.folders + (texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1)),
                items = initialInv.items + (texturesId to listOf(systemTexture)),
                loaded = setOf(rootId, customFolderId, texturesId),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_picker_item_${customTexture.id}").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_picker_item_${systemTexture.id}").assertDoesNotExist()
        assertEquals(emptyList<UUID>(), fetchedFolders)

        // Navigating up to root keeps hasUserNavigated = true so later crawl batches stay at root.
        val _ = composeRule.onNodeWithTag("inventory_picker_up").performClick()
        awaitNodeWithTag("inventory_picker_folder_$customFolderId")
        awaitNodeWithTag("inventory_picker_folder_$texturesId")

        val extraFolderId = UUID.randomUUID()
        setInventory(
            host,
            initialInv.copy(
                folders = initialInv.folders + mapOf(
                    texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
                    extraFolderId to InventoryFolder(extraFolderId, rootId, "Extra Folder", -1, 1),
                ),
                items = initialInv.items + (texturesId to listOf(systemTexture)),
                loaded = setOf(rootId, customFolderId, texturesId, extraFolderId),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_picker_folder_$extraFolderId").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_picker_item_${systemTexture.id}").assertDoesNotExist()
    }

    @Test
    fun assetPickerAppliesDefaultFolderOnceWhenCrawlLoadsBeforeNavigation() {
        val host = createHost("asset_picker_crawl_default_before_nav_test")
        val rootId = UUID.randomUUID()
        val customFolderId = UUID.randomUUID()
        val texturesId = UUID.randomUUID()
        val systemTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = texturesId,
            name = "Default Sky",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val initialInv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                customFolderId to InventoryFolder(customFolderId, rootId, "Custom Folder", -1, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId, customFolderId),
        )
        setInventory(host, initialInv)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryAssetPickerSheet(
                    host = host,
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Pick Texture",
                    onSelect = { _, _ -> },
                    onDismiss = {},
                    onFetchFolder = { _, _ -> },
                )
            }
        }

        // Starts at root before the typeDefault folder arrives.
        awaitNodeWithTag("inventory_picker_folder_$customFolderId")

        // Background crawl delivers Textures while the user has not navigated -> advances to Textures.
        setInventory(
            host,
            initialInv.copy(
                folders = initialInv.folders + (texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1)),
                items = mapOf(texturesId to listOf(systemTexture)),
                loaded = setOf(rootId, customFolderId, texturesId),
            ),
        )
        awaitNodeWithTag("inventory_picker_item_${systemTexture.id}")
        val _ = composeRule.onNodeWithTag("inventory_picker_item_${systemTexture.id}").assertIsDisplayed()
    }

    @Test
    fun assetPickerResetsNavigationTrackingAcrossLibrarySwitches() {
        val host = createHost("asset_picker_library_switch_crawl_test")
        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val personalSubfolderId = UUID.randomUUID()
        val personalTexturesId = UUID.randomUUID()
        val libSubfolderId = UUID.randomUUID()
        val libTexturesId = UUID.randomUUID()
        val personalSubTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalSubfolderId,
            name = "Personal Brick",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val personalDefaultTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = personalTexturesId,
            name = "Personal Default Texture",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val libTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libTexturesId,
            name = "Library Water",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val libSubTexture = InventoryItem(
            id = UUID.randomUUID(),
            parentId = libSubfolderId,
            name = "Library Stone",
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            invType = 0,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val initialInv = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                personalSubfolderId to InventoryFolder(personalSubfolderId, rootId, "Personal Sub", -1, 1),
                libSubfolderId to InventoryFolder(libSubfolderId, libRootId, "Library Sub", -1, 1),
            ),
            items = mapOf(
                personalSubfolderId to listOf(personalSubTexture),
                libSubfolderId to listOf(libSubTexture),
            ),
            loaded = setOf(rootId, libRootId, personalSubfolderId, libSubfolderId),
        )
        setInventory(host, initialInv)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryAssetPickerSheet(
                    host = host,
                    assetType = InventoryActionLogic.ASSET_TEXTURE,
                    title = "Pick Texture",
                    onSelect = { _, _ -> },
                    onDismiss = {},
                    onFetchFolder = { _, _ -> },
                )
            }
        }

        // Navigate into a personal subfolder (marks hasUserNavigated = true for personal scope).
        awaitNodeWithTag("inventory_picker_folder_$personalSubfolderId")
        val _ = composeRule.onNodeWithTag("inventory_picker_folder_$personalSubfolderId").performClick()
        awaitNodeWithTag("inventory_picker_item_${personalSubTexture.id}")

        // Switch to Library -> resets navigation tracking; Library starts at libRootId.
        val _ = composeRule.onNodeWithTag("inventory_picker_root_library").performClick()
        awaitNodeWithTag("inventory_picker_folder_$libSubfolderId")

        // Background crawl delivers Library Textures -> advances once to Library Textures.
        val withLibTextures = initialInv.copy(
            folders = initialInv.folders + (libTexturesId to InventoryFolder(libTexturesId, libRootId, "Textures", 0, 1)),
            items = initialInv.items + (libTexturesId to listOf(libTexture)),
            loaded = initialInv.loaded + libTexturesId,
        )
        setInventory(host, withLibTextures)
        awaitNodeWithTag("inventory_picker_item_${libTexture.id}")

        // Switch back to My Inventory -> starts at rootId with navigation tracking reset.
        val _ = composeRule.onNodeWithTag("inventory_picker_root_personal").performClick()
        awaitNodeWithTag("inventory_picker_folder_$personalSubfolderId")

        // Background crawl delivers personal Textures -> advances once to personal Textures.
        setInventory(
            host,
            withLibTextures.copy(
                folders = withLibTextures.folders + (personalTexturesId to InventoryFolder(personalTexturesId, rootId, "Textures", 0, 1)),
                items = withLibTextures.items + (personalTexturesId to listOf(personalDefaultTexture)),
                loaded = withLibTextures.loaded + personalTexturesId,
            ),
        )
        awaitNodeWithTag("inventory_picker_item_${personalDefaultTexture.id}")
        val _ = composeRule.onNodeWithTag("inventory_picker_item_${personalDefaultTexture.id}").assertIsDisplayed()
    }

    @Test
    fun materialPickerShowsBoundedLoadingThenErrorThenRetriesWithForceTrue() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("material_picker_loading_error_retry_test")
        val rootId = UUID.randomUUID()
        val materialsId = UUID.randomUUID()
        val recoveredMaterial = InventoryItem(
            id = UUID.randomUUID(),
            parentId = materialsId,
            name = "Mossy Rock PBR",
            assetType = InventoryActionLogic.ASSET_MATERIAL,
            invType = 26,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val initialInv = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                materialsId to InventoryFolder(materialsId, rootId, "Materials", InventoryActionLogic.ASSET_MATERIAL, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        setInventory(host, initialInv)

        val firstAttemptGate = CompletableDeferred<Unit>()
        val fetchCalls = mutableListOf<Pair<UUID, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryMaterialPickerDialog(
                    host = host,
                    title = "Pick Terrain Material",
                    onSelectMaterial = {},
                    onDismiss = {},
                    onFetchFolder = { folderId, force ->
                        fetchCalls += folderId to force
                        if (fetchCalls.size == 1) {
                            firstAttemptGate.await()
                            throw InventoryFetchException("HTTP 500", statusCode = 500, retryable = true)
                        }
                        setInventory(
                            host,
                            initialInv.copy(
                                items = mapOf(materialsId to listOf(recoveredMaterial)),
                                loaded = setOf(rootId, materialsId),
                            ),
                        )
                    },
                )
            }
        }

        // Bounded loading indicator is shown while the initial fetch is in flight.
        awaitNodeWithTag("terrain_material_picker_loading")
        val emptyCopy = app.getString(R.string.settings_estate_admin_terrain_material_picker_empty)
        composeRule.onNodeWithText(emptyCopy).assertDoesNotExist()

        // Complete the first attempt with an error -> banner appears, empty copy stays hidden.
        val _ = firstAttemptGate.complete(Unit)
        awaitNodeGone("terrain_material_picker_loading")
        awaitNodeWithTag("terrain_material_picker_error_banner")
        composeRule.onNodeWithText(emptyCopy).assertDoesNotExist()

        val serverError = app.getString(UiComponentsR.string.core_error_server_request_failed)
        val _ = composeRule.onNodeWithTag("terrain_material_picker_error_banner")
            .assertIsDisplayed()
            .assert(hasAnyDescendant(hasText(serverError)))

        // Tapping Retry clears error, calls onFetchFolder with force = true, and renders material.
        val retryLabel = app.getString(UiComponentsR.string.action_retry)
        val _ = composeRule.onNodeWithText(retryLabel)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        awaitNodeGone("terrain_material_picker_error_banner")
        awaitNodeWithTag("terrain_material_picker_item_${recoveredMaterial.id}")
        assertEquals(listOf(materialsId to false, materialsId to true), fetchCalls)
    }

    @Test
    fun materialPickerShowsEmptyStateOnlyWhenFetchSucceedsWithNoMaterialsAndClearsErrorOnScopeSwitch() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = createHost("material_picker_empty_scope_test")
        val rootId = UUID.randomUUID()
        val libRootId = UUID.randomUUID()
        val materialsId = UUID.randomUUID()
        val initialInv = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                libRootId to InventoryFolder(libRootId, null, "Library", 8, 1),
                materialsId to InventoryFolder(materialsId, rootId, "Materials", InventoryActionLogic.ASSET_MATERIAL, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId, libRootId),
        )
        setInventory(host, initialInv)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryMaterialPickerDialog(
                    host = host,
                    title = "Pick Terrain Material",
                    onSelectMaterial = {},
                    onDismiss = {},
                    onFetchFolder = { folderId, _ ->
                        if (folderId == materialsId) {
                            throw IOException("transient failure")
                        }
                    },
                )
            }
        }

        val emptyCopy = app.getString(R.string.settings_estate_admin_terrain_material_picker_empty)
        awaitNodeWithTag("terrain_material_picker_error_banner")
        composeRule.onNodeWithText(emptyCopy).assertDoesNotExist()

        // Switching to already-loaded empty Library clears the error and shows the empty copy.
        val _ = composeRule.onNodeWithTag("terrain_material_picker_scope_library").performClick()
        awaitNodeGone("terrain_material_picker_error_banner")
        val _ = composeRule.onNodeWithText(emptyCopy).assertIsDisplayed()
    }
}
