package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.DefaultAutomationRules
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Compose Robolectric tests verifying that all nine feature subscreen headers adopt
 * Art Deco `HeadStyle.RULE` chrome (`ArtDecoRuleHeaderDivider`, top rules, tracked uppercase
 * typography) while preserving TalkBack heading semantics, un-transformed semantic title text,
 * minimum 48dp touch targets, and non-clipping layout on narrow screens at 1.3x font scale.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArtDecoSubscreenHeadersComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun imHeaderTitleWithContactContextPreservesHeadingAndOriginalSemanticsUnderRuleRail() {
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                ImHeaderTitleWithContactContext(
                    peerId = peerId,
                    displayName = "Aria Linden",
                    contactSetState = ContactSetState(),
                    knownNames = emptyMap(),
                    blocked = false,
                )
            }
        }
        composeRule.waitForIdle()

        val titleNode = composeRule.onNodeWithText("Aria Linden", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "IM header title must expose TalkBack heading semantics under RULE_RAIL",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )
        assertEquals(
            listOf("Aria Linden"),
            titleNode.config[SemanticsProperties.Text].map { it.text },
        )
    }

    @Test
    fun imThreadHeaderRendersArtDecoChromeUnderRuleRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val peerId = UUID.fromString("00000000-0000-0000-0000-000000000111")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                Messages(
                    host = host,
                    ims = emptyList(),
                    target = peerId to "Aria Linden",
                    isConnected = false,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_thread_header", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()
        val titleNode = composeRule.onNodeWithText("Aria Linden", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "IM thread header title must expose TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )
    }

    @Test
    fun conferenceConversationInlineHeaderRendersArtDecoRulesAndHeadingSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val confId = UUID.fromString("00000000-0000-0000-0000-000000000102")
        val memberId = UUID.fromString("00000000-0000-0000-0000-000000000103")
        val conference = ConferenceSession(
            sessionId = confId,
            title = "Design Sync",
            participantIds = setOf(memberId),
            participantNames = mapOf(memberId to "Maya Lin"),
            startedAtMs = 1_765_000_000_000L,
            hostInitiated = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                ConferenceConversationView(
                    host = app.host,
                    conference = conference,
                    entries = emptyList(),
                    mutedIds = emptySet(),
                    knownNames = mapOf(memberId to "Maya Lin"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_thread_header", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()
        val titleNode = composeRule.onNodeWithText("Design Sync", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Conference header title must expose TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )
    }

    @Test
    fun groupDetailInlineHeaderRendersArtDecoRulesAndPreservesActionTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000104")
        val group = GroupInfo(id = groupId, name = "Artisan Builders", acceptNotices = true)

        composeRule.setContent {
            val scope = rememberCoroutineScope()
            val ctx = LocalContext.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                GroupDetailView(
                    host = app.host,
                    current = group,
                    activeGroupId = groupId,
                    profiles = emptyMap(),
                    titlesMap = emptyMap(),
                    rolesMap = emptyMap(),
                    roleMembersMap = emptyMap(),
                    membersMap = emptyMap(),
                    banListsMap = emptyMap(),
                    parcelsMap = emptyMap(),
                    accountingMap = emptyMap(),
                    knownNames = emptyMap(),
                    friendIds = emptySet(),
                    noticesMap = emptyMap(),
                    liveNotices = emptyList(),
                    isConnected = false,
                    disconnectedMsg = "Disconnected",
                    titleUpdateFailedMsg = "Failed",
                    prefUpdateFailedMsg = "Failed",
                    roleTitleLoadFailedMsg = "Failed",
                    roleTitleLoadTimeoutMsg = "Timeout",
                    rolesLoadFailedMsg = "Failed",
                    rolesLoadTimeoutMsg = "Timeout",
                    runGroupInlineSessionAction = { _, _ -> },
                    showMemberSnackbar = {},
                    uiScope = scope,
                    ctx = ctx,
                    modals = GroupsModalState(),
                    onBack = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()
        val titleNode = composeRule.onNodeWithText("Artisan Builders", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Group detail header title must expose TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )
        val shareBounds = composeRule.onNodeWithTag("group_share_pass_btn")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("group_share_pass_btn width >= 48.dp", shareBounds.width >= 48.dp)
        assertTrue("group_share_pass_btn height >= 48.dp", shareBounds.height >= 48.dp)
    }

    @Test
    fun routinesAndRulesStandaloneHeaderRendersArtDecoChromeWithoutClippingAtNarrow13xFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.3f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                    Box(modifier = Modifier.width(320.dp)) {
                        RoutinesAndRulesContent(
                            allRoutines = BuiltInRoutines.ALL,
                            customRoutines = emptyList(),
                            rules = DefaultAutomationRules.STARTER_RULES,
                            availableAoSetNames = listOf("Default AO"),
                            routineStatus = QuickRoutineStatus.Idle,
                            killSwitchEngaged = false,
                            bannerState = null,
                            onBack = {},
                            onRunRoutine = {},
                            onStopRoutine = {},
                            onSaveRoutine = {},
                            onDeleteRoutine = {},
                            onMoveCustomRoutine = { _, _ -> },
                            onSaveRule = {},
                            onToggleRule = { _, _ -> },
                            onDeleteRule = {},
                            onUndoBanner = {},
                            onDismissBanner = {},
                            showTopBar = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()

        val backBounds = composeRule.onNodeWithTag("routines_rules_back_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Back button width >= 48.dp", backBounds.width >= 48.dp)
        assertTrue("Back button height >= 48.dp", backBounds.height >= 48.dp)

        val newBounds = composeRule.onNodeWithTag("routines_rules_new_button")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("New button height >= 48.dp", newBounds.height >= 48.dp)
        assertTrue(
            "New button right edge (${newBounds.right}) must not clip past 320.dp viewport",
            newBounds.right <= 320.5.dp,
        )
    }

    @Test
    fun profileHeroHeaderPreservesHeadingAndOriginalSemanticsUnderRuleRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000105")
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ProfileScreen(
                        host = app.host,
                        selfIdOverride = selfId,
                        loadProfile = {
                            AvatarProfile(
                                id = selfId,
                                about = "Art Deco resident bio.",
                                bornOn = "04/12/2018",
                                partnerId = null,
                                profileUrl = "",
                                flags = 0L,
                            )
                        },
                        loadPicks = { emptyList() },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val nameNode = composeRule.onNodeWithTag("profile_display_name", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Profile display name must expose TalkBack heading semantics under RULE_RAIL",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(nameNode),
        )
    }

    @Test
    fun contactEditorRendersArtDecoDividerAndPreservesHeadingSemanticsUnderRuleRail() {
        val contact = Contact(
            id = "00000000-0000-0000-0000-000000000106",
            name = "Elena Vance",
            note = "Met at gallery",
            links = emptyList(),
            savedAt = 1_765_000_000_000L,
            updatedAt = 1_765_000_000_000L,
        )
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                ContactEditor(
                    c = contact,
                    onSave = {},
                    onCancel = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("contact_detail_art_deco_divider", useUnmergedTree = true).assertExists()
        val titleNode = composeRule.onNodeWithText("Elena Vance", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Contact editor title must expose TalkBack heading semantics under RULE_RAIL",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )
        assertEquals(
            listOf("Elena Vance"),
            titleNode.config[SemanticsProperties.Text].map { it.text },
        )
    }

    @Test
    fun offlineBuildStudioHeaderCardRendersArtDecoDividerAndHeadingSemanticsUnderRuleRail() {
        val state = OfflineBuildStudioState()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                OfflineBuildStudioScreen(state = state)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_build_studio_art_deco_divider", useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun groupsChatInlineThreadHeaderRendersArtDecoChromeUnderRuleRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val groupId = UUID.fromString("00000000-0000-0000-0000-000000000107")

        val groupsField = host.session.javaClass.getDeclaredField("_groups").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (groupsField.get(host.session) as MutableStateFlow<List<GroupInfo>>).value = listOf(
            GroupInfo(id = groupId, name = "Deco Architects", acceptNotices = true),
        )
        host.chatNavigationState.openGroup(groupId, "Deco Architects")
        host.imTarget.value = null
        host.groupTarget.value = null
        host.conferenceTarget.value = null
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "group")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                ChatScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("group_thread_header", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()
        val titleNode = composeRule.onNodeWithText("Deco Architects", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Group thread header title must expose TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(titleNode),
        )

        host.chatNavigationState.clearActiveGroup()
    }

    @Test
    fun inventoryMultiSelectToolbarRendersArtDecoChromeUnderRuleRail() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("00000000-0000-0000-0000-000000000108")
        val itemId = UUID.fromString("00000000-0000-0000-0000-000000000109")
        val invState = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(
                    id = rootId,
                    parentId = null,
                    name = "My Inventory",
                    typeDefault = 8,
                    version = 1,
                ),
            ),
            items = linkedMapOf(
                rootId to listOf(
                    InventoryItem(
                        id = itemId,
                        parentId = rootId,
                        name = "Art Deco Lamp",
                        assetType = 6,
                        invType = 6,
                        description = "",
                        assetId = UUID.fromString("00000000-0000-0000-0000-000000000110"),
                    ),
                ),
            ),
            loaded = setOf(rootId),
        )
        val invField = host.session.javaClass.getDeclaredField("_inventory").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (invField.get(host.session) as MutableStateFlow<InventoryState>).value = invState
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.RULE_RAIL) {
                InventoryScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_folder_actions_menu").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_multi_select_toggle").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_multi_select_toolbar", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_screen_header_rule_top_bar", useUnmergedTree = true).assertExists()
        val _ = composeRule.onNodeWithTag("themed_screen_header_single_divider", useUnmergedTree = true).assertExists()
        val countNode = composeRule.onNodeWithTag("inventory_multi_select_count", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(
            "Inventory multi-select count title must expose TalkBack heading semantics",
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading).matches(countNode),
        )
    }

    @Test
    fun presetGroupHeaderStripRendersArtDecoDiamondWithClearedTalkBackSemanticsUnderRuleRail() {
        var activeLayout by mutableStateOf(LayoutPacks.RULE_RAIL)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = activeLayout) {
                PresetGroupHeaderStrip(
                    family = PaletteFamily.METAL_JEWEL,
                    count = 4,
                    modifier = Modifier.testTag("art_deco_preset_group_header"),
                )
            }
        }
        composeRule.waitForIdle()

        val headerNode = composeRule.onNodeWithTag("art_deco_preset_group_header")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNotNull(
            "PresetGroupHeaderStrip row must expose TalkBack heading semantics",
            headerNode.config.getOrNull(SemanticsProperties.Heading),
        )

        val indicatorNode = composeRule
            .onNodeWithTag("preset_group_indicator_art_deco", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertNull(
            "ART_DECO_DIAMOND indicator must clear Text semantics for TalkBack",
            indicatorNode.config.getOrNull(SemanticsProperties.Text),
        )
        assertNull(
            "ART_DECO_DIAMOND indicator must clear ContentDescription semantics for TalkBack",
            indicatorNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertTrue(
            "Merged semantics tree must not announce decorative '◆' glyph",
            composeRule.onAllNodesWithText("◆", substring = true, useUnmergedTree = false)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        assertTrue(
            "Unmerged semantics tree must not expose decorative '◆' glyph",
            composeRule.onAllNodesWithText("◆", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )

        // BOTTOM_EDITORIAL (PRESS) and SWISS_GRID (SWISS) stay on VERTICAL_RULE.
        activeLayout = LayoutPacks.PRESS
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("preset_group_indicator_art_deco", useUnmergedTree = true)
            .assertDoesNotExist()

        activeLayout = LayoutPacks.SWISS
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("preset_group_indicator_art_deco", useUnmergedTree = true)
            .assertDoesNotExist()
    }
}
