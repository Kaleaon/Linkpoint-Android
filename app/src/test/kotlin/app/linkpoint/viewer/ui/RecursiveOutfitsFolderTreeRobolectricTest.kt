package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
class RecursiveOutfitsFolderTreeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun withInventoryState(session: ViewerSession, state: InventoryState, block: () -> Unit) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        val previous = flow.value
        try {
            flow.value = state
            block()
        } finally {
            flow.value = previous
        }
    }

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000007001")
    private val cofId = UUID.fromString("00000000-0000-4000-8000-000000007002")
    private val myOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000007003")
    private val formalCatId = UUID.fromString("00000000-0000-4000-8000-000000007004")
    private val eveningCatId = UUID.fromString("00000000-0000-4000-8000-000000007005")
    private val rootOutfitId = UUID.fromString("00000000-0000-4000-8000-000000007006")
    private val galaOutfitId = UUID.fromString("00000000-0000-4000-8000-000000007007")
    private val legacyOutfitId = UUID.fromString("00000000-0000-4000-8000-000000007008")
    private val refreshedEveningOutfitId = UUID.fromString("00000000-0000-4000-8000-000000007009")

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

    private fun swapSessionHttp(session: ViewerSession, newHttp: Http): Http {
        val field = ViewerSession::class.java.getDeclaredField("http")
        field.isAccessible = true
        val prev = field.get(session) as Http
        field.set(session, newHttp)
        return prev
    }

    private fun parseRequestedFolderIds(body: ByteArray): List<UUID> {
        val parsed = Llsd.parseXml(body) as? Map<*, *> ?: return emptyList()
        val folders = parsed["folders"] as? List<*> ?: return emptyList()
        return folders.mapNotNull { entry ->
            (entry as? Map<*, *>)?.get("folder_id") as? UUID
        }
    }

    private fun nestedRefreshResponse(requestedIds: List<UUID>): HttpResponse {
        val folderEntries = requestedIds.map { folderId ->
            val categories = when (folderId) {
                myOutfitsId -> listOf(
                    mapOf("folder_id" to formalCatId, "parent_id" to myOutfitsId, "name" to "Formal", "type_default" to -1, "version" to 2),
                    mapOf("folder_id" to rootOutfitId, "parent_id" to myOutfitsId, "name" to "Daily Casual", "type_default" to 47, "version" to 2),
                )

                formalCatId -> listOf(
                    mapOf("folder_id" to eveningCatId, "parent_id" to formalCatId, "name" to "Evening", "type_default" to -1, "version" to 2),
                    mapOf("folder_id" to legacyOutfitId, "parent_id" to formalCatId, "name" to "Legacy Tuxedo", "type_default" to -1, "version" to 2),
                )

                eveningCatId -> listOf(
                    mapOf("folder_id" to galaOutfitId, "parent_id" to eveningCatId, "name" to "Gala Velvet Gown", "type_default" to 47, "version" to 2),
                    mapOf("folder_id" to refreshedEveningOutfitId, "parent_id" to eveningCatId, "name" to "Midnight Satin Gown", "type_default" to 47, "version" to 2),
                )

                else -> emptyList()
            }
            mapOf(
                "folder_id" to folderId,
                "version" to 2,
                "descendents" to categories.size,
                "categories" to categories,
                "items" to emptyList<Any>(),
            )
        }
        return HttpResponse(200, Llsd.toXml(mapOf("folders" to folderEntries)).toByteArray())
    }

    private fun buildNestedInventoryState(): InventoryState {
        val legacyItems = (1..4).map { idx ->
            InventoryItem(
                id = UUID.fromString("00000000-0000-4000-8000-00000000710$idx"),
                parentId = legacyOutfitId,
                name = "Legacy Piece $idx",
                description = "",
                assetType = 24,
                invType = 18,
                assetId = UUID.randomUUID(),
            )
        }
        return InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                myOutfitsId to InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                formalCatId to InventoryFolder(formalCatId, myOutfitsId, "Formal", -1, 1),
                eveningCatId to InventoryFolder(eveningCatId, formalCatId, "Evening", -1, 1),
                rootOutfitId to InventoryFolder(rootOutfitId, myOutfitsId, "Daily Casual", 47, 1),
                galaOutfitId to InventoryFolder(galaOutfitId, eveningCatId, "Gala Velvet Gown", 47, 1),
                legacyOutfitId to InventoryFolder(legacyOutfitId, formalCatId, "Legacy Tuxedo", -1, 1),
            ),
            items = mapOf(
                legacyOutfitId to legacyItems,
            ),
            loaded = setOf(cofId, myOutfitsId, formalCatId, eveningCatId, rootOutfitId, galaOutfitId, legacyOutfitId),
        )
    }

    @Test
    fun savedTabShowsCategoryFoldersWithoutWearButtonsAndNavigatesBreadcrumbs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nestedState = buildNestedInventoryState()
        withInventoryState(app.host.session, nestedState) {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsAppearanceScreen(host = app.host)
                }
            }
            composeRule.waitForIdle()

            // Root view shows Formal category folder card (no Wear button) and direct root outfit.
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_category_folder_$formalCatId"))
            val _ = composeRule.onNodeWithTag("outfits_category_folder_$formalCatId").assertIsDisplayed()
            assertEquals(0, composeRule.onAllNodesWithTag("outfit_wear_$formalCatId").fetchSemanticsNodes().size)
            val _ = composeRule.onNodeWithTag("outfits_category_count_$formalCatId", useUnmergedTree = true)
                .assertTextContains("2", substring = true)

            // Tap Formal -> breadcrumb appears and shows Evening subfolder + Legacy Tuxedo wearable outfit.
            val _ = composeRule.onNodeWithTag("outfits_category_folder_$formalCatId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_breadcrumb_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("outfits_category_folder_$eveningCatId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfit_card_$legacyOutfitId"))
            val _ = composeRule.onNodeWithTag("outfit_card_$legacyOutfitId").assertIsDisplayed()

            // Tap Evening -> reveals Gala Velvet Gown with Wear button.
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_category_folder_$eveningCatId"))
            val _ = composeRule.onNodeWithTag("outfits_category_folder_$eveningCatId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfit_card_$galaOutfitId"))
            val _ = composeRule.onNodeWithTag("outfit_card_$galaOutfitId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("outfit_wear_$galaOutfitId").assertIsDisplayed()

            // Step up one level via breadcrumb back button -> returns to Formal.
            val _ = composeRule.onNodeWithTag("outfits_content_grid")
                .performScrollToNode(hasTestTag("outfits_breadcrumb_back"))
            val _ = composeRule.onNodeWithTag("outfits_breadcrumb_back").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfits_category_folder_$eveningCatId").assertIsDisplayed()
        }
    }

    @Test
    fun lookbookSheetSupportsCategoryNavigationAndRecursiveSearchWithFolderPath() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val nestedState = buildNestedInventoryState()
        withInventoryState(app.host.session, nestedState) {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitLookbookSheet(
                        host = app.host,
                        onClose = {},
                        embeddedInSheet = true,
                    )
                }
            }
            composeRule.waitForIdle()

            // Filter chip "All (3)" counts all 3 wearable outfits (excluding the 2 category folders).
            val _ = composeRule.onNodeWithTag("outfit_lookbook_filter_all").assertTextContains("3", substring = true)
            val _ = composeRule.onNodeWithTag("outfit_lookbook_category_folder_$formalCatId").assertIsDisplayed()

            // Search "Gala" from root finds nested Gala Velvet Gown and shows its folder path subtitle.
            val _ = composeRule.onNodeWithTag("outfit_lookbook_search_toggle").performClick()
            composeRule.onNodeWithTag("outfit_lookbook_search_field").performTextInput("Gala")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("lookbook_outfit_card_$galaOutfitId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("lookbook_outfit_folder_path_$galaOutfitId", useUnmergedTree = true)
                .assertTextContains("Formal / Evening", substring = true)

            // Clearing search restores root browse view with Formal folder card.
            val _ = composeRule.onNodeWithTag("outfit_lookbook_search_clear").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("outfit_lookbook_category_folder_$formalCatId").assertIsDisplayed()
        }
    }

    @Test
    fun secondaryConsumersReportRecursiveWearableOutfitsAndExcludeCategories() {
        val nestedState = buildNestedInventoryState()

        // Routine outfit options (also used by EventReminderDialog) include nested wearable outfits only.
        val routineOptions = buildRoutineOutfitOptions(
            inventory = nestedState,
            myOutfitsId = myOutfitsId,
            locale = Locale.US,
        )
        assertEquals(
            listOf("Daily Casual", "Gala Velvet Gown", "Legacy Tuxedo"),
            routineOptions.map { it.name },
        )

        // More screen Outfits tile badge counts all 3 wearable outfits, excluding Formal & Evening categories.
        var badgeCount = -1
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val model = buildMetroMoreTileModel(
                    screen = MoreScreen.OUTFITS,
                    unreadNotifications = 0,
                    unreadGroupNotices = 0,
                    regionName = null,
                    formattedBalance = "L$0",
                    inventory = nestedState,
                    onClick = {},
                )
                badgeCount = model.badgeCount
            }
        }
        composeRule.waitForIdle()
        assertEquals(3, badgeCount)
        assertTrue(ConnectionState.DISCONNECTED != ConnectionState.CONNECTED)
    }

    @Test
    fun savedTabManualRefreshInNestedCategoryFetchesBreadcrumbsAndExpandedOutfits() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val requestedBatches = CopyOnWriteArrayList<List<UUID>>()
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
                val ids = parseRequestedFolderIds(body)
                requestedBatches.add(ids)
                return nestedRefreshResponse(ids)
            }
        }
        val prevHttp = swapSessionHttp(host.session, recordingHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            withInventoryState(host.session, buildNestedInventoryState()) {
                setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
                setSessionConnectionState(host.session, ConnectionState.CONNECTED)
                host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "saved")

                composeRule.setContent {
                    CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                        LinkpointTheme(palette = Palettes.ALL.first()) {
                            OutfitsAppearanceScreen(host = host)
                        }
                    }
                }
                composeRule.waitForIdle()

                // Navigate into Formal -> Evening and expand Gala Velvet Gown.
                val _ = composeRule.onNodeWithTag("outfits_content_grid")
                    .performScrollToNode(hasTestTag("outfits_category_folder_$formalCatId"))
                val _ = composeRule.onNodeWithTag("outfits_category_folder_$formalCatId").performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("outfits_content_grid")
                    .performScrollToNode(hasTestTag("outfits_category_folder_$eveningCatId"))
                val _ = composeRule.onNodeWithTag("outfits_category_folder_$eveningCatId").performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("outfits_content_grid")
                    .performScrollToNode(hasTestTag("outfit_expand_$galaOutfitId"))
                val _ = composeRule.onNodeWithTag("outfit_expand_$galaOutfitId").performClick()
                composeRule.waitForIdle()

                requestedBatches.clear()

                // Tap hero refresh button -> fetches COF, My Outfits, Formal, Evening, and expanded Gala outfit in one batch.
                val _ = composeRule.onNodeWithTag("outfits_content_grid")
                    .performScrollToNode(hasTestTag("outfits_refresh_button"))
                val _ = composeRule.onNodeWithTag("outfits_refresh_button").performClick()
                composeRule.waitUntil(timeoutMillis = 5_000) { requestedBatches.isNotEmpty() }
                composeRule.waitForIdle()

                assertEquals(
                    listOf(cofId, myOutfitsId, formalCatId, eveningCatId, galaOutfitId),
                    requestedBatches.first(),
                )
                val _ = composeRule.onNodeWithTag("outfits_content_grid")
                    .performScrollToNode(hasTestTag("outfit_card_$refreshedEveningOutfitId"))
                val _ = composeRule.onNodeWithTag("outfit_card_$refreshedEveningOutfitId").assertIsDisplayed()
            }
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }

    @Test
    fun lookbookManualRefreshInNestedCategoryFetchesBreadcrumbsAndExpandedOutfits() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val requestedBatches = CopyOnWriteArrayList<List<UUID>>()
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
                val ids = parseRequestedFolderIds(body)
                requestedBatches.add(ids)
                return nestedRefreshResponse(ids)
            }
        }
        val prevHttp = swapSessionHttp(host.session, recordingHttp)
        val prevAgentId = setSessionAgentId(host.session, UUID.fromString("00000000-0000-4000-8000-000000000099"))
        try {
            withInventoryState(host.session, buildNestedInventoryState()) {
                setSessionCapabilities(host.session, mapOf("FetchInventoryDescendents2" to "https://sim.test/fetch-inv"))
                setSessionConnectionState(host.session, ConnectionState.CONNECTED)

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

                // Navigate into Formal -> Evening and expand Gala Velvet Gown.
                val _ = composeRule.onNodeWithTag("outfit_lookbook_category_folder_$formalCatId").performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("outfit_lookbook_category_folder_$eveningCatId").performClick()
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("lookbook_outfit_expand_$galaOutfitId").performClick()
                composeRule.waitForIdle()

                requestedBatches.clear()

                // Tap Lookbook refresh button -> fetches COF, My Outfits, Formal, Evening, and expanded Gala outfit in one batch.
                val _ = composeRule.onNodeWithTag("outfit_lookbook_refresh").performClick()
                composeRule.waitUntil(timeoutMillis = 5_000) { requestedBatches.isNotEmpty() }
                composeRule.waitForIdle()

                assertEquals(
                    listOf(listOf(cofId, myOutfitsId, formalCatId, eveningCatId, galaOutfitId)),
                    requestedBatches.toList(),
                )
                val _ = composeRule.onNodeWithTag("lookbook_outfit_card_$refreshedEveningOutfitId").assertIsDisplayed()
            }
        } finally {
            val _ = setSessionAgentId(host.session, prevAgentId)
            val _ = swapSessionHttp(host.session, prevHttp)
            setSessionCapabilities(host.session, emptyMap())
            setSessionConnectionState(host.session, ConnectionState.DISCONNECTED)
        }
    }
}
