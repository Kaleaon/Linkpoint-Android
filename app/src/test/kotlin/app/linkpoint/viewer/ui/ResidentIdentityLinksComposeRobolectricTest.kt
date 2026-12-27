package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ResolvedContactSetInfo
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
import java.util.Locale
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

    @Composable
    private fun LocalizedIdentityContent(languageTag: String, content: @Composable () -> Unit) {
        val baseContext = LocalContext.current
        val baseConfig = LocalConfiguration.current
        val locale = remember(languageTag) { Locale.forLanguageTag(languageTag) }
        val localizedConfig = remember(baseConfig, locale) {
            Configuration(baseConfig).apply { setLocales(LocaleList(locale)) }
        }
        val localizedContext = remember(baseContext, localizedConfig) {
            baseContext.createConfigurationContext(localizedConfig)
        }
        CompositionLocalProvider(
            LocalConfiguration provides localizedConfig,
            LocalContext provides localizedContext,
        ) {
            LinkpointTheme(palette = Palettes.ALL.first(), content = content)
        }
    }

    @Test
    fun socialIdentityCountsInflectAcrossEnglishRussianAndArabicPlurals() {
        var activeLocale by mutableStateOf("en")
        var activeCount by mutableIntStateOf(1)
        val now = 1_700_000_000_000L

        composeRule.setContent {
            LocalizedIdentityContent(activeLocale) {
                val altIds = List(activeCount) { idx ->
                    UUID(0L, 1_000L + idx.toLong())
                }
                val resolved = ResolvedContactSetInfo(
                    linkedAlts = altIds,
                    primaryAltId = mayaId,
                )
                Column {
                    Box(
                        modifier = Modifier
                            .semantics(mergeDescendants = true) {}
                            .testTag("linked_alt_badge_container"),
                    ) {
                        LinkedAltBadge(
                            residentId = mayaId,
                            resolved = resolved,
                            contactSetState = ContactSetState.EMPTY,
                            knownNames = emptyMap(),
                        )
                    }
                    Text(
                        text = formatEncounterContextSubtitle(
                            RecentPerson(
                                id = mayaId,
                                name = "Maya Sterling",
                                source = RecentInteractionSource.LOCAL_CHAT,
                                lastSeenAtMs = now,
                                lastRegionName = "Ahern",
                                lastParcelName = "Welcome Plaza",
                                encounterCount = activeCount,
                            ),
                        ).orEmpty(),
                        modifier = Modifier.testTag("encounter_parcel_region"),
                    )
                    Text(
                        text = formatEncounterContextSubtitle(
                            RecentPerson(
                                id = mayaId,
                                name = "Maya Sterling",
                                source = RecentInteractionSource.IM,
                                lastSeenAtMs = now,
                                lastRegionName = "Babbage",
                                lastParcelName = null,
                                encounterCount = activeCount,
                            ),
                        ).orEmpty(),
                        modifier = Modifier.testTag("encounter_region_only"),
                    )
                    Text(
                        text = formatEncounterContextSubtitle(
                            RecentPerson(
                                id = mayaId,
                                name = "Maya Sterling",
                                source = RecentInteractionSource.NEARBY,
                                lastSeenAtMs = now,
                                lastRegionName = null,
                                lastParcelName = null,
                                encounterCount = activeCount,
                            ),
                        ).orEmpty(),
                        modifier = Modifier.testTag("encounter_count_only"),
                    )
                }
            }
        }

        data class PluralExpectation(
            val locale: String,
            val count: Int,
            val badge: String,
            val parcelRegion: String,
            val regionOnly: String,
            val countOnly: String,
        )

        val expectations = listOf(
            PluralExpectation("en", 1, "1 linked alt", "Met at Welcome Plaza, Ahern", "Met in Babbage", ""),
            PluralExpectation("en", 2, "2 linked alts", "Met at Welcome Plaza, Ahern · 2 times", "Met in Babbage · 2 times", "Met 2 times"),
            PluralExpectation("en", 3, "3 linked alts", "Met at Welcome Plaza, Ahern · 3 times", "Met in Babbage · 3 times", "Met 3 times"),
            PluralExpectation("en", 5, "5 linked alts", "Met at Welcome Plaza, Ahern · 5 times", "Met in Babbage · 5 times", "Met 5 times"),
            PluralExpectation("en", 11, "11 linked alts", "Met at Welcome Plaza, Ahern · 11 times", "Met in Babbage · 11 times", "Met 11 times"),
            PluralExpectation("en", 21, "21 linked alts", "Met at Welcome Plaza, Ahern · 21 times", "Met in Babbage · 21 times", "Met 21 times"),
            PluralExpectation("ru", 1, "1 связанный альт", "Встретились в Welcome Plaza, Ahern", "Встретились в Babbage", ""),
            PluralExpectation("ru", 2, "2 связанных альта", "Встретились в Welcome Plaza, Ahern · 2 раза", "Встретились в Babbage · 2 раза", "Встречались 2 раза"),
            PluralExpectation("ru", 3, "3 связанных альта", "Встретились в Welcome Plaza, Ahern · 3 раза", "Встретились в Babbage · 3 раза", "Встречались 3 раза"),
            PluralExpectation("ru", 5, "5 связанных альтов", "Встретились в Welcome Plaza, Ahern · 5 раз", "Встретились в Babbage · 5 раз", "Встречались 5 раз"),
            PluralExpectation("ru", 11, "11 связанных альтов", "Встретились в Welcome Plaza, Ahern · 11 раз", "Встретились в Babbage · 11 раз", "Встречались 11 раз"),
            PluralExpectation("ru", 21, "21 связанный альт", "Встретились в Welcome Plaza, Ahern · 21 раз", "Встретились в Babbage · 21 раз", "Встречались 21 раз"),
            PluralExpectation("ar", 1, "حساب بديل واحد مرتبط (1)", "اللقاء في Welcome Plaza، Ahern", "اللقاء في Babbage", ""),
            PluralExpectation("ar", 2, "حسابان بديلان مرتبطان (2)", "اللقاء في Welcome Plaza، Ahern · مرتين (2)", "اللقاء في Babbage · مرتين (2)", "اللقاء مرتين (2)"),
            PluralExpectation("ar", 3, "3 حسابات بديلة مرتبطة", "اللقاء في Welcome Plaza، Ahern · 3 مرات", "اللقاء في Babbage · 3 مرات", "اللقاء 3 مرات"),
            PluralExpectation("ar", 5, "5 حسابات بديلة مرتبطة", "اللقاء في Welcome Plaza، Ahern · 5 مرات", "اللقاء في Babbage · 5 مرات", "اللقاء 5 مرات"),
            PluralExpectation("ar", 11, "11 حساباً بديلاً مرتبطاً", "اللقاء في Welcome Plaza، Ahern · 11 مرةً", "اللقاء في Babbage · 11 مرةً", "اللقاء 11 مرةً"),
            PluralExpectation("ar", 21, "21 حساباً بديلاً مرتبطاً", "اللقاء في Welcome Plaza، Ahern · 21 مرةً", "اللقاء في Babbage · 21 مرةً", "اللقاء 21 مرةً"),
        )

        for (expected in expectations) {
            composeRule.runOnIdle {
                activeLocale = expected.locale
                activeCount = expected.count
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("linked_alt_badge_container")
                .assertTextEquals(expected.badge)
            val _ = composeRule.onNodeWithTag("encounter_parcel_region")
                .assertTextEquals(expected.parcelRegion)
            val _ = composeRule.onNodeWithTag("encounter_region_only")
                .assertTextEquals(expected.regionOnly)
            val _ = composeRule.onNodeWithTag("encounter_count_only")
                .assertTextEquals(expected.countOnly)
        }
    }
}
