package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.linkContactAlt
import app.linkpoint.viewer.setContactNote
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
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
}
