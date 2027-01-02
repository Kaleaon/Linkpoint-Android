package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventorySaleType
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@RunWith(RobolectricTestRunner::class)
class ObjectBuySheetEntryPointsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        field.set(session, value)
    }

    private fun attachTestCircuit(session: ViewerSession): Pair<CoroutineScope, Circuit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionField(session, "agentIdBacking", UUID.randomUUID())
        setSessionField(session, "sessionIdBacking", UUID.randomUUID())
        setSessionField(session, "circuit", circuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
        return scope to circuit
    }

    private fun detachTestCircuit(session: ViewerSession, scope: CoroutineScope, circuit: Circuit) {
        setSessionFlow(session, "_state", ConnectionState.DISCONNECTED)
        setSessionField(session, "circuit", null)
        circuit.close()
        scope.cancel()
    }

    private fun sampleTaskItem(name: String, assetType: Int = 6, nextOwnerMask: Long = 0x0000C000L): TaskInventoryItem = TaskInventoryItem(
        itemId = UUID.randomUUID(),
        parentId = UUID.randomUUID(),
        name = name,
        description = "",
        assetType = assetType,
        invType = assetType,
        assetId = UUID.randomUUID(),
        nextOwnerMask = nextOwnerMask,
    )

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun objectsDetailInspectorBuyOpensObjectBuySheetWithLedgerContentsAndReportsOutcome() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val selectionState = NonWorldSplitSelectionState()
        val snackbarHostState = SnackbarHostState()
        val objId = UUID.fromString("aaaaaaaa-1111-4111-8111-111111111111")
        val ownerId = UUID.fromString("bbbbbbbb-2222-4222-8222-222222222222")

        session.scene.putForTest(SimObject(localId = 901L, fullId = objId, pcode = PCode.PRIM, ownerId = ownerId))
        setSessionFlow(session, "_balance", 1_420)
        setSessionFlow(
            session,
            "_objectProperties",
            mapOf(
                objId to ObjectPropertiesInfo(
                    objectId = objId,
                    ownerId = ownerId,
                    name = "Sunset Lamp v3",
                    saleType = InventorySaleType.CONTENTS,
                    salePrice = 150,
                ),
            ),
        )
        setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                        Box(Modifier.fillMaxSize()) {
                            NonWorldSplitHost(
                                host = app.host,
                                destination = NavDestination.OBJECTS,
                                splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                                posture = WindowPostureState.FLAT,
                                containerOriginInWindow = Offset.Zero,
                                containerWidthPx = 1024f,
                                containerHeightPx = 768f,
                                paneMode = PersistentSidePaneMode.BOTH,
                                onCyclePaneMode = {},
                                onSelectPaneMode = {},
                                sidePaneVisible = true,
                                selectionState = selectionState,
                            ) {
                                Text("Objects Primary")
                            }
                            SnackbarHost(
                                hostState = snackbarHostState,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            composeRule.runOnUiThread {
                selectionState.selectObject(
                    AreaSearchItem(
                        localId = 901L,
                        fullId = objId,
                        name = "Sunset Lamp v3",
                        hoverText = null,
                        ownerName = "Kit Sandalwood",
                        isAvatar = false,
                        isAttachment = false,
                        isScripted = true,
                        isLight = false,
                        worldPos = Vec3(128f, 94f, 24f),
                        distanceMeters = 3.0f,
                        saleType = InventorySaleType.CONTENTS,
                        salePrice = 150,
                        isForSale = true,
                        ownerId = ownerId,
                    ),
                )
            }
            composeRule.waitForIdle()

            // Tapping detail_object_action_buy opens ObjectBuySheet instead of DetailInspectorConfirmation
            val _ = composeRule.onNodeWithTag("detail_object_action_buy").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("object_buy_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("object_buy_balance_strip").assertExists()
            val _ = composeRule.onNodeWithTag("object_buy_daily_spend_summary").assertExists()

            // SALE_TYPE_CONTENTS blocks confirm until task inventory loads
            val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsNotEnabled()

            // Emit fresh task inventory with next-owner permissions
            setSessionFlow(
                session,
                "_taskInventoryStates",
                mapOf(
                    objId to TaskInventoryLoadState.Loaded(
                        listOf(
                            sampleTaskItem("Sunset Lamp Mesh", assetType = 6, nextOwnerMask = 0x0000C000L),
                            sampleTaskItem("Ambient Dimmer Script", assetType = 10, nextOwnerMask = 0x00008000L),
                        ),
                    ),
                ),
            )
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodesWithText("Sunset Lamp Mesh").onLast().performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Copy · Modify", substring = true).assertExists()
            val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    composeRule.onNodeWithTag("object_buy_sheet").assertDoesNotExist()
                    true
                }.getOrDefault(false)
            }

            val expectedNotice = app.getString(
                FeatureWorldToolsR.string.commerce_object_buy_purchased,
                LocaleFormatters.isolateBidi("Sunset Lamp v3"),
                LocaleFormatters.formatLinden(150, template = "L$%s"),
            )
            val _ = composeRule.onNodeWithText(expectedNotice, useUnmergedTree = true).assertIsDisplayed()
        } finally {
            setSessionFlow(session, "_balance", null)
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            setSessionFlow(session, "_taskInventoryStates", emptyMap<UUID, TaskInventoryLoadState>())
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun objectsDetailInspectorBuyBlocksWhenRlvaRestrictsBuying() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val snackbarHostState = SnackbarHostState()
        val objId = UUID.fromString("aaaaaaaa-3333-4333-8333-333333333333")
        val controllerId = UUID.fromString("cccccccc-3333-4333-8333-333333333333")

        app.host.setRlvaEnabled(true)
        val _ = session.rlva.processCommand(controllerId, "Collar", "@buy=n")
        setSessionFlow(session, "_rlvaRestrictions", session.rlva.activeRestrictions())
        session.scene.putForTest(SimObject(localId = 902L, fullId = objId, pcode = PCode.PRIM))

        val areaItem = AreaSearchItem(
            localId = 902L,
            fullId = objId,
            name = "RLVa Locked Vendor",
            hoverText = null,
            ownerName = "Merchant",
            isAvatar = false,
            isAttachment = false,
            isScripted = false,
            isLight = false,
            worldPos = Vec3(128f, 128f, 25f),
            distanceMeters = 2f,
            saleType = InventorySaleType.COPY,
            salePrice = 50,
            isForSale = true,
        )

        var capturedCoordinator: DetailInspectorActionCoordinator? = null
        try {
            composeRule.setContent {
                val coordinator = rememberDetailInspectorActionCoordinator(snackbarHostState = snackbarHostState)
                capturedCoordinator = coordinator
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.fillMaxSize()) {
                        ObjectsDetailActionRow(
                            host = app.host,
                            selected = areaItem,
                            selectedFullId = objId,
                            targetFullId = objId,
                            ownerId = null,
                            ownerName = "Merchant",
                            displayName = "RLVa Locked Vendor",
                            liveWorldPos = Vec3(128f, 128f, 25f),
                            isConnected = true,
                            disconnectedMsg = "Disconnected",
                            canSitSelected = false,
                            isSelfAvatar = false,
                            isOwnerSelf = false,
                            isForSale = true,
                            salePrice = 50,
                            saleType = InventorySaleType.COPY,
                            scripts = emptyList(),
                            actionCoordinator = coordinator,
                            liveProps = ObjectInspectInfo(
                                objectId = objId,
                                name = "RLVa Locked Vendor",
                                saleType = InventorySaleType.COPY,
                                salePrice = 50,
                            ),
                        )
                        coordinator.statusBanner?.let { banner ->
                            Text(
                                text = banner.message,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("detail_object_action_buy").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("object_buy_sheet").assertDoesNotExist()
            val banner = capturedCoordinator?.statusBanner
            assertEquals(DetailInspectorStatusTone.ERROR, banner?.tone)
            assertTrue("Expected RLVa restriction message in status banner", !banner?.message.isNullOrBlank())
            val _ = composeRule.onNodeWithText(banner!!.message, useUnmergedTree = true).assertIsDisplayed()
        } finally {
            session.rlva.clearAll()
            setSessionFlow(session, "_rlvaRestrictions", emptyList<RlvaRestriction>())
            app.host.setRlvaEnabled(false)
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun areaSearchBuyRequestsMissingPropertiesBeforeOpeningObjectBuySheetAndReportsStatus() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val (circuitScope, circuit) = attachTestCircuit(session)
        val objId = UUID.fromString("dddddddd-4444-4444-8444-444444444444")

        session.scene.putForTest(
            SimObject(
                localId = 903L,
                fullId = objId,
                pcode = PCode.PRIM,
                position = Vec3(130f, 128f, 30f),
                text = "Gallery Pedestal",
            ),
        )
        setSessionFlow(session, "_balance", 500)
        setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())

        val areaItem = AreaSearchItem(
            localId = 903L,
            fullId = objId,
            name = "Gallery Pedestal",
            hoverText = null,
            ownerName = "Artist",
            isAvatar = false,
            isAttachment = false,
            isScripted = false,
            isLight = false,
            worldPos = Vec3(130f, 128f, 30f),
            distanceMeters = 3f,
            saleType = InventorySaleType.COPY,
            salePrice = 75,
            isForSale = true,
        )
        val requestedProps = mutableListOf<Triple<Long, UUID?, Boolean>>()
        val statusMessages = mutableListOf<String?>()
        var pendingAction by mutableStateOf<PendingAreaSearchBulkAction?>(
            PendingAreaSearchBulkAction(
                action = AreaSearchBulkAction.BUY,
                targets = listOf(areaItem),
            ),
        )
        val hooks = AreaSearchActionCallbacks.forHost(app.host).copy(
            isConnected = { true },
            onRequestObjectProperties = { localId, fullId, force ->
                requestedProps += Triple(localId, fullId, force)
            },
        )

        try {
            composeRule.setContent {
                val commerceRlva = rememberWorldCommerceRlvaUiState(
                    session = session,
                    rlvaEnabled = false,
                    rlvaRestrictions = emptyList(),
                )
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    AreaSearchDialogsHost(
                        host = app.host,
                        resolvedActions = hooks,
                        showFilterSheet = false,
                        filterDraft = AreaSearchFilterDraft(),
                        includeObjects = true,
                        effectiveIncludeAvatars = false,
                        onlyHoverText = false,
                        onlyLights = false,
                        freezeOrder = false,
                        selectedRange = AreaSearchRange.entries.first(),
                        canShowNearby = true,
                        canShowWorldHoverText = true,
                        pendingBulkAction = pendingAction,
                        editStudioLocalIds = null,
                        showInlineInspect = false,
                        detailsHit = null,
                        commerceRlva = commerceRlva,
                        disconnectedMsg = "Disconnected",
                        onToggleIncludeObjects = {},
                        onToggleIncludeAvatars = {},
                        onToggleOnlyHoverText = {},
                        onToggleOnlyLights = {},
                        onToggleFreezeOrder = {},
                        onSelectRange = {},
                        onApplyFilterDraft = {},
                        onResetAllFilters = {},
                        onDismissFilterSheet = {},
                        onClearPendingBulkAction = { pendingAction = null },
                        onPruneSelectedIds = {},
                        onBulkActionStatus = { statusMessages += it },
                        onEditStudioLocalIdsChange = {},
                        onDismissDetailsHit = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Must request missing properties first and NOT open bare confirm dialog or ObjectBuySheet yet
            assertTrue(
                "Expected force property request for missing ObjectInspectInfo",
                requestedProps.any { it.first == 903L && it.second == objId && it.third },
            )
            composeRule.onNodeWithTag("area_search_confirm_action").assertDoesNotExist()
            composeRule.onNodeWithTag("object_buy_sheet").assertDoesNotExist()

            // Once ObjectInspectInfo arrives, ObjectBuySheet opens
            setSessionFlow(
                session,
                "_objectProperties",
                mapOf(
                    objId to ObjectPropertiesInfo(
                        objectId = objId,
                        name = "Gallery Pedestal",
                        saleType = InventorySaleType.COPY,
                        salePrice = 75,
                    ),
                ),
            )
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    val _ = composeRule.onNodeWithTag("object_buy_sheet").assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }

            // Confirm purchase -> closes ObjectBuySheet and reports completion via onBulkActionStatus
            val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    composeRule.onNodeWithTag("object_buy_sheet").assertDoesNotExist()
                    true
                }.getOrDefault(false)
            }
            val expectedNotice = app.getString(
                FeatureWorldToolsR.string.commerce_object_buy_purchased,
                LocaleFormatters.isolateBidi("Gallery Pedestal"),
                LocaleFormatters.formatLinden(75, template = "L$%s"),
            )
            assertEquals(expectedNotice, statusMessages.lastOrNull())
        } finally {
            setSessionFlow(session, "_balance", null)
            setSessionFlow(session, "_objectProperties", emptyMap<UUID, ObjectPropertiesInfo>())
            session.scene.clear()
            detachTestCircuit(session, circuitScope, circuit)
        }
    }

    @Test
    fun targetBasedObjectBuySheetRejectsRecycledLocalIdMismatch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val originalId = UUID.fromString("eeeeeeee-5555-4555-8555-555555555551")
        val recycledId = UUID.fromString("eeeeeeee-5555-4555-8555-555555555552")

        // Scene holds a different UUID at localId 904 (simulating local prim ID recycling)
        session.scene.putForTest(SimObject(localId = 904L, fullId = recycledId, pcode = PCode.PRIM))
        setSessionFlow(session, "_balance", 2_000)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ObjectBuySheet(
                        host = app.host,
                        localId = 904L,
                        props = ObjectInspectInfo(
                            objectId = originalId,
                            name = "Stale Vendor",
                            saleType = InventorySaleType.COPY,
                            salePrice = 50,
                        ),
                        displayName = "Stale Vendor",
                        onDismiss = {},
                        onPurchased = {},
                    )
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("object_buy_sheet").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("object_buy_contents_error").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("object_buy_confirm").performScrollTo().assertIsNotEnabled()
            assertEquals(recycledId, session.scene.get(904L)?.fullId)
        } finally {
            setSessionFlow(session, "_balance", null)
            session.scene.clear()
        }
    }
}
