package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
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
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.R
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

@RunWith(RobolectricTestRunner::class)
class InventoryDialogsRobolectricTest {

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
        val clearSearchLabel = app.getString(R.string.inventory_share_clear_search_cd)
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
        val blockedLabel = app.getString(R.string.core_notice_rlva_share_restricted)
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
}
