package app.linkpoint.viewer.locale

import app.linkpoint.core.util.LocaleCollation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AppLanguageCollationAndSubtitleTest {

    @Test
    fun filterCollatesByLocaleAndPreservesCatalogOrder() {
        val locales = listOf(
            Locale.ENGLISH,
            Locale.FRENCH,
            Locale.GERMAN,
            Locale.JAPANESE,
        )

        for (locale in locales) {
            val (showSystem, sorted) = AppLanguages.filter(
                query = "",
                systemDefaultLabel = "System default",
                systemLocale = Locale.US,
                displayLocale = locale,
            )
            assertTrue(showSystem)
            assertEquals(AppLanguages.ALL.size, sorted.size)

            val collator = LocaleCollation.stringComparator(locale)
            val expectedOrder = AppLanguages.ALL.sortedWith(
                Comparator { a, b ->
                    val cmp = collator.compare(a.localizedDisplayName(locale), b.localizedDisplayName(locale))
                    if (cmp != 0) cmp else a.tag.compareTo(b.tag)
                },
            )
            assertEquals("Expected LocaleCollation order for $locale", expectedOrder, sorted)
        }

        // Order adapts to the active UI locale while AppLanguages.ALL stays untouched.
        val (_, englishOrder) = AppLanguages.filter("", "System default", Locale.US, Locale.ENGLISH)
        val (_, frenchOrder) = AppLanguages.filter("", "System default", Locale.US, Locale.FRENCH)
        assertEquals("ar", englishOrder.first().tag)
        assertEquals("de", frenchOrder.first().tag)
        assertEquals("en", AppLanguages.ALL.first().tag)
        assertEquals("en", AppLanguages.DEFAULT.tag)
    }

    @Test
    fun filterMatchesLocalizedDisplayNamesAndKeepsFilteredResultsCollated() {
        val (frSystem, frGerman) = AppLanguages.filter("Allemand", "Par défaut", Locale.FRANCE, Locale.FRENCH)
        assertFalse(frSystem)
        assertEquals(listOf("de"), frGerman.map { it.tag })

        val (_, frGermanLower) = AppLanguages.filter("allemand", "Par défaut", Locale.FRANCE, Locale.FRENCH)
        assertEquals(listOf("de"), frGermanLower.map { it.tag })

        val (_, deSpanish) = AppLanguages.filter("Spanisch", "Systemstandard", Locale.GERMANY, Locale.GERMAN)
        assertEquals(listOf("es"), deSpanish.map { it.tag })

        val (_, jaFrench) = AppLanguages.filter("フランス語", "システムのデフォルト", Locale.JAPAN, Locale.JAPANESE)
        assertEquals(listOf("fr"), jaFrench.map { it.tag })

        // Filtered multi-match results remain collated in the active UI locale.
        val (_, englishMatches) = AppLanguages.filter("an", "System default", Locale.US, Locale.ENGLISH)
        assertTrue(englishMatches.size > 1)
        val collator = LocaleCollation.stringComparator(Locale.ENGLISH)
        val expected = englishMatches.sortedWith(
            Comparator { a, b ->
                val cmp = collator.compare(
                    a.localizedDisplayName(Locale.ENGLISH),
                    b.localizedDisplayName(Locale.ENGLISH),
                )
                if (cmp != 0) cmp else a.tag.compareTo(b.tag)
            },
        )
        assertEquals(expected, englishMatches)
    }

    @Test
    fun localizedSubtitleDeduplicatesMatchingNativeNamesAndFallsBackSafely() {
        val english = AppLanguages.byTag("en")!!
        val german = AppLanguages.byTag("de")!!
        val spanish = AppLanguages.byTag("es")!!
        val french = AppLanguages.byTag("fr")!!
        val portuguese = AppLanguages.byTag("pt-BR")!!
        val japanese = AppLanguages.byTag("ja")!!
        val arabic = AppLanguages.byTag("ar")!!

        // Omitted when localized display name matches nativeName case-insensitively.
        assertNull(english.localizedSubtitle(Locale.ENGLISH))
        assertNull(german.localizedSubtitle(Locale.GERMAN))
        assertNull(spanish.localizedSubtitle(Locale.forLanguageTag("es")))
        assertNull(french.localizedSubtitle(Locale.FRENCH))
        assertNull(portuguese.localizedSubtitle(Locale.forLanguageTag("pt-BR")))
        assertNull(japanese.localizedSubtitle(Locale.JAPANESE))
        assertNull(arabic.localizedSubtitle(Locale.forLanguageTag("ar")))

        // Shown when localized display name differs from nativeName.
        assertEquals("German", german.localizedSubtitle(Locale.ENGLISH))
        assertEquals("Allemand", german.localizedSubtitle(Locale.FRENCH))
        assertEquals("Englisch", english.localizedSubtitle(Locale.GERMAN))
        assertEquals("Portuguese", portuguese.localizedSubtitle(Locale.ENGLISH))
        assertEquals("Japanese", japanese.localizedSubtitle(Locale.ENGLISH))
        assertEquals("Arabic", arabic.localizedSubtitle(Locale.ENGLISH))

        // Unknown/unresolvable tags fall back to nativeName and omit duplicate subtitle.
        val unknown = AppLanguage(
            tag = "xx-UNKNOWN",
            shortCode = "XX",
            nativeName = "CustomAutonym",
            searchKeywords = listOf("CustomAutonym"),
        )
        assertEquals("CustomAutonym", unknown.localizedDisplayName(Locale.ENGLISH))
        assertNull(unknown.localizedSubtitle(Locale.ENGLISH))

        val blankTag = AppLanguage(
            tag = "",
            shortCode = "ZZ",
            nativeName = "FallbackName",
            searchKeywords = emptyList(),
        )
        assertEquals("FallbackName", blankTag.localizedDisplayName(Locale.ENGLISH))
        assertNull(blankTag.localizedSubtitle(Locale.ENGLISH))
    }
}
