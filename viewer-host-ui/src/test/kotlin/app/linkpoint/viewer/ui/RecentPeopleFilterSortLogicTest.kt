package app.linkpoint.viewer.ui

import app.linkpoint.core.RecentInteractionSource
import app.linkpoint.core.RecentPerson
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.RlvaPrivacyRedactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID

class RecentPeopleFilterSortLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val kiraId = UUID.fromString("00000000-0000-0000-0000-000000000301")
    private val altId = UUID.fromString("00000000-0000-0000-0000-000000000302")
    private val zeldaId = UUID.fromString("00000000-0000-0000-0000-000000000303")

    private fun buildContactSetState(): ContactSetState {
        var state = ContactSetState.EMPTY
        state = ContactSets.setAlias(state, kiraId, "SecretNickname")
        state = ContactSets.setNote(state, kiraId, "Met at confidential event")
        state = ContactSets.linkAlt(
            state = state,
            residentId = kiraId,
            altId = altId,
            label = "ShadowCollective",
        )
        return state
    }

    private fun samplePeople(): List<RecentPerson> = listOf(
        RecentPerson(
            id = zeldaId,
            name = "Zelda Quinn",
            source = RecentInteractionSource.LOCAL_CHAT,
            lastSeenAtMs = 5_000L,
            lastRegionName = "Emerald Bay",
            lastParcelName = "Crystal Cove",
        ),
        RecentPerson(
            id = kiraId,
            name = "Kira Vance",
            source = RecentInteractionSource.IM,
            lastSeenAtMs = 3_000L,
            lastRegionName = "Hidden Citadel",
            lastParcelName = "Inner Sanctum",
        ),
    )

    @Test
    fun hideNamesBlocksSearchByResidentNameKnownNameAliasNoteAltGroupAndLinkedAlt() {
        val people = samplePeople()
        val knownNames = mapOf(
            kiraId to "Kira Vance",
            altId to "Nyx Mirror",
            zeldaId to "Zelda Quinn",
        )
        val contactSets = buildContactSetState()

        val forbiddenQueries = listOf(
            "Kira",
            "Vance",
            "Zelda",
            "SecretNickname",
            "confidential",
            "ShadowCollective",
            "Nyx",
        )
        for (query in forbiddenQueries) {
            val results = RecentPeopleFilterSortLogic.filterAndSort(
                people = people,
                query = query,
                filter = RecentPeopleFilter.ALL,
                sort = RecentPeopleSort.MOST_RECENT,
                knownNames = knownNames,
                contactSetState = contactSets,
                locale = Locale.US,
                hideNames = true,
                hideLocation = false,
            )
            assertTrue(
                "Expected zero matches for hidden query '$query' when hideNames=true",
                results.isEmpty(),
            )
        }

        // Querying the visible redacted label matches all visible entries.
        val redactedMatches = RecentPeopleFilterSortLogic.filterAndSort(
            people = people,
            query = RlvaPrivacyRedactor.REDACTED_RESIDENT_NAME,
            filter = RecentPeopleFilter.ALL,
            sort = RecentPeopleSort.MOST_RECENT,
            knownNames = knownNames,
            contactSetState = contactSets,
            locale = Locale.US,
            hideNames = true,
            hideLocation = true,
        )
        assertEquals(listOf(zeldaId, kiraId), redactedMatches.map { it.id })
    }

    @Test
    fun hideLocationBlocksSearchByRegionAndParcelWhileAllowingVisibleNameSearch() {
        val people = samplePeople()
        val knownNames = mapOf(
            kiraId to "Kira Vance",
            zeldaId to "Zelda Quinn",
        )

        for (query in listOf("Hidden Citadel", "Inner Sanctum", "Emerald", "Crystal")) {
            val results = RecentPeopleFilterSortLogic.filterAndSort(
                people = people,
                query = query,
                filter = RecentPeopleFilter.ALL,
                sort = RecentPeopleSort.MOST_RECENT,
                knownNames = knownNames,
                locale = Locale.US,
                hideNames = false,
                hideLocation = true,
            )
            assertTrue(
                "Expected zero matches for hidden location query '$query' when hideLocation=true",
                results.isEmpty(),
            )
        }

        val nameResults = RecentPeopleFilterSortLogic.filterAndSort(
            people = people,
            query = "Kira",
            filter = RecentPeopleFilter.ALL,
            sort = RecentPeopleSort.MOST_RECENT,
            knownNames = knownNames,
            locale = Locale.US,
            hideNames = false,
            hideLocation = true,
        )
        assertEquals(listOf(kiraId), nameResults.map { it.id })
    }

    @Test
    fun nameSortDoesNotLeakAlphabeticalOrderWhenHideNamesIsTrue() {
        // Zelda (lastSeen=5000) is alphabetically after Kira (lastSeen=3000).
        // When hideNames=false, NAME sort puts Kira first.
        // When hideNames=true, NAME sort must not leak alphabetical order and falls back to lastSeenAtMs desc.
        val people = samplePeople()
        val unrestricted = RecentPeopleFilterSortLogic.filterAndSort(
            people = people,
            query = "",
            filter = RecentPeopleFilter.ALL,
            sort = RecentPeopleSort.NAME,
            locale = Locale.US,
            hideNames = false,
        )
        assertEquals(listOf(kiraId, zeldaId), unrestricted.map { it.id })

        val restricted = RecentPeopleFilterSortLogic.filterAndSort(
            people = people,
            query = "",
            filter = RecentPeopleFilter.ALL,
            sort = RecentPeopleSort.NAME,
            locale = Locale.US,
            hideNames = true,
        )
        assertEquals(listOf(zeldaId, kiraId), restricted.map { it.id })
    }
}
