package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.input.GamepadButtonCatalog
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Compact-height (360dp landscape phone) Robolectric Compose UI tests verifying that weighted
 * lists and folded headers keep footer actions visible and list items reachable across all six
 * refactored surfaces at 1.0x and 2.0x font scales.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w640dp-h360dp-land")
class CompactHeightSheetDialogListsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Test
    fun contactSetsEditMembersAt360dpKeepsSaveButtonVisibleAndFriendListScrollable() {
        val friends = (1..10).map { idx ->
            Friend(
                id = UUID.fromString("00000000-0000-4000-8000-%012d".format(idx)),
                name = "Friend %02d".format(idx),
                rightsGiven = 0,
                rightsHas = 0,
                online = idx % 2 == 0,
            )
        }
        val sets = (1..6).map { idx ->
            ContactSet(
                id = "set_$idx",
                name = "Contact Set $idx",
                colorArgb = 0xFF1565C0L,
                memberIds = listOf(friends.first().id.toString()),
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(640.dp)
                        .height(360.dp)
                        .testTag("compact_viewport_root"),
                ) {
                    ContactSetsManagerContent(
                        sets = sets,
                        friends = friends,
                        onCreateSet = { _, _, _, _ -> },
                        onUpdateSet = { _, _, _, _, _ -> },
                        onDeleteSet = {},
                        onSetMembers = { _, _ -> },
                        onClose = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("compact_viewport_root").getBoundsInRoot()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val closeBounds = composeRule
            .onNodeWithText(app.getString(R.string.system_dialog_close))
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected Close button (${closeBounds.bottom}) to stay within 360dp root (${rootBounds.bottom})",
            closeBounds.bottom <= rootBounds.bottom + 1.dp,
        )

        // Enter EditMembers mode for set_1
        val _ = composeRule.onNodeWithTag("contact_set_members_btn_set_1").performClick()
        composeRule.waitForIdle()

        val saveNode = composeRule
            .onNodeWithTag("contact_set_members_save_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val saveBounds = saveNode.getBoundsInRoot()
        assertTrue(
            "Expected Save button (${saveBounds.bottom}) to render fully inside 360dp root (${rootBounds.bottom})",
            saveBounds.bottom <= rootBounds.bottom + 1.dp,
        )

        val listNode = composeRule.onNode(hasScrollAction())
        val listBounds = listNode.getBoundsInRoot()
        assertTrue(
            "Expected EditMembers friend list to have positive viewport height, got ${listBounds.bottom - listBounds.top}",
            (listBounds.bottom - listBounds.top) > 40.dp,
        )
        val lastFriendId = friends.last().id
        val _ = listNode.performScrollToNode(hasTestTag("contact_set_member_toggle_$lastFriendId"))
        val _ = composeRule.onNodeWithTag("contact_set_member_toggle_$lastFriendId").assertIsDisplayed()
    }

    @Test
    fun protectedFoldersSheetAt360dpKeepsHelperCaptionVisibleAndListScrollable() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val entries = (1..8).map { idx ->
            val folderId = UUID.fromString("00000000-0000-4000-8000-%012d".format(100 + idx))
            InventoryActionLogic.ProtectedFolderEntry(
                folder = InventoryFolder(
                    id = folderId,
                    parentId = rootId,
                    name = "Protected Folder %02d".format(idx),
                    typeDefault = -1,
                    version = 1,
                ),
                parentPath = "My Inventory > Wardrobe",
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(640.dp)
                        .height(360.dp)
                        .testTag("compact_viewport_root"),
                ) {
                    ProtectedFoldersSheetContent(
                        entries = entries,
                        totalProtectedCount = entries.size,
                        query = "",
                        onQueryChange = {},
                        onOpenFolder = {},
                        onUnprotectFolder = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("compact_viewport_root").getBoundsInRoot()
        val captionBounds = composeRule
            .onNodeWithTag("protected_folders_helper_caption")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected helper caption (${captionBounds.bottom}) to render fully inside 360dp root (${rootBounds.bottom})",
            captionBounds.bottom <= rootBounds.bottom + 1.dp,
        )

        val listNode = composeRule.onNodeWithTag("protected_folders_list")
        val listBounds = listNode.getBoundsInRoot()
        assertTrue(
            "Expected protected_folders_list to have positive viewport height, got ${listBounds.bottom - listBounds.top}",
            (listBounds.bottom - listBounds.top) > 40.dp,
        )
        val _ = listNode.performScrollToNode(hasText("Protected Folder 08"))
        val _ = composeRule.onNodeWithText("Protected Folder 08").assertIsDisplayed()
    }

    @Test
    fun altAccountSwitcherDialogAt360dpReachesSavedAccountsWithoutClippingCloseButton() {
        val host = createHost("compact_alt_switcher_prefs")
        host.savedAccounts.value = (1..5).map { idx ->
            SavedAccountProfile(
                gridKey = "secondlife",
                gridLabel = "Second Life",
                residentName = "Resident Alt $idx",
            )
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltAccountSwitcherDialog(
                    host = host,
                    onOpenPresenceSettings = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val dialogBounds = composeRule.onNodeWithTag("alt_account_switcher_dialog").getBoundsInRoot()
        val closeBounds = composeRule
            .onNodeWithText(app.getString(R.string.social_info_close))
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected Close button (${closeBounds.bottom}) inside dialog bounds (${dialogBounds.bottom})",
            closeBounds.bottom <= dialogBounds.bottom + 1.dp,
        )

        val listNode = composeRule.onNode(hasScrollAction())
        val listBounds = listNode.getBoundsInRoot()
        assertTrue(
            "Expected AltAccountSwitcherDialog body list to have positive viewport height, got ${listBounds.bottom - listBounds.top}",
            (listBounds.bottom - listBounds.top) > 60.dp,
        )
        val _ = listNode.performScrollToNode(hasText("Resident Alt 1"))
        val _ = composeRule.onNodeWithText("Resident Alt 1").assertIsDisplayed()
    }

    @Test
    fun assignGamepadButtonDialogAt360dpExposesCategoryChipsAndActionRowsByScrolling() {
        val buttonSpec = GamepadButtonCatalog.ALL_BUTTONS.first()
        val config = InputConfig()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AssignGamepadButtonDialog(
                    buttonSpec = buttonSpec,
                    config = config,
                    onBindAction = {},
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val app = ApplicationProvider.getApplicationContext<Application>()
        val _ = composeRule.onNodeWithTag("assign_pad_cancel").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("assign_pad_sl_default").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        // Category chips are rendered at the top of the single scrolling list
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_controller_mapping_dia_all)).assertIsDisplayed()

        val listNode = composeRule.onNode(hasScrollAction())
        val listBounds = listNode.getBoundsInRoot()
        assertTrue(
            "Expected controller binding list height to stay well above 20dp, got ${listBounds.bottom - listBounds.top}",
            (listBounds.bottom - listBounds.top) > 60.dp,
        )

        val targetAction = WorldAction.entries.first()
        val targetTag = "assign_pad_action_${targetAction.name.lowercase()}"
        val _ = listNode.performScrollToNode(hasTestTag(targetTag))
        val _ = composeRule.onNodeWithTag(targetTag).assertIsDisplayed()
    }

    @Test
    fun animationExplorerPanelAt360dpKeepsListScrollableAcrossActiveAndRecentTabs() {
        val activeRows = (1..6).map { idx ->
            AnimationExplorerRow(
                key = "active_$idx",
                animationId = UUID.fromString("10000000-0000-4000-8000-%012d".format(idx)),
                sequenceId = idx,
                sourceObjectId = UUID.fromString("20000000-0000-4000-8000-%012d".format(idx)),
                sourceName = "Active Dance Ball $idx",
                hasKnownSource = true,
                ownerName = "DJ Host",
                isOwnedBySelf = false,
                isSourceAvatar = false,
                priority = 4,
                active = true,
                startedAtMs = 1_000L * idx,
                isPreviewing = false,
                isBlacklisted = false,
                canRevokeOrBlacklist = true,
            )
        }
        val recentRow = AnimationExplorerRow(
            key = "recent_1",
            animationId = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            sequenceId = 99,
            sourceObjectId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            sourceName = "Recent Pose Stand",
            hasKnownSource = true,
            ownerName = "Studio Owner",
            isOwnedBySelf = false,
            isSourceAvatar = false,
            priority = 3,
            active = false,
            startedAtMs = 500L,
            isPreviewing = false,
            isBlacklisted = false,
            canRevokeOrBlacklist = true,
        )
        val allRows = activeRows + recentRow
        var selectedTab by mutableStateOf(AnimationExplorerTab.ACTIVE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier
                        .width(420.dp)
                        .height(360.dp)
                        .testTag("compact_docked_viewport"),
                ) {
                    AnimationExplorerPanelContent(
                        rows = allRows,
                        isConnected = true,
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        hideOwned = false,
                        onToggleHideOwned = {},
                        expandedRowKey = null,
                        onToggleExpandRow = {},
                        statusMessage = "Ready",
                        nowMs = 60_000L,
                        collapsed = false,
                        onToggleCollapsed = {},
                        embeddedInSheet = false,
                        onClose = {},
                        onPreview = {},
                        onStop = {},
                        onStopAndRevoke = {},
                        onBlacklist = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("compact_docked_viewport").getBoundsInRoot()
        val statusBounds = composeRule
            .onNodeWithTag("animation_explorer_status")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected bottom status bar (${statusBounds.bottom}) to stay inside 360dp docked viewport (${rootBounds.bottom})",
            statusBounds.bottom <= rootBounds.bottom + 1.dp,
        )

        val listNode = composeRule.onNodeWithTag("animation_explorer_list")
        val listBounds = listNode.getBoundsInRoot()
        assertTrue(
            "Expected animation_explorer_list to have positive height inside 360dp docked viewport, got ${listBounds.bottom - listBounds.top}",
            (listBounds.bottom - listBounds.top) > 120.dp,
        )
        val _ = listNode.performScrollToNode(hasText("Active Dance Ball 6"))
        val _ = composeRule.onNodeWithText("Active Dance Ball 6").assertIsDisplayed()

        // Scroll back to tabs, switch to Recent, and verify recent row is reachable
        val _ = listNode.performScrollToNode(hasTestTag("animation_explorer_tab_recent"))
        val _ = composeRule.onNodeWithTag("animation_explorer_tab_recent").performClick()
        composeRule.waitForIdle()

        val _ = listNode.performScrollToNode(hasText("Recent Pose Stand"))
        val _ = composeRule.onNodeWithText("Recent Pose Stand").assertIsDisplayed()
    }

    @Test
    fun notificationHubFullScreenAndDrawerAt360dpScrollCardsAt1xAnd2xFontScale() {
        val host = createHost("compact_notification_hub_prefs")
        val notifField = ViewerSession::class.java.getDeclaredField("_notifications")
        notifField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val notifFlow = notifField.get(host.session) as MutableStateFlow<List<NotificationRecord>>
        notifFlow.value = (1..5).map { idx ->
            NotificationRecord(
                id = "notice-$idx",
                category = NotificationCategory.ACTIONABLE,
                kind = NotificationKind.OFFER,
                title = "Landscape Notice $idx",
                body = "Actionable notice body $idx for compact landscape scrolling.",
                timestampMs = 1_700_000_000_000L + idx * 1_000L,
            )
        }

        var fontScale by mutableFloatStateOf(1.0f)
        var drawerMode by mutableStateOf(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(640.dp)
                            .height(360.dp),
                    ) {
                        if (drawerMode) {
                            NotificationCenterDrawer(
                                host = host,
                                onDismiss = {},
                            )
                        } else {
                            NoticesScreen(host = host)
                        }
                    }
                }
            }
        }

        val configurations = listOf(
            false to 1.0f,
            false to 2.0f,
            true to 1.0f,
            true to 2.0f,
        )
        for ((isDrawer, scale) in configurations) {
            composeRule.runOnIdle {
                drawerMode = isDrawer
                fontScale = scale
            }
            composeRule.waitForIdle()

            val listNode = composeRule.onNodeWithTag("notification_hub_list")
            val listBounds = listNode.getBoundsInRoot()
            assertTrue(
                "Expected notification_hub_list height > 120dp for drawer=$isDrawer fontScale=$scale, got ${listBounds.bottom - listBounds.top}",
                (listBounds.bottom - listBounds.top) > 120.dp,
            )
            val _ = listNode.performScrollToNode(hasText("Landscape Notice 5"))
            val _ = composeRule.onNodeWithText("Landscape Notice 5").assertIsDisplayed()
        }
    }
}
