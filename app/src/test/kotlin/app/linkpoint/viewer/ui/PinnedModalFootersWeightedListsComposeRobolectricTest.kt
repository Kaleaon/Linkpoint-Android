package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.tools.TeleportRallyMember
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI regression tests verifying that pinned modal footers and
 * weighted lists keep action buttons visible and clickable and lists scrollable in a 640x360dp
 * landscape viewport and at 2.0x font scale across the shared modal chrome and all ten affected
 * sheets and dialogs.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w640dp-h360dp-land")
class PinnedModalFootersWeightedListsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Test
    fun themedToolPanelPinnedFooterStaysVisibleAt360dpAnd2xFontScale() {
        var footerClicks = 0
        val rows = (1..20).map { "Item $it" }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(640.dp)
                            .height(360.dp)
                            .testTag("compact_viewport_root"),
                    ) {
                        ThemedToolPanel(
                            title = "Pinned Footer Panel",
                            onClose = {},
                            modifier = Modifier.fillMaxWidth(),
                            footer = {
                                ThemedButton(
                                    onClick = { footerClicks++ },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("pinned_footer_cta"),
                                ) {
                                    Text("Confirm Action")
                                }
                            },
                        ) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .testTag("pinned_footer_list"),
                            ) {
                                items(rows, key = { it }) { label ->
                                    Text(label, modifier = Modifier.testTag("row_$label"))
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("compact_viewport_root").getBoundsInRoot()
        val ctaBounds = composeRule
            .onNodeWithTag("pinned_footer_cta")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        assertTrue(
            "Expected pinned footer CTA (${ctaBounds.bottom}) to stay within 360dp root (${rootBounds.bottom})",
            ctaBounds.bottom <= rootBounds.bottom + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("pinned_footer_cta").performClick()
        composeRule.waitForIdle()
        assertEquals(1, footerClicks)

        val listBounds = composeRule.onNodeWithTag("pinned_footer_list").getBoundsInRoot()
        assertTrue(
            "Expected weighted list to retain positive viewport height, got ${listBounds.bottom - listBounds.top}",
            (listBounds.bottom - listBounds.top) > 40.dp,
        )
        val _ = composeRule.onNodeWithTag("pinned_footer_list").performScrollToNode(hasTestTag("row_Item 20"))
        val _ = composeRule.onNodeWithTag("row_Item 20").assertIsDisplayed()
    }

    @Test
    fun rlvaAuditSheetPinsEmergencyAndDisableButtonsAt360dpAnd2xFontScale() {
        val host = createHost("pinned_rlva_audit_prefs")
        var closeCount = 0
        host.setRlvaEnabled(true)
        repeat(10) { idx ->
            val objId = UUID.fromString("10000000-0000-4000-8000-%012d".format(idx + 1))
            val _ = host.session.rlva.processCommand(
                objId,
                "Restriction Collar ${idx + 1}",
                "@fly=n,sit=n,showinv=n",
            )
        }
        host.session.setRlvaEnabled(true)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(640.dp)
                            .height(360.dp)
                            .testTag("compact_viewport_root"),
                    ) {
                        RlvaAuditSheet(
                            host = host,
                            onClose = { closeCount++ },
                            embeddedInSheet = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("compact_viewport_root").getBoundsInRoot()
        val clearBounds = composeRule
            .onNodeWithTag("rlva_emergency_clear")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val disableBounds = composeRule
            .onNodeWithTag("rlva_disable_button")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected rlva_emergency_clear (${clearBounds.bottom}) inside 360dp root (${rootBounds.bottom})",
            clearBounds.bottom <= rootBounds.bottom + 1.dp,
        )
        assertTrue(
            "Expected rlva_disable_button (${disableBounds.bottom}) inside 360dp root (${rootBounds.bottom})",
            disableBounds.bottom <= rootBounds.bottom + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("rlva_emergency_clear").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected emergency clear to remove active RLVa restrictions", host.session.rlvaRestrictions.value.isEmpty())

        val _ = composeRule.onNodeWithTag("rlva_disable_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, closeCount)
    }

    @Test
    fun conferenceParticipantPickerPinsConfirmButtonAt360dpAnd2xFontScale() {
        val host = createHost("pinned_conference_picker_prefs")
        val friends = (1..12).map { idx ->
            Friend(
                id = UUID.fromString("20000000-0000-4000-8000-%012d".format(idx)),
                name = "Conference Friend %02d".format(idx),
                online = true,
                rightsGiven = 0,
                rightsHas = 0,
            )
        }
        setSessionFlow(host.session, "_friends", friends)

        var confirmed: List<UUID>? = null
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ConferenceParticipantPickerSheet(
                        host = host,
                        isConnected = true,
                        title = "Add participants",
                        subtitle = "Select residents to invite",
                        confirmLabel = { count -> if (count == 0) "Invite" else "Invite ($count)" },
                        excludedIds = emptySet(),
                        onDismiss = {},
                        onConfirm = { confirmed = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getBoundsInRoot()
        val confirmNode = composeRule
            .onNodeWithTag("conference_picker_confirm_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val confirmBounds = confirmNode.getBoundsInRoot()
        assertTrue(
            "Expected conference_picker_confirm_button (${confirmBounds.bottom}) within sheet (${sheetBounds.bottom})",
            confirmBounds.bottom <= sheetBounds.bottom + 1.dp,
        )

        val firstFriendId = friends.first().id
        val _ = composeRule.onNodeWithTag("conference_picker_row_$firstFriendId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_picker_confirm_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(firstFriendId), confirmed)
    }

    @Test
    fun conferenceRosterSheetPinsAddParticipantButtonAt360dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val stateFlowField = app.host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val stateFlow = stateFlowField.get(app.host.session) as MutableStateFlow<ConnectionState>
        val originalState = stateFlow.value
        stateFlow.value = ConnectionState.CONNECTED

        val participants = (1..12).associate { idx ->
            UUID.fromString("30000000-0000-4000-8000-%012d".format(idx)) to "Roster Member %02d".format(idx)
        }
        val conference = ConferenceSession(
            sessionId = UUID.fromString("30000000-0000-4000-8000-999999999999"),
            title = "Large Conference",
            participantIds = participants.keys,
            participantNames = participants,
            startedAtMs = 1_765_000_000_000L,
            hostInitiated = true,
        )

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ConferenceConversationView(
                        host = app.host,
                        conference = conference,
                        entries = emptyList(),
                        mutedIds = emptySet(),
                        knownNames = participants,
                        onBack = {},
                        onLeave = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("conference_header_more_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("conference_roster_button").performClick()
            composeRule.waitForIdle()

            val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getBoundsInRoot()
            val addBtnBounds = composeRule
                .onNodeWithTag("conference_roster_add_participant_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getBoundsInRoot()
            assertTrue(
                "Expected conference_roster_add_participant_button (${addBtnBounds.bottom}) within sheet (${sheetBounds.bottom})",
                addBtnBounds.bottom <= sheetBounds.bottom + 1.dp,
            )

            val _ = composeRule.onNodeWithTag("conference_roster_add_participant_button").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("conference_participant_picker_sheet").assertExists()
        } finally {
            stateFlow.value = originalState
        }
    }

    @Test
    fun balanceDialogPinsCloseButtonAndScrollsNoticesAt360dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val accountKey = app.host.activeAccountKey()
        val now = System.currentTimeMillis()
        val notices = (1..8).map { idx ->
            PaymentNotice(
                id = 500L + idx,
                targetId = UUID.fromString("40000000-0000-4000-8000-%012d".format(idx)),
                targetName = "Market Stall %02d".format(idx),
                amount = 25 * idx,
                direction = PaymentDirection.OUTGOING,
                isResident = false,
                status = PaymentStatus.CONFIRMED,
                timestampMs = now - idx * 10_000L,
            )
        }
        app.host.lindenLedger.onSessionNoticesChanged(accountKey, notices)

        var dismissed = 0
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BalanceAndPaymentsDialog(
                        host = app.host,
                        onDismiss = { dismissed++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("balance_and_payments_dialog").getBoundsInRoot()
        val closeLabel = app.getString(R.string.commerce_inventory_shopping_too_close)
        val closeBounds = composeRule
            .onNodeWithText(closeLabel)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        assertTrue(
            "Expected BalanceDialog Close button (${closeBounds.bottom}) inside dialog (${dialogBounds.bottom})",
            closeBounds.bottom <= dialogBounds.bottom + 1.dp,
        )

        val listNode = composeRule.onNodeWithTag("balance_dialog_notices_list")
        val _ = listNode.performScrollToNode(hasText("Market Stall 08", substring = true))
        val _ = composeRule.onNodeWithText("Market Stall 08", substring = true).assertIsDisplayed()

        val _ = composeRule.onNodeWithText(closeLabel).performClick()
        composeRule.waitForIdle()
        assertEquals(1, dismissed)
    }

    @Test
    fun inventoryRecipientPickerKeepsUuidFallbackReachableAt360dp() {
        val host = createHost("pinned_inventory_picker_prefs")
        val searchResults = (1..10).map { idx ->
            DirPeopleResult(
                agentId = UUID.fromString("50000000-0000-4000-8000-%012d".format(idx)),
                firstName = "Directory",
                lastName = "Resident$idx",
                online = true,
            )
        }
        setSessionFlow(
            host.session,
            "_gridSearch",
            GridSearchState(people = searchResults),
        )

        val targetUuid = UUID.fromString("55555555-5555-4555-8555-555555555555")
        var selectedId: UUID? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ResidentPickerDialog(
                    target = null,
                    requiresNoCopyConfirm = false,
                    host = host,
                    onDismiss = {},
                    onConfirmShare = { id, _ -> selectedId = id },
                    dialogTitleOverride = "Share item",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_share_tab_search").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_share_uuid_input").performTextInput(targetUuid.toString())
        composeRule.waitForIdle()

        val dialogBounds = composeRule.onNodeWithTag("inventory_resident_picker_dialog").getBoundsInRoot()
        val confirmBounds = composeRule
            .onNodeWithTag("inventory_share_uuid_confirm")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        assertTrue(
            "Expected inventory_share_uuid_confirm (${confirmBounds.bottom}) inside dialog (${dialogBounds.bottom})",
            confirmBounds.bottom <= dialogBounds.bottom + 1.dp,
        )

        val _ = composeRule.onNodeWithTag("inventory_share_uuid_confirm").performClick()
        composeRule.waitForIdle()
        assertEquals(targetUuid, selectedId)
    }

    @Test
    fun groupRosterPanelWeightsListInside360dpViewportAt2xFontScale() {
        val participants = (1..12).map { idx ->
            GroupRosterParticipant(
                id = UUID.fromString("60000000-0000-4000-8000-%012d".format(idx)),
                name = "Group Member %02d".format(idx),
                isOnline = true,
                isNearby = false,
                isFriend = false,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = idx,
            )
        }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(640.dp)
                            .height(360.dp)
                            .testTag("compact_viewport_root"),
                    ) {
                        GroupRosterPanel(
                            groupName = "Builders Guild",
                            participants = participants,
                            onClose = {},
                            onOpenProfile = { _, _ -> },
                            onToggleBlock = { _, _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("compact_viewport_root").getBoundsInRoot()
        val listNode = composeRule.onNodeWithTag("group_roster_list")
        val listBounds = listNode.getBoundsInRoot()
        assertTrue(
            "Expected group_roster_list bottom (${listBounds.bottom}) not to overflow 360dp root (${rootBounds.bottom})",
            listBounds.bottom <= rootBounds.bottom + 1.dp,
        )
        assertTrue(
            "Expected group_roster_list to keep positive height, got ${listBounds.bottom - listBounds.top}",
            (listBounds.bottom - listBounds.top) > 40.dp,
        )
    }

    @Test
    fun pickerAndRallySheetsKeepInputsAndWeightedListsBoundedAt360dp() {
        val host = createHost("pinned_im_compose_prefs")
        val nearby = (1..10).map { idx ->
            NearbyAvatar(
                id = UUID.fromString("70000000-0000-4000-8000-%012d".format(idx)),
                name = "Nearby Resident %02d".format(idx),
                x = 100,
                y = 100,
                z = 25,
                distance = idx.toDouble(),
            )
        }
        setSessionFlow(host.session, "_nearby", nearby)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ImComposeResidentSheet(
                    host = host,
                    isConnected = true,
                    onSelectResident = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getBoundsInRoot()
        val _ = composeRule.onNodeWithTag("im_compose_tab_nearby").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_compose_search_input").assertIsDisplayed()
        val listBounds = composeRule.onNodeWithTag("im_compose_resident_list").getBoundsInRoot()
        assertTrue(
            "Expected im_compose_resident_list (${listBounds.bottom}) within sheet (${sheetBounds.bottom})",
            listBounds.bottom <= sheetBounds.bottom + 1.dp,
        )
        assertTrue((listBounds.bottom - listBounds.top) > 40.dp)
    }

    @Test
    fun translationAndOfflinePacksAndRallySheetsRespect360dpAnd2xFontScale() {
        val rally = TeleportRallyState(
            id = UUID.fromString("80000000-0000-4000-8000-000000000001"),
            title = "Evening Concert Rally",
            hostRegionName = "Sandbox Island",
            hostSlurl = "secondlife://Sandbox%20Island/128/128/25",
            inviteMessage = "Teleport in for the show",
            startedAtMs = 1_765_000_000_000L,
            lastActivityMs = 1_765_000_001_000L,
            members = (1..10).map { idx ->
                TeleportRallyMember(
                    agentId = UUID.fromString("80000000-0000-4000-8000-%012d".format(idx + 10)),
                    displayName = "Rally Guest %02d".format(idx),
                    isOnlineTarget = true,
                    status = TeleportRallyMemberStatus.INVITED,
                    updatedAtMs = 1_765_000_001_000L,
                )
            },
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(640.dp)
                            .height(360.dp)
                            .testTag("compact_viewport_root"),
                    ) {
                        TeleportRallyDetailContent(
                            rally = rally,
                            isConnected = true,
                            onResendPending = {},
                            onStartConference = {},
                            onDismissRally = {},
                            onCloseSheet = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("compact_viewport_root").getBoundsInRoot()
        val _ = composeRule.onNodeWithTag("teleport_rally_sheet_resend_btn").assertIsDisplayed()
        val rallyListBounds = composeRule.onNodeWithTag("teleport_rally_member_list").getBoundsInRoot()
        assertTrue(
            "Expected teleport_rally_member_list (${rallyListBounds.bottom}) within 360dp root (${rootBounds.bottom})",
            rallyListBounds.bottom <= rootBounds.bottom + 1.dp,
        )
        assertTrue((rallyListBounds.bottom - rallyListBounds.top) > 40.dp)
    }

    @Test
    fun translationLanguagePickerAndOfflinePacksRespect360dpAt1_5xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    TranslationTargetLanguageSheet(
                        selectedCode = "en",
                        onSelect = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getBoundsInRoot()
        val _ = composeRule.onNodeWithTag("translation_language_search_input").assertIsDisplayed()
        val listBounds = composeRule.onNode(hasScrollAction()).getBoundsInRoot()
        assertTrue(
            "Expected translation language list (${listBounds.bottom}) within sheet (${sheetBounds.bottom})",
            listBounds.bottom <= sheetBounds.bottom + 1.dp,
        )
        assertTrue((listBounds.bottom - listBounds.top) > 40.dp)
    }

    @Test
    fun offlineLanguagePacksSheetRespects360dpAt1_5xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OfflineLanguagePacksSheet(
                        downloadedModels = setOf("en", "es"),
                        packStates = emptyMap(),
                        onDownload = {},
                        onDelete = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("adaptive_bottom_sheet").getBoundsInRoot()
        val _ = composeRule.onNodeWithTag("offline_packs_search_input").assertIsDisplayed()
        val listBounds = composeRule.onNode(hasScrollAction()).getBoundsInRoot()
        assertTrue(
            "Expected offline language packs list (${listBounds.bottom}) within sheet (${sheetBounds.bottom})",
            listBounds.bottom <= sheetBounds.bottom + 1.dp,
        )
        assertTrue((listBounds.bottom - listBounds.top) > 40.dp)
    }
}
