package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.viewer.ClearHistoryCategory
import app.linkpoint.viewer.ClearHistoryCountsSnapshot
import app.linkpoint.viewer.ClearHistoryResult
import app.linkpoint.viewer.ClearHistoryScope
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.savePassword
import app.linkpoint.viewer.data.savedPasswordCount
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ClearHistorySheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settingsSearchSurfacesSecurityPanelForClearHistoryAndCookies() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        fun searchKeys(query: String): List<String> = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = query,
            titleProvider = { app.getString(it.titleRes) },
            keywordsProvider = { if (it.keywordsRes != 0) app.getString(it.keywordsRes) else "" },
            categoryProvider = { app.getString(it.category.titleRes) },
        ).map { it.key }

        assertTrue(
            "Searching 'clear history' must surface Security & Biometrics",
            SETTINGS_SECURITY_PANEL_KEY in searchKeys("clear history"),
        )
        assertTrue(
            "Searching 'cookies' must surface Security & Biometrics",
            SETTINGS_SECURITY_PANEL_KEY in searchKeys("cookies"),
        )
        assertTrue(
            "Searching 'transcripts' must surface Security & Biometrics",
            SETTINGS_SECURITY_PANEL_KEY in searchKeys("transcripts"),
        )
    }

    @Test
    fun defaultSelectionExcludesSavedPasswordsAndEmptyCategories() {
        val snapshot = ClearHistoryCountsSnapshot(
            teleportHistoryCount = 5,
            systemSearchIndexCount = 0,
            chatLogMessageCount = 12,
            lindenTransactionCount = 4,
            webViewBytes = 4096L,
            savedPasswordCount = 2,
        )
        val selection = defaultClearHistorySelection(snapshot)
        assertTrue(ClearHistoryCategory.TELEPORT_HISTORY in selection)
        assertFalse(ClearHistoryCategory.SYSTEM_SEARCH_INDEX in selection)
        assertTrue(ClearHistoryCategory.CHAT_IM_LOGS in selection)
        assertFalse(ClearHistoryCategory.LINDEN_TRANSACTIONS in selection)
        assertTrue(ClearHistoryCategory.WEB_MEDIA_COOKIES in selection)
        assertFalse(ClearHistoryCategory.SAVED_PASSWORDS in selection)
    }

    @Test
    fun clearHistorySheetShowsCountsLeavesSavedPasswordsUncheckedAndClearsSelection() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val activeGrid = host.prefs.gridKey
        val accountKey = host.activeAccountKey()

        // Seed teleport history, chat logs, and a saved password; leave Linden ledger empty (0).
        val seededTeleports = listOf(
            TeleportHistoryEntry(regionName = "Ahern", regionHandle = 1L, x = 128f, y = 128f, z = 25f, timestampMs = 1_000L),
            TeleportHistoryEntry(regionName = "Morris", regionHandle = 2L, x = 100f, y = 100f, z = 30f, timestampMs = 2_000L),
        )
        host.prefs.saveRecentTeleportLocations(activeGrid, seededTeleports)
        host.recentTeleportLocations.value = seededTeleports

        host.chatLogStore.clear(accountKey, host.legacyActiveAccountKey())
        host.chatLogStore.append(
            accountKey,
            ChatLogRecord(
                timestampMs = 1_000L,
                channelKey = "local",
                channelLabel = "Local",
                senderName = "Resident",
                message = "Test transcript",
                outgoing = false,
            ),
        )
        host.lindenLedgerStore.clear(accountKey)
        host.prefs.savePassword(activeGrid, "Test Resident", "hunter2")
        host.savedPasswordCount.value = host.prefs.savedPasswordCount()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SecurityBiometricSettingsPanel(
                        host = host,
                        accentColor = Color(0xFF57F1DB),
                        buttonShape = RoundedCornerShape(12.dp),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_clear_history_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_SHEET_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_SCOPE_ACTIVE_TAG).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_SCOPE_ALL_TAG).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CANCEL_TAG).assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG).assertHeightIsAtLeast(48.dp)

        // Saved Passwords must be unchecked by default even when populated.
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.SAVED_PASSWORDS))
            .assertIsEnabled()
            .assertIsOff()
            .assertHeightIsAtLeast(48.dp)

        // Empty category (Linden Transactions = 0) must be disabled and unchecked.
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.LINDEN_TRANSACTIONS))
            .assertIsNotEnabled()
            .assertIsOff()

        // Populated default categories are checked and primary Clear button is enabled.
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.TELEPORT_HISTORY))
            .assertIsEnabled()
            .assertIsOn()
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.CHAT_IM_LOGS))
            .assertIsEnabled()
            .assertIsOn()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG).assertIsEnabled()

        // Uncheck both checked rows -> Clear button disables.
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.TELEPORT_HISTORY)).performClick()
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.CHAT_IM_LOGS)).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG).assertIsNotEnabled()

        // Re-check ONLY Teleport History and confirm.
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.TELEPORT_HISTORY)).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG)
            .assertIsEnabled()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            host.recentTeleportLocations.value.isEmpty()
        }
        composeRule.waitForIdle()

        assertTrue(host.recentTeleportLocations.value.isEmpty())
        assertEquals(1, host.savedPasswordCount.value)
        val _ = composeRule.onNodeWithTag("settings_clear_history_status")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun clearHistorySheetShowsInlineErrorAndRetriesWhenSnapshotLoadFails() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var loadAttempts = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ClearHistorySheet(
                    host = host,
                    onDismissRequest = {},
                    onCleared = {},
                    loadSnapshot = { scope ->
                        loadAttempts++
                        if (loadAttempts == 1) {
                            throw IllegalStateException("Snapshot read failed")
                        }
                        ClearHistoryCountsSnapshot(
                            scope = scope,
                            activeGridLabel = "Second Life",
                            teleportHistoryCount = 3,
                        )
                    },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_SHEET_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_ERROR_BANNER_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_RETRY_TAG)
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        composeRule.waitForIdle()
        assertEquals(2, loadAttempts)
        composeRule.onNodeWithTag(CLEAR_HISTORY_ERROR_BANNER_TAG).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.TELEPORT_HISTORY))
            .assertIsEnabled()
            .assertIsOn()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG).assertIsEnabled()
    }

    @Test
    fun clearHistorySheetShowsInlineErrorKeepsSheetOpenAndRetriesAfterClearException() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var clearAttempts = 0
        var dismissed = false
        var clearedSummary: String? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ClearHistorySheet(
                    host = host,
                    onDismissRequest = { dismissed = true },
                    onCleared = { clearedSummary = it },
                    loadSnapshot = { scope ->
                        ClearHistoryCountsSnapshot(
                            scope = scope,
                            activeGridLabel = "Second Life",
                            teleportHistoryCount = 2,
                        )
                    },
                    clearHistory = { request ->
                        clearAttempts++
                        if (clearAttempts == 1) {
                            throw IllegalStateException("Chat log account changed")
                        }
                        ClearHistoryResult(
                            scope = request.scope,
                            clearedCategories = request.categories,
                            activeGridLabel = "Second Life",
                        )
                    },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG)
            .assertIsEnabled()
            .performClick()

        composeRule.waitForIdle()
        assertEquals(1, clearAttempts)
        assertFalse("Sheet must stay open after clear failure", dismissed)
        assertEquals(null, clearedSummary)
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_SHEET_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_ERROR_BANNER_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG).assertIsEnabled()

        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_RETRY_TAG)
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeRule.waitForIdle()
        assertEquals(2, clearAttempts)
        assertTrue("Sheet should dismiss after retry succeeds", dismissed)
        assertTrue("Expected summary callback after retry succeeds", !clearedSummary.isNullOrBlank())
    }

    @Test
    fun clearHistorySheetHandlesPartialFailureRefreshesCountsAndClearsErrorOnScopeChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var teleportsRemaining = 2
        val searchItemsRemaining = 4
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ClearHistorySheet(
                    host = host,
                    onDismissRequest = { dismissed = true },
                    onCleared = {},
                    loadSnapshot = { scope ->
                        ClearHistoryCountsSnapshot(
                            scope = scope,
                            activeGridLabel = "Second Life",
                            teleportHistoryCount = teleportsRemaining,
                            systemSearchIndexCount = searchItemsRemaining,
                        )
                    },
                    clearHistory = { request ->
                        teleportsRemaining = 0
                        ClearHistoryResult(
                            scope = request.scope,
                            clearedCategories = setOf(ClearHistoryCategory.TELEPORT_HISTORY),
                            activeGridLabel = "Second Life",
                            failedCategories = setOf(ClearHistoryCategory.SYSTEM_SEARCH_INDEX),
                        )
                    },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG)
            .assertIsEnabled()
            .performClick()

        composeRule.waitForIdle()
        assertFalse("Sheet must stay open on partial failure", dismissed)
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_ERROR_BANNER_TAG)
            .assertIsDisplayed()
            .assertTextContains("System Search Index", substring = true)

        // Cleared category refreshed to 0 -> disabled and unchecked; failed category stays checked.
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.TELEPORT_HISTORY))
            .assertIsNotEnabled()
            .assertIsOff()
        val _ = composeRule.onNodeWithTag(clearHistoryRowTestTag(ClearHistoryCategory.SYSTEM_SEARCH_INDEX))
            .assertIsEnabled()
            .assertIsOn()
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_CONFIRM_TAG).assertIsEnabled()

        // Switching scope clears stale error banner.
        val _ = composeRule.onNodeWithTag(CLEAR_HISTORY_SCOPE_ALL_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(CLEAR_HISTORY_ERROR_BANNER_TAG).assertDoesNotExist()
    }
}
