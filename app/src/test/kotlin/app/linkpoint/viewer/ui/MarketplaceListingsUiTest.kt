package app.linkpoint.viewer.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.DirectDeliveryError
import app.linkpoint.core.inventory.DirectDeliveryHttpResponse
import app.linkpoint.core.inventory.DirectDeliveryTransport
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class MarketplaceListingsUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val mktRootId = UUID.fromString("00000000-0000-4000-8000-000000000053")
    private val jacketFolderId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val jacketVersionId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val katanaFolderId = UUID.fromString("00000000-0000-4000-8000-000000000201")
    private val katanaVersionId = UUID.fromString("00000000-0000-4000-8000-000000000202")
    private val katanaStockId = UUID.fromString("00000000-0000-4000-8000-000000000203")
    private val draftFolderId = UUID.fromString("00000000-0000-4000-8000-000000000301")
    private val draftVersionId = UUID.fromString("00000000-0000-4000-8000-000000000302")

    private fun sampleInventoryState(): InventoryState {
        val stockItems = (1..3).map { idx ->
            InventoryItem(
                id = UUID.fromString("20000000-0000-4000-8000-00000000000$idx"),
                parentId = katanaStockId,
                name = "Neon Katana #$idx",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            )
        }
        return InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                jacketFolderId to InventoryFolder(jacketFolderId, mktRootId, "Cyber Jacket v2.1 (FATPACK)", -1, 1),
                jacketVersionId to InventoryFolder(jacketVersionId, jacketFolderId, "v2.1", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                katanaFolderId to InventoryFolder(katanaFolderId, mktRootId, "Neon Katana (No-Copy)", -1, 1),
                katanaVersionId to InventoryFolder(katanaVersionId, katanaFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                katanaStockId to InventoryFolder(katanaStockId, katanaVersionId, "Stock", ViewerSession.FT_MARKETPLACE_STOCK, 1),
                draftFolderId to InventoryFolder(draftFolderId, mktRootId, "Mesh Loft Skybox Draft", -1, 1),
                draftVersionId to InventoryFolder(draftVersionId, draftFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
            ),
            items = mapOf(katanaStockId to stockItems),
            loaded = setOf(rootId, mktRootId, jacketFolderId, katanaFolderId, katanaVersionId, katanaStockId, draftFolderId),
        )
    }

    private fun sampleListings(): List<MarketplaceListing> = listOf(
        MarketplaceListing(
            listingId = 2849103,
            listingUuid = jacketFolderId,
            versionFolderUuid = jacketVersionId,
            isListed = true,
            editUrl = "https://marketplace.secondlife.com/merchants/store/products/2849103/edit",
            countOnHand = null,
            title = "Cyber Jacket v2.1 (FATPACK)",
        ),
        MarketplaceListing(
            listingId = 2849218,
            listingUuid = katanaFolderId,
            versionFolderUuid = katanaVersionId,
            isListed = false,
            editUrl = "https://marketplace.secondlife.com/merchants/store/products/2849218/edit",
            countOnHand = 3,
            title = "Neon Katana (No-Copy)",
        ),
    )

    @Suppress("UNCHECKED_CAST")
    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            // Decomposed session state lives on *State delegates.
            ViewerSession::class.java.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val current = field.get(owner)
        if (current is MutableStateFlow<*>) {
            (current as MutableStateFlow<Any?>).value = value
        } else {
            field.set(owner, value)
        }
    }

    @Test
    fun `InventoryActionLogic resolves Marketplace tab, protects root folder, and filters and sorts listings`() {
        val state = sampleInventoryState()
        assertEquals(mktRootId, InventoryActionLogic.eagerLoadTargetFolderId(state, InventoryTab.MARKETPLACE))

        val visible = InventoryActionLogic.resolveVisibleEntries(state, rootId, "", InventoryFilterState(tab = InventoryTab.MARKETPLACE))
        val tabCtx = InventoryActionLogic.resolveTabFolderContext(state, InventoryTab.MARKETPLACE, rootId, visible)
        assertEquals(mktRootId, tabCtx.actionFolderId)
        assertEquals(mktRootId, tabCtx.manualRefreshFolderId)

        val mktRootCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(mktRootId)))
        assertTrue(mktRootCaps.isProtectedSystemFolder)
        assertFalse(mktRootCaps.canRename)
        assertFalse(mktRootCaps.canMoveToTrash)

        val stockCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(katanaStockId)))
        assertFalse(stockCaps.isProtectedSystemFolder)
        assertTrue(stockCaps.canRename)
        assertTrue(stockCaps.canMoveToTrash)

        val versionCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(state.folders.getValue(katanaVersionId)))
        assertFalse(versionCaps.isProtectedSystemFolder)
        assertTrue(versionCaps.canRename)

        val rows = MarketplaceListingsLogic.buildMarketplaceListingRows(state, sampleListings())
        assertEquals(3, rows.size)

        val active = MarketplaceListingsLogic.filterAndSortMarketplaceListings(rows, MarketplaceListingFilter.ACTIVE)
        assertEquals(listOf(2849103), active.map { it.listingId })

        val inactive = MarketplaceListingsLogic.filterAndSortMarketplaceListings(rows, MarketplaceListingFilter.INACTIVE)
        assertEquals(listOf(2849218), inactive.map { it.listingId })
        assertEquals(3, inactive.first().effectiveStockCount)

        val unassociated = MarketplaceListingsLogic.filterAndSortMarketplaceListings(rows, MarketplaceListingFilter.UNASSOCIATED)
        assertEquals(listOf(draftFolderId), unassociated.map { it.folderId })
        assertEquals(1, unassociated.first().versionFolderCount)

        val stockAsc = MarketplaceListingsLogic.filterAndSortMarketplaceListings(
            rows = rows,
            filter = MarketplaceListingFilter.ALL,
            sortOrder = MarketplaceSortOrder.STOCK_ASC,
        )
        assertEquals(2849218, stockAsc.first().listingId)
    }

    @Test
    fun `MarketplaceListingsView filters, activates with confirmation, syncs stock, and associates listing ID`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventoryState()
        val requests = mutableListOf<Pair<String, String>>()

        setSessionField(host.session, "_inventory", inv)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = sampleListings(),
            ),
        )
        val noopFolderFetcher: suspend (UUID, Boolean) -> Unit = { _, _ -> }
        setSessionField(host.session, "directDeliveryFolderFetcherOverride", noopFolderFetcher)
        setSessionField(
            host.session,
            "directDeliveryTransportOverride",
            object : DirectDeliveryTransport {
                override suspend fun execute(
                    method: String,
                    url: String,
                    body: String?,
                    headers: Map<String, String>,
                ): DirectDeliveryHttpResponse {
                    requests += method to url
                    return when {
                        url.endsWith("/listing/2849218") && body?.contains("\"is_listed\":true") == true ->
                            DirectDeliveryHttpResponse(200, """{"listing":{"id":2849218,"is_listed":true,"inventory_info":{"count_on_hand":3}}}""")

                        url.endsWith("/listing/2849218") ->
                            DirectDeliveryHttpResponse(200, """{"listing":{"id":2849218,"is_listed":false,"inventory_info":{"count_on_hand":3}}}""")

                        url.endsWith("/associate_inventory/998877") ->
                            DirectDeliveryHttpResponse(
                                200,
                                """{"listing":{"id":998877,"is_listed":false,"inventory_info":{"listing_folder_id":"$draftFolderId","version_folder_id":"$draftVersionId"}}}""",
                            )

                        else -> DirectDeliveryHttpResponse(200, "{}")
                    }
                }
            },
        )

        var openedUrl: String? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                Box {
                    MarketplaceListingsView(
                        host = host,
                        inv = inv,
                        isConnected = false,
                        searchQuery = "",
                        onSearchQueryChange = {},
                        uiScope = scope,
                        snack = snack,
                        onOpenWebUrl = { openedUrl = it },
                    )
                    SnackbarHost(hostState = snack)
                }
            }
        }

        // All 3 cards visible initially
        composeRule.onNodeWithText("Cyber Jacket v2.1 (FATPACK)").assertIsDisplayed()
        composeRule.onNodeWithText("Neon Katana (No-Copy)").assertIsDisplayed()
        composeRule.onNodeWithText("Mesh Loft Skybox Draft").assertIsDisplayed()

        // Filter chips form a SelectableGroup with Role.RadioButton; stock sort chip stays outside
        val _ = composeRule.onNodeWithTag("marketplace_filter_radio_group")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup))
        val inFilterRadioGroup = hasAnyAncestor(hasTestTag("marketplace_filter_radio_group"))
        for (filterTag in listOf(
            "marketplace_filter_all",
            "marketplace_filter_active",
            "marketplace_filter_inactive",
            "marketplace_filter_unassociated",
        )) {
            val _ = composeRule.onNodeWithTag(filterTag)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
                .assert(inFilterRadioGroup)
        }
        val _ = composeRule.onNodeWithTag("marketplace_sort_stock")
            .assert(!inFilterRadioGroup)
            .assert(!SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))

        // Filter to Active and verify Web action
        composeRule.onNodeWithTag("marketplace_filter_active").performClick()
        composeRule.onNodeWithText("Cyber Jacket v2.1 (FATPACK)").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_web_listing_2849103").performClick()
        assertEquals("https://marketplace.secondlife.com/merchants/store/products/2849103/edit", openedUrl)

        // Filter to Inactive, Sync Stock, then Activate via confirmation dialog
        composeRule.onNodeWithTag("marketplace_filter_inactive").performClick()
        composeRule.onNodeWithTag("marketplace_sync_stock_listing_2849218").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            requests.any { it.first == "PUT" && it.second.endsWith("/listing/2849218") }
        }

        composeRule.onNodeWithTag("marketplace_activate_listing_2849218").performClick()
        composeRule.onNodeWithTag("marketplace_confirm_status_action").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.session.marketplaceListings.value.listings.first { it.listingId == 2849218 }.isListed
        }

        // Filter to Unassociated and Associate Listing ID
        composeRule.onNodeWithTag("marketplace_filter_unassociated").performClick()
        composeRule.onNodeWithTag("marketplace_associate_folder_$draftFolderId").performClick()
        composeRule.onNodeWithTag("marketplace_associate_id_input").performTextInput("998877")
        composeRule.onNodeWithTag("marketplace_associate_confirm_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            requests.any { it.first == "PUT" && it.second.endsWith("/associate_inventory/998877") } &&
                host.session.marketplaceListings.value.listings.any { it.listingId == 998877 }
        }
    }

    @Test
    fun `MarketplaceListingsView shows concise registration prompt for non-merchants`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(merchantStatus = MarketplaceMerchantStatus.NOT_MERCHANT),
        )
        var openedUrl: String? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                MarketplaceListingsView(
                    host = host,
                    inv = InventoryState(),
                    isConnected = false,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    uiScope = scope,
                    snack = snack,
                    onOpenWebUrl = { openedUrl = it },
                )
            }
        }

        composeRule.onNodeWithTag("marketplace_not_merchant_card").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_register_button").performClick()
        assertEquals(MarketplaceListing.MERCHANT_REGISTRATION_URL, openedUrl)
    }

    @Test
    fun `SubViewBarHost hides Marketplace tab on OpenSim and shows it on Second Life`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(platform = GridPlatform.OPENSIM),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SubViewBarHost(
                    host = host,
                    screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                )
            }
        }

        composeRule.onNodeWithTag("inventory_tab_all").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_tab_marketplace").assertDoesNotExist()
    }

    @Test
    fun `MarketplaceListingsLogic uses locale collation for accented items, rows, stock tie-breaking, and localized fallback titles`() {
        val itemZebra = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = mktRootId,
            name = "Zebra",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
        )
        val itemEclair = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = mktRootId,
            name = "Éclair",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
        )
        val itemAepfel = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = mktRootId,
            name = "Äpfel",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
        )
        val itemBanane = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000004"),
            parentId = mktRootId,
            name = "Banane",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
            ),
            items = mapOf(mktRootId to listOf(itemZebra, itemEclair, itemAepfel, itemBanane)),
            loaded = setOf(rootId, mktRootId),
        )

        val entries = MarketplaceListingsLogic.visibleMarketplaceEntries(
            state = state,
            trimmedQuery = "",
            unloadedCount = 0,
            locale = Locale.GERMAN,
            itemFilter = { true },
        )
        assertEquals(listOf("Äpfel", "Banane", "Éclair", "Zebra"), entries.items.map { it.name })

        // Untitled SLM-only listing uses localized fallbackListingTitle callback
        val untitledSlm = listOf(
            MarketplaceListing(listingId = 4242, isListed = true, title = null, countOnHand = 5),
        )
        val builtRows = MarketplaceListingsLogic.buildMarketplaceListingRows(
            state = state,
            slmListings = untitledSlm,
            locale = Locale.GERMAN,
            fallbackListingTitle = { id -> "Eintrag #$id" },
        )
        assertEquals(listOf("Eintrag #4242"), builtRows.map { it.folderName })

        // Accented sorting + stock tie-breaking + deterministic tie-breaking under Collator.SECONDARY
        val rows = listOf(
            MarketplaceListingRow(null, "Zebra", 10, null, 0, null, null, 2, MarketplaceListingStatus.ACTIVE, null),
            MarketplaceListingRow(null, "Éclair", 20, null, 0, null, null, 2, MarketplaceListingStatus.ACTIVE, null),
            MarketplaceListingRow(null, "Äpfel", 30, null, 0, null, null, 2, MarketplaceListingStatus.ACTIVE, null),
            MarketplaceListingRow(null, "Banane", 40, null, 0, null, null, 2, MarketplaceListingStatus.ACTIVE, null),
            MarketplaceListingRow(null, "alpha", 52, null, 0, null, null, 5, MarketplaceListingStatus.ACTIVE, null),
            MarketplaceListingRow(null, "Alpha", 51, null, 0, null, null, 5, MarketplaceListingStatus.ACTIVE, null),
        )
        val byName = MarketplaceListingsLogic.filterAndSortMarketplaceListings(
            rows = rows,
            filter = MarketplaceListingFilter.ALL,
            sortOrder = MarketplaceSortOrder.NAME_ASC,
            locale = Locale.GERMAN,
        )
        assertEquals(listOf(51, 52, 30, 40, 20, 10), byName.map { it.listingId })

        val byStockAsc = MarketplaceListingsLogic.filterAndSortMarketplaceListings(
            rows = rows,
            filter = MarketplaceListingFilter.ALL,
            sortOrder = MarketplaceSortOrder.STOCK_ASC,
            locale = Locale.GERMAN,
        )
        assertEquals(listOf(30, 40, 20, 10, 51, 52), byStockAsc.map { it.listingId })

        val byStockDesc = MarketplaceListingsLogic.filterAndSortMarketplaceListings(
            rows = rows,
            filter = MarketplaceListingFilter.ALL,
            sortOrder = MarketplaceSortOrder.STOCK_DESC,
            locale = Locale.GERMAN,
        )
        assertEquals(listOf(51, 52, 30, 40, 20, 10), byStockDesc.map { it.listingId })
    }

    @Test
    fun `MarketplaceListingsView re-keys on locale switch and displays localized state and action errors`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventoryState()
        setSessionField(host.session, "_inventory", inv)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = listOf(
                    MarketplaceListing(
                        listingId = 4242,
                        isListed = false,
                        title = null,
                        countOnHand = 2,
                    ),
                ),
                error = DirectDeliveryError.MissingCapability,
            ),
        )
        setSessionField(
            host.session,
            "directDeliveryTransportOverride",
            object : DirectDeliveryTransport {
                override suspend fun execute(
                    method: String,
                    url: String,
                    body: String?,
                    headers: Map<String, String>,
                ): DirectDeliveryHttpResponse = throw IllegalStateException("SECRET_RAW_ENGLISH_ERROR")
            },
        )

        var activeLocale by mutableStateOf(Locale.ENGLISH)
        val enCtx = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply { setLocale(Locale.ENGLISH) },
        )
        val deCtx = app.createConfigurationContext(
            Configuration(app.resources.configuration).apply { setLocale(Locale.GERMAN) },
        )

        composeRule.setContent {
            val currentConfig = remember(activeLocale) {
                Configuration(app.resources.configuration).apply { setLocale(activeLocale) }
            }
            val currentCtx = remember(activeLocale) {
                app.createConfigurationContext(currentConfig)
            }
            CompositionLocalProvider(
                LocalConfiguration provides currentConfig,
                LocalContext provides currentCtx,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val snack = remember { SnackbarHostState() }
                    val scope = rememberCoroutineScope()
                    MarketplaceListingsView(
                        host = host,
                        inv = inv,
                        isConnected = false,
                        searchQuery = "",
                        onSearchQueryChange = {},
                        uiScope = scope,
                        snack = snack,
                    )
                }
            }
        }

        // English initial render: fallback title + MissingCapability error banner
        composeRule.onNodeWithText(enCtx.getString(R.string.inventory_marketplace_fallback_listing_title, 4242))
            .assertIsDisplayed()
        composeRule.onNodeWithText(enCtx.getString(R.string.inventory_marketplace_error_missing_capability))
            .assertIsDisplayed()

        // Switch locale to German without refetching -> fallback title and error banner update immediately
        composeRule.runOnIdle { activeLocale = Locale.GERMAN }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(deCtx.getString(R.string.inventory_marketplace_fallback_listing_title, 4242))
            .assertIsDisplayed()
        composeRule.onNodeWithText(deCtx.getString(R.string.inventory_marketplace_error_missing_capability))
            .assertIsDisplayed()

        // Trigger failing Sync Stock action on SLM-only listing without Stock folder -> localized MissingStockFolder error shown
        composeRule.onNodeWithTag("marketplace_sync_stock_listing_4242").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithText(deCtx.getString(R.string.inventory_marketplace_error_missing_stock_folder))
                    .assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithText("SECRET_RAW_ENGLISH_ERROR", substring = true).assertDoesNotExist()
    }

    @Test
    fun `MarketplaceListingsView hides Sync stock button on inactive unlimited listings`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventoryState()
        val inactiveUnlimitedId = 2849501
        val inactiveLimitedId = 2849218

        setSessionField(host.session, "_inventory", inv)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = listOf(
                    MarketplaceListing(
                        listingId = inactiveUnlimitedId,
                        listingUuid = jacketFolderId,
                        versionFolderUuid = jacketVersionId,
                        isListed = false,
                        countOnHand = null,
                        title = "Cyber Jacket v2.1 (FATPACK)",
                    ),
                    MarketplaceListing(
                        listingId = inactiveLimitedId,
                        listingUuid = katanaFolderId,
                        versionFolderUuid = katanaVersionId,
                        isListed = false,
                        countOnHand = 3,
                        title = "Neon Katana (No-Copy)",
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                MarketplaceListingsView(
                    host = host,
                    inv = inv,
                    isConnected = false,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    uiScope = scope,
                    snack = snack,
                )
            }
        }

        composeRule.onNodeWithTag("marketplace_activate_listing_$inactiveUnlimitedId").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_sync_stock_listing_$inactiveUnlimitedId").assertDoesNotExist()

        composeRule.onNodeWithTag("marketplace_activate_listing_$inactiveLimitedId").assertIsDisplayed()
        composeRule.onNodeWithTag("marketplace_sync_stock_listing_$inactiveLimitedId").assertIsDisplayed()
    }

    @Test
    fun `MarketplaceListingsView hydrates unfetched Stock folder on demand and shows verified count in snackbar`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        // Only root and Marketplace Listings root are loaded initially; listing/version/stock folders are unfetched.
        val initialInv = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                katanaFolderId to InventoryFolder(katanaFolderId, mktRootId, "Neon Katana (No-Copy)", -1, 1, descendents = -1),
            ),
            items = emptyMap(),
            loaded = setOf(rootId, mktRootId),
        )
        val fetched = mutableListOf<UUID>()
        val putBodies = mutableListOf<String>()
        val hydratedItems = (1..4).map { idx ->
            InventoryItem(
                id = UUID.fromString("40000000-0000-4000-8000-00000000000$idx"),
                parentId = katanaStockId,
                name = "Katana Stock #$idx",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
            )
        }

        setSessionField(host.session, "_inventory", initialInv)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = listOf(
                    MarketplaceListing(
                        listingId = 2849218,
                        listingUuid = katanaFolderId,
                        versionFolderUuid = katanaVersionId,
                        isListed = true,
                        countOnHand = 9, // Stale SLM count must not be sent back
                        title = "Neon Katana (No-Copy)",
                    ),
                ),
            ),
        )
        val hydratingFolderFetcher: suspend (UUID, Boolean) -> Unit = { folderId, _ ->
            fetched += folderId
            val cur = host.session.inventory.value
            val next = when (folderId) {
                katanaFolderId -> cur.copy(
                    folders = cur.folders + (
                        katanaVersionId to InventoryFolder(
                            katanaVersionId,
                            katanaFolderId,
                            "v1.0",
                            ViewerSession.FT_MARKETPLACE_VERSION,
                            1,
                        )
                        ),
                    loaded = cur.loaded + katanaFolderId,
                )

                katanaVersionId -> cur.copy(
                    folders = cur.folders + (
                        katanaStockId to InventoryFolder(
                            katanaStockId,
                            katanaVersionId,
                            "Stock",
                            ViewerSession.FT_MARKETPLACE_STOCK,
                            1,
                        )
                        ),
                    loaded = cur.loaded + katanaVersionId,
                )

                katanaStockId -> cur.copy(
                    items = cur.items + (katanaStockId to hydratedItems),
                    loaded = cur.loaded + katanaStockId,
                )

                else -> cur
            }
            setSessionField(host.session, "_inventory", next)
        }
        setSessionField(host.session, "directDeliveryFolderFetcherOverride", hydratingFolderFetcher)
        setSessionField(
            host.session,
            "directDeliveryTransportOverride",
            object : DirectDeliveryTransport {
                override suspend fun execute(
                    method: String,
                    url: String,
                    body: String?,
                    headers: Map<String, String>,
                ): DirectDeliveryHttpResponse {
                    if (method == "PUT" && url.endsWith("/listing/2849218")) {
                        putBodies += body.orEmpty()
                        return DirectDeliveryHttpResponse(
                            200,
                            """{"listing":{"id":2849218,"is_listed":true,"inventory_info":{"count_on_hand":4}}}""",
                        )
                    }
                    return DirectDeliveryHttpResponse(200, "{}")
                }
            },
        )

        val expectedNotice = app.getString(R.string.inventory_marketplace_stock_synced_notice, "Neon Katana (No-Copy)", 4)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                Box {
                    MarketplaceListingsView(
                        host = host,
                        inv = initialInv,
                        isConnected = false,
                        searchQuery = "",
                        onSearchQueryChange = {},
                        uiScope = scope,
                        snack = snack,
                    )
                    SnackbarHost(hostState = snack)
                }
            }
        }

        composeRule.onNodeWithTag("marketplace_sync_stock_listing_2849218").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            putBodies.isNotEmpty()
        }
        assertEquals(listOf(katanaFolderId, katanaVersionId, katanaStockId), fetched)
        assertTrue(putBodies.single().contains("\"count_on_hand\":4"))
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithText(expectedNotice).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun `MarketplaceListingsView aborts stock sync without calling updateListing when folder fetch fails`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventoryState()
        var httpCalls = 0

        setSessionField(host.session, "_inventory", inv)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = sampleListings(),
            ),
        )
        val failingFolderFetcher: suspend (UUID, Boolean) -> Unit = { _, _ ->
            throw java.io.IOException("RAW_SIM_TIMEOUT_SECRET")
        }
        setSessionField(host.session, "directDeliveryFolderFetcherOverride", failingFolderFetcher)
        setSessionField(
            host.session,
            "directDeliveryTransportOverride",
            object : DirectDeliveryTransport {
                override suspend fun execute(
                    method: String,
                    url: String,
                    body: String?,
                    headers: Map<String, String>,
                ): DirectDeliveryHttpResponse {
                    httpCalls++
                    return DirectDeliveryHttpResponse(200, "{}")
                }
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                MarketplaceListingsView(
                    host = host,
                    inv = inv,
                    isConnected = false,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    uiScope = scope,
                    snack = snack,
                )
            }
        }

        composeRule.onNodeWithTag("marketplace_sync_stock_listing_2849218").performClick()
        val expectedError = app.getString(R.string.inventory_marketplace_error_stock_folder_fetch_failed)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithText(expectedError).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        assertEquals(0, httpCalls)
        composeRule.onNodeWithText("RAW_SIM_TIMEOUT_SECRET", substring = true).assertDoesNotExist()
    }

    @Test
    fun `MarketplaceListingsView exposes entity-qualified semantics without duplicate text on all repeating row actions`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activeStockFolderId = UUID.fromString("00000000-0000-4000-8000-000000000401")
        val activeStockVersionId = UUID.fromString("00000000-0000-4000-8000-000000000402")
        val activeStockSubId = UUID.fromString("00000000-0000-4000-8000-000000000403")
        val blankDraftFolderId = UUID.fromString("00000000-0000-4000-8000-000000000501")
        val blankDraftVersionId = UUID.fromString("00000000-0000-4000-8000-000000000502")
        val baseInv = sampleInventoryState()
        val inv = baseInv.copy(
            folders = linkedMapOf<UUID, InventoryFolder>().apply {
                putAll(baseInv.folders)
                put(activeStockFolderId, InventoryFolder(activeStockFolderId, mktRootId, "Summer Dress", -1, 1))
                put(activeStockVersionId, InventoryFolder(activeStockVersionId, activeStockFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1))
                put(activeStockSubId, InventoryFolder(activeStockSubId, activeStockVersionId, "Stock", ViewerSession.FT_MARKETPLACE_STOCK, 1))
                put(blankDraftFolderId, InventoryFolder(blankDraftFolderId, mktRootId, "   ", -1, 1))
                put(blankDraftVersionId, InventoryFolder(blankDraftVersionId, blankDraftFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1))
            },
            loaded = baseInv.loaded + setOf(activeStockFolderId, activeStockVersionId, activeStockSubId, blankDraftFolderId),
        )
        val listings = listOf(
            MarketplaceListing(
                listingId = 2849901,
                listingUuid = activeStockFolderId,
                versionFolderUuid = activeStockVersionId,
                isListed = true,
                editUrl = "https://marketplace.secondlife.com/merchants/store/products/2849901/edit",
                countOnHand = 5,
                title = "Summer Dress",
            ),
            MarketplaceListing(
                listingId = 2849218,
                listingUuid = katanaFolderId,
                versionFolderUuid = katanaVersionId,
                isListed = false,
                editUrl = "https://marketplace.secondlife.com/merchants/store/products/2849218/edit",
                countOnHand = 3,
                title = "Neon Katana (No-Copy)",
            ),
        )

        setSessionField(host.session, "_inventory", inv)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = listings,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                MarketplaceListingsView(
                    host = host,
                    inv = inv,
                    isConnected = false,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    uiScope = scope,
                    snack = snack,
                )
            }
        }
        composeRule.waitForIdle()

        val unlistLabel = app.getString(FeatureInventoryR.string.inventory_marketplace_action_unlist)
        val activateLabel = app.getString(FeatureInventoryR.string.inventory_marketplace_action_activate)
        val syncStockLabel = app.getString(FeatureInventoryR.string.inventory_marketplace_action_sync_stock)
        val webLabel = app.getString(ViewerResourceBridge.stringResByName("inventory_marketplace_action_web", "Web"))
        val associateLabel = app.getString(FeatureInventoryR.string.inventory_marketplace_action_associate_id)
        val createLabel = app.getString(FeatureInventoryR.string.inventory_marketplace_action_create_listing)
        val checkLabel = app.getString(FeatureInventoryR.string.inventory_marketplace_action_check_listing)
        val disassociateLabel = app.getString(FeatureInventoryR.string.inventory_marketplace_action_disassociate)

        fun assertEntityButtonSemantics(tag: String, actionLabel: String, entityName: String) {
            val node = composeRule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode()
            val expectedCd = AccessibleControlsDefaults.formatEntityActionLabel(actionLabel, entityName)
            assertEquals(listOf(expectedCd), node.config.getOrNull(SemanticsProperties.ContentDescription))
            assertTrue("Accessible name '$expectedCd' must start with '$actionLabel'", expectedCd.startsWith(actionLabel))
            assertEquals(Role.Button, node.config.getOrNull(SemanticsProperties.Role))
            assertTrue(
                "Migrated button $tag should not duplicate child text in semantics",
                node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
            )
        }

        // ACTIVE row: Unlist, Check Listing, Sync Stock, Web, Disassociate
        val _ = composeRule.onNodeWithTag("marketplace_filter_active").performClick()
        composeRule.waitForIdle()
        assertEntityButtonSemantics("marketplace_unlist_listing_2849901", unlistLabel, "Summer Dress")
        assertEntityButtonSemantics("marketplace_check_listing_2849901", checkLabel, "Summer Dress")
        assertEntityButtonSemantics("marketplace_sync_stock_listing_2849901", syncStockLabel, "Summer Dress")
        assertEntityButtonSemantics("marketplace_web_listing_2849901", webLabel, "Summer Dress")
        assertEntityButtonSemantics("marketplace_disassociate_listing_2849901", disassociateLabel, "Summer Dress")

        // INACTIVE row: Activate, Check Listing, Sync Stock, Web, Disassociate
        val _ = composeRule.onNodeWithTag("marketplace_filter_inactive").performClick()
        composeRule.waitForIdle()
        assertEntityButtonSemantics("marketplace_activate_listing_2849218", activateLabel, "Neon Katana (No-Copy)")
        assertEntityButtonSemantics("marketplace_check_listing_2849218", checkLabel, "Neon Katana (No-Copy)")
        assertEntityButtonSemantics("marketplace_sync_stock_listing_2849218", syncStockLabel, "Neon Katana (No-Copy)")
        assertEntityButtonSemantics("marketplace_web_listing_2849218", webLabel, "Neon Katana (No-Copy)")
        assertEntityButtonSemantics("marketplace_disassociate_listing_2849218", disassociateLabel, "Neon Katana (No-Copy)")

        // UNASSOCIATED rows: Create Listing, Check Listing, Associate ID
        val _ = composeRule.onNodeWithTag("marketplace_filter_unassociated").performClick()
        composeRule.waitForIdle()
        assertEntityButtonSemantics("marketplace_create_folder_$draftFolderId", createLabel, "Mesh Loft Skybox Draft")
        assertEntityButtonSemantics("marketplace_check_folder_$draftFolderId", checkLabel, "Mesh Loft Skybox Draft")
        assertEntityButtonSemantics("marketplace_associate_folder_$draftFolderId", associateLabel, "Mesh Loft Skybox Draft")
        assertEntityButtonSemantics("marketplace_associate_folder_$blankDraftFolderId", associateLabel, "   ")
    }

    @Test
    fun `MarketplaceListingsView supports Check Listing report sheet, Create Listing, and Disassociate confirmation`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val draftItemId = UUID.fromString("30000000-0000-4000-8000-000000000301")
        val inv = sampleInventoryState().let { base ->
            base.copy(
                items = base.items + (
                    draftVersionId to listOf(
                        InventoryItem(
                            id = draftItemId,
                            parentId = draftVersionId,
                            name = "Mesh Loft Skybox",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = null,
                        ),
                    )
                    ),
                loaded = base.loaded + draftVersionId,
            )
        }
        val requests = mutableListOf<Pair<String, String>>()

        setSessionField(host.session, "_inventory", inv)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(
                merchantStatus = MarketplaceMerchantStatus.MERCHANT,
                listings = sampleListings(),
            ),
        )
        val noopFolderFetcher: suspend (UUID, Boolean) -> Unit = { _, _ -> }
        setSessionField(host.session, "directDeliveryFolderFetcherOverride", noopFolderFetcher)
        setSessionField(
            host.session,
            "directDeliveryTransportOverride",
            object : DirectDeliveryTransport {
                override suspend fun execute(
                    method: String,
                    url: String,
                    body: String?,
                    headers: Map<String, String>,
                ): DirectDeliveryHttpResponse {
                    requests += method to url
                    return when {
                        method == "POST" && url.endsWith("/listings") -> DirectDeliveryHttpResponse(
                            201,
                            """{"listing":{"id":555001,"title":"Mesh Loft Skybox Draft","is_listed":false,"inventory_info":{"listing_folder_id":"$draftFolderId","version_folder_id":"$draftVersionId"}}}""",
                        )

                        method == "DELETE" && url.endsWith("/listing/555001") -> DirectDeliveryHttpResponse(204, "")

                        else -> DirectDeliveryHttpResponse(200, "{}")
                    }
                }
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snack = remember { SnackbarHostState() }
                val scope = rememberCoroutineScope()
                Box {
                    MarketplaceListingsView(
                        host = host,
                        inv = inv,
                        isConnected = false,
                        searchQuery = "",
                        onSearchQueryChange = {},
                        uiScope = scope,
                        snack = snack,
                    )
                    SnackbarHost(hostState = snack)
                }
            }
        }

        // 1. Filter to Unassociated and run Check Listing -> compliance sheet opens with pass rows & Create Listing button
        val _ = composeRule.onNodeWithTag("marketplace_filter_unassociated").performClick()
        val _ = composeRule.onNodeWithTag("marketplace_check_folder_$draftFolderId").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("marketplace_compliance_create_button")).fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("marketplace_finding_version_folder_ready").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("marketplace_finding_transfer_permissions_valid").assertIsDisplayed()

        // 2. Tap Create Listing directly from the compliance report sheet -> POST /listings -> listing appears as Inactive
        val _ = composeRule.onNodeWithTag("marketplace_compliance_create_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            requests.any { it.first == "POST" && it.second.endsWith("/listings") } &&
                host.session.marketplaceListings.value.listings.any { it.listingId == 555001 }
        }

        // 3. Filter to Inactive, tap Disassociate, confirm dialog -> DELETE /listing/555001 -> listing removed, inventory intact
        val _ = composeRule.onNodeWithTag("marketplace_filter_inactive").performClick()
        val _ = composeRule.onNodeWithTag("marketplace_disassociate_listing_555001").performClick()
        val _ = composeRule.onNodeWithTag("marketplace_confirm_disassociate_action").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            requests.any { it.first == "DELETE" && it.second.endsWith("/listing/555001") } &&
                host.session.marketplaceListings.value.listings.none { it.listingId == 555001 }
        }
        assertTrue(host.session.inventory.value.folders.containsKey(draftFolderId))
        assertEquals(1, host.session.inventory.value.items[draftVersionId]?.size)
    }

    @Test
    fun `InventoryActionBottomSheet shows Copy and Move to Marketplace Listings only for eligible Second Life merchant items`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000060")
        val eligibleItem = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            parentId = objectsFolderId,
            name = "Full Perm Mesh Dress",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY or InventoryPermissions.PERM_TRANSFER,
        )
        val noTransferItem = InventoryItem(
            id = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            parentId = objectsFolderId,
            name = "No-Transfer Trophy",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = null,
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
        )
        val inv = sampleInventoryState().let { base ->
            base.copy(
                folders = base.folders + (objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1)),
                items = base.items + (objectsFolderId to listOf(eligibleItem, noTransferItem)),
                loaded = base.loaded + objectsFolderId,
            )
        }

        setSessionField(host.session, "_inventory", inv)
        setSessionField(host.session, "_state", ConnectionState.CONNECTED)
        setSessionField(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                platform = GridPlatform.SECOND_LIFE,
                capabilities = mapOf(Caps.CAP_DIRECT_DELIVERY to "https://sim.agni.lindenlab.com/cap/dd"),
            ),
        )
        setSessionField(
            host.session,
            "_marketplaceListings",
            MarketplaceListingsState(merchantStatus = MarketplaceMerchantStatus.MERCHANT),
        )

        var copiedToMarketplace: Pair<UUID, UUID>? = null
        var movedToMarketplace: Pair<UUID, UUID>? = null
        var activeTarget by mutableStateOf<InventoryTarget>(InventoryTarget.Item(eligibleItem))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryActionBottomSheet(
                    target = activeTarget,
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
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
                    onCopyToMarketplace = { item, folderId -> copiedToMarketplace = item.id to folderId },
                    onMoveToMarketplace = { item, folderId -> movedToMarketplace = item.id to folderId },
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                    mutationBusy = false,
                )
            }
        }
        composeRule.waitForIdle()

        // Eligible Second Life merchant item sees both Copy and Move to Marketplace Listings inside Grid and Dual-Pane accordion
        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_grid_and_dual_pane")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_copy_to_marketplace")
            .performScrollTo()
            .performClick()
        assertEquals(eligibleItem.id to mktRootId, copiedToMarketplace)
        val _ = composeRule.onNodeWithTag("inventory_sheet_move_to_marketplace")
            .performScrollTo()
            .performClick()
        assertEquals(eligibleItem.id to mktRootId, movedToMarketplace)

        // Non-transferable item does NOT see Copy or Move to Marketplace Listings
        composeRule.runOnIdle { activeTarget = InventoryTarget.Item(noTransferItem) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_sheet_copy_to_marketplace").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_sheet_move_to_marketplace").assertDoesNotExist()

        // OpenSim grid hides Copy and Move to Marketplace Listings even for full-perm items
        composeRule.runOnIdle {
            activeTarget = InventoryTarget.Item(eligibleItem)
            setSessionField(
                host.session,
                "_gridCapabilityProfile",
                GridCapabilityProfile(platform = GridPlatform.OPENSIM),
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_sheet_copy_to_marketplace").assertDoesNotExist()
        composeRule.onNodeWithTag("inventory_sheet_move_to_marketplace").assertDoesNotExist()
    }
}
