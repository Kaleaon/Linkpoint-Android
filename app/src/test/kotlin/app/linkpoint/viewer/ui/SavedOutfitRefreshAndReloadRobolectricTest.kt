package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class SavedOutfitRefreshAndReloadRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000701")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000000702")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000703")
    private val outfitAId = UUID.fromString("00000000-0000-4000-8000-000000000704")
    private val outfitBId = UUID.fromString("00000000-0000-4000-8000-000000000705")

    private val jacketTarget = InventoryItem(
        id = UUID.fromString("00000000-0000-4000-8000-000000000711"),
        parentId = rootId,
        name = "Cyber Trench Coat",
        description = "",
        assetType = InventoryActionLogic.ASSET_CLOTHING,
        invType = 18,
        flags = WearableType.JACKET.code,
        assetId = UUID.fromString("00000000-0000-4000-8000-000000000721"),
    )
    private val jacketLink = InventoryItem(
        id = UUID.fromString("00000000-0000-4000-8000-000000000731"),
        parentId = outfitAId,
        name = "Cyber Trench Coat",
        description = "",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 18,
        flags = WearableType.JACKET.code,
        assetId = jacketTarget.id,
    )
    private val bootsTarget = InventoryItem(
        id = UUID.fromString("00000000-0000-4000-8000-000000000712"),
        parentId = rootId,
        name = "Neon Combat Boots",
        description = "",
        assetType = InventoryActionLogic.ASSET_OBJECT,
        invType = 6,
        assetId = UUID.fromString("00000000-0000-4000-8000-000000000722"),
    )
    private val bootsLink = InventoryItem(
        id = UUID.fromString("00000000-0000-4000-8000-000000000732"),
        parentId = outfitAId,
        name = "Neon Combat Boots",
        description = "",
        assetType = InventoryActionLogic.ASSET_LINK,
        invType = 6,
        assetId = bootsTarget.id,
    )

    private fun sampleInventoryState(
        outfitAItems: List<InventoryItem> = listOf(jacketLink),
        loaded: Set<UUID> = setOf(rootId, cofId, myOutfitsId, outfitAId, outfitBId),
    ): InventoryState {
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
        val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Cyber Streetwear", 47, 1)
        val outfitB = InventoryFolder(outfitBId, myOutfitsId, "Formal Evening", 47, 1)
        val cofFolderLink = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000799"),
            parentId = cofId,
            name = "Cyber Streetwear",
            description = "",
            assetType = InventoryActionLogic.ASSET_LINK_FOLDER,
            invType = 8,
            assetId = outfitAId,
        )
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to root,
                cofId to cof,
                myOutfitsId to myOutfits,
                outfitAId to outfitA,
                outfitBId to outfitB,
            ),
            items = mapOf(
                rootId to listOf(jacketTarget, bootsTarget),
                cofId to listOf(cofFolderLink),
                outfitAId to outfitAItems,
                outfitBId to emptyList(),
            ),
            loaded = loaded,
        )
    }

    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun setSessionConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun setSessionCapabilities(session: ViewerSession, caps: Map<String, String>) {
        val field = ViewerSession::class.java.getDeclaredField("_capabilities")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<Map<String, String>>
        flow.value = caps
    }

    private fun setSessionAgentId(session: ViewerSession, agentId: UUID?): UUID? {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        val prev = field.get(session) as UUID?
        field.set(session, agentId)
        return prev
    }

    private fun setSessionCircuit(session: ViewerSession, circuit: Circuit?): Circuit? {
        val field = ViewerSession::class.java.getDeclaredField("circuit")
        field.isAccessible = true
        val prev = field.get(session) as Circuit?
        field.set(session, circuit)
        return prev
    }

    private fun swapSessionHttp(session: ViewerSession, newHttp: Http): Http {
        val field = ViewerSession::class.java.getDeclaredField("http")
        field.isAccessible = true
        val prev = field.get(session) as Http
        field.set(session, newHttp)
        return prev
    }

    private fun folderDescendentsResponse(folderIds: Collection<UUID>): HttpResponse {
        val payload = mapOf(
            "folders" to folderIds.map { folderId ->
                mapOf(
                    "folder_id" to folderId,
                    "version" to 1,
                    "descendents" to 0,
                    "categories" to emptyList<Any>(),
                    "items" to emptyList<Any>(),
                )
            },
        )
        return HttpResponse(200, Llsd.toXml(payload).toByteArray())
    }

    private fun emptyFolderDescendentsResponse(folderId: UUID): HttpResponse = folderDescendentsResponse(listOf(folderId))

    @Test
    fun fetchOutfitScreenFoldersIncludesExpandedOutfitsAndDeduplicates() = runBlocking {
        val calls = mutableListOf<List<UUID>>()

        // Manual refresh (loadedFolders = null) includes cofId, myOutfitsId, and all expandedOutfitIds without duplicates.
        assertNull(
            fetchOutfitScreenFolders(
                cofId = cofId,
                myOutfitsId = myOutfitsId,
                loadedFolders = null,
                expandedOutfitIds = listOf(outfitAId, outfitBId, cofId, outfitAId),
                fetchFolders = { calls += it },
            ),
        )
        assertEquals(listOf(listOf(cofId, myOutfitsId, outfitAId, outfitBId)), calls)

        // Incremental load skips already-loaded folders and fetches only unloaded expanded folders.
        calls.clear()
        assertNull(
            fetchOutfitScreenFolders(
                cofId = cofId,
                myOutfitsId = myOutfitsId,
                loadedFolders = setOf(cofId, myOutfitsId, outfitAId),
                expandedOutfitIds = listOf(outfitAId, outfitBId),
                fetchFolders = { calls += it },
            ),
        )
        assertEquals(listOf(listOf(outfitBId)), calls)
    }

    @Test
    fun fetchOutfitScreenFoldersIncludesCategoryFoldersAndDeduplicates() = runBlocking {
        val formalCatId = UUID.fromString("00000000-0000-4000-8000-000000000706")
        val eveningCatId = UUID.fromString("00000000-0000-4000-8000-000000000707")
        val calls = mutableListOf<List<UUID>>()

        // Manual refresh (loadedFolders = null) includes cofId, myOutfitsId, categoryFolderIds, and expandedOutfitIds without duplicates.
        assertNull(
            fetchOutfitScreenFolders(
                cofId = cofId,
                myOutfitsId = myOutfitsId,
                loadedFolders = null,
                expandedOutfitIds = listOf(outfitAId, eveningCatId, cofId, outfitBId),
                categoryFolderIds = listOf(formalCatId, eveningCatId, formalCatId, myOutfitsId),
                fetchFolders = { calls += it },
            ),
        )
        assertEquals(listOf(listOf(cofId, myOutfitsId, formalCatId, eveningCatId, outfitAId, outfitBId)), calls)

        // Incremental load skips already-loaded category and outfit folders.
        calls.clear()
        assertNull(
            fetchOutfitScreenFolders(
                cofId = cofId,
                myOutfitsId = myOutfitsId,
                loadedFolders = setOf(cofId, myOutfitsId, formalCatId, outfitAId),
                expandedOutfitIds = listOf(outfitAId, outfitBId),
                categoryFolderIds = listOf(formalCatId, eveningCatId),
                fetchFolders = { calls += it },
            ),
        )
        assertEquals(listOf(listOf(eveningCatId, outfitBId)), calls)

        // When all requested folders are already loaded, no fetch call is emitted.
        calls.clear()
        assertNull(
            fetchOutfitScreenFolders(
                cofId = cofId,
                myOutfitsId = myOutfitsId,
                loadedFolders = setOf(cofId, myOutfitsId, formalCatId, eveningCatId),
                categoryFolderIds = listOf(formalCatId, eveningCatId),
                fetchFolders = { calls += it },
            ),
        )
        assertTrue(calls.isEmpty())
    }

    @Test
    fun selectExpandedOutfitFoldersToReloadDeduplicatesInFlightAndSkipsFailed() {
        val toReload = selectExpandedOutfitFoldersToReload(
            expandedOutfitIds = listOf(outfitAId, outfitBId, outfitAId),
            loadedFolders = setOf(cofId),
            loadingOutfitIds = setOf(outfitAId),
            failedOutfitIds = emptySet(),
        )
        assertEquals(listOf(outfitBId), toReload)

        // Previously failed folders are not retried in an infinite loop until cleared.
        val suppressed = selectExpandedOutfitFoldersToReload(
            expandedOutfitIds = listOf(outfitAId, outfitBId),
            loadedFolders = setOf(cofId),
            loadingOutfitIds = emptySet(),
            failedOutfitIds = setOf(outfitAId, outfitBId),
        )
        assertEquals(emptyList<UUID>(), suppressed)

        // Loaded folders are skipped.
        val loadedOnly = selectExpandedOutfitFoldersToReload(
            expandedOutfitIds = listOf(outfitAId, outfitBId),
            loadedFolders = setOf(outfitAId, outfitBId),
            loadingOutfitIds = emptySet(),
            failedOutfitIds = emptySet(),
        )
        assertEquals(emptyList<UUID>(), loadedOnly)
    }

    @Test
    fun outfitsScreenEvictedExpandedCardShowsLoadingInsteadOfEmptyAndRestoresOnReload() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val emptyMsg = app.getString(R.string.outfits_empty_contents)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
        setSessionInventory(host.session, sampleInventoryState())

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsAppearanceScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Scroll to outfit A, expand it, and confirm its initial item is rendered.
        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("outfit_expand_$outfitAId"))
        val _ = composeRule.onNodeWithTag("outfit_expand_$outfitAId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNode(hasScrollToNodeAction())
            .performScrollToNode(hasTestTag("outfit_contents_$outfitAId"))
        val _ = composeRule.onNodeWithTag("outfit_contents_$outfitAId").assertExists()
        val _ = composeRule.onNode(hasText("Cyber Trench Coat")).assertExists()

        // Evict outfitAId from inv.loaded (e.g., partial failure or external invalidation).
        composeRule.runOnUiThread {
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitBId),
                ),
            )
        }
        composeRule.waitForIdle()

        // Must show loading indicator, NEVER the empty outfit message.
        val _ = composeRule.onNodeWithTag("outfit_contents_loading_$outfitAId").assertExists()
        composeRule.onNode(hasText(emptyMsg)).assertDoesNotExist()

        // Repopulate outfitAId with updated items -> card immediately displays updated contents.
        composeRule.runOnUiThread {
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = listOf(jacketLink, bootsLink),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitAId, outfitBId),
                ),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("outfit_contents_loading_$outfitAId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("outfit_contents_$outfitAId").assertExists()
        val _ = composeRule.onNode(hasText("Neon Combat Boots")).assertExists()
    }

    @Test
    fun outfitLookbookSheetEvictedExpandedCardShowsLoadingInsteadOfEmptyAndRestoresOnReload() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val emptyMsg = app.getString(R.string.outfits_empty_contents)
        setSessionInventory(host.session, sampleInventoryState())

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookSheet(
                        host = host,
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lookbook_outfit_expand_$outfitAId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("lookbook_outfit_contents_$outfitAId").assertIsDisplayed()

        // Evict outfitAId from inv.loaded.
        composeRule.runOnUiThread {
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitBId),
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lookbook_outfit_contents_loading_$outfitAId").assertIsDisplayed()
        composeRule.onNode(hasText(emptyMsg)).assertDoesNotExist()

        // Repopulate outfitAId -> updated contents appear.
        composeRule.runOnUiThread {
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = listOf(jacketLink, bootsLink),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitAId, outfitBId),
                ),
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("lookbook_outfit_contents_loading_$outfitAId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("lookbook_outfit_contents_$outfitAId").assertIsDisplayed()
        val _ = composeRule.onNode(hasText("Neon Combat Boots")).assertExists()
    }

    @Test
    fun outfitsScreenShowsInlineErrorAndRetryAfterExpandFetchFailureAndRecoversOnLoad() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val failingHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val prevHttp = swapSessionHttp(host.session, failingHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitBId),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Expanding an unloaded folder while connected with a failing cap shows inline error + Retry.
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_expand_$outfitAId"))
            val _ = composeRule.onNodeWithTag("outfit_expand_$outfitAId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNode(hasScrollToNodeAction())
                        .performScrollToNode(hasTestTag("outfit_contents_error_$outfitAId"))
                    true
                }.getOrDefault(false)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("outfit_contents_loading_$outfitAId").assertDoesNotExist()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_contents_error_$outfitAId"))
            val _ = composeRule.onNodeWithTag("outfit_contents_error_$outfitAId").assertExists()
            val _ = composeRule.onNodeWithTag("outfit_contents_retry_$outfitAId")
                .assertExists()
                .assertIsEnabled()

            // Once the folder finishes loading, the error clears and outfit items appear.
            composeRule.runOnUiThread {
                setSessionInventory(
                    host.session,
                    sampleInventoryState(
                        outfitAItems = listOf(jacketLink, bootsLink),
                        loaded = setOf(rootId, cofId, myOutfitsId, outfitAId, outfitBId),
                    ),
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("outfit_contents_error_$outfitAId").assertDoesNotExist()
            composeRule.onNodeWithTag("outfit_contents_retry_$outfitAId").assertDoesNotExist()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_contents_$outfitAId"))
            val _ = composeRule.onNodeWithTag("outfit_contents_$outfitAId").assertExists()
            val _ = composeRule.onNode(hasText("Neon Combat Boots")).assertExists()
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun outfitLookbookSheetShowsInlineErrorFormatsUserFacingErrorAndRecoversOnLoad() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val failingHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val prevHttp = swapSessionHttp(host.session, failingHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitBId),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitLookbookSheet(
                            host = host,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Expanding an unloaded folder while connected with a failing cap records the failure in failedOutfitIds.
            val _ = composeRule.onNodeWithTag("lookbook_outfit_expand_$outfitAId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("lookbook_outfit_contents_error_$outfitAId").assertExists()
                    true
                }.getOrDefault(false)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("lookbook_outfit_contents_loading_$outfitAId").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("lookbook_outfit_contents_error_$outfitAId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("lookbook_outfit_contents_retry_$outfitAId")
                .assertIsDisplayed()
                .assertIsEnabled()
            val _ = composeRule.onNodeWithTag("outfit_lookbook_status_banner").assertIsDisplayed()

            // Once folder contents load, the inline error clears and outfit items appear.
            composeRule.runOnUiThread {
                setSessionInventory(
                    host.session,
                    sampleInventoryState(
                        outfitAItems = listOf(jacketLink, bootsLink),
                        loaded = setOf(rootId, cofId, myOutfitsId, outfitAId, outfitBId),
                    ),
                )
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("lookbook_outfit_contents_error_$outfitAId").assertDoesNotExist()
            composeRule.onNodeWithTag("lookbook_outfit_contents_retry_$outfitAId").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("lookbook_outfit_contents_$outfitAId").assertExists()
            val _ = composeRule.onNode(hasText("Neon Combat Boots")).assertExists()
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun outfitsScreenOfflineEntryDoesNotFetchAndLoadsFoldersOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val requestedBodies = CopyOnWriteArrayList<String>()
        val recordingHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                requestedBodies.add(text)
                val ids = listOf(cofId, myOutfitsId, outfitAId, outfitBId).filter {
                    text.contains(it.toString(), ignoreCase = true)
                }
                return folderDescendentsResponse(ids)
            }
        }
        val prevHttp = swapSessionHttp(host.session, recordingHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            assertTrue("Offline entry must not trigger folder fetches", requestedBodies.isEmpty())

            // Reconnecting automatically triggers the initial COF and My Outfits load.
            composeRule.runOnUiThread {
                setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                cofId in host.session.inventory.value.loaded && myOutfitsId in host.session.inventory.value.loaded
            }
            assertTrue(
                "Reconnect must fetch COF and My Outfits",
                requestedBodies.any {
                    it.contains(cofId.toString(), ignoreCase = true) &&
                        it.contains(myOutfitsId.toString(), ignoreCase = true)
                },
            )
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun outfitsScreenOfflineExpandDoesNotMarkFailedAndLoadsOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val requestedBodies = CopyOnWriteArrayList<String>()
        val recordingHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                requestedBodies.add(text)
                val ids = listOf(cofId, myOutfitsId, outfitAId, outfitBId).filter {
                    text.contains(it.toString(), ignoreCase = true)
                }
                return folderDescendentsResponse(ids)
            }
        }
        val prevHttp = swapSessionHttp(host.session, recordingHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitBId),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Expanding an unloaded folder offline keeps it in loading state without marking it failed.
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_expand_$outfitAId"))
            val _ = composeRule.onNodeWithTag("outfit_expand_$outfitAId").performClick()
            composeRule.waitForIdle()

            assertTrue("Offline expand must not attempt a network fetch", requestedBodies.isEmpty())
            composeRule.onNodeWithTag("outfit_contents_error_$outfitAId").assertDoesNotExist()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_contents_loading_$outfitAId"))
            val _ = composeRule.onNodeWithTag("outfit_contents_loading_$outfitAId").assertExists()

            // Reconnecting automatically loads the expanded outfit folder.
            composeRule.runOnUiThread {
                setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                outfitAId in host.session.inventory.value.loaded
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("outfit_contents_loading_$outfitAId").assertDoesNotExist()
            composeRule.onNodeWithTag("outfit_contents_error_$outfitAId").assertDoesNotExist()
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun outfitLookbookSheetOfflineExpandDoesNotMarkFailedAndLoadsOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val requestedBodies = CopyOnWriteArrayList<String>()
        val recordingHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                requestedBodies.add(text)
                val ids = listOf(cofId, myOutfitsId, outfitAId, outfitBId).filter {
                    text.contains(it.toString(), ignoreCase = true)
                }
                return folderDescendentsResponse(ids)
            }
        }
        val prevHttp = swapSessionHttp(host.session, recordingHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitBId),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitLookbookSheet(
                            host = host,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Expanding an unloaded folder offline stays in loading state with no error banner.
            val _ = composeRule.onNodeWithTag("lookbook_outfit_expand_$outfitAId").performClick()
            composeRule.waitForIdle()

            assertTrue("Offline expand in Lookbook must not attempt a network fetch", requestedBodies.isEmpty())
            composeRule.onNodeWithTag("lookbook_outfit_contents_error_$outfitAId").assertDoesNotExist()
            composeRule.onNodeWithTag("outfit_lookbook_status_banner").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("lookbook_outfit_contents_loading_$outfitAId").assertIsDisplayed()

            // Reconnecting automatically loads the expanded outfit folder.
            composeRule.runOnUiThread {
                setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                outfitAId in host.session.inventory.value.loaded
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("lookbook_outfit_contents_loading_$outfitAId").assertDoesNotExist()
            composeRule.onNodeWithTag("lookbook_outfit_contents_error_$outfitAId").assertDoesNotExist()
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun overlappingSavedOutfitFolderFetchesClearSpinnersIndependently() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val gates = ConcurrentHashMap<UUID, CompletableDeferred<HttpResponse>>().apply {
            put(outfitAId, CompletableDeferred())
            put(outfitBId, CompletableDeferred())
        }
        val started = ConcurrentHashMap<UUID, CompletableDeferred<Unit>>().apply {
            put(outfitAId, CompletableDeferred())
            put(outfitBId, CompletableDeferred())
        }
        val gatedHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                val targetId = when {
                    text.contains(outfitAId.toString(), ignoreCase = true) -> outfitAId
                    text.contains(outfitBId.toString(), ignoreCase = true) -> outfitBId
                    else -> null
                }
                if (targetId != null) {
                    val _ = started[targetId]?.complete(Unit)
                    return gates[targetId]!!.await()
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        val prevHttp = swapSessionHttp(host.session, gatedHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitBId),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Expand folder A -> fetch A starts and shows spinner A.
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_expand_$outfitAId"))
            val _ = composeRule.onNodeWithTag("outfit_expand_$outfitAId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { started[outfitAId]!!.isCompleted }
            composeRule.waitForIdle()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_contents_loading_$outfitAId"))
            val _ = composeRule.onNodeWithTag("outfit_contents_loading_$outfitAId").assertExists()

            // While fetch A is still in flight, evict and expand folder B -> fetch B starts independently and shows spinner B.
            composeRule.runOnUiThread {
                setSessionInventory(
                    host.session,
                    sampleInventoryState(
                        outfitAItems = emptyList(),
                        loaded = setOf(rootId, cofId, myOutfitsId),
                    ),
                )
            }
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_expand_$outfitBId"))
            val _ = composeRule.onNodeWithTag("outfit_expand_$outfitBId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { started[outfitBId]!!.isCompleted }
            composeRule.waitForIdle()
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_contents_loading_$outfitBId"))
            val _ = composeRule.onNodeWithTag("outfit_contents_loading_$outfitBId").assertExists()

            // Complete fetch A first -> spinner A clears while spinner B stays visible.
            val _ = gates[outfitAId]!!.complete(emptyFolderDescendentsResponse(outfitAId))
            composeRule.waitUntil(timeoutMillis = 5_000) {
                outfitAId in host.session.inventory.value.loaded
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("outfit_contents_loading_$outfitAId").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("outfit_contents_loading_$outfitBId").assertExists()

            // Complete fetch B second -> spinner B clears too (neither spinner is stuck).
            val _ = gates[outfitBId]!!.complete(emptyFolderDescendentsResponse(outfitBId))
            composeRule.waitUntil(timeoutMillis = 5_000) {
                outfitBId in host.session.inventory.value.loaded
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("outfit_contents_loading_$outfitAId").assertDoesNotExist()
            composeRule.onNodeWithTag("outfit_contents_loading_$outfitBId").assertDoesNotExist()
        } finally {
            gates.values.forEach { it.cancel() }
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun switchingFromSavedToWornDoesNotCancelInFlightWearAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val wearFetchStarted = CompletableDeferred<Unit>()
        val wearFetchGate = CompletableDeferred<HttpResponse>()
        val wearFetchCancelled = AtomicBoolean(false)
        val wearFetchCompleted = AtomicBoolean(false)

        val gatedHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = wearFetchStarted.complete(Unit)
                return try {
                    val response = wearFetchGate.await()
                    wearFetchCompleted.set(true)
                    response
                } catch (e: CancellationException) {
                    wearFetchCancelled.set(true)
                    throw e
                }
            }
        }

        val prevHttp = swapSessionHttp(host.session, gatedHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        val dummyCircuitScope = CoroutineScope(SupervisorJob())
        val dummyCircuit = Circuit(dummyCircuitScope, InetSocketAddress(InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)), 12035))
        val prevCircuit = setSessionCircuit(host.session, dummyCircuit)
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(
                host.session,
                sampleInventoryState(
                    outfitAItems = emptyList(),
                    loaded = setOf(rootId, cofId, myOutfitsId, outfitBId),
                ),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            // Tap Wear on unloaded outfit A -> wearOutfitFolderResult suspends fetching outfitAId.
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("outfit_wear_$outfitAId"))
            val _ = composeRule.onNodeWithTag("outfit_wear_$outfitAId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) { wearFetchStarted.isCompleted }

            // Switch from Saved tab to Worn tab while Wear is still in flight.
            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "outfits")
            }
            composeRule.waitForIdle()

            assertFalse(
                "Switching from Saved to Worn must NOT cancel an in-flight Wear action",
                wearFetchCancelled.get(),
            )
            assertEquals(
                "In-flight Wear operation must remain active after switching to Worn",
                outfitAId,
                host.session.activeOutfitOperationFolderId.value,
            )

            // Release the fetch -> Wear completes cleanly on parent scope without cancellation.
            val _ = wearFetchGate.complete(emptyFolderDescendentsResponse(outfitAId))
            composeRule.waitUntil(timeoutMillis = 5_000) {
                wearFetchCompleted.get() && host.session.activeOutfitOperationFolderId.value == null
            }
            assertFalse("Wear action must finish without cancellation", wearFetchCancelled.get())
            assertTrue("Wear fetch must have completed", wearFetchCompleted.get())
        } finally {
            wearFetchGate.cancel()
            val _ = setSessionCircuit(host.session, prevCircuit)
            dummyCircuit.close()
            dummyCircuitScope.cancel()
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    private fun multiOutfitInventoryState(
        outfitFolders: List<InventoryFolder>,
        loaded: Set<UUID> = setOf(rootId, cofId, myOutfitsId),
    ): InventoryState {
        val root = InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1)
        val cof = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val myOutfits = InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1)
        val folders = buildMap {
            put(rootId, root)
            put(cofId, cof)
            put(myOutfitsId, myOutfits)
            for (folder in outfitFolders) {
                put(folder.id, folder)
            }
        }
        return InventoryState(
            rootId = rootId,
            folders = folders,
            items = mapOf(
                rootId to listOf(jacketTarget, bootsTarget),
                cofId to emptyList(),
            ),
            loaded = loaded,
        )
    }

    private fun multiFolderDescendentsResponse(
        folders: List<Map<String, Any>>,
    ): HttpResponse = HttpResponse(200, Llsd.toXml(mapOf("folders" to folders)).toByteArray())

    @Test
    fun prefetchCompletesAllSavedOutfitFoldersAcrossIncrementalLoadedEmissions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val outfitFolders = (1..10).map { idx ->
            InventoryFolder(
                id = UUID.fromString("00000000-0000-4000-8000-0000000008%02d".format(idx)),
                parentId = myOutfitsId,
                name = "Outfit %02d".format(idx),
                typeDefault = 47,
                version = 1,
            )
        }
        val outfitIds = outfitFolders.map { it.id }
        val requestedIds = CopyOnWriteArrayList<UUID>()
        val requestedBatches = CopyOnWriteArrayList<List<UUID>>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                val matchedIds = outfitIds.filter { text.contains(it.toString(), ignoreCase = true) }
                if (matchedIds.isNotEmpty()) {
                    val _ = requestedBatches.add(matchedIds)
                    val _ = requestedIds.addAll(matchedIds)
                    return folderDescendentsResponse(matchedIds)
                }
                return HttpResponse(404, ByteArray(0))
            }
        }

        val prevHttp = swapSessionHttp(host.session, fakeHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(host.session, multiOutfitInventoryState(outfitFolders))

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                val loaded = host.session.inventory.value.loaded
                outfitIds.all { it in loaded }
            }
            composeRule.waitForIdle()

            assertEquals(
                "10 unloaded saved outfit folders must complete in 2 batched POST requests (8 + 2)",
                listOf(SAVED_OUTFIT_PREFETCH_BATCH_SIZE, outfitIds.size - SAVED_OUTFIT_PREFETCH_BATCH_SIZE),
                requestedBatches.map { it.size },
            )
            assertEquals(
                "All 10 saved outfit folders across both prefetch batches must be fetched without self-cancellation",
                outfitIds.toSet(),
                requestedIds.toSet(),
            )
            assertEquals(
                "Each unloaded saved outfit folder must be fetched exactly once",
                outfitIds.size,
                requestedIds.size,
            )
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun disconnectDuringPrefetchCancelsActiveJobWithoutSkippingUnstartedFolders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val outfitFolders = (1..10).map { idx ->
            InventoryFolder(
                id = UUID.fromString("00000000-0000-4000-8000-0000000009%02d".format(idx)),
                parentId = myOutfitsId,
                name = "Disconnect Outfit %02d".format(idx),
                typeDefault = 47,
                version = 1,
            )
        }
        val outfitIds = outfitFolders.map { it.id }
        val wave1Ids = outfitIds.take(SAVED_OUTFIT_PREFETCH_BATCH_SIZE).toSet()
        val wave2Ids = outfitIds.drop(SAVED_OUTFIT_PREFETCH_BATCH_SIZE)

        val firstFetchStarted = CompletableDeferred<Unit>()
        val firstFetchGate = CompletableDeferred<HttpResponse>()
        val firstFetchCancelled = AtomicBoolean(false)
        val allowImmediateResponses = AtomicBoolean(false)
        val requestedIds = CopyOnWriteArrayList<UUID>()

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                val matchedIds = outfitIds.filter { text.contains(it.toString(), ignoreCase = true) }
                if (matchedIds.isEmpty()) return HttpResponse(404, ByteArray(0))
                val _ = requestedIds.addAll(matchedIds)
                if (matchedIds.any { it in wave1Ids } && !allowImmediateResponses.get()) {
                    val _ = firstFetchStarted.complete(Unit)
                    return try {
                        firstFetchGate.await()
                    } catch (e: CancellationException) {
                        firstFetchCancelled.set(true)
                        throw e
                    }
                }
                return folderDescendentsResponse(matchedIds)
            }
        }

        val prevHttp = swapSessionHttp(host.session, fakeHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(host.session, multiOutfitInventoryState(outfitFolders))

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }
            composeRule.waitUntil(timeoutMillis = 5_000) { firstFetchStarted.isCompleted }

            // Disconnect while wave 1 is still in flight -> active prefetch job must cancel before wave 2 starts.
            composeRule.runOnUiThread {
                setSessionConnectionState(host.session, ConnectionState.RECONNECTING)
            }
            composeRule.waitUntil(timeoutMillis = 5_000) { firstFetchCancelled.get() }
            composeRule.waitForIdle()

            assertTrue(
                "Wave 2 folders must not be fetched after disconnect",
                wave2Ids.none { it in requestedIds },
            )

            // Reconnect -> both waves must be fetched and all 10 folders loaded.
            allowImmediateResponses.set(true)
            composeRule.runOnUiThread {
                setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            }
            composeRule.waitUntil(timeoutMillis = 5_000) {
                val loaded = host.session.inventory.value.loaded
                outfitIds.all { it in loaded }
            }
            composeRule.waitForIdle()

            assertTrue(
                "All 10 saved outfit folders must load after reconnect",
                outfitIds.all { it in host.session.inventory.value.loaded },
            )
        } finally {
            firstFetchGate.cancel()
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun manualRefreshResetsAttemptedPrefetchIdsAndRetriesFailedFolder() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val outfitA = InventoryFolder(outfitAId, myOutfitsId, "Cyber Streetwear", 47, 1)
        val outfitB = InventoryFolder(outfitBId, myOutfitsId, "Formal Evening", 47, 1)
        val outfitFolders = listOf(outfitA, outfitB)

        val failOutfitA = AtomicBoolean(true)
        val outfitAAttempts = AtomicInteger(0)

        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.decodeToString()
                val matchedOutfitIds = listOf(outfitAId, outfitBId).filter {
                    text.contains(it.toString(), ignoreCase = true)
                }
                if (matchedOutfitIds.isNotEmpty()) {
                    if (outfitAId in matchedOutfitIds) {
                        val _ = outfitAAttempts.incrementAndGet()
                    }
                    if (failOutfitA.get() && outfitAId in matchedOutfitIds) {
                        val healthyIds = matchedOutfitIds.filter { it != outfitAId }
                        return if (healthyIds.isNotEmpty()) {
                            // Partial batch response: simulator omits failing outfitA while returning outfitB.
                            folderDescendentsResponse(healthyIds)
                        } else {
                            // Individual retry for omitted outfitA fails with HTTP 500.
                            HttpResponse(500, ByteArray(0))
                        }
                    }
                    return folderDescendentsResponse(matchedOutfitIds)
                }
                val refreshFolders = buildList<Map<String, Any>> {
                    if (text.contains(cofId.toString(), ignoreCase = true)) {
                        add(
                            mapOf(
                                "folder_id" to cofId,
                                "version" to 1,
                                "descendents" to 0,
                                "categories" to emptyList<Any>(),
                                "items" to emptyList<Any>(),
                            ),
                        )
                    }
                    if (text.contains(myOutfitsId.toString(), ignoreCase = true)) {
                        add(
                            mapOf(
                                "folder_id" to myOutfitsId,
                                "version" to 1,
                                "descendents" to outfitFolders.size,
                                "categories" to outfitFolders.map { folder ->
                                    mapOf(
                                        "category_id" to folder.id,
                                        "parent_id" to myOutfitsId,
                                        "name" to folder.name,
                                        "type_default" to folder.typeDefault,
                                        "version" to folder.version,
                                    )
                                },
                                "items" to emptyList<Any>(),
                            ),
                        )
                    }
                }
                return if (refreshFolders.isNotEmpty()) {
                    multiFolderDescendentsResponse(refreshFolders)
                } else {
                    HttpResponse(404, ByteArray(0))
                }
            }
        }

        val prevHttp = swapSessionHttp(host.session, fakeHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")
            setSessionConnectionState(host.session, ConnectionState.CONNECTED)
            setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
            setSessionInventory(host.session, multiOutfitInventoryState(outfitFolders))

            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        OutfitsAppearanceScreen(host = host)
                    }
                }
            }

            // First pass: outfitA fails (HTTP 500) while outfitB still completes in the same batch.
            composeRule.waitUntil(timeoutMillis = 5_000) {
                outfitAAttempts.get() >= 1 && outfitBId in host.session.inventory.value.loaded
            }
            composeRule.waitForIdle()
            assertFalse("Failed outfitA must remain unloaded before manual refresh", outfitAId in host.session.inventory.value.loaded)
            val attemptsBeforeRefresh = outfitAAttempts.get()

            // Allow outfitA to succeed and trigger manual refresh -> attemptedPrefetchOutfitIds clears and retries outfitA.
            failOutfitA.set(false)
            val _ = composeRule.onNodeWithTag("outfits_refresh_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                outfitAId in host.session.inventory.value.loaded
            }
            composeRule.waitForIdle()

            assertTrue("Manual refresh must retry failed outfitA prefetch", outfitAAttempts.get() > attemptsBeforeRefresh)
            assertTrue("outfitA must be loaded after manual refresh retry", outfitAId in host.session.inventory.value.loaded)
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }
}
