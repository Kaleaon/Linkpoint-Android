package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.ui.components.LocaleFormatters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

class LocaleSiteMigrationUnitTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun worldHudClockChipLabelRespectsActiveLocale() {
        val instant = Instant.parse("2026-01-15T20:30:00Z")
        val nyZone = ZoneId.of("America/New_York")

        val usSlt = formatWorldHudClockChipLabel(instant, ClockDisplayMode.SLT, nyZone, Locale.US)
        val usBoth = formatWorldHudClockChipLabel(instant, ClockDisplayMode.BOTH, nyZone, Locale.US)
        assertEquals("12:30 SLT", usSlt)
        assertEquals("12:30 SLT / 15:30", usBoth)

        val arSlt = formatWorldHudClockChipLabel(instant, ClockDisplayMode.SLT, nyZone, Locale.forLanguageTag("ar-EG"))
        val arBoth = formatWorldHudClockChipLabel(instant, ClockDisplayMode.BOTH, nyZone, Locale.forLanguageTag("ar-EG"))
        assertNotEquals("Expected Arabic locale HUD clock digits to differ from en-US", usSlt, arSlt)
        assertNotEquals("Expected Arabic locale dual HUD clock digits to differ from en-US", usBoth, arBoth)
    }

    @Test
    fun speedUnitReadoutsFormatWithActiveLocaleAndLocalizedUnitTemplatesAcrossSupportedLocales() {
        assertEquals("12.5 m/s", LocaleFormatters.formatDecimal(12.5f, decimals = 1, template = "%1\$s m/s", locale = Locale.US))
        assertEquals("12,5 m/s", LocaleFormatters.formatDecimal(12.5f, decimals = 1, template = "%1\$s m/s", locale = Locale.GERMANY))
        assertEquals("12,5 м/с", LocaleFormatters.formatDecimal(12.5f, decimals = 1, template = "%1\$s м/с", locale = Locale.forLanguageTag("ru-RU")))
        val arReadout = LocaleFormatters.formatDecimal(12.5f, decimals = 1, template = "%1\$s م/ث", locale = Locale.forLanguageTag("ar-EG"))
        assertTrue("Expected Arabic speed unit in '$arReadout'", arReadout.contains("م/ث"))

        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val resDir = File(repoRoot, "feature-world-tools/src/main/res")
        val requiredCatalogs = listOf(
            "values",
            "values-ar",
            "values-de",
            "values-es",
            "values-fr",
            "values-it",
            "values-ja",
            "values-ko",
            "values-pt-rBR",
            "values-ru",
            "values-zh-rCN",
        )
        for (catalog in requiredCatalogs) {
            val stringsXml = File(resDir, "$catalog/strings.xml")
            assertTrue("Missing $catalog/strings.xml", stringsXml.isFile)
            val content = stringsXml.readText()
            assertTrue(
                "Missing region_border_guard_speed_readout in $catalog/strings.xml",
                content.contains("""name="region_border_guard_speed_readout""""),
            )
        }
        assertTrue(
            File(resDir, "values-ru/strings.xml").readText().contains("м/с"),
        )
        assertTrue(
            File(resDir, "values-ar/strings.xml").readText().contains("م/ث"),
        )
    }
}
