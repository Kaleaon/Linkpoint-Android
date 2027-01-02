package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.MaturityRating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WebSearchUrlLogicTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun searchUrlForGridAcceptsPublicHttpsAndRejectsUnsafeOrBlankUrls() {
        assertEquals("https://search.secondlife.com/", PlacesUiLogic.searchUrlForGrid(Grid.AGNI))
        assertEquals("https://search.secondlife.com/", PlacesUiLogic.searchUrlForGrid(Grid.ADITI))
        assertEquals("https://www.kitely.com/search", PlacesUiLogic.searchUrlForGrid(Grid.KITELY))
        assertEquals("", PlacesUiLogic.searchUrlForGrid(Grid.OSGRID))
        assertEquals("", PlacesUiLogic.searchUrlForGrid(Grid.LOCAL))
        assertEquals("", PlacesUiLogic.searchUrlForGrid(Grid.MY_WORLD))

        val customValid = Grid(
            key = "custom-valid",
            label = "Valid OpenSim",
            loginUrl = "https://grid.example.org/",
            searchUrl = "https://search.example.org/find",
        )
        assertEquals("https://search.example.org/find", PlacesUiLogic.searchUrlForGrid(customValid))

        val unsafeUrls = listOf(
            "http://search.example.org/find",
            "https://user:pass@search.example.org/find",
            "https://127.0.0.1/find",
            "https://192.168.1.1/find",
            "javascript:alert(1)",
        )
        for (unsafe in unsafeUrls) {
            val grid = customValid.copy(searchUrl = unsafe)
            assertEquals("Expected unsafe searchUrl '$unsafe' to be rejected", "", PlacesUiLogic.searchUrlForGrid(grid))
        }
    }

    @Test
    fun buildWebSearchUrlEncodesSecondLifeQueriesAndClampsMaturityToAccountLimit() {
        val url = PlacesUiLogic.buildWebSearchUrl(
            baseUrl = "https://search.secondlife.com/",
            query = "live jazz & blues",
            category = WebSearchCategory.PLACES,
            includeGeneral = true,
            includeModerate = true,
            includeAdult = true,
            accountMaturity = MaturityRating.GENERAL,
        )
        assertEquals(
            "https://search.secondlife.com/?query_term=live+jazz+%26+blues&collection_chosen=places&maturity=g",
            url,
        )

        val moderateUrl = PlacesUiLogic.buildWebSearchUrl(
            baseUrl = "https://search.secondlife.com/",
            query = "music",
            category = WebSearchCategory.EVENTS,
            includeGeneral = true,
            includeModerate = true,
            includeAdult = true,
            accountMaturity = MaturityRating.MODERATE,
        )
        assertEquals(
            "https://search.secondlife.com/?query_term=music&collection_chosen=events&maturity=gm",
            moderateUrl,
        )

        val adultUrl = PlacesUiLogic.buildWebSearchUrl(
            baseUrl = "https://search.secondlife.com/",
            query = "",
            category = WebSearchCategory.ALL,
            includeGeneral = false,
            includeModerate = false,
            includeAdult = true,
            accountMaturity = MaturityRating.ADULT,
        )
        assertEquals(
            "https://search.secondlife.com/?collection_chosen=all&maturity=a",
            adultUrl,
        )

        // When all maturity toggles are false after clamping, General ('g') is enforced.
        val fallbackGeneralUrl = PlacesUiLogic.buildWebSearchUrl(
            baseUrl = "https://search.secondlife.com/",
            query = "club",
            category = WebSearchCategory.GROUPS,
            includeGeneral = false,
            includeModerate = false,
            includeAdult = true,
            accountMaturity = MaturityRating.GENERAL,
        )
        assertEquals(
            "https://search.secondlife.com/?query_term=club&collection_chosen=groups&maturity=g",
            fallbackGeneralUrl,
        )
    }

    @Test
    fun buildWebSearchUrlHandlesOpenSimCustomUrlsAndTemplatesSafely() {
        assertEquals(
            "https://www.kitely.com/search",
            PlacesUiLogic.buildWebSearchUrl(
                baseUrl = "https://www.kitely.com/search",
                query = "   ",
            ),
        )
        assertEquals(
            "https://www.kitely.com/search?q=live+jazz",
            PlacesUiLogic.buildWebSearchUrl(
                baseUrl = "https://www.kitely.com/search",
                query = "live jazz",
            ),
        )
        assertEquals(
            "https://grid.example.org/search?mode=web&q=art+gallery#results",
            PlacesUiLogic.buildWebSearchUrl(
                baseUrl = "https://grid.example.org/search?mode=web#results",
                query = "art gallery",
            ),
        )
        val templated = PlacesUiLogic.buildWebSearchUrl(
            baseUrl = "https://grid.example.org/search?q=[QUERY]&s=[COLLECTION]&m=[MATURITY]",
            query = "sandbox",
            category = WebSearchCategory.LAND,
            includeGeneral = true,
            includeModerate = true,
            includeAdult = false,
            accountMaturity = MaturityRating.MODERATE,
        )
        assertEquals(
            "https://grid.example.org/search?q=sandbox&s=land&m=gm",
            templated,
        )
        assertTrue(templated.startsWith("https://"))
        assertFalse(templated.contains("session"))
        assertFalse(templated.contains("token"))
    }

    @Test
    fun buildWebSearchUrlRejectsNonHttpsOrUserinfoOrPrivateBaseUrls() {
        assertEquals("", PlacesUiLogic.buildWebSearchUrl("http://search.secondlife.com/", query = "jazz"))
        assertEquals("", PlacesUiLogic.buildWebSearchUrl("https://user:pass@search.secondlife.com/", query = "jazz"))
        assertEquals("", PlacesUiLogic.buildWebSearchUrl("https://127.0.0.1/search", query = "jazz"))
        assertEquals("", PlacesUiLogic.buildWebSearchUrl("", query = "jazz"))
    }
}
