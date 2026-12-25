package app.linkpoint.viewer.ui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AvatarClassifiedDetail
import app.linkpoint.core.model.AvatarClassifiedSummary
import app.linkpoint.core.model.AvatarPickDetail
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Packet
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
class ProfileDeleteConfirmationComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher())
    private var activeCircuit: Circuit? = null

    private val selfId = UUID.fromString("10000000-0000-4000-8000-000000000011")
    private val pickId = UUID.fromString("20000000-0000-4000-8000-000000000022")
    private val blankPickId = UUID.fromString("20000000-0000-4000-8000-000000000023")
    private val classifiedId = UUID.fromString("30000000-0000-4000-8000-000000000033")
    private val blankClassifiedId = UUID.fromString("30000000-0000-4000-8000-000000000034")

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setConnectionState(app.host.session, ConnectionState.DISCONNECTED)
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    private fun configureConnectedSession(session: ViewerSession) {
        val sessionId = UUID.randomUUID()
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, sessionId)

        val loginField = ViewerSession::class.java.getDeclaredField("login")
        loginField.isAccessible = true
        loginField.set(
            session,
            LoginResult(
                agentId = selfId.toString(),
                sessionId = sessionId.toString(),
                secureSessionId = UUID.randomUUID().toString(),
                circuitCode = 42,
                simIp = "127.0.0.1",
                simPort = 9000,
                seedCapability = "",
                firstName = "Self",
                lastName = "Tester",
                regionX = 1000,
                regionY = 1000,
                message = "Welcome",
                buddies = emptyList(),
                inventoryRootId = null,
                mfaHash = null,
                raw = emptyMap(),
            ),
        )

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
        setConnectionState(session, ConnectionState.CONNECTED)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> triggerAndCompletePendingWait(
        session: ViewerSession,
        fieldName: String,
        key: UUID,
        value: T,
        trigger: () -> Unit,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val map = field.get(session) as ConcurrentHashMap<UUID, CompletableDeferred<T>>
        composeRule.mainClock.autoAdvance = false
        try {
            trigger()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
                ShadowLooper.idleMainLooper()
                map.containsKey(key)
            }
            val _ = map.remove(key)?.complete(value)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()
    }

    @Suppress("UNCHECKED_CAST")
    private fun drainQueuedPackets(): List<Packet> {
        val circuit = activeCircuit ?: return emptyList()
        val queueField = Circuit::class.java.getDeclaredField("sendQueue")
        queueField.isAccessible = true
        // Circuit.sendQueue is Channel<SendItem> (private sealed): Packet(bytes)
        // datagrams interleaved with FlushBarrier(ack) markers. Unwrap by
        // reflection and complete any barrier ack so flush waiters never hang
        // on a barrier this drain consumed.
        val queue = queueField.get(circuit) as Channel<Any>
        val packets = mutableListOf<Packet>()
        while (true) {
            val item = queue.tryReceive().getOrNull() ?: break
            when (item.javaClass.simpleName) {
                "Packet" -> {
                    val bytesField = item.javaClass.getDeclaredField("bytes")
                    bytesField.isAccessible = true
                    val raw = bytesField.get(item) as ByteArray
                    packets += PacketCodec.decode(raw, raw.size)
                }

                "FlushBarrier" -> {
                    val ackField = item.javaClass.getDeclaredField("ack")
                    ackField.isAccessible = true
                    @Suppress("UNCHECKED_CAST")
                    (ackField.get(item) as CompletableDeferred<Unit>).complete(Unit)
                }
            }
        }
        return packets
    }

    @Test
    fun pickDeleteRequiresConfirmationSupportsCancelAndDeletesOnConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ProfileExtrasDialog(
                    host = app.host,
                    id = selfId,
                    name = "Self Tester",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Switch to Picks tab and resolve the pending picks list request.
        triggerAndCompletePendingWait(
            session = app.host.session,
            fieldName = "picksWaits",
            key = selfId,
            value = listOf(AvatarPickSummary(pickId = pickId, name = "Sunset Cove")),
        ) {
            val _ = composeRule.onNodeWithTag("profile_tab_picks")
                .performSemanticsAction(SemanticsActions.OnClick)
        }

        // Select the pick to populate the detail pane as well.
        triggerAndCompletePendingWait(
            session = app.host.session,
            fieldName = "pickDetailWaits",
            key = pickId,
            value = AvatarPickDetail(
                pickId = pickId,
                creatorId = selfId,
                topPick = false,
                parcelId = Messages.NULL_UUID,
                name = "Sunset Cove",
                description = "Oceanfront dock and sunset view.",
                snapshotId = Messages.NULL_UUID,
                userName = "Self Tester",
                originalName = "Sunset Cove",
                simName = "Coral Bay",
                posGlobalX = 256128.0,
                posGlobalY = 256064.0,
                posGlobalZ = 24.0,
                sortOrder = 0,
                enabled = true,
            ),
        ) {
            val _ = composeRule.onNodeWithTag("profile_pick_item_$pickId")
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        val _ = composeRule.onNodeWithText("Oceanfront dock and sunset view.").assertIsDisplayed()
        val _ = drainQueuedPackets()

        // First tap on inline delete opens ConfirmDestructiveDialog and sends NO PickDelete packet.
        val _ = composeRule.onNodeWithTag("profile_pick_delete_$pickId")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertFalse(
            "Tapping inline pick delete must not queue PickDelete before confirmation",
            drainQueuedPackets().any { it.messageId == Msg.PickDelete },
        )
        val _ = composeRule.onNodeWithText(app.getString(R.string.social_profile_delete_pick_title))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.social_profile_delete_pick_message, "Sunset Cove"))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_pick_delete_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("profile_pick_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Cancel dismisses dialog, keeps pick and detail pane intact, and sends NO packet.
        val _ = composeRule.onNodeWithTag("profile_pick_delete_dismiss").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_pick_delete_confirm").assertDoesNotExist()
        assertFalse(
            "Cancelling pick delete must not queue PickDelete",
            drainQueuedPackets().any { it.messageId == Msg.PickDelete },
        )
        val _ = composeRule.onNodeWithTag("profile_pick_item_$pickId").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Oceanfront dock and sunset view.").assertIsDisplayed()

        // Tap inline delete again and confirm -> queues PickDelete, removes row, clears detail, shows status.
        val _ = composeRule.onNodeWithTag("profile_pick_delete_$pickId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("profile_pick_delete_confirm").performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Confirming pick delete must queue Msg.PickDelete",
            drainQueuedPackets().any { it.messageId == Msg.PickDelete },
        )
        composeRule.onNodeWithTag("profile_pick_delete_confirm").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_pick_item_$pickId").assertDoesNotExist()
        composeRule.onNodeWithText("Oceanfront dock and sunset view.").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("profile_status_text")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.social_profile_status_deleted_pick))
    }

    @Test
    fun pickDeleteUsesLocalizedUntitledFallbackWhenPickNameIsBlank() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ProfileExtrasDialog(
                    host = app.host,
                    id = selfId,
                    name = "Self Tester",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        triggerAndCompletePendingWait(
            session = app.host.session,
            fieldName = "picksWaits",
            key = selfId,
            value = listOf(AvatarPickSummary(pickId = blankPickId, name = "   ")),
        ) {
            val _ = composeRule.onNodeWithTag("profile_tab_picks")
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        val _ = drainQueuedPackets()

        val _ = composeRule.onNodeWithTag("profile_pick_delete_$blankPickId").performClick()
        composeRule.waitForIdle()

        val fallback = app.getString(R.string.social_profile_untitled_pick)
        val _ = composeRule.onNodeWithText(app.getString(R.string.social_profile_delete_pick_message, fallback))
            .assertIsDisplayed()
        assertFalse(
            "Opening confirmation for untitled pick must not queue PickDelete",
            drainQueuedPackets().any { it.messageId == Msg.PickDelete },
        )
    }

    @Test
    fun classifiedDeleteWarnsAboutNonRefundableFeeSupportsCancelAndDeletesOnConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ProfileExtrasDialog(
                    host = app.host,
                    id = selfId,
                    name = "Self Tester",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Switch to Classifieds tab and resolve the pending classifieds list request.
        triggerAndCompletePendingWait(
            session = app.host.session,
            fieldName = "classifiedsWaits",
            key = selfId,
            value = listOf(AvatarClassifiedSummary(classifiedId = classifiedId, name = "Starlight Boutique")),
        ) {
            val _ = composeRule.onNodeWithTag("profile_tab_classifieds")
                .performSemanticsAction(SemanticsActions.OnClick)
        }

        // Select the classified to load detail with priceForListing = 150.
        triggerAndCompletePendingWait(
            session = app.host.session,
            fieldName = "classifiedDetailWaits",
            key = classifiedId,
            value = AvatarClassifiedDetail(
                classifiedId = classifiedId,
                creatorId = selfId,
                creationDate = 1_700_000_000L,
                expirationDate = 1_700_604_800L,
                category = ClassifiedCategory.SHOPPING.id,
                name = "Starlight Boutique",
                description = "Custom mesh clothing and accessories.",
                parcelId = Messages.NULL_UUID,
                parentEstate = 1L,
                snapshotId = Messages.NULL_UUID,
                simName = "Market Plaza",
                posGlobalX = 256100.0,
                posGlobalY = 256200.0,
                posGlobalZ = 30.0,
                parcelName = "Starlight Flagship",
                flags = ProfileFlagBits.CLASSIFIED_AUTO_RENEW,
                priceForListing = 150,
            ),
        ) {
            val _ = composeRule.onNodeWithTag("profile_classified_item_$classifiedId")
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        val _ = composeRule.onNodeWithText("Custom mesh clothing and accessories.").assertIsDisplayed()
        val _ = drainQueuedPackets()

        // First tap on inline delete opens ConfirmDestructiveDialog with title, loaded L$ fee, and non-refundable notice.
        val _ = composeRule.onNodeWithTag("profile_classified_delete_$classifiedId")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertFalse(
            "Tapping inline classified delete must not queue ClassifiedDelete before confirmation",
            drainQueuedPackets().any { it.messageId == Msg.ClassifiedDelete },
        )
        val _ = composeRule.onNodeWithText(app.getString(R.string.social_profile_delete_classified_title))
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            app.getString(R.string.social_profile_delete_classified_message_with_fee, "Starlight Boutique", 150),
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("profile_classified_delete_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("profile_classified_delete_dismiss")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Cancel dismisses dialog, keeps classified and detail pane intact, and sends NO packet.
        val _ = composeRule.onNodeWithTag("profile_classified_delete_dismiss").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("profile_classified_delete_confirm").assertDoesNotExist()
        assertFalse(
            "Cancelling classified delete must not queue ClassifiedDelete",
            drainQueuedPackets().any { it.messageId == Msg.ClassifiedDelete },
        )
        val _ = composeRule.onNodeWithTag("profile_classified_item_$classifiedId").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Custom mesh clothing and accessories.").assertIsDisplayed()

        // Tap inline delete again and confirm -> queues ClassifiedDelete, removes row, clears detail, shows status.
        val _ = composeRule.onNodeWithTag("profile_classified_delete_$classifiedId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("profile_classified_delete_confirm").performClick()
        composeRule.waitForIdle()

        assertTrue(
            "Confirming classified delete must queue Msg.ClassifiedDelete",
            drainQueuedPackets().any { it.messageId == Msg.ClassifiedDelete },
        )
        composeRule.onNodeWithTag("profile_classified_delete_confirm").assertDoesNotExist()
        composeRule.onNodeWithTag("profile_classified_item_$classifiedId").assertDoesNotExist()
        composeRule.onNodeWithText("Custom mesh clothing and accessories.").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("profile_status_text")
            .assertIsDisplayed()
            .assertTextContains(app.getString(R.string.social_profile_status_deleted_classified))
    }

    @Test
    fun classifiedDeleteWithoutLoadedDetailShowsUntitledFallbackAndFeeWarning() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        configureConnectedSession(app.host.session)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ProfileExtrasDialog(
                    host = app.host,
                    id = selfId,
                    name = "Self Tester",
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        triggerAndCompletePendingWait(
            session = app.host.session,
            fieldName = "classifiedsWaits",
            key = selfId,
            value = listOf(AvatarClassifiedSummary(classifiedId = blankClassifiedId, name = "")),
        ) {
            val _ = composeRule.onNodeWithTag("profile_tab_classifieds")
                .performSemanticsAction(SemanticsActions.OnClick)
        }
        val _ = drainQueuedPackets()

        val _ = composeRule.onNodeWithTag("profile_classified_delete_$blankClassifiedId").performClick()
        composeRule.waitForIdle()

        val fallback = app.getString(R.string.social_profile_untitled_ad)
        val _ = composeRule.onNodeWithText(app.getString(R.string.social_profile_delete_classified_message, fallback))
            .assertIsDisplayed()
        assertFalse(
            "Opening confirmation for untitled classified must not queue ClassifiedDelete",
            drainQueuedPackets().any { it.messageId == Msg.ClassifiedDelete },
        )
    }
}
