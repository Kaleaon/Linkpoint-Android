package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.DirectDeliveryHttpResponse
import app.linkpoint.core.inventory.DirectDeliveryTransport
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
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class MarketplaceComplianceAndTransferUiTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val trashId = UUID.fromString("00000000-0000-4000-8000-000000000014")
    private val mktRootId = UUID.fromString("00000000-0000-4000-8000-000000000053")
    private val objectsFolderId = UUID.fromString("00000000-0000-4000-8000-000000000060")
    private val draftFolderId = UUID.fromString("00000000-0000-4000-8000-000000000301")
    private val draftVersionId = UUID.fromString("00000000-0000-4000-8000-000000000302")
    private val draftItemId = UUID.fromString("30000000-0000-4000-8000-000000000301")
    private val brokenFolderId = UUID.fromString("00000000-0000-4000-8000-000000000401")
    private val brokenVersionId = UUID.fromString("00000000-0000-4000-8000-000000000402")
    private val brokenNoTransferItemId = UUID.fromString("30000000-0000-4000-8000-000000000401")

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val fallbackStringId = FeatureInventoryR.string.inventory_marketplace_action_check_listing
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

    @Suppress("UNCHECKED_CAST")
    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val (owner, field) = try {
            session to ViewerSession::class.java.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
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
    fun checkListingSheetCreatesListingAndDisassociatesWithoutDeletingInventory() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val inv = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                    mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                    draftFolderId to InventoryFolder(draftFolderId, mktRootId, "Mesh Loft Skybox Draft", -1, 1),
                    draftVersionId to InventoryFolder(draftVersionId, draftFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                    brokenFolderId to InventoryFolder(brokenFolderId, mktRootId, "Broken Draft", -1, 1),
                    brokenVersionId to InventoryFolder(brokenVersionId, brokenFolderId, "v1.0", ViewerSession.FT_MARKETPLACE_VERSION, 1),
                ),
                items = mapOf(
                    draftVersionId to listOf(
                        InventoryItem(
                            id = draftItemId,
                            parentId = draftVersionId,
                            name = "Mesh Loft Skybox",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = null,
                            ownerMask = InventoryPermissions.PERM_CMT,
                        ),
                    ),
                    brokenVersionId to listOf(
                        InventoryItem(
                            id = brokenNoTransferItemId,
                            parentId = brokenVersionId,
                            name = "Locked Sculpture",
                            assetType = 6,
                            invType = 6,
                            description = "",
                            assetId = null,
                            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_MODIFY,
                        ),
                    ),
                ),
                loaded = setOf(rootId, mktRootId, draftFolderId, draftVersionId, brokenFolderId, brokenVersionId),
            )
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
                    listings = emptyList(),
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

            // 1. Check Listing on broken folder shows non-transferable error and hides Create Listing button
            val _ = composeRule.onNodeWithTag("marketplace_check_folder_$brokenFolderId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("marketplace_finding_non_transferable_items"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("marketplace_finding_non_transferable_items").assertIsDisplayed()
            composeRule.onNodeWithTag("marketplace_compliance_create_button").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("marketplace_compliance_close_button").performClick()
            composeRule.waitForIdle()

            // 2. Check Listing on valid draft folder shows pass rows + Create Listing primary button
            val _ = composeRule.onNodeWithTag("marketplace_check_folder_$draftFolderId").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodes(hasTestTag("marketplace_compliance_create_button"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithTag("marketplace_finding_version_folder_ready").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("marketplace_finding_transfer_permissions_valid").assertIsDisplayed()

            // 3. Create Listing from compliance report sheet -> POST /listings
            val _ = composeRule.onNodeWithTag("marketplace_compliance_create_button").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                requests.any { it.first == "POST" && it.second.endsWith("/listings") } &&
                    host.session.marketplaceListings.value.listings.any { it.listingId == 555001 }
            }

            // 4. Filter to Inactive, tap Disassociate, confirm -> DELETE /listing/555001, inventory untouched
            val _ = composeRule.onNodeWithTag("marketplace_filter_inactive").performClick()
            val _ = composeRule.onNodeWithTag("marketplace_disassociate_listing_555001").performClick()
            val _ = composeRule.onNodeWithTag("marketplace_confirm_disassociate_action").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                requests.any { it.first == "DELETE" && it.second.endsWith("/listing/555001") } &&
                    host.session.marketplaceListings.value.listings.none { it.listingId == 555001 }
            }
            assertTrue(host.session.inventory.value.folders.containsKey(draftFolderId))
            assertEquals(1, host.session.inventory.value.items[draftVersionId]?.size)
        } finally {
            host.close()
        }
    }

    @Test
    fun inventoryActionBottomSheetGatesMarketplaceTransferByMerchantGridAndPermissions() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val eligibleItem = InventoryItem(
                id = UUID.fromString("40000000-0000-4000-8000-000000000001"),
                parentId = objectsFolderId,
                name = "Full Perm Mesh Dress",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = null,
                ownerMask = InventoryPermissions.PERM_CMT,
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
            val inv = InventoryState(
                rootId = rootId,
                folders = linkedMapOf(
                    rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                    trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                    mktRootId to InventoryFolder(mktRootId, rootId, "Marketplace Listings", ViewerSession.FT_MARKETPLACE_LISTINGS, 1),
                    objectsFolderId to InventoryFolder(objectsFolderId, rootId, "Objects", 6, 1),
                ),
                items = mapOf(objectsFolderId to listOf(eligibleItem, noTransferItem)),
                loaded = setOf(rootId, mktRootId, objectsFolderId),
            )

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

            // Eligible Second Life merchant item shows both Copy and Move to Marketplace Listings inside Grid and Dual-Pane accordion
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

            // Non-transferable item hides both actions
            composeRule.runOnIdle { activeTarget = InventoryTarget.Item(noTransferItem) }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_sheet_copy_to_marketplace").assertDoesNotExist()
            composeRule.onNodeWithTag("inventory_sheet_move_to_marketplace").assertDoesNotExist()

            // OpenSim grid hides both actions even for full-perm items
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
        } finally {
            host.close()
        }
    }
}
