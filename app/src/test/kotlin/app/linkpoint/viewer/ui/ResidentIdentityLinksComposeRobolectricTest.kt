package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.linkContactAlt
import app.linkpoint.viewer.setContactNote
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalInsideModalWindow
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResidentIdentityLinksComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val mayaId = UUID.fromString("00000000-0000-0000-0000-000000000201")
    private val mayaAltId = UUID.fromString("00000000-0000-0000-0000-000000000202")
    private val kaiId = UUID.fromString("00000000-0000-0000-0000-000000000203")

    @Test
    fun recentPeopleRendersEncounterSubtitleLinkedAltBadgeAndFiltersByRegionAndNote() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(
                    id = mayaId,
                    name = "Maya Sterling",
                    source = RecentInteractionSource.LOCAL_CHAT,
                    lastSeenAtMs = now - 60_000L,
                    lastRegionName = "Ahern",
                    lastParcelName = "Welcome Plaza",
                    firstSeenAtMs = now - 3_600_000L,
                    encounterCount = 3,
                ),
                RecentPerson(
                    id = mayaAltId,
                    name = "Vex Builder",
                    source = RecentInteractionSource.NEARBY,
                    lastSeenAtMs = now - 120_000L,
                    lastRegionName = "Sandbox",
                    lastParcelName = "North Deck",
                    firstSeenAtMs = now - 120_000L,
                    encounterCount = 1,
                ),
                RecentPerson(
                    id = kaiId,
                    name = "Kai Mercer",
                    source = RecentInteractionSource.IM,
                    lastSeenAtMs = now - 180_000L,
                    lastRegionName = "Babbage",
                    lastParcelName = null,
                    firstSeenAtMs = now - 180_000L,
                    encounterCount = 2,
                ),
            ),
        )
        app.host.linkContactAlt(residentId = mayaId, altId = mayaAltId, label = "Maya")
        app.host.setContactNote(residentId = mayaId, note = "Mesh rigging collaborator")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RecentPeopleScreen(app.host)
            }
        }

        // Location & encounter count subtitle renders cleanly
        val _ = composeRule.onNodeWithTag("recent_person_encounter_$mayaId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Met at Welcome Plaza, Ahern · 3 times", substring = true)

        // Linked alt badge displays "Alt of Maya" on alt account
        val _ = composeRule.onNodeWithTag("linked_alt_badge_$mayaAltId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$mayaAltId")
            .assertTextContains("Alt of Maya", substring = true)

        // Shared private note preview renders on both primary and linked alt
        val _ = composeRule.onNodeWithTag("private_note_preview_$mayaId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$mayaId")
            .assertTextContains("Mesh rigging collaborator", substring = true)
        val _ = composeRule.onNodeWithTag("private_note_preview_$mayaAltId", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$mayaAltId")
            .assertTextContains("Mesh rigging collaborator", substring = true)

        // Search by region name filters to Babbage resident only
        composeRule.onNodeWithTag("recent_people_search_input").performTextInput("Babbage")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_$kaiId").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_person_row_$mayaId").assertDoesNotExist()

        // Search by private note text matches both primary and linked alt
        composeRule.onNodeWithTag("recent_people_search_input").performTextClearance()
        composeRule.onNodeWithTag("recent_people_search_input").performTextInput("rigging")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("recent_person_row_$mayaId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("recent_person_row_$mayaAltId").assertIsDisplayed()
        composeRule.onNodeWithTag("recent_person_row_$kaiId").assertDoesNotExist()
    }

    @Test
    fun identitySectionLinksAltViaPickerAndSavesPrivateNote() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val now = System.currentTimeMillis()
        app.host.session.hydrateRecentPeople(
            listOf(
                RecentPerson(mayaId, "Maya Sterling", RecentInteractionSource.LOCAL_CHAT, now - 60_000L),
                RecentPerson(mayaAltId, "Vex Builder", RecentInteractionSource.NEARBY, now - 120_000L),
            ),
        )

        var openedAltProfile: Pair<UUID, String>? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ResidentIdentityLinksAndNotesSection(
                    host = app.host,
                    residentId = mayaId,
                    residentDisplayName = "Maya Sterling",
                    onOpenAltProfile = { id, name -> openedAltProfile = id to name },
                )
            }
        }

        // Open Link Alt picker and select Vex Builder
        val _ = composeRule.onNodeWithTag("identity_link_alt_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("link_alt_picker_dialog").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("link_alt_candidate_$mayaAltId").performClick()
        composeRule.waitForIdle()

        // Linked alt chip appears and supports one-tap profile navigation
        val _ = composeRule.onNodeWithTag("identity_linked_alt_chip_$mayaAltId")
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(mayaAltId to "Vex Builder", openedAltProfile)

        // Save private note and verify ContactSetState persistence
        composeRule.onNodeWithTag("identity_private_note_input")
            .performTextInput("Met at Builders Brewery")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("identity_private_note_save_button")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val resolved = app.host.resolveContactSet(mayaId)
        assertEquals("Met at Builders Brewery", resolved.privateNote)
        assertTrue(mayaAltId in resolved.linkedAlts)
    }

    @Test
    fun unlinkAltAndClearNoteSupportUndoViaSnackbar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.linkContactAlt(residentId = mayaId, altId = mayaAltId, label = "Maya Family")
        app.host.setContactNote(residentId = mayaId, note = "Original private note")
        val snackbarHostState = SnackbarHostState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(Modifier.fillMaxSize()) {
                        ResidentIdentityLinksAndNotesSection(
                            host = app.host,
                            residentId = mayaId,
                            residentDisplayName = "Maya Sterling",
                            onOpenAltProfile = { _, _ -> },
                        )
                        SnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Unlink 2-member alt group and tap Undo on snackbar -> restores exact group + label + primary.
        val _ = composeRule.onNodeWithTag("identity_unlink_alt_$mayaId").performClick()
        composeRule.waitForIdle()
        assertFalse(app.host.resolveContactSet(mayaId).hasLinkedAlts)

        val _ = composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val restoredAlt = app.host.resolveContactSet(mayaId)
        assertTrue(mayaAltId in restoredAlt.linkedAlts)
        assertEquals("Maya Family", restoredAlt.altGroup?.label)
        assertEquals(mayaId.toString(), restoredAlt.altGroup?.primaryResidentId)

        // 2. Clear private note and tap Undo on snackbar -> restores both noteDraft and persisted note.
        val _ = composeRule.onNodeWithTag("identity_private_note_clear_button").performClick()
        composeRule.waitForIdle()
        assertNull(app.host.resolveContactSet(mayaId).ownPrivateNote)

        val _ = composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals("Original private note", app.host.resolveContactSet(mayaId).ownPrivateNote)
        val _ = composeRule.onNodeWithTag("identity_private_note_input")
            .assertTextContains("Original private note", substring = true)
    }

    @Test
    fun unlinkAltAndClearNoteRenderInlineUndoBannerInsideModalDialogWindow() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.linkContactAlt(residentId = mayaId, altId = mayaAltId, label = "Studio Alts")
        app.host.setContactNote(residentId = mayaId, note = "Texture collaborator")
        val snackbarHostState = SnackbarHostState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snackbarHostState,
                    LocalInsideModalWindow provides true,
                ) {
                    ResidentIdentityLinksAndNotesSection(
                        host = app.host,
                        residentId = mayaId,
                        residentDisplayName = "Maya Sterling",
                        onOpenAltProfile = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Unlink renders inline undo banner inside modal window instead of losing snackbar behind dialog.
        val _ = composeRule.onNodeWithTag("identity_unlink_alt_$mayaId").performClick()
        composeRule.waitForIdle()
        assertFalse(app.host.resolveContactSet(mayaId).hasLinkedAlts)
        val _ = composeRule.onNodeWithTag("identity_undo_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("identity_undo_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(mayaAltId in app.host.resolveContactSet(mayaId).linkedAlts)
        assertEquals("Studio Alts", app.host.resolveContactSet(mayaId).altGroup?.label)

        // Clear note renders inline undo banner and restores both persisted note and noteDraft.
        val _ = composeRule.onNodeWithTag("identity_private_note_clear_button").performClick()
        composeRule.waitForIdle()
        assertNull(app.host.resolveContactSet(mayaId).ownPrivateNote)
        val _ = composeRule.onNodeWithTag("identity_undo_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("identity_undo_action")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals("Texture collaborator", app.host.resolveContactSet(mayaId).ownPrivateNote)
        val _ = composeRule.onNodeWithTag("identity_private_note_input")
            .assertTextContains("Texture collaborator", substring = true)
    }
}
