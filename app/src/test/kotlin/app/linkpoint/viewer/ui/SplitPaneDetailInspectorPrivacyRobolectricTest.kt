package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupSessionParticipant
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class SplitPaneDetailInspectorPrivacyRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val selfId = UUID.fromString("11000000-0000-4000-8000-000000000001")
    private val allowedId = UUID.fromString("11000000-0000-4000-8000-000000000002")
    private val blockedId = UUID.fromString("11000000-0000-4000-8000-000000000003")
    private val creatorId = UUID.fromString("11000000-0000-4000-8000-000000000004")
    private val groupId = UUID.fromString("22000000-0000-4000-8000-000000000001")
    private val conferenceId = UUID.fromString("22000000-0000-4000-8000-000000000002")
    private val lockObjectId = UUID.fromString("33000000-0000-4000-8000-000000000001")

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        host.session.clearRlvaRestrictions()
        host.setRlvaEnabled(false)
        setSessionFlow(host.session, "_region", null as RegionInfo?)
        setSessionFlow(host.session, "_parcel", null as ParcelInfo?)
        setSessionFlow(host.session, "_parcelObjectOwners", emptyList<ParcelObjectOwner>())
        setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        setSessionFlow(host.session, "_chat", emptyList<ChatEntry>())
        setSessionFlow(host.session, "_groupSessionRosters", emptyMap<UUID, Map<UUID, GroupSessionParticipant>>())
        setSessionFlow(host.session, "_conferenceChat", emptyMap<UUID, List<ConferenceChatEntry>>())
        setSessionFlow(host.session, "_muteList", emptyList<MuteEntry>())
        setSessionFlow(host.session, "_knownNames", emptyMap<UUID, String>())
        setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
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
        (field.get(owner) as MutableStateFlow<T>).value = value
    }

    private fun setSessionSelfId(session: ViewerSession, id: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, id)
    }

    private fun applyRlvaCommand(app: TestLinkpointApp, command: String) {
        app.host.setRlvaEnabled(true)
        app.host.session.rlva.enabled = true
        val normalized = if (command.startsWith("@")) command else "@$command"
        val _ = app.host.session.rlva.processCommand(lockObjectId, "RlvaTestCollar", normalized)
        setSessionFlow(app.host.session, "_rlvaRestrictions", app.host.session.rlva.activeRestrictions())
    }

    private fun renderSidePane(
        app: TestLinkpointApp,
        destination: NavDestination,
        selectionState: NonWorldSplitSelectionState,
    ) {
        val snackbarHostState = SnackbarHostState()
        composeRule.setContent {
            val displayPrivacyPolicy by app.host.displayPrivacyPolicy.collectAsStateWithLifecycle()
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbarHostState,
                    LocalDisplayPrivacyPolicy provides displayPrivacyPolicy,
                ) {
                    NonWorldDetailSidePane(
                        host = app.host,
                        destination = destination,
                        selectionState = selectionState,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    @Test
    fun sidePaneChromeAndParcelInspectorRedactLocationAndOwnerWhilePreservingMetricsAndAudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Secret Cove", access = 13, handle = 1L))
        setSessionFlow(
            host.session,
            "_parcel",
            ParcelInfo(
                localId = 7,
                name = "Hidden Sanctuary",
                description = "Top secret parcel description",
                ownerId = blockedId,
                areaSqm = 4096,
                totalPrims = 120,
                maxPrims = 500,
                musicUrl = "https://radio.secret.invalid/stream.mp3",
                mediaUrl = "",
                parcelFlags = ParcelFlags.ALLOW_FLY,
            ),
        )
        setSessionFlow(
            host.session,
            "_parcelObjectOwners",
            listOf(ParcelObjectOwner(ownerId = blockedId, isGroupOwned = false, count = 42)),
        )
        setSessionFlow(host.session, "_knownNames", mapOf(blockedId to "Alice Owner"))
        val selectionState = NonWorldSplitSelectionState().apply {
            selectParcelContext(tabKey = "objects", objectOwnerId = blockedId)
        }
        val hiddenLocation = app.getString(UiComponentsR.string.shell_root_location_hidden)

        renderSidePane(app, NavDestination.PARCEL, selectionState)
        composeRule.waitForIdle()

        // Unrestricted shows raw parcel name, owner, description, stream URL, and metrics.
        val _ = composeRule.onNodeWithTag("detail_parcel_name").assertTextContains("Hidden Sanctuary")
        assertTrue(composeRule.onAllNodesWithText("Alice Owner").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("Top secret parcel description").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("https://radio.secret.invalid/stream.mp3").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("4,096 m²", substring = true).fetchSemanticsNodes().isNotEmpty())
        val _ = composeRule.onNodeWithTag("detail_parcel_audio_toggle").performScrollTo().assertIsDisplayed()

        // @showloc=n hides parcel/region names, description, and music URL while keeping owner and metrics.
        applyRlvaCommand(app, "showloc=n")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("detail_parcel_name").assertTextContains(hiddenLocation)
        assertTrue(composeRule.onAllNodesWithText("Hidden Sanctuary").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret Cove").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Top secret parcel description").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("https://radio.secret.invalid/stream.mp3").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Alice Owner").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("120 / 500").fetchSemanticsNodes().isNotEmpty())
        val _ = composeRule.onNodeWithTag("detail_parcel_audio_toggle").performScrollTo().assertIsDisplayed()

        // Privacy Shield hides both location and resident owner names while preserving metrics & audio control.
        host.session.clearRlvaRestrictions()
        host.setRlvaEnabled(false)
        host.setPrivacyShieldManualEnabled(true)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("detail_parcel_name").assertTextContains(hiddenLocation)
        assertTrue(composeRule.onAllNodesWithText("Alice Owner").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("120 / 500").fetchSemanticsNodes().isNotEmpty())
        val _ = composeRule.onNodeWithTag("detail_parcel_audio_toggle").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun chatDetailInspectorLocalModeRedactsRegionNearbyAndHonorsExceptions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Private Island", access = 13, handle = 2L))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(id = allowedId, name = "Allowed Alice", x = 10, y = 10, z = 25, distance = 8.0),
                NearbyAvatar(id = blockedId, name = "Hidden Bob", x = 20, y = 20, z = 25, distance = 14.0),
            ),
        )
        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Local)
        }
        val hiddenLocation = app.getString(UiComponentsR.string.shell_root_location_hidden)

        renderSidePane(app, NavDestination.CHAT, selectionState)
        composeRule.waitForIdle()

        // Unrestricted: both nearby residents and profile actions are visible.
        assertTrue(composeRule.onAllNodesWithText("Private Island").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("Allowed Alice").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("Hidden Bob").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_nearby_profile_$allowedId").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_nearby_profile_$blockedId").fetchSemanticsNodes().isNotEmpty())

        // @showloc=n + @shownames=n + per-avatar exception for allowedId.
        applyRlvaCommand(app, "showloc=n,shownames=n,shownames:$allowedId=add")
        composeRule.waitForIdle()

        assertTrue(composeRule.onAllNodesWithText("Private Island").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText(hiddenLocation).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("Allowed Alice").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("Hidden Bob").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("8.0 m", substring = true).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_nearby_profile_$allowedId").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_nearby_profile_$blockedId").fetchSemanticsNodes().isEmpty())

        // Privacy Shield masks even the RLVa-exempt resident.
        host.setPrivacyShieldManualEnabled(true)
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Allowed Alice").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_nearby_profile_$allowedId").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun chatDetailInspectorImGroupAndConferenceRedactNamesAndGateProfile() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Private Island", access = 13, handle = 2L))
        setSessionFlow(
            host.session,
            "_knownNames",
            mapOf(
                allowedId to "Allowed Alice",
                blockedId to "Hidden Bob",
            ),
        )
        setSessionFlow(
            host.session,
            "_groupSessionRosters",
            mapOf(
                groupId to mapOf(
                    allowedId to GroupSessionParticipant(agentId = allowedId, name = "Allowed Alice"),
                    blockedId to GroupSessionParticipant(agentId = blockedId, name = "Hidden Bob"),
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_conferenceChat",
            mapOf(
                conferenceId to listOf(
                    ConferenceChatEntry(
                        id = 1L,
                        sessionId = conferenceId,
                        fromId = blockedId,
                        fromName = "Hidden Bob",
                        text = "hello",
                        outgoing = false,
                        timestampMs = 1L,
                    ),
                ),
            ),
        )
        applyRlvaCommand(app, "showloc=n,shownames=n,shownames:$allowedId=add")
        val selectionState = NonWorldSplitSelectionState().apply {
            selectChatThread(ChatDetailSelection.Im(peerId = blockedId, peerName = "Hidden Bob"))
        }

        renderSidePane(app, NavDestination.CHAT, selectionState)
        composeRule.waitForIdle()

        // IM with blocked peer -> title redacted, profile button gated.
        val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Resident")
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_action_profile").fetchSemanticsNodes().isEmpty())

        // Group roster -> permitted resident visible, blocked resident redacted and profile gated.
        composeRule.runOnUiThread {
            selectionState.selectChatThread(ChatDetailSelection.Group(groupId = groupId, groupName = "Builders Guild"))
        }
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Allowed Alice").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("Hidden Bob").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_group_profile_$allowedId").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_group_profile_$blockedId").fetchSemanticsNodes().isEmpty())

        // Conference -> title and blocked participant name redacted, profile button gated.
        composeRule.runOnUiThread {
            selectionState.selectChatThread(
                ChatDetailSelection.Conference(sessionId = conferenceId, name = "Hidden Bob's Conference"),
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("detail_chat_thread_title").assertTextContains("Conference")
        assertTrue(composeRule.onAllNodesWithText("Hidden Bob").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_chat_conf_profile_$blockedId").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun objectsDetailInspectorRedactsParcelNamesCoordinatesAndPreservesObjectActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Workshop Sim", access = 13, handle = 3L))
        setSessionFlow(
            host.session,
            "_parcel",
            ParcelInfo(
                localId = 1,
                name = "Builder Parcel",
                description = "",
                areaSqm = 512,
                ownerId = blockedId,
                maxPrims = 117,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
            ),
        )
        setSessionFlow(host.session, "_agentPosition", Vec3(100f, 100f, 25f))
        val selectionState = NonWorldSplitSelectionState()
        val objectFullId = UUID.randomUUID()
        val hiddenLocation = app.getString(UiComponentsR.string.shell_root_location_hidden)

        renderSidePane(app, NavDestination.OBJECTS, selectionState)
        composeRule.waitForIdle()

        // Empty state under @showloc=n hides parcel name in both chrome and empty card.
        applyRlvaCommand(app, "showloc=n")
        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Builder Parcel").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Workshop Sim").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText(hiddenLocation).fetchSemanticsNodes().isNotEmpty())

        // Select an object owned by blockedId and created by creatorId under @showloc=n + @shownames=n.
        applyRlvaCommand(app, "shownames=n")
        composeRule.runOnUiThread {
            selectionState.selectObject(
                AreaSearchItem(
                    localId = 55L,
                    fullId = objectFullId,
                    name = "Wooden Chair",
                    description = "Cozy chair",
                    hoverText = null,
                    ownerId = blockedId,
                    ownerName = "Secret Owner",
                    creatorName = "Secret Creator",
                    worldPos = Vec3(123f, 234f, 45f),
                    distanceMeters = 19.5f,
                    primCount = 4,
                    isAttachment = false,
                    isAvatar = false,
                    isScripted = false,
                    isLight = false,
                ),
            )
        }
        composeRule.waitForIdle()

        // Object name, prim count, and Touch/Sit controls remain visible; owner, creator, coords, distance are hidden.
        val _ = composeRule.onNodeWithTag("detail_object_name").assertTextContains("Wooden Chair")
        assertTrue(composeRule.onAllNodesWithText("Secret Owner").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("Secret Creator").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText("123, 234, 45").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_object_action_owner_profile").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("detail_object_action_touch").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_object_action_sit").assertIsDisplayed()
    }

    @Test
    fun transactionsDetailInspectorRedactsResidentIdentityAndClipboardReceiptWhileKeepingControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Market Sim", access = 13, handle = 4L))

        val notice = PaymentNotice(
            id = 4201L,
            timestampMs = 1_700_000_000_000L,
            direction = PaymentDirection.OUTGOING,
            amount = 250,
            targetId = blockedId,
            targetName = "Hidden Merchant",
            isResident = true,
            description = "Art commission",
            status = PaymentStatus.CONFIRMED,
            balanceAfter = 1_000,
        )
        host.lindenLedger.onSessionNoticesChanged("test-privacy-account", listOf(notice))

        val txSelection = NonWorldSplitSelectionState().apply {
            selectTransaction(notice.id)
        }
        applyRlvaCommand(app, "shownames=n")

        renderSidePane(app, NavDestination.TRANSACTIONS, txSelection)
        composeRule.waitForIdle()

        // Resident name is redacted, profile button gated, amount/copy/pay-again stay functional.
        val _ = composeRule.onNodeWithTag("detail_transaction_counterparty").assertTextContains("Resident")
        assertTrue(composeRule.onAllNodesWithText("Hidden Merchant").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_transaction_view_profile").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("detail_transaction_amount").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("detail_transaction_pay_again").assertIsDisplayed()

        // Copying receipt writes redacted resident name to clipboard.
        val _ = composeRule.onNodeWithTag("detail_transaction_copy_receipt").performClick()
        composeRule.waitForIdle()
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        assertFalse(copied.contains("Hidden Merchant"))
        assertTrue(copied.contains("Resident"))
        assertTrue(copied.contains("Art commission"))

        // Adding per-avatar exception restores counterparty name and profile button.
        applyRlvaCommand(app, "shownames:$blockedId=add")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("detail_transaction_counterparty").assertTextContains("Hidden Merchant")
        assertTrue(composeRule.onAllNodesWithTag("detail_transaction_view_profile").fetchSemanticsNodes().isNotEmpty())
    }

    @Test
    fun muteListDetailInspectorRedactsResidentNameUuidAndHonorsPerAvatarException() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, selfId)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Market Sim", access = 13, handle = 5L))
        val muteEntry = MuteEntry(
            type = MuteType.AGENT,
            id = blockedId,
            name = "Hidden Griefer",
            flags = MuteFlags.DEFAULT,
        )
        setSessionFlow(host.session, "_muteList", listOf(muteEntry))
        val muteSelection = NonWorldSplitSelectionState().apply {
            selectMuteEntry(muteEntry)
        }
        applyRlvaCommand(app, "shownames=n")

        renderSidePane(app, NavDestination.MUTE_LIST, muteSelection)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("detail_mute_name").assertTextContains("Resident")
        assertTrue(composeRule.onAllNodesWithText("Hidden Griefer").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithText(blockedId.toString()).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_mute_action_copy_uuid").fetchSemanticsNodes().isEmpty())
        val _ = composeRule.onNodeWithTag("detail_mute_action_unblock").assertIsDisplayed()

        // Adding per-avatar exception reveals the permitted resident name and UUID.
        applyRlvaCommand(app, "shownames:$blockedId=add")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("detail_mute_name").assertTextContains("Hidden Griefer")
        assertEquals(1, composeRule.onAllNodesWithText(blockedId.toString()).fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("detail_mute_action_copy_uuid").assertIsDisplayed()

        // Privacy Shield overrides the per-avatar exception and masks both name and UUID again.
        host.setPrivacyShieldManualEnabled(true)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("detail_mute_name").assertTextContains("Resident")
        assertTrue(composeRule.onAllNodesWithText(blockedId.toString()).fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("detail_mute_action_copy_uuid").fetchSemanticsNodes().isEmpty())
    }
}
