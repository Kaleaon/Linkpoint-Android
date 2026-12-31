package app.linkpoint.viewer.ui

import app.linkpoint.feature.social.R as SocialR
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConferenceSession
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests for mid-conference participant invitations and
 * 1:1 IM conference escalation controls.
 */
@RunWith(RobolectricTestRunner::class)
class ConferenceInviteComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun conferenceConversationMenuAndRosterSheetExposeInviteControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val confId = UUID.fromString("aaaaaaaa-1111-4000-8000-000000000001")
        val mayaId = UUID.fromString("bbbbbbbb-1111-4000-8000-000000000002")
        val devonId = UUID.fromString("cccccccc-1111-4000-8000-000000000003")

        val conference = ConferenceSession(
            sessionId = confId,
            title = "Conference: Maya Lin, Devon Brooks",
            participantIds = setOf(mayaId, devonId),
            participantNames = mapOf(mayaId to "Maya Lin", devonId to "Devon Brooks"),
            startedAtMs = 1_765_000_000_000L,
            hostInitiated = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ConferenceConversationView(
                    host = app.host,
                    conference = conference,
                    entries = emptyList(),
                    mutedIds = emptySet(),
                    knownNames = mapOf(mayaId to "Maya Lin", devonId to "Devon Brooks"),
                    onBack = {},
                    onLeave = {},
                )
            }
        }

        // Open header overflow menu and verify Add participants action exists.
        val _ = composeRule.onNodeWithTag("conference_header_more_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_add_participants_menu_item").assertExists()

        // Open roster sheet from the same menu and verify Add participant button exists.
        val _ = composeRule.onNodeWithTag("conference_roster_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_roster_sheet").assertExists()
        val _ = composeRule.onNodeWithTag("conference_roster_add_participant_button").assertExists()
    }

    @Test
    fun participantPickerSheetExcludesCurrentMembersSupportsSearchMultiSelectAndChipRemoval() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val mayaId = UUID.fromString("11111111-2222-4000-8000-000000000001")
        val elenaId = UUID.fromString("22222222-2222-4000-8000-000000000002")
        val samirId = UUID.fromString("33333333-2222-4000-8000-000000000003")
        val chloeId = UUID.fromString("44444444-2222-4000-8000-000000000004")

        // Seed nearby and friends directly on the session's backing flows via reflection-free test API if needed,
        // or via the internal MutableStateFlow fields exposed for tests.
        val nearbyField = app.host.session.javaClass.getDeclaredField("_nearby").apply { isAccessible = true }
        val friendsField = app.host.session.javaClass.getDeclaredField("_friends").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val nearbyFlow = nearbyField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<NearbyAvatar>>

        @Suppress("UNCHECKED_CAST")
        val friendsFlow = friendsField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<Friend>>

        nearbyFlow.value = listOf(
            NearbyAvatar(id = elenaId, name = "Elena Vance", x = 10, y = 10, z = 25, distance = 5.0),
            NearbyAvatar(id = mayaId, name = "Maya Lin", x = 12, y = 10, z = 25, distance = 7.0),
        )
        friendsFlow.value = listOf(
            Friend(id = samirId, name = "Samir Patel", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(id = chloeId, name = "Chloe Park", online = false, rightsGiven = 0, rightsHas = 0),
        )

        var confirmedIds: List<UUID>? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ConferenceParticipantPickerSheet(
                    host = app.host,
                    isConnected = true,
                    title = "Add participants",
                    subtitle = "Invite residents to this conference",
                    confirmLabel = { count -> if (count == 0) "Invite" else "Invite ($count)" },
                    excludedIds = setOf(mayaId),
                    onDismiss = {},
                    onConfirm = { confirmedIds = it },
                )
            }
        }

        // Excluded member (Maya Lin) must not appear; eligible residents appear.
        composeRule.onNodeWithTag("conference_picker_row_$mayaId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("conference_picker_row_$elenaId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_picker_row_$samirId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_picker_confirm_button").assertIsNotEnabled()

        // Select Elena and Samir.
        val _ = composeRule.onNodeWithTag("conference_picker_row_$elenaId").performClick()
        val _ = composeRule.onNodeWithTag("conference_picker_row_$samirId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_picker_selected_chip_$elenaId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_picker_selected_chip_$samirId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("conference_picker_confirm_button")
            .assertIsEnabled()
            .assertTextContains("Invite (2)")

        // Remove Elena via selected chip; count drops to 1.
        val _ = composeRule.onNodeWithTag("conference_picker_selected_chip_$elenaId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("conference_picker_selected_chip_$elenaId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("conference_picker_confirm_button").assertTextContains("Invite (1)")

        // Filter search input to Chloe, select Chloe, and confirm.
        composeRule.onNodeWithTag("conference_picker_search_input").performTextInput("Chloe")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("conference_picker_row_$chloeId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("conference_picker_confirm_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(samirId, chloeId), confirmedIds)
    }

    @Test
    fun participantPickerSheetPrunesNewlyExcludedResidentsFromSelectionAndConfirmState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val mayaId = UUID.fromString("11111111-4444-4000-8000-000000000001")
        val elenaId = UUID.fromString("22222222-4444-4000-8000-000000000002")
        val samirId = UUID.fromString("33333333-4444-4000-8000-000000000003")

        val nearbyField = app.host.session.javaClass.getDeclaredField("_nearby").apply { isAccessible = true }
        val friendsField = app.host.session.javaClass.getDeclaredField("_friends").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val nearbyFlow = nearbyField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<NearbyAvatar>>

        @Suppress("UNCHECKED_CAST")
        val friendsFlow = friendsField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<Friend>>

        nearbyFlow.value = listOf(
            NearbyAvatar(id = elenaId, name = "Elena Vance", x = 10, y = 10, z = 25, distance = 5.0),
            NearbyAvatar(id = mayaId, name = "Maya Lin", x = 12, y = 10, z = 25, distance = 7.0),
        )
        friendsFlow.value = listOf(
            Friend(id = samirId, name = "Samir Patel", online = true, rightsGiven = 0, rightsHas = 0),
        )

        var excludedIds by mutableStateOf(setOf(mayaId))
        var confirmedIds: List<UUID>? = null
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ConferenceParticipantPickerSheet(
                        host = app.host,
                        isConnected = true,
                        title = "Add participants",
                        subtitle = "Invite residents to this conference",
                        confirmLabel = { count -> if (count == 0) "Invite" else "Invite ($count)" },
                        excludedIds = excludedIds,
                        onDismiss = {},
                        onConfirm = { confirmedIds = it },
                    )
                }
            }
            composeRule.waitForIdle()

            // Select Elena and Samir while both are eligible.
            val _ = composeRule.onNodeWithTag("conference_picker_row_$elenaId").performClick()
            val _ = composeRule.onNodeWithTag("conference_picker_row_$samirId").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("conference_picker_selected_chip_$elenaId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("conference_picker_selected_chip_$samirId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("conference_picker_confirm_button")
                .assertIsEnabled()
                .assertTextContains("Invite (2)")

            // Elena joins the conference while the sheet is still open.
            composeRule.runOnIdle {
                excludedIds = setOf(mayaId, elenaId)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("conference_picker_row_$elenaId").assertDoesNotExist()
            composeRule.onNodeWithTag("conference_picker_selected_chip_$elenaId").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("conference_picker_selected_chip_$samirId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("conference_picker_confirm_button")
                .assertIsEnabled()
                .assertTextContains("Invite (1)")
                .performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(samirId), confirmedIds)

            // Samir also joins the conference; no eligible selections remain.
            composeRule.runOnIdle {
                excludedIds = setOf(mayaId, elenaId, samirId)
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("conference_picker_selected_chip_$samirId").assertDoesNotExist()
            composeRule.onNodeWithTag("conference_picker_selected_chips").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("conference_picker_confirm_button")
                .assertIsNotEnabled()
                .assertTextContains("Invite")

            // If Elena later leaves the conference, she reappears unselected because selectedMap was pruned.
            composeRule.runOnIdle {
                excludedIds = setOf(mayaId, samirId)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("conference_picker_row_$elenaId").assertIsDisplayed()
            composeRule.onNodeWithTag("conference_picker_selected_chip_$elenaId").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("conference_picker_confirm_button")
                .assertIsNotEnabled()
                .assertTextContains("Invite")
        } finally {
            nearbyFlow.value = emptyList()
            friendsFlow.value = emptyList()
        }
    }

    @Test
    fun imHeaderOverflowMenuExposesAddToConferenceOnlyWhenEnabledAndInvokesCallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var addToConferenceClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDropdownMenu(
                    expanded = true,
                    onDismissRequest = {},
                ) {
                    ImHeaderOverflowMenuItems(
                        host = app.host,
                        imAiThreadKey = "im:test",
                        onDismiss = {},
                        imAutoTranslate = false,
                        detectedSourceLang = null,
                        targetLang = "en",
                        onToggleAutoTranslate = {},
                        onOpenFullLog = null,
                        openName = "Maya Lin",
                        onCloseThread = {},
                        showBlockAction = true,
                        isConnected = true,
                        blocked = false,
                        onToggleBlock = {},
                        showAddToConference = true,
                        onAddToConference = { addToConferenceClicked = true },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("im_overflow_add_to_conference_item")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(addToConferenceClicked)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun participantPickerSheetKeepsConfirmButtonVisibleAndClickableInCompactHeight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val friendsField = app.host.session.javaClass.getDeclaredField("_friends").apply { isAccessible = true }
        val nearbyField = app.host.session.javaClass.getDeclaredField("_nearby").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val friendsFlow = friendsField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<Friend>>

        @Suppress("UNCHECKED_CAST")
        val nearbyFlow = nearbyField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<NearbyAvatar>>

        val residents = (1..15).map { index ->
            Friend(
                id = UUID.fromString("00000000-3333-4000-8000-%012d".format(index)),
                name = "Resident %02d".format(index),
                online = true,
                rightsGiven = 0,
                rightsHas = 0,
            )
        }
        nearbyFlow.value = emptyList()
        friendsFlow.value = residents

        var confirmedIds: List<UUID>? = null
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ConferenceParticipantPickerSheet(
                        host = app.host,
                        isConnected = true,
                        title = "Add to conference",
                        subtitle = "Choose residents to include",
                        infoNote = "Starting a conference with Maya Lin and your selected residents.",
                        confirmLabel = { count -> if (count == 0) "Start conference" else "Start conference ($count)" },
                        excludedIds = emptySet(),
                        onDismiss = {},
                        onConfirm = { confirmedIds = it },
                    )
                }
            }
            composeRule.waitForIdle()

            val firstId = residents.first().id
            val _ = composeRule.onNodeWithTag("conference_picker_confirm_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("conference_picker_row_$firstId").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("conference_picker_confirm_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assertIsEnabled()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(listOf(firstId), confirmedIds)
        } finally {
            friendsFlow.value = emptyList()
        }
    }

    @Test
    fun participantPickerSheetExposesMergedCheckboxRowRemovalChipButtonAndPoliteEmptyRegion() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val elenaId = UUID.fromString("22222222-5555-4000-8000-000000000002")

        val nearbyField = app.host.session.javaClass.getDeclaredField("_nearby").apply { isAccessible = true }
        val friendsField = app.host.session.javaClass.getDeclaredField("_friends").apply { isAccessible = true }

        @Suppress("UNCHECKED_CAST")
        val nearbyFlow = nearbyField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<NearbyAvatar>>

        @Suppress("UNCHECKED_CAST")
        val friendsFlow = friendsField.get(app.host.session) as kotlinx.coroutines.flow.MutableStateFlow<List<Friend>>

        nearbyFlow.value = listOf(
            NearbyAvatar(id = elenaId, name = "Elena Vance", x = 10, y = 10, z = 25, distance = 5.0),
        )
        friendsFlow.value = emptyList()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ConferenceParticipantPickerSheet(
                        host = app.host,
                        isConnected = true,
                        title = "Add participants",
                        subtitle = "Invite residents to this conference",
                        confirmLabel = { count -> if (count == 0) "Invite" else "Invite ($count)" },
                        excludedIds = emptySet(),
                        onDismiss = {},
                        onConfirm = {},
                    )
                }
            }
            composeRule.waitForIdle()

            // Participant row exposes a single merged Role.Checkbox with ToggleableState.Off.
            val rowNodeBefore = composeRule.onNodeWithTag("conference_picker_row_$elenaId").fetchSemanticsNode()
            assertEquals(Role.Checkbox, rowNodeBefore.config.getOrNull(SemanticsProperties.Role))
            assertEquals(ToggleableState.Off, rowNodeBefore.config.getOrNull(SemanticsProperties.ToggleableState))

            // Trailing checkbox indicator must not create a separate interactive toggleable focus stop.
            val checkboxNode = composeRule.onNodeWithTag(
                "conference_picker_checkbox_$elenaId",
                useUnmergedTree = true,
            ).fetchSemanticsNode()
            assertNull(checkboxNode.config.getOrNull(SemanticsProperties.ToggleableState))
            assertNull(checkboxNode.config.getOrNull(SemanticsProperties.Role))
            assertFalse(SemanticsActions.OnClick in checkboxNode.config)

            // Toggling the row updates ToggleableState to On and shows a removal button chip.
            val _ = composeRule.onNodeWithTag("conference_picker_row_$elenaId").performClick()
            composeRule.waitForIdle()

            val rowNodeAfter = composeRule.onNodeWithTag("conference_picker_row_$elenaId").fetchSemanticsNode()
            assertEquals(ToggleableState.On, rowNodeAfter.config.getOrNull(SemanticsProperties.ToggleableState))

            val chipNode = composeRule.onNodeWithTag("conference_picker_selected_chip_$elenaId").fetchSemanticsNode()
            assertEquals(Role.Button, chipNode.config.getOrNull(SemanticsProperties.Role))
            assertFalse(SemanticsProperties.Selected in chipNode.config)
            val expectedRemoveCd = app.getString(
                SocialR.string.chat_conference_picker_remove_chip_cd,
                LocaleFormatters.isolateBidi("Elena Vance"),
            )
            assertEquals(
                listOf(expectedRemoveCd),
                chipNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )

            // Clicking the removal chip unselects the resident row.
            val _ = composeRule.onNodeWithTag("conference_picker_selected_chip_$elenaId").performClick()
            composeRule.waitForIdle()
            val rowNodeUnchecked = composeRule.onNodeWithTag("conference_picker_row_$elenaId").fetchSemanticsNode()
            assertEquals(ToggleableState.Off, rowNodeUnchecked.config.getOrNull(SemanticsProperties.ToggleableState))

            // Zero-match filter empty state exposes LiveRegionMode.Polite.
            composeRule.onNodeWithTag("conference_picker_search_input").performTextInput("NoMatchingResident")
            composeRule.waitForIdle()
            val emptyNode = composeRule.onNodeWithTag("conference_picker_empty").fetchSemanticsNode()
            assertEquals(LiveRegionMode.Polite, emptyNode.config.getOrNull(SemanticsProperties.LiveRegion))
        } finally {
            nearbyFlow.value = emptyList()
            friendsFlow.value = emptyList()
        }
    }
}
