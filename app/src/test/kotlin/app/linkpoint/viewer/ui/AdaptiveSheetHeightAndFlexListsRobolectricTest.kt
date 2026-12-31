package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.TeleportRallyMember
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.viewer.CompanionAltState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.AdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that presentation-aware sheet height primitives
 * and [adaptiveSheetListHeight] fill tablet side-sheet and modal space without bottom voids,
 * shrink cleanly under an active keyboard inset, and preserve bounded compact phone / landscape
 * behavior without crashing under unified scroll.
 */
@RunWith(RobolectricTestRunner::class)
class AdaptiveSheetHeightAndFlexListsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFriends(session: ViewerSession, friends: List<Friend>) {
        val field = ViewerSession::class.java.getDeclaredField("_friends")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<List<Friend>>).value = friends
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    private fun sampleFriends(count: Int = 24): List<Friend> = (1..count).map { idx ->
        Friend(
            id = UUID.fromString("00000000-0000-4000-8000-%012d".format(idx)),
            name = "Resident %02d".format(idx),
            rightsGiven = 0,
            rightsHas = 0,
            online = idx % 2 == 0,
        )
    }

    private fun sampleContactSets(count: Int = 20): List<ContactSet> = (1..count).map { idx ->
        ContactSet(
            id = "set_$idx",
            name = "Contact Set %02d".format(idx),
            colorArgb = 0xFF1565C0L,
            memberIds = emptyList(),
        )
    }

    private fun sampleRally(count: Int = 24): TeleportRallyState = TeleportRallyState(
        id = UUID.fromString("00000000-0000-4000-9000-000000000001"),
        title = "Tablet Rally",
        hostRegionName = "Sandcastle",
        hostSlurl = "secondlife://Sandcastle/128/128/25",
        inviteMessage = "Meet at the plaza",
        startedAtMs = 1_700_000_000_000L,
        lastActivityMs = 1_700_000_001_000L,
        members = (1..count).map { idx ->
            TeleportRallyMember(
                agentId = UUID.fromString("00000000-0000-4000-8100-%012d".format(idx)),
                displayName = "Rally Member %02d".format(idx),
                isOnlineTarget = true,
                status = if (idx % 2 == 0) {
                    TeleportRallyMemberStatus.ARRIVED
                } else {
                    TeleportRallyMemberStatus.INVITED
                },
                updatedAtMs = 1_700_000_000_000L + idx,
            )
        },
    )

    @Test
    fun commandPaletteFillsTabletSideSheetOnPortrait() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldCommandPaletteSheet(
                    host = app.host,
                    onDismiss = {},
                    onDispatchShortcutAction = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule
            .onNodeWithTag("adaptive_trailing_side_sheet")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val contentBounds = composeRule
            .onNodeWithTag("command_palette_content")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected CommandPaletteSheet (portrait) to fill side sheet (>= 1100dp), got ${contentBounds.height} inside ${sheetBounds.height}",
            contentBounds.height >= 1100.dp,
        )
    }

    @Test
    fun commandPaletteFillsTabletSideSheetOnLandscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                WorldCommandPaletteSheet(
                    host = app.host,
                    onDismiss = {},
                    onDispatchShortcutAction = {},
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule
            .onNodeWithTag("adaptive_trailing_side_sheet")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val contentBounds = composeRule
            .onNodeWithTag("command_palette_content")
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected CommandPaletteSheet (landscape) to fill side sheet (>= 700dp), got ${contentBounds.height} inside ${sheetBounds.height}",
            contentBounds.height >= 700.dp,
        )
    }

    @Test
    fun roleplayStudioFillsTabletSideSheetOnPortrait() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        (1..12).forEach { idx ->
            app.host.saveRoleplayPersona(
                RoleplayPersona(
                    id = "persona_$idx",
                    displayName = "Persona $idx",
                ),
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                PersonaStudioSheet(
                    host = app.host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()
        val personaSheetBounds = composeRule
            .onNodeWithTag("adaptive_trailing_side_sheet")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected RoleplayStudioUi side sheet to fill 840x1280dp height, got ${personaSheetBounds.height}",
            personaSheetBounds.height >= 1150.dp,
        )
    }

    @Test
    fun postUnpackTriageFillsTabletSideSheetOnPortrait() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        val rootFolderId = UUID.fromString("00000000-0000-4000-7000-000000000001")
        val unpackedFolderId = UUID.fromString("00000000-0000-4000-7000-000000000002")
        val triageItems = (1..15).map { idx ->
            val id = UUID.fromString("00000000-0000-4000-7100-%012d".format(idx))
            InventoryItem(
                id = id,
                parentId = unpackedFolderId,
                name = "Unpacked Item $idx",
                assetType = 6,
                invType = 6,
                description = "",
                assetId = id,
            )
        }
        setSessionInventory(
            app.host.session,
            InventoryState(
                rootId = rootFolderId,
                folders = mapOf(
                    rootFolderId to InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                    unpackedFolderId to InventoryFolder(unpackedFolderId, rootFolderId, "Unpacked Crate", -1, 1),
                ),
                items = mapOf(unpackedFolderId to triageItems),
                loaded = setOf(rootFolderId, unpackedFolderId),
            ),
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                PostUnpackTriageSheet(
                    host = app.host,
                    folderId = unpackedFolderId,
                    sourceBoxItemId = null,
                    onDismiss = {},
                    onCompleted = {},
                )
            }
        }
        composeRule.waitForIdle()
        val triageBounds = composeRule
            .onNodeWithTag("post_unpack_triage_sheet")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected PostUnpackTriageSheet to fill 840x1280dp side sheet (>= 1100dp), got ${triageBounds.height}",
            triageBounds.height >= 1100.dp,
        )
    }

    @Test
    fun presenceAndLogsFillsTabletSideSheetOnPortrait() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ChatLogHistorySheet(
                    host = app.host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val logsBodyBounds = composeRule
            .onNodeWithTag("chat_logs_body_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected ChatLogHistorySheet body list to expand beyond 620dp cap on 840x1280dp, got ${logsBodyBounds.height}",
            logsBodyBounds.height >= 900.dp,
        )
    }

    @Test
    fun altMonitorFillsTabletSideSheetOnPortrait() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        val altProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Tablet.Alt",
            startLocation = "last",
        )
        val altState = CompanionAltState(
            accountScope = altProfile.normalizedIdentity(),
            profile = altProfile,
            gridLabel = Grid.AGNI.label,
            connectionState = ConnectionState.CONNECTED,
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalAdaptiveSheetSpec provides AdaptiveSheetSpec(
                        presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                        maxWidth = 480.dp,
                    ),
                ) {
                    Box(modifier = Modifier.width(480.dp).height(1280.dp)) {
                        AltMonitorSheetContent(
                            alts = listOf(altState),
                            selectedAccountScope = altState.accountScope,
                            onSelectAlt = {},
                            onManageAlts = {},
                            onClose = {},
                            onPromoteTo3d = {},
                            onDisconnect = {},
                            onAcceptOffer = { _, _ -> true },
                            onDeclineOffer = { _, _ -> true },
                            onSelectReplyPeer = { _, _, _ -> },
                            onSendReply = { _, _, _, _ -> true },
                            onReconnect = { _, _ -> },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val altContentBounds = composeRule
            .onNodeWithTag("alt_monitor_sheet_content")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected AltMonitorSheetContent to fill 1280dp side sheet beyond 760dp cap, got ${altContentBounds.height}",
            altContentBounds.height >= 1200.dp,
        )
    }

    @Test
    fun chatEmojiPickerExpandsOnPortraitTablet() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ChatEmojiPickerSheet(
                    recentShortcodes = emptyList(),
                    onSelectEmoji = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val portraitGridBounds = composeRule
            .onNodeWithTag("chat_emoji_picker_grid")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected emoji grid to expand on 840x1280dp portrait (>= 800dp), got ${portraitGridBounds.height}",
            portraitGridBounds.height >= 800.dp,
        )
    }

    @Test
    fun chatEmojiPickerExpandsOnLandscapeTablet() {
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ChatEmojiPickerSheet(
                    recentShortcodes = emptyList(),
                    onSelectEmoji = {},
                    onDismiss = {},
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                )
            }
        }
        composeRule.waitForIdle()
        val landscapeGridBounds = composeRule
            .onNodeWithTag("chat_emoji_picker_grid")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected emoji grid to expand on 1280x800dp landscape (>= 450dp), got ${landscapeGridBounds.height}",
            landscapeGridBounds.height >= 450.dp,
        )
    }

    @Test
    fun chatEmojiPickerShrinksCleanlyUnder240dpKeyboardInsetOn840x560dp() {
        RuntimeEnvironment.setQualifiers("w840dp-h560dp-land")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalAdaptiveSheetSpec provides AdaptiveSheetSpec(
                        presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                        maxWidth = 340.dp,
                    ),
                    LocalCompactChromeUnifiedScroll provides false,
                ) {
                    // 560dp viewport - 240dp IME inset - 56dp sheet title bar = 264dp body space.
                    Box(
                        modifier = Modifier
                            .width(340.dp)
                            .height(264.dp)
                            .testTag("ime_shrunk_drawer_root"),
                    ) {
                        ViewportBoundedSheetBody(
                            horizontalPadding = 12.dp,
                            verticalSpacing = 8.dp,
                            header = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(56.dp)
                                        .testTag("ime_test_search"),
                                )
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("ime_test_tabs"),
                                )
                            },
                            body = { _ ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .adaptiveSheetListHeight(
                                            columnScope = this,
                                            phoneMaxHeight = 280.dp,
                                            phoneMinHeight = 200.dp,
                                            useWeightOnBottomSheet = true,
                                        )
                                        .testTag("ime_test_grid"),
                                )
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val imeRootBounds = composeRule.onNodeWithTag("ime_shrunk_drawer_root").getBoundsInRoot()
        val _ = composeRule.onNodeWithTag("ime_test_search").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ime_test_tabs").assertIsDisplayed()
        val imeGridBounds = composeRule
            .onNodeWithTag("ime_test_grid")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected grid (${imeGridBounds.height}) to shrink below old 200dp min floor under 240dp IME inset",
            imeGridBounds.height > 100.dp && imeGridBounds.height < 200.dp,
        )
        assertTrue(
            "Expected grid bottom (${imeGridBounds.bottom}) to stay within 320dp available height (${imeRootBounds.bottom})",
            imeGridBounds.bottom <= imeRootBounds.bottom + 1.dp,
        )
    }

    @Test
    fun appearancePickerFillsTabletSideSheet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val sideSheetBounds = composeRule
            .onNodeWithTag("adaptive_trailing_side_sheet")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val sideHeaderBounds = composeRule
            .onNodeWithTag("tool_panel_chrome_header")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val sideBodyBounds = composeRule
            .onNodeWithTag("appearance_sheet_body")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val sideExpectedBodyHeight = sideSheetBounds.height - sideHeaderBounds.height
        assertTrue(
            "Expected AppearancePicker body (${sideBodyBounds.height}) to fill TRAILING_SIDE_SHEET below header ($sideExpectedBodyHeight, total=${sideSheetBounds.height})",
            sideBodyBounds.height >= sideExpectedBodyHeight - 48.dp,
        )
    }

    @Test
    fun appearancePickerFillsTabletCenteredModal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        RuntimeEnvironment.setQualifiers("w1280dp-h800dp-land")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val modalBounds = composeRule
            .onNodeWithTag("adaptive_centered_modal")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val modalHeaderBounds = composeRule
            .onNodeWithTag("tool_panel_chrome_header")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val modalBodyBounds = composeRule
            .onNodeWithTag("appearance_sheet_body")
            .assertIsDisplayed()
            .getBoundsInRoot()
        val modalExpectedBodyHeight = modalBounds.height - modalHeaderBounds.height
        assertTrue(
            "Expected AppearancePicker body (${modalBodyBounds.height}) to fill CENTERED_MODAL below header ($modalExpectedBodyHeight, total=${modalBounds.height})",
            modalBodyBounds.height >= modalExpectedBodyHeight - 48.dp,
        )
    }

    @Test
    fun appearancePickerKeepsPhoneHeightFraction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.resetCustomTheme()
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val phoneBodyBounds = composeRule
            .onNodeWithTag("appearance_sheet_body")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected AppearancePicker body on 360x640dp phone to remain <= 580dp, got ${phoneBodyBounds.height}",
            phoneBodyBounds.height <= 580.dp,
        )
    }

    @Test
    fun imComposeResidentSheetExpandsBeyond360dpOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFriends(app.host.session, sampleFriends(24))
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ImComposeResidentSheet(
                    host = app.host,
                    isConnected = true,
                    onDismiss = {},
                    onSelectResident = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("im_compose_resident_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected ImComposeResidentSheet list > 600dp on tablet, got $height", height > 600.dp)
    }

    @Test
    fun conferenceParticipantPickerSheetExpandsBeyond360dpOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        setSessionFriends(app.host.session, sampleFriends(24))
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ConferenceParticipantPickerSheet(
                    host = app.host,
                    isConnected = true,
                    title = "Add participants",
                    subtitle = "Choose residents",
                    confirmLabel = { "Invite ($it)" },
                    excludedIds = emptySet(),
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("conference_picker_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected ConferenceParticipantPickerSheet list > 600dp on tablet, got $height", height > 600.dp)
    }

    @Test
    fun conferenceRosterSheetExpandsBeyond360dpOnTablet() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val friends = sampleFriends(24)
        setSessionFriends(app.host.session, friends)
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        val conference = ConferenceSession(
            sessionId = UUID.fromString("00000000-0000-4000-8200-000000000001"),
            title = "Tablet Conference",
            participantIds = friends.map { it.id }.toSet(),
            participantNames = friends.associate { it.id to (it.name ?: "Resident") },
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ConferenceConversationView(
                    host = app.host,
                    conference = conference,
                    entries = emptyList(),
                    mutedIds = emptySet(),
                    knownNames = conference.participantNames,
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
        val height = composeRule
            .onNodeWithTag("conference_roster_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected ConferenceConversation roster list > 600dp on tablet, got $height", height > 600.dp)
    }

    @Test
    fun translationLanguagePickerExpandsOnTablet() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                TranslationTargetLanguageSheet(
                    selectedCode = "en",
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("translation_language_picker_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected TranslationTargetLanguageSheet list > 600dp on tablet, got $height", height > 600.dp)
    }

    @Test
    fun offlineLanguagePacksExpandsOnTablet() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OfflineLanguagePacksSheet(
                    downloadedModels = setOf("en"),
                    packStates = emptyMap(),
                    onDownload = {},
                    onDelete = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("offline_language_packs_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected OfflineLanguagePacksSheet list > 600dp on tablet, got $height", height > 600.dp)
    }

    @Test
    fun contactSetsManagerSheetExpandsOnTablet() {
        val friends = sampleFriends(24)
        val sets = sampleContactSets(20)
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ContactSetsManagerSheet(
                    sets = sets,
                    friends = friends,
                    onCreateSet = { _, _, _, _ -> },
                    onUpdateSet = { _, _, _, _, _ -> },
                    onDeleteSet = {},
                    onSetMembers = { _, _ -> },
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("contact_sets_manager_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected ContactSetsManagerSheet list > 600dp on tablet, got $height", height > 600.dp)
    }

    @Test
    fun teleportRallyDetailSheetExpandsOnTablet() {
        val rally = sampleRally(24)
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                TeleportRallyDetailSheet(
                    rally = rally,
                    isConnected = true,
                    onResendPending = {},
                    onStartConference = {},
                    onDismissRally = {},
                    onCloseSheet = {},
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("teleport_rally_member_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected TeleportRallyDetailSheet list > 600dp on tablet, got $height", height > 600.dp)
    }

    @Test
    fun notecardReaderSheetExpandsBeyond560dpOnTablet() {
        RuntimeEnvironment.setQualifiers("w840dp-h1280dp-port")
        val longNotecardBody = (1..80).joinToString("\n") { "Notecard line $it with sample content for tablet reading." }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                NotecardReaderBottomSheet(
                    notecardKey = "nc_tablet",
                    title = "Tablet Notecard",
                    loading = false,
                    error = null,
                    body = longNotecardBody,
                    embeddedItems = emptyList(),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("notecard_reader_content_column")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected NotecardReaderBottomSheet column > 800dp on tablet, got $height", height > 800.dp)
    }

    @Test
    fun contentReaderSheetsStayBoundedOn360x640dpPhone() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-port")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                TranslationTargetLanguageSheet(
                    selectedCode = "en",
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("translation_language_picker_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue("Expected TranslationTargetLanguageSheet list <= 361dp on 360x640dp phone, got $height", height <= 361.dp)
    }

    @Test
    fun contentReaderSheetsStayBoundedOn640x360dpCompactLandscape() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                TranslationTargetLanguageSheet(
                    selectedCode = "en",
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val height = composeRule
            .onNodeWithTag("translation_language_picker_list")
            .assertIsDisplayed()
            .getBoundsInRoot()
            .height
        assertTrue(
            "Expected TranslationTargetLanguageSheet list bounded (<= 361dp) on 640x360dp compact landscape, got $height",
            height <= 361.dp,
        )
    }

    @Test
    fun unifiedScrollPreventsUnboundedWeightCrashEvenOnSideSheet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalAdaptiveSheetSpec provides AdaptiveSheetSpec(
                        presentation = AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                        maxWidth = 480.dp,
                    ),
                    LocalCompactChromeUnifiedScroll provides true,
                ) {
                    Column(modifier = Modifier.width(480.dp).height(360.dp)) {
                        Box(
                            modifier = Modifier
                                .adaptiveSheetListHeight(
                                    columnScope = this,
                                    phoneMaxHeight = 360.dp,
                                    useWeightOnBottomSheet = true,
                                )
                                .testTag("unified_scroll_bounded_box"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("unified_scroll_bounded_box").assertExists()
    }
}
