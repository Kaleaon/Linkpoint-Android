package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
class InventoryDialogsRobolectricTest {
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
    fun residentPickerClearSearchButtonHasLocalizedContentDescriptionAndClearsQuery() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val clearSearchLabel = app.getString(FeatureInventoryR.string.inventory_share_clear_search_cd)
        val host = createHost("inventory_dialogs_clear_search_test")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ResidentPickerDialog(
                    target = null,
                    requiresNoCopyConfirm = false,
                    host = host,
                    onDismiss = {},
                    onConfirmShare = { _, _ -> },
                    dialogTitleOverride = "Share item",
                )
            }
        }

        // Clear-search button is absent when search query is empty.
        composeRule.onNodeWithContentDescription(clearSearchLabel).assertDoesNotExist()

        // Entering a query reveals the trailing clear-search icon button with button role and localized label.
        composeRule.onNodeWithTag("inventory_share_search_input").performTextInput("Alex")
        composeRule.waitForIdle()

        val clearButton = composeRule.onNodeWithContentDescription(clearSearchLabel)
        val _ = clearButton
            .assertIsDisplayed()
            .assert(hasClickAction())
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // Tapping the clear-search button resets the search input and hides the button.
        val _ = clearButton.performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(clearSearchLabel).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inventory_share_search_input")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
    }

    @Test
    fun residentPickerDisablesNonExemptRowsAndFallbackUuidWhileAllowingExemptRecipient() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val blockedLabel = app.getString(FeatureInventoryR.string.core_notice_rlva_share_restricted)
        val host = createHost("inventory_dialogs_rlva_per_recipient_test")
        val exemptId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val blockedFriendId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val blockedNearbyId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val blockedUuidId = UUID.fromString("44444444-4444-4444-8444-444444444444")

        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(id = exemptId, name = "Exempt Partner", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = blockedFriendId, name = "Blocked Friend", online = true, rightsGiven = 0, rightsHas = 0),
            ),
        )
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(id = blockedNearbyId, name = "Blocked Nearby", x = 128, y = 128, z = 25, distance = 6.0),
            ),
        )

        val confirmed = mutableListOf<Pair<UUID, String>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ResidentPickerDialog(
                    target = null,
                    requiresNoCopyConfirm = true,
                    host = host,
                    onDismiss = {},
                    onConfirmShare = { id, name -> confirmed += id to name },
                    dialogTitleOverride = "Share item",
                    noCopyNameOverride = "Rare Gift",
                    canSelectRecipient = { id -> id == exemptId },
                    recipientBlockedLabel = blockedLabel,
                )
            }
        }

        // Blocked friend row is disabled with RLVa restriction label and does not open no-copy dialog.
        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$blockedFriendId")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertTextContains(blockedLabel)
        composeRule.onNodeWithTag("inventory_share_nocopy_confirm").assertDoesNotExist()
        assertTrue(confirmed.isEmpty())

        // Blocked nearby row is also disabled with RLVa restriction label.
        val _ = composeRule.onNodeWithTag("inventory_share_tab_nearby").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$blockedNearbyId")
            .assertIsDisplayed()
            .assertIsNotEnabled()
            .assertTextContains(blockedLabel)

        // Search tab: blocked fallback UUID shows inline error and disables confirm button.
        val _ = composeRule.onNodeWithTag("inventory_share_tab_search").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_share_uuid_input").performTextInput(blockedUuidId.toString())
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_share_uuid_blocked_error")
            .assertIsDisplayed()
            .assertTextContains(blockedLabel)
        val _ = composeRule.onNodeWithTag("inventory_share_uuid_confirm").assertIsNotEnabled()

        // Exempt fallback UUID hides the error and enables confirm button.
        composeRule.onNodeWithTag("inventory_share_uuid_input").performTextClearance()
        composeRule.onNodeWithTag("inventory_share_uuid_input").performTextInput(exemptId.toString())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_share_uuid_blocked_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inventory_share_uuid_confirm").assertIsEnabled()

        // Switching back to Friends: exempt friend is enabled, opens no-copy confirm dialog, and confirms share.
        val _ = composeRule.onNodeWithTag("inventory_share_tab_friends").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$exemptId")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_share_nocopy_confirm")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(exemptId to "Exempt Partner"), confirmed)
    }

    @Test
    fun residentPickerLeavesAllRecipientsEnabledWhenCanSelectRecipientIsNull() {
        val host = createHost("inventory_dialogs_unrestricted_payment_test")
        val friendA = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val friendB = UUID.fromString("66666666-6666-4666-8666-666666666666")
        val fallbackUuid = UUID.fromString("77777777-7777-4777-8777-777777777777")

        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(id = friendA, name = "Alice", online = true, rightsGiven = 0, rightsHas = 0),
                Friend(id = friendB, name = "Bob", online = false, rightsGiven = 0, rightsHas = 0),
            ),
        )

        val confirmed = mutableListOf<Pair<UUID, String>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ResidentPickerDialog(
                    target = null,
                    requiresNoCopyConfirm = false,
                    host = host,
                    onDismiss = {},
                    onConfirmShare = { id, name -> confirmed += id to name },
                    dialogTitleOverride = "Select payment recipient",
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$friendA").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("inventory_share_recipient_$friendB").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("inventory_share_tab_search").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_share_uuid_input").performTextInput(fallbackUuid.toString())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_share_uuid_blocked_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inventory_share_uuid_confirm")
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, confirmed.size)
        assertEquals(fallbackUuid, confirmed[0].first)
    }

    @Test
    fun bulkActionBarShowsNewFolderButtonOnlyWhenCanCreateFolderFromSelection() {
        var clickedCount = 0
        var allowCreate by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryBulkActionBar(
                    capabilities = InventoryBulkCapabilities(
                        selectedCount = 3,
                        canMove = true,
                        canCreateFolderFromSelection = allowCreate,
                    ),
                    busy = false,
                    progress = null,
                    progressVerb = null,
                    canCopySelection = true,
                    onCopySelection = {},
                    onMove = {},
                    onCreateFolderFromSelection = { clickedCount++ },
                    onDeleteToTrash = {},
                    onRestoreFromTrash = {},
                    onDeletePermanently = {},
                    onWearOrAdd = {},
                    onDetach = {},
                    onShare = {},
                    onPermissions = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_bulk_new_folder")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, clickedCount)

        allowCreate = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_bulk_new_folder").assertDoesNotExist()
    }

    @Test
    fun createFolderFromSelectionDialogValidatesNameAndInvokesConfirm() {
        var confirmedName: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                var folderName by remember { mutableStateOf("") }
                InventoryCreateFolderFromSelectionDialog(
                    parentName = "Cyber Jacket Box",
                    selectedCount = 3,
                    folderName = folderName,
                    onFolderNameChange = { folderName = it },
                    onDismiss = {},
                    onConfirm = { confirmedName = folderName.trim() },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_bulk_new_folder_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_bulk_new_folder_subtitle")
            .assertIsDisplayed()
            .assertTextContains("Cyber Jacket Box", substring = true)
            .assertTextContains("3", substring = true)
        val _ = composeRule.onNodeWithTag("inventory_bulk_new_folder_confirm").assertIsNotEnabled()

        composeRule.onNodeWithTag("inventory_bulk_new_folder_name_input").performTextInput("Fitted Bodies")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_bulk_new_folder_confirm")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals("Fitted Bodies", confirmedName)
    }

    @Test
    fun folderActionSheetShowsUngroupRowForCustomFolderAndHidesForOutfitFolder() {
        val host = createHost("inventory_dialogs_ungroup_sheet_test")
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val trashId = UUID.fromString("00000000-0000-4000-8000-000000000102")
        val customId = UUID.fromString("00000000-0000-4000-8000-000000000103")
        val outfitId = UUID.fromString("00000000-0000-4000-8000-000000000104")
        val customFolder = InventoryFolder(customId, rootId, "Cyber Jacket Box", -1, 1)
        val outfitFolder = InventoryFolder(outfitId, rootId, "Evening Look", 47, 1)
        val inv = InventoryState(
            rootId = rootId,
            folders = listOf(
                InventoryFolder(rootId, null, "My Inventory", 8, 1),
                InventoryFolder(trashId, rootId, "Trash", 14, 1),
                customFolder,
                outfitFolder,
            ).associateBy { it.id },
        )

        var activeFolder by mutableStateOf(customFolder)
        var ungroupedFolder: InventoryFolder? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryActionBottomSheet(
                    target = InventoryTarget.Folder(activeFolder),
                    inv = inv,
                    host = host,
                    onDismiss = {},
                    onPrimaryLandmarkTeleport = {},
                    onPrimaryReadNotecard = {},
                    onPreviewTexture = {},
                    onEditNotecard = {},
                    onNewNotecard = {},
                    onWearFolderOutfit = { _, _ -> },
                    onOpenAttachmentPicker = {},
                    onOutfitNotice = {},
                    onOutfitError = {},
                    onUnpackBox = {},
                    onRezItem = {},
                    onAddAnimationToAo = {},
                    onCreateSubfolder = {},
                    onUngroupFolder = { ungroupedFolder = it },
                    onRename = {},
                    onMove = {},
                    onCopy = {},
                    onShare = {},
                    onProperties = {},
                    onCreateLink = {},
                    onRestoreFromTrash = {},
                    onMoveToTrash = {},
                    onDeletePermanentlyRequest = {},
                    onEmptyTrashRequest = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_sheet_accordion_organize")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inventory_sheet_ungroup_folder")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(customFolder, ungroupedFolder)

        activeFolder = outfitFolder
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_sheet_ungroup_folder").assertDoesNotExist()
    }

    @Test
    fun ungroupFolderDialogDisplaysNamesAndInvokesConfirm() {
        var confirmed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                InventoryUngroupFolderDialog(
                    folderName = "Cyber Jacket Box",
                    parentName = "Objects",
                    onDismiss = {},
                    onConfirm = { confirmed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("inventory_ungroup_folder_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_ungroup_folder_body")
            .assertIsDisplayed()
            .assertTextContains("Cyber Jacket Box", substring = true)
            .assertTextContains("Objects", substring = true)
        val _ = composeRule.onNodeWithTag("inventory_ungroup_folder_confirm")
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(confirmed)
    }
}
