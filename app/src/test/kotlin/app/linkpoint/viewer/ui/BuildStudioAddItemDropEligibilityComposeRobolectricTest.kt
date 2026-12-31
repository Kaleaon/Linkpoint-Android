package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.viewer.host.R as ViewerHostR

/**
 * Behavioral Robolectric Compose tests verifying that [BuildStudioAddItemDialog] enforces shared
 * drop eligibility: filtering no-transfer items for group-owned and third-party targets, showing
 * RLVa `@rez=n` and `@share=n` lock states (with per-resident `@share:<uuid>=add` exceptions),
 * and suppressing success status when `copyInventoryToTask` rejects a drop.
 */
@RunWith(RobolectricTestRunner::class)
class BuildStudioAddItemDropEligibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.session.rlva.clearAll()
        app.host.setRlvaEnabled(false)
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        selfId: UUID,
        activeGroupId: UUID? = null,
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val groupField = ViewerSession::class.java.getDeclaredField("_activeGroupId")
        groupField.isAccessible = true
        (groupField.get(session) as MutableStateFlow<UUID?>).value = activeGroupId

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
    }

    private fun sampleInventory(): Triple<InventoryState, InventoryItem, InventoryItem> {
        val rootId = UUID.randomUUID()
        val objectsId = UUID.randomUUID()
        val transferable = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsId,
            name = "Gift Cube",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val noTransfer = InventoryItem(
            id = UUID.randomUUID(),
            parentId = objectsId,
            name = "Personal HUD",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_COPY,
        )
        val state = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
            ),
            items = mapOf(objectsId to listOf(transferable, noTransfer)),
            loaded = setOf(rootId, objectsId),
        )
        return Triple(state, transferable, noTransfer)
    }

    private fun awaitText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun groupOwnedTargetFiltersNoTransferItemsAndShowsTransferOnlyHint() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val objId = UUID.randomUUID()
        configureConnectedSession(app.host.session, selfId = selfId, activeGroupId = groupId)
        val (inv, transferable, noTransfer) = sampleInventory()
        val selected = SimObject(localId = 401L, fullId = objId, ownerId = null)
        val groupInspectInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = UUID(0L, 0L),
            groupId = groupId,
            groupMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioAddItemDialog(
                    host = app.host,
                    backend = LiveSessionBuildBackend(app.host.session, disconnectedMessage = "Disconnected"),
                    selectedObject = selected,
                    inspectInfo = groupInspectInfo,
                    inventoryState = inv,
                    isCrawling = false,
                    canMutateContents = true,
                    canModifyObject = true,
                    readOnlyObjectMsg = "Read only",
                    onDismiss = {},
                    onRequestNoCopyMove = {},
                    onStatus = { _, _ -> },
                )
            }
        }

        awaitText(transferable.name)
        val _ = composeRule.onNodeWithTag("contents_add_item_transferable_only_hint").assertIsDisplayed()
        assertTrue(
            "No-transfer item must be excluded for group-owned target",
            composeRule.onAllNodesWithText(noTransfer.name).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun selfOwnedAndMetadataPendingTargetsShowNoTransferItemsWithoutTransferHint() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val objId = UUID.randomUUID()
        configureConnectedSession(app.host.session, selfId = selfId)
        val (inv, transferable, noTransfer) = sampleInventory()
        val selected = SimObject(localId = 402L, fullId = objId, ownerId = selfId)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioAddItemDialog(
                    host = app.host,
                    backend = LiveSessionBuildBackend(app.host.session, disconnectedMessage = "Disconnected"),
                    selectedObject = selected,
                    inspectInfo = null,
                    inventoryState = inv,
                    isCrawling = false,
                    canMutateContents = true,
                    canModifyObject = true,
                    readOnlyObjectMsg = "Read only",
                    onDismiss = {},
                    onRequestNoCopyMove = {},
                    onStatus = { _, _ -> },
                )
            }
        }

        awaitText(transferable.name)
        awaitText(noTransfer.name)
        assertTrue(
            composeRule.onAllNodesWithTag("contents_add_item_transferable_only_hint").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun rlvaRezAndShareRestrictionsShowLockPlaceholderAndHonorRecipientException() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val otherOwnerId = UUID.randomUUID()
        val objId = UUID.randomUUID()
        val controllerId = UUID.randomUUID()
        configureConnectedSession(app.host.session, selfId = selfId)
        app.host.setRlvaEnabled(true)
        val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@rez=n")

        val (inv, transferable, noTransfer) = sampleInventory()
        val selected = SimObject(localId = 403L, fullId = objId, ownerId = otherOwnerId)
        val thirdPartyInfo = ObjectInspectInfo(
            objectId = objId,
            ownerId = otherOwnerId,
            everyoneMask = ObjectPermissionsLogic.PERM_MODIFY,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioAddItemDialog(
                    host = app.host,
                    backend = LiveSessionBuildBackend(app.host.session, disconnectedMessage = "Disconnected"),
                    selectedObject = selected,
                    inspectInfo = thirdPartyInfo,
                    inventoryState = inv,
                    isCrawling = false,
                    canMutateContents = true,
                    canModifyObject = true,
                    readOnlyObjectMsg = "Read only",
                    onDismiss = {},
                    onRequestNoCopyMove = {},
                    onStatus = { _, _ -> },
                )
            }
        }

        // @rez=n displays rez restriction placeholder.
        val rezLock = composeRule.onNodeWithTag("contents_add_item_rlva_locked")
        val _ = rezLock.assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(ViewerHostR.string.core_notice_rlva_rez_restricted))
            .assertIsDisplayed()

        // Switch to @share=n: displays share restriction placeholder for third-party target.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@rez=y,share=n")
            app.host.session.setRlvaEnabled(true)
        }
        composeRule.waitForIdle()
        val shareLock = composeRule.onNodeWithTag("contents_add_item_rlva_locked")
        val _ = shareLock.assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(ViewerHostR.string.core_notice_rlva_share_restricted))
            .assertIsDisplayed()

        // Add @share:<otherOwnerId>=add exception: unlocks picker, still filters out no-transfer items.
        composeRule.runOnUiThread {
            val _ = app.host.session.rlva.processCommand(controllerId, "Collar", "@share:$otherOwnerId=add")
            app.host.session.setRlvaEnabled(true)
        }
        awaitText(transferable.name)
        assertTrue(
            composeRule.onAllNodesWithTag("contents_add_item_rlva_locked").fetchSemanticsNodes().isEmpty(),
        )
        assertTrue(
            "No-transfer item must remain excluded for third-party target even when share exception is active",
            composeRule.onAllNodesWithText(noTransfer.name).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun clickingItemDoesNotEmitSuccessStatusWhenSessionBlocksDrop() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.randomUUID()
        val objId = UUID.randomUUID()
        configureConnectedSession(app.host.session, selfId = selfId)
        val (inv, transferable, _) = sampleInventory()
        val selected = SimObject(localId = 404L, fullId = objId, ownerId = selfId)
        val statusEvents = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BuildStudioAddItemDialog(
                    host = app.host,
                    backend = LiveSessionBuildBackend(app.host.session, disconnectedMessage = "Disconnected"),
                    selectedObject = selected,
                    inspectInfo = null,
                    inventoryState = inv,
                    isCrawling = false,
                    canMutateContents = true,
                    canModifyObject = true,
                    readOnlyObjectMsg = "Read only",
                    onDismiss = {},
                    onRequestNoCopyMove = {},
                    onStatus = { message, isError -> statusEvents += message to isError },
                )
            }
        }

        awaitText(transferable.name)
        // Activate @rez=n directly on RlvaEngine right before click to simulate a race.
        app.host.session.rlva.enabled = true
        val _ = app.host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@rez=n")

        val _ = composeRule.onNodeWithText(transferable.name).performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Expected only error status when session blocks drop, got: $statusEvents",
            statusEvents.isNotEmpty() && statusEvents.all { it.second },
        )
    }
}
