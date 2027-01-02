package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ImInboxTriageSnapshot
import app.linkpoint.viewer.data.ImThreadSnooze
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.UiInteractionSound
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
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ModalTriggerAudioOptOutComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID?) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
        }
        field.set(session, selfId)
    }

    private fun setSessionField(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName).apply {
            isAccessible = true
        }
        field.set(session, value)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun chatReplyLanguageChipEmitsOnlyDrawerOpenWithoutToggleOff() {
        val captured = mutableListOf<UiInteractionSound>()
        var showLanguagePicker by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Column {
                        OutgoingTranslationPreviewStrip(
                            replyLanguageCode = "es",
                            previewState = OutgoingTranslationPreviewState(translatedText = "Hola"),
                            onPickLanguage = { showLanguagePicker = true },
                            onClose = {},
                        )
                        if (showLanguagePicker) {
                            ThemedBottomSheet(
                                onDismissRequest = { showLanguagePicker = false },
                                paneTitleText = "Language picker",
                            ) {
                                Text("Language Picker")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithTag("chat_reply_language_chip").performClick()
        composeRule.waitForIdle()

        assertTrue(showLanguagePicker)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun chatImInboxNewMessageAndSnoozeRowsRespectSingleFireAudioContract() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        val peerId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val snoozedPeerId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val nowMs = 1_000_000L
        var showNewMessageSheet by mutableStateOf(false)
        var selectedFilter by mutableStateOf(ImInboxFilter.ALL)
        var unsnoozedId by mutableStateOf<UUID?>(null)

        val triageSnapshot = ImInboxTriageSnapshot(
            snoozedThreads = mapOf(
                snoozedPeerId to ImThreadSnooze(
                    peerId = snoozedPeerId,
                    peerName = "Snoozed Resident",
                    preview = "See you later",
                    snoozeUntilMs = nowMs + 3_600_000L,
                    snoozedAtMs = nowMs - 10_000L,
                ),
            ),
        )
        val threads = listOf(
            ImThreadSummary(
                peerId = peerId,
                peerName = "Active Resident",
                preview = "Hello there",
                lastTimestampMs = nowMs,
            ),
            ImThreadSummary(
                peerId = snoozedPeerId,
                peerName = "Snoozed Resident",
                preview = "See you later",
                lastTimestampMs = nowMs - 1_000L,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Column {
                        ChatImInboxSection(
                            host = host,
                            chatNavigationState = host.chatNavigationState,
                            imInboxSearchQuery = "",
                            conferenceInvites = emptyList(),
                            sortedConferences = emptyList(),
                            conferenceChat = emptyMap(),
                            unreadConferences = emptyMap(),
                            threads = threads,
                            imsBySession = emptyMap(),
                            unreadIms = emptyMap(),
                            me = null,
                            knownNames = emptyMap(),
                            friends = emptyList(),
                            mutedIds = emptySet(),
                            hideNames = false,
                            residentFallback = "Resident",
                            onComposeNewMessage = { showNewMessageSheet = true },
                            onOpenImThread = { _, _ -> },
                            onCloseImThread = {},
                            triageSnapshot = triageSnapshot,
                            selectedFilter = selectedFilter,
                            onSelectFilter = { selectedFilter = it },
                            onSnoozeThread = { _, _, _, _ -> },
                            onUnsnoozeThread = { unsnoozedId = it },
                            clockMs = { nowMs },
                        )
                        if (showNewMessageSheet) {
                            ThemedBottomSheet(
                                onDismissRequest = { showNewMessageSheet = false },
                                paneTitleText = "New IM sheet",
                            ) {
                                Text("New IM Sheet")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // im_inbox_new_message_button opens modal sheet with only DRAWER_OPEN.
        captured.clear()
        val _ = composeRule.onNodeWithTag("im_inbox_new_message_button").performClick()
        composeRule.waitForIdle()
        assertTrue(showNewMessageSheet)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        showNewMessageSheet = false
        composeRule.waitForIdle()

        // Un-snoozed thread: opening overflow plays BUTTON_TAP; tapping snooze opens ImSnoozePresetSheet with only DRAWER_OPEN.
        captured.clear()
        val _ = composeRule.onNodeWithTag("im_thread_menu_row_$peerId").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("im_thread_snooze_row_$peerId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_snooze_picker_sheet").assertIsDisplayed()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // Dismiss the snooze sheet by selecting a preset before switching to the Snoozed filter.
        val _ = composeRule.onNodeWithTag("im_snooze_preset_1h").performClick()
        composeRule.waitForIdle()

        // Snoozed thread: switch to SNOOZED filter; tapping unsnooze performs immediate action and emits BUTTON_TAP.
        selectedFilter = ImInboxFilter.SNOOZED
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithTag("im_thread_menu_row_$snoozedPeerId").performClick()
        composeRule.waitForIdle()
        captured.clear()
        val _ = composeRule.onNodeWithTag("im_thread_snooze_row_$snoozedPeerId").performClick()
        composeRule.waitForIdle()
        assertEquals(snoozedPeerId, unsnoozedId)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)
    }

    @Test
    fun balanceDialogReceiveLindenButtonEmitsOnlyDrawerOpen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val captured = mutableListOf<UiInteractionSound>()

        setSessionSelfId(host.session, selfId)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        BalanceAndPaymentsDialogContent(
                            host = host,
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("balance_dialog_notices_list")
                .performScrollToNode(hasTestTag("balance_dialog_receive_linden_button"))
            composeRule.waitForIdle()

            captured.clear()
            val _ = composeRule.onNodeWithTag("balance_dialog_receive_linden_button")
                .performClick()
            composeRule.waitForIdle()

            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        } finally {
            setSessionSelfId(host.session, null)
        }
    }

    @Test
    fun settingsBackupExportAndResetButtonsEmitOnlyDrawerOpen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        BackupRestoreResetSection(
                            host = host,
                            accentColor = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithTag("settings_backup_export_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_backup_export_sheet").assertIsDisplayed()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("settings_backup_reset_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }

    @Test
    fun estateToolsBuySellAndAbandonButtonsEmitOnlyDrawerOpen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val otherOwnerId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val captured = mutableListOf<UiInteractionSound>()

        val forSaleParcel = ParcelInfo(
            localId = 10,
            name = "Market Parcel",
            description = "For sale",
            areaSqm = 512,
            ownerId = otherOwnerId,
            maxPrims = 175,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.FOR_SALE,
            salePrice = 250,
            passPrice = 0,
            passHours = 0f,
        )
        val ownedParcel = forSaleParcel.copy(
            localId = 11,
            name = "My Parcel",
            ownerId = selfId,
            parcelFlags = 0L,
            salePrice = 0,
        )
        var currentParcel by mutableStateOf(forSaleParcel)

        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val circuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        setSessionSelfId(host.session, selfId)
        setSessionField(host.session, "sessionIdBacking", UUID.fromString("66666666-6666-4666-8666-666666666666"))
        setSessionField(host.session, "circuit", circuit)
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow<Int?>(host.session, "_balance", 2_000)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            EstateToolsSection(
                                host = host,
                                parcel = currentParcel,
                                onFeedback = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // parcel_buy_btn opens BuyLandModal with only DRAWER_OPEN.
            captured.clear()
            val _ = composeRule.onNodeWithTag("parcel_buy_btn").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

            // Switch to owned parcel to test parcel_sell_btn and parcel_abandon_btn.
            currentParcel = ownedParcel
            composeRule.waitForIdle()

            captured.clear()
            val _ = composeRule.onNodeWithTag("parcel_sell_btn").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

            captured.clear()
            val _ = composeRule.onNodeWithTag("parcel_abandon_btn").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        } finally {
            setSessionFlow(host.session, "_state", ConnectionState.DISCONNECTED)
            setSessionField(host.session, "circuit", null)
            setSessionField(host.session, "sessionIdBacking", null)
            setSessionSelfId(host.session, null)
            circuit.close()
            testScope.cancel()
        }
    }

    @Test
    fun worldAoDrawerRenameNewSetAndNotecardPickerTriggersEmitOnlyDrawerOpen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    WorldAoDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Expand AO Set Management accordion to expose rename, new set, and import notecard triggers.
        val _ = composeRule.onNodeWithTag("ao_set_management_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithTag("ao_rename_set_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("ao_new_set_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("ao_import_notecard_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }
}
