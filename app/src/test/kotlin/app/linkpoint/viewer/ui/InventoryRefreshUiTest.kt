package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class InventoryRefreshUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun loadPackage(moduleDir: String, packageName: String): String = KotlinPackageSourceLookup.readPackageSource(moduleDir, packageName)

    private fun readAppSource(relativePath: String): String = listOf(
        java.io.File(relativePath),
        java.io.File("app/$relativePath"),
        java.io.File("app/src/main/kotlin/$relativePath"),
        java.io.File("src/main/kotlin/$relativePath"),
        java.io.File("../app/src/main/kotlin/$relativePath"),
    ).firstOrNull { it.exists() }?.readText()
        ?: error("readAppSource: cannot resolve $relativePath from ${java.io.File(".").absolutePath}")

    @Test
    fun inventoryScreenToolbarExposesAccessibleManualRefreshForLoadedFolders() {
        // InventoryHeaderAndBreadcrumbs lives in its own file; join it so
        // the refresh-button pins below still span the moved block.
        val infoSrc = loadPackage("app", "app.linkpoint.viewer.ui") +
            loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue("Refresh button must declare testTag(\"inventory_refresh\")", infoSrc.contains("testTag(\"inventory_refresh\")"))
        assertTrue("Refresh button must use LinkpointIcons.Action.Refresh", infoSrc.contains("LinkpointIcons.Action.Refresh"))
        assertTrue(
            "Refresh button must have accessible contentDescription",
            infoSrc.contains("contentDescription = stringResource(R.string.commerce_linden_payment_modal_refresh)"),
        )
        assertTrue("Refresh button must enforce 48dp minimum touch target", infoSrc.contains("defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)"))
        assertTrue("Refresh button must increment forceRefreshNonce", infoSrc.contains("forceRefreshNonce++"))
        assertTrue(
            "LaunchedEffect must invoke fetchInventoryFolder(current, force = isForcedRefresh)",
            infoSrc.contains("fetchInventoryFolder(current, force = isForcedRefresh)"),
        )
        assertTrue(
            "LaunchedEffect must bypass current in inv.loaded when forced",
            infoSrc.contains("if (!isForcedRefresh && current in inv.loaded)"),
        )
    }

    @Test
    fun inventoryFolderEffectsKeyOnLoadedMembershipToRefreshStaleOpenFolders() {
        val infoSrc = loadPackage("app", "app.linkpoint.viewer.ui")

        assertTrue(
            "Inventory browser LaunchedEffect must key on current in inv.loaded",
            infoSrc.contains("LaunchedEffect(current, current in inv.loaded, inventoryLoadAttempt, forceRefreshNonce)"),
        )
        assertTrue(
            "Inbox/Worn tab LaunchedEffect must key on inv.loaded membership",
            infoSrc.contains(
                "LaunchedEffect(filterState.tab, eagerTabTargetFolderId, eagerTabTargetFolderId != null && eagerTabTargetFolderId in inv.loaded)",
            ),
        )
    }

    @Test
    fun forceRefreshingLoadedFolderUpdatesDisplayedItemsAndCounts() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000006")
        val existingItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000001"),
            parentId = objectsId,
            name = "Existing Box",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000001"),
        )
        val newlyFetchedItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000002"),
            parentId = objectsId,
            name = "Remote Scripted Gift",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000002"),
        )
        val beforeRefresh = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1, descendents = 1),
            ),
            items = mapOf(objectsId to listOf(existingItem)),
            loaded = setOf(rootId, objectsId),
        )
        val beforeVisible = InventoryActionLogic.resolveVisibleEntries(beforeRefresh, objectsId, "")
        assertEquals(1, beforeVisible.items.size)

        val afterRefresh = beforeRefresh.copy(
            folders = beforeRefresh.folders + (objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 2, descendents = 2)),
            items = beforeRefresh.items + (objectsId to listOf(existingItem, newlyFetchedItem)),
            loaded = beforeRefresh.loaded + objectsId,
        )
        val afterVisible = InventoryActionLogic.resolveVisibleEntries(afterRefresh, objectsId, "")
        assertEquals(2, afterVisible.items.size)
        assertEquals(listOf("Existing Box", "Remote Scripted Gift"), afterVisible.items.map { it.name })
    }

    @Test
    fun unrelatedSubfolderUpdatesDoNotRestartInboxOrWornTabEagerLoad() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val inboxId = UUID.fromString("00000000-0000-4000-8000-000000000050")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val crawledSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000099")

        val beforeCrawl = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                inboxId to InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        val afterCrawlAddsSubfolder = beforeCrawl.copy(
            folders = beforeCrawl.folders + (
                crawledSubfolderId to InventoryFolder(crawledSubfolderId, rootId, "Discovered Subfolder", -1, 1)
                ),
        )

        assertEquals(
            inboxId,
            InventoryActionLogic.eagerLoadTargetFolderId(beforeCrawl, InventoryTab.INBOX),
        )
        assertEquals(
            InventoryActionLogic.eagerLoadTargetFolderId(beforeCrawl, InventoryTab.INBOX),
            InventoryActionLogic.eagerLoadTargetFolderId(afterCrawlAddsSubfolder, InventoryTab.INBOX),
        )
        assertEquals(
            cofId,
            InventoryActionLogic.eagerLoadTargetFolderId(beforeCrawl, InventoryTab.WORN),
        )
        assertEquals(
            InventoryActionLogic.eagerLoadTargetFolderId(beforeCrawl, InventoryTab.WORN),
            InventoryActionLogic.eagerLoadTargetFolderId(afterCrawlAddsSubfolder, InventoryTab.WORN),
        )
        assertEquals(
            null,
            InventoryActionLogic.eagerLoadTargetFolderId(beforeCrawl, InventoryTab.ALL),
        )

        val infoSrc = loadPackage("app", "app.linkpoint.viewer.ui")
        assertTrue(
            "Eager tab load must key on filterState.tab, resolved eagerTabTargetFolderId, and inv.loaded membership",
            infoSrc.contains(
                "LaunchedEffect(filterState.tab, eagerTabTargetFolderId, eagerTabTargetFolderId != null && eagerTabTargetFolderId in inv.loaded)",
            ),
        )
        assertTrue(
            "Eager tab load must not key directly on inv.folders",
            !infoSrc.contains("LaunchedEffect(filterState.tab, inv.folders"),
        )
    }

    @Test
    fun itemRowWiresAttachedStatusSubtitleTintingAndWornTabAttachments() {
        // FolderRow/ItemRow and InventoryContentListSection live in their own
        // files; join them so the ItemRow attached-status pins below still span
        // the moved blocks.
        val infoSrc = listOf(
            "app/linkpoint/viewer/ui/InventoryScreen.kt",
            "app/linkpoint/viewer/ui/InventoryFolderAndItemRows.kt",
            "app/linkpoint/viewer/ui/InventoryContentListSection.kt",
        ).joinToString("\n", transform = ::readAppSource)

        assertTrue(
            "InventoryScreen must pass wornAttachmentIds into resolveVisibleEntries",
            infoSrc.contains("wornAttachmentIds = wornAttachmentIds"),
        )
        assertTrue(
            "InventoryScreen must pass isAttached to ItemRow via InventoryActionLogic.isItemAttached",
            infoSrc.contains("isAttached = InventoryActionLogic.isItemAttached(i, inv, wornAttachmentIds)"),
        )
        assertTrue(
            "ItemRow must accept isAttached parameter",
            infoSrc.contains("isAttached: Boolean = false"),
        )
        assertTrue(
            "ItemRow must combine wornWearable and isAttached into isWorn",
            infoSrc.contains("val isWorn = wornWearable != null || isAttached"),
        )
        assertTrue(
            "ItemRow must include isAttached in subtitle remember keys",
            infoSrc.contains("isAttached,"),
        )
        assertTrue(
            "ItemRow must format attached items with localized Attached subtitle resource",
            infoSrc.contains("R.string.inventory_item_subtitle_attached"),
        )
        assertTrue(
            "ItemRow must render compact Attached badge on attached rows",
            infoSrc.contains("testTag(\"inventory_item_attached_badge\")"),
        )
        assertTrue(
            "ItemRow must tint supporting text and leading icons using isWorn",
            infoSrc.contains("if (isWorn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant"),
        )
    }

    @Test
    fun inventoryScreenBindsToolbarUploadOutfitAndRetryToTabFolderContext() {
        // InventoryHeaderAndBreadcrumbs, InventoryModalsHost, and
        // InventorySearchAndStatusSection live in their own files; join them so
        // the tab-context pins below still span the moved blocks.
        val infoSrc = listOf(
            "app/linkpoint/viewer/ui/InventoryScreen.kt",
            "app/linkpoint/viewer/ui/InventoryHeaderAndBreadcrumbs.kt",
            "app/linkpoint/viewer/ui/InventoryModalsHost.kt",
            "app/linkpoint/viewer/ui/InventorySearchAndStatusSection.kt",
        ).joinToString("\n", transform = ::readAppSource)

        assertTrue(
            "InventoryScreen must compute tabContext via InventoryActionLogic.resolveTabFolderContext",
            infoSrc.contains("InventoryActionLogic.resolveTabFolderContext("),
        )
        assertTrue(
            "Toolbar refresh must bind to tabContext.manualRefreshFolderId",
            infoSrc.contains("val manualRefreshFolderId = tabContext.manualRefreshFolderId"),
        )
        assertTrue(
            "Toolbar Empty Trash must bind to tabContext.canEmptyTrash",
            infoSrc.contains("if (tabContext.canEmptyTrash)"),
        )
        assertTrue(
            "Toolbar creation buttons must bind to tabContext.canCreateInFolder",
            infoSrc.contains("else if (tabContext.canCreateInFolder)"),
        )
        assertTrue(
            "Unified create menu must target tabContext.actionFolderId",
            infoSrc.contains("folderId = actionFolderId"),
        )
        assertTrue(
            "New Folder must target the create menu folderId",
            infoSrc.contains("createFolderParentId = folderId"),
        )
        assertTrue(
            "AssetUploadScreen must receive tab-scoped uploadFolderId",
            infoSrc.contains("initialFolderId = uploadFolderId"),
        )
        assertTrue(
            "Unloaded folder refresh must bind to tabContext.unloadedRefreshFolderIds",
            infoSrc.contains("val unloadedRefreshFolderIds = tabContext.unloadedRefreshFolderIds"),
        )
        assertTrue(
            "Outfit chips must target tabContext.actionFolderId and actionFolder name",
            infoSrc.contains("val folderName = tabContext.actionFolder?.name ?: folderFallbackName") &&
                infoSrc.contains("wearOutfitFolderResult(outfitFolderId, replace = true)") &&
                infoSrc.contains("wearOutfitFolderResult(outfitFolderId, replace = false)"),
        )
        assertTrue(
            "InventoryScreen must track lastFailedRefreshFolderId for tab-scoped retries",
            infoSrc.contains("var lastFailedRefreshFolderId by remember { mutableStateOf<UUID?>(null) }") &&
                infoSrc.contains("lastFailedRefreshFolderId = folderId") &&
                infoSrc.contains("lastFailedRefreshFolderId = targetFolderId") &&
                infoSrc.contains("if (failedFolderId != null && failedFolderId != current)"),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply { isAccessible = true }
        (field.get(session) as MutableStateFlow<Any>).value = value
    }

    private fun extractRequestedFolderIds(body: ByteArray): List<UUID> {
        val parsed = Llsd.parseXml(body.decodeToString()) as? Map<*, *> ?: return emptyList()
        val folders = parsed["folders"] as? List<*> ?: return emptyList()
        return folders.mapNotNull { entry ->
            ((entry as? Map<*, *>)?.get("folder_id") as? UUID)
        }
    }

    private fun emptyFoldersLlsdResponse(folderIds: List<UUID>): ByteArray {
        val entries = folderIds.joinToString("") { id ->
            """
                <map>
                  <key>folder_id</key><uuid>$id</uuid>
                  <key>version</key><integer>2</integer>
                  <key>categories</key><array/>
                  <key>items</key><array/>
                </map>
            """.trimIndent()
        }
        return "<llsd><map><key>folders</key><array>$entries</array></map></llsd>".toByteArray()
    }

    @Test
    fun unloadedBannerRefreshLoadsAllUnloadedPersonalFoldersInOneTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000002")
        val objectsId = UUID.fromString("00000000-0000-4000-8000-000000000003")
        val fetchCapUrl = "https://sim.test/caps/fetch-inv"
        val requestedFolderIds = CopyOnWriteArrayList<UUID>()

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == fetchCapUrl) {
                    val ids = extractRequestedFolderIds(body)
                    requestedFolderIds.addAll(ids)
                    return HttpResponse(200, emptyFoldersLlsdResponse(ids))
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        val host = ViewerHost(
            app = app,
            httpOverride = fakeHttp,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val initialState = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
                    objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
                ),
                items = emptyMap(),
                loaded = setOf(rootId),
            )
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
                isAccessible = true
                set(host.session, UUID.fromString("11111111-1111-4111-8111-111111111111"))
            }
            setSessionField(host.session, "_inventory", initialState)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_search_input").performTextInput("Gift")
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodes(hasTestTag("inventory_unloaded_refresh")).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("No folders should be fetched before tapping Refresh", requestedFolderIds.isEmpty())

            setSessionField(host.session, "_capabilities", mapOf("FetchInventoryDescendents2" to fetchCapUrl))
            composeRule.onNodeWithTag("inventory_unloaded_refresh").assertIsDisplayed().assertIsEnabled().performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                val loaded = host.session.inventory.value.loaded
                texturesId in loaded && objectsId in loaded
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodes(hasTestTag("inventory_unloaded_refresh")).fetchSemanticsNodes().isEmpty()
            }

            assertTrue("Expected texturesId to be fetched in single tap", texturesId in requestedFolderIds)
            assertTrue("Expected objectsId to be fetched in single tap", objectsId in requestedFolderIds)
        } finally {
            host.close()
        }
    }

    @Test
    fun unloadedBannerRefreshDisablesOnPersonalTabWhileCrawlIsActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000011")
        val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000012")
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", 0, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        try {
            setSessionField(host.session, "_inventory", state)
            setSessionField(
                host.session,
                "_inventoryCrawlProgress",
                InventoryCrawlProgress(isCrawling = true, loadedFolders = 1, totalFolders = 2, indexedItems = 0),
            )
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("inventory_search_input").performTextInput("Gift")
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodes(hasTestTag("inventory_unloaded_refresh")).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("inventory_unloaded_refresh").assertIsDisplayed().assertIsNotEnabled()
        } finally {
            setSessionField(host.session, "_inventoryCrawlProgress", InventoryCrawlProgress())
        }
    }

    private fun singleItemFolderLlsdResponse(folderId: UUID, itemId: UUID, assetId: UUID, itemName: String): ByteArray =
        """
            <llsd><map><key>folders</key><array><map>
              <key>folder_id</key><uuid>$folderId</uuid>
              <key>version</key><integer>2</integer>
              <key>categories</key><array/>
              <key>items</key><array><map>
                <key>item_id</key><uuid>$itemId</uuid>
                <key>parent_id</key><uuid>$folderId</uuid>
                <key>name</key><string>$itemName</string>
                <key>type</key><integer>6</integer>
                <key>inv_type</key><integer>6</integer>
                <key>desc</key><string></string>
                <key>asset_id</key><uuid>$assetId</uuid>
              </map></array>
            </map></array></map></llsd>
        """.trimIndent().toByteArray()

    @Test
    fun emptyFolderLoadFailureRendersCenteredErrorCardAndRetriesWithoutDuplicateInlineBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000021")
        val itemId = UUID.fromString("10000000-0000-4000-8000-000000000021")
        val assetId = UUID.fromString("20000000-0000-4000-8000-000000000021")
        val fetchCapUrl = "https://sim.test/caps/fetch-inv-error"
        val shouldFail = AtomicBoolean(true)
        val attempts = AtomicInteger(0)

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == fetchCapUrl) {
                    attempts.incrementAndGet()
                    if (shouldFail.get()) {
                        throw IOException("Timed out while fetching folder contents from the grid.")
                    }
                    return HttpResponse(200, singleItemFolderLlsdResponse(rootId, itemId, assetId, "Recovered Lantern"))
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        val host = ViewerHost(
            app = app,
            httpOverride = fakeHttp,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val initialState = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                ),
                items = emptyMap(),
                loaded = emptySet(),
            )
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
                isAccessible = true
                set(host.session, UUID.fromString("11111111-1111-4111-8111-111111111121"))
            }
            setSessionField(host.session, "_capabilities", mapOf("FetchInventoryDescendents2" to fetchCapUrl))
            setSessionField(host.session, "_inventory", initialState)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }

            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodes(hasTestTag("linkpoint_state_block_error")).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("linkpoint_state_block_error").assertIsDisplayed()
            composeRule.onNodeWithText("Could not load this folder").assertIsDisplayed()
            composeRule.onNodeWithTag("linkpoint_state_block_primary_cta").assertIsDisplayed().assertIsEnabled()
            composeRule.onNodeWithTag("inventory_retry_load").assertDoesNotExist()

            val attemptsBeforeRetry = attempts.get()
            shouldFail.set(false)
            composeRule.onNodeWithTag("linkpoint_state_block_primary_cta").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodes(hasText("Recovered Lantern")).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("linkpoint_state_block_error").assertDoesNotExist()
            composeRule.onNodeWithText("Recovered Lantern").assertIsDisplayed()
            assertTrue("Expected retry click to issue a new fetch request", attempts.get() > attemptsBeforeRetry)
        } finally {
            host.close()
        }
    }

    @Test
    fun emptyFolderErrorWithoutRetryCapabilityOmitsRetryButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000022")
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId),
        )
        val uiState = InventoryUiState(
            initialLayoutMode = InventoryLayoutMode.LIST,
            onPersistLayoutMode = {},
            initialRecentsStripCollapsed = false,
            onPersistRecentsStripCollapsed = {},
            getLastFailedRefreshFolderId = { null },
            setLastFailedRefreshFolderId = {},
            getNotecardEditorMode = { null },
            setNotecardEditorMode = {},
            getLinkManagerRequest = { null },
            setLinkManagerRequest = {},
        ).apply {
            error = "Permission denied while updating folder."
            canRetryInventoryLoad = false
            loading = false
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(Modifier.fillMaxSize()) {
                    InventoryContentListSection(
                        host = app.host,
                        uiState = uiState,
                        enableCrossPaneDrag = false,
                        inv = state,
                        wornWearables = emptyMap(),
                        wornAttachmentIds = emptySet(),
                        isOutfitMutationBusy = false,
                        listState = rememberLazyListState(),
                        gridState = rememberLazyGridState(),
                        path = emptyList(),
                        libraryPath = emptyList(),
                        onPathChange = {},
                        onLibraryPathChange = {},
                        filterQuery = "",
                        onFilterQueryChange = {},
                        nowEpochSec = 1_700_000_000L,
                        isLibraryTab = false,
                        filterState = InventoryFilterState(),
                        libraryRoot = null,
                        clearActiveSelection = {},
                        clearSearchAndFilters = {},
                        onRetryInventoryLoad = {},
                        selectedTargets = emptyList(),
                        bulkCaps = InventoryActionLogic.bulkCapabilitiesFor(state, emptyList()),
                        runBulkOperation = { _, _, _ -> },
                        visible = InventoryVisibleEntries(
                            isGlobalSearch = false,
                            folders = emptyList(),
                            items = emptyList(),
                        ),
                        folders = emptyList(),
                        items = emptyList(),
                        handlePrimaryItemTap = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("linkpoint_state_block_error").assertIsDisplayed()
        composeRule.onNodeWithText("Could not load this folder").assertIsDisplayed()
        composeRule.onNodeWithText("Permission denied while updating folder.").assertIsDisplayed()
        composeRule.onNodeWithTag("linkpoint_state_block_primary_cta").assertDoesNotExist()
    }

    @Test
    fun refreshFailureWithCachedItemsRetainsInlineBannerInsteadOfErrorCard() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000023")
        val cachedItem = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000023"),
            parentId = rootId,
            name = "Cached Sword",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000023"),
        )
        val fetchCapUrl = "https://sim.test/caps/fetch-inv-cached-error"

        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                if (url == fetchCapUrl) {
                    throw IOException("Grid fetch failed")
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        val host = ViewerHost(
            app = app,
            httpOverride = fakeHttp,
            initialEndpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val initialState = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                ),
                items = mapOf(rootId to listOf(cachedItem)),
                loaded = setOf(rootId),
            )
            setSessionField(host.session, "_state", ConnectionState.CONNECTED)
            ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
                isAccessible = true
                set(host.session, UUID.fromString("11111111-1111-4111-8111-111111111123"))
            }
            setSessionField(host.session, "_capabilities", mapOf("FetchInventoryDescendents2" to fetchCapUrl))
            setSessionField(host.session, "_inventory", initialState)
            host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Cached Sword").assertIsDisplayed()
            composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodes(hasTestTag("inventory_refresh")).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("inventory_refresh").performClick()

            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodes(hasTestTag("inventory_retry_load")).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("inventory_retry_load").assertIsDisplayed().assertIsEnabled()
            composeRule.onNodeWithText("Cached Sword").assertIsDisplayed()
            composeRule.onNodeWithTag("linkpoint_state_block_error").assertDoesNotExist()
        } finally {
            host.close()
        }
    }

    @Test
    fun filteredEmptyStateProvidesOneTapClearFiltersAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000024")
        val jacket = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000024"),
            parentId = rootId,
            name = "Silver Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000024"),
        )
        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            ),
            items = mapOf(rootId to listOf(jacket)),
            loaded = setOf(rootId),
        )
        setSessionField(host.session, "_inventory", state)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Silver Jacket").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_search_input").performTextInput("NonexistentQuery")

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasTestTag("linkpoint_state_block_empty")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("No items match the current search or filters.").assertIsDisplayed()
        composeRule.onNodeWithText("Clear filters").assertIsDisplayed()
        composeRule.onNodeWithTag("linkpoint_state_block_primary_cta").assertIsDisplayed().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodes(hasText("Silver Jacket")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("linkpoint_state_block_empty").assertDoesNotExist()
        composeRule.onNodeWithText("Silver Jacket").assertIsDisplayed()
    }
}
