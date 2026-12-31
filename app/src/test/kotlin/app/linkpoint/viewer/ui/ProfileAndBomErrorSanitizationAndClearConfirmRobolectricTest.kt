package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class ProfileAndBomErrorSanitizationAndClearConfirmRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
    private var activeCircuit: Circuit? = null

    private val selfId = UUID.fromString("10000000-0000-4000-8000-000000000100")
    private val rootId = UUID.fromString("10000000-0000-4000-8000-000000000101")
    private val cofId = UUID.fromString("10000000-0000-4000-8000-000000000102")
    private val shirt1Id = UUID.fromString("10000000-0000-4000-8000-000000000103")
    private val shirt2Id = UUID.fromString("10000000-0000-4000-8000-000000000104")

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        resetSession(app.host.session)
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionField(session: ViewerSession, fieldName: String, value: T) {
        if (fieldName == "_wornWearables") {
            val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore")
            storeField.isAccessible = true
            val store = storeField.get(session)
            val field = store.javaClass.getDeclaredField("_wornWearables")
            field.isAccessible = true
            (field.get(store) as MutableStateFlow<T>).value = value
            return
        }
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun configureConnectedCircuit(session: ViewerSession) {
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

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
    }

    private fun resetSession(session: ViewerSession) {
        setSessionField(session, "_state", ConnectionState.DISCONNECTED)
        setSessionField(session, "_inventory", InventoryState())
        setSessionField(session, "_wornWearables", emptyMap<WearableType, List<WornWearable>>())
        setSessionField(session, "_isOutfitMutationBusy", false)
        setSessionField(session, "_activeOutfitOperationFolderId", null as UUID?)
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, null)
    }

    private fun sampleInventory(): InventoryState = InventoryState(
        rootId = rootId,
        folders = mapOf(
            rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
            cofId to InventoryFolder(id = cofId, parentId = rootId, name = "Current Outfit", typeDefault = 46, version = 1),
        ),
        loaded = setOf(rootId, cofId),
    )

    @Test
    fun toProfileUserFacingErrorRethrowsCancellationAndSanitizesRawExceptions() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        var caughtCancellation = false
        try {
            val _ = Result.failure<Unit>(CancellationException("coroutine cancelled")).toProfileUserFacingError(
                context = context,
                fallbackResId = UiComponentsR.string.social_profile_error_send_friend_request,
            )
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue("CancellationException must be rethrown", caughtCancellation)

        val secretToken = "internal-session-secret-7731"
        val illegalStateMsg = Result.failure<Unit>(IllegalStateException(secretToken)).toProfileUserFacingError(
            context = context,
            fallbackResId = R.string.social_profile_error_save_profile,
        )
        assertEquals(context.getString(R.string.social_profile_error_save_profile), illegalStateMsg)
        assertFalse("Raw exception message must never leak", illegalStateMsg.contains(secretToken))

        val hostLeak = "sim-internal-node-42.grid.local"
        val offlineMsg = Result.failure<Unit>(UnknownHostException(hostLeak)).toProfileUserFacingError(
            context = context,
            fallbackResId = R.string.social_profile_error_save_notes,
        )
        assertEquals(context.getString(UiComponentsR.string.core_error_offline), offlineMsg)
        assertFalse("Raw host exception message must never leak", offlineMsg.contains(hostLeak))
    }

    @Test
    fun bomClearSlotRequiresConfirmationBeforeClearingAndCancelPreservesStack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        configureConnectedCircuit(host.session)
        setSessionField(host.session, "_inventory", sampleInventory())
        setSessionField(host.session, "_state", ConnectionState.CONNECTED)
        setSessionField(host.session, "_isOutfitMutationBusy", false)
        setSessionField(host.session, "_activeOutfitOperationFolderId", null as UUID?)
        setSessionField(
            host.session,
            "_wornWearables",
            mapOf(
                WearableType.SHIRT to listOf(
                    WornWearable(WearableType.SHIRT, shirt1Id, UUID.randomUUID(), "Base Shirt"),
                    WornWearable(WearableType.SHIRT, shirt2Id, UUID.randomUUID(), "Top Shirt"),
                ),
            ),
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BomLayerManagerTab(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onAllNodes(hasScrollToNodeAction())[0]
                .performScrollToNode(hasTestTag("bom_clear_slot_shirt"))
            composeRule.waitForIdle()

            // First tap opens ConfirmDestructiveDialog without clearing layers.
            val _ = composeRule.onNodeWithTag("bom_clear_slot_shirt").performClick()
            composeRule.waitForIdle()

            val slotLabel = app.getString(WearableType.SHIRT.labelRes())
            val expectedTitle = app.getString(UiComponentsR.string.bom_layer_clear_slot_confirm_title, slotLabel)
            val expectedMessage = app.resources.getQuantityString(
                UiComponentsR.plurals.bom_layer_clear_slot_confirm_message,
                2,
                2,
                slotLabel,
            )

            val _ = composeRule.onNodeWithText(expectedTitle).assertIsDisplayed()
            val _ = composeRule.onNodeWithText(expectedMessage).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("bom_clear_slot_confirm")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("bom_clear_slot_dismiss")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            assertEquals(
                "Tapping clear slot must not clear layers before confirmation",
                2,
                host.session.wornWearables.value[WearableType.SHIRT]?.size,
            )

            // Dismissing leaves the worn layer stack unchanged.
            val _ = composeRule.onNodeWithTag("bom_clear_slot_dismiss").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("bom_clear_slot_confirm").assertDoesNotExist()
            assertEquals(
                "Dismissing confirmation dialog must preserve all worn layers",
                2,
                host.session.wornWearables.value[WearableType.SHIRT]?.size,
            )

            // Re-opening and confirming invokes takeOffWearableResult and closes the dialog.
            val _ = composeRule.onNodeWithTag("bom_clear_slot_shirt").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("bom_clear_slot_confirm").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("bom_clear_slot_confirm").assertDoesNotExist()
            assertTrue(
                "Confirming clear slot must remove worn layers from the slot",
                host.session.wornWearables.value[WearableType.SHIRT].isNullOrEmpty(),
            )
        } finally {
            resetSession(host.session)
        }
    }
}
