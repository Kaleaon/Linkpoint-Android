package app.linkpoint.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTranslationTest {

    @Test
    fun supportedLanguagesContainExpected59LanguagesAndNormalizeAliases() {
        assertEquals(59, SupportedTranslationLanguages.all.size)
        assertEquals("en", SupportedTranslationLanguages.normalizeCode("en-US"))
        assertEquals("es", SupportedTranslationLanguages.normalizeCode("ES_mx"))
        assertEquals("he", SupportedTranslationLanguages.normalizeCode("iw"))
        assertEquals("id", SupportedTranslationLanguages.normalizeCode("in-ID"))
        assertEquals("no", SupportedTranslationLanguages.normalizeCode("nb-NO"))
        assertEquals("tl", SupportedTranslationLanguages.normalizeCode("fil-PH"))
        assertNull(SupportedTranslationLanguages.normalizeCode("xx"))
        assertEquals("Spanish", SupportedTranslationLanguages.displayNameFor("es"))
        assertEquals("German", SupportedTranslationLanguages.displayNameFor("de-DE"))
    }

    @Test
    fun exclusionPolicySkipsSlashCommandsRlvaGesturesSystemAndPureUrls() {
        assertTrue(TranslationExclusionPolicy.shouldExclude(""))
        assertTrue(TranslationExclusionPolicy.shouldExclude("   "))
        assertTrue(TranslationExclusionPolicy.shouldExclude("/tp New Babbage 128 128 25"))
        assertTrue(TranslationExclusionPolicy.shouldExclude("/home"))
        assertTrue(TranslationExclusionPolicy.shouldExclude("/channel 5 hello"))
        assertTrue(TranslationExclusionPolicy.shouldExclude("  /123 command"))
        assertTrue(TranslationExclusionPolicy.shouldExclude("Hola mundo", isSystemMessage = true))
        assertTrue(TranslationExclusionPolicy.shouldExclude("Hola mundo", isRlvaRestricted = true))
        assertTrue(TranslationExclusionPolicy.shouldExclude("Hola mundo", matchesGestureTrigger = true))
        assertTrue(TranslationExclusionPolicy.shouldExclude("secondlife://New%20Babbage/128/128/25"))
        assertTrue(TranslationExclusionPolicy.shouldExclude("https://maps.secondlife.com/secondlife/Ahern/128/128/25"))
        assertTrue(TranslationExclusionPolicy.shouldExclude("12345 !!!"))

        assertFalse(TranslationExclusionPolicy.shouldExclude("¿Vas a venir al evento en secondlife://New%20Babbage/128/128/25?"))
        assertFalse(TranslationExclusionPolicy.shouldExclude("Hallo Welt"))
    }

    @Test
    fun exclusionPolicyAllowsSlashPrefixedReaderContentWhenSlashExclusionDisabled() {
        assertTrue(TranslationExclusionPolicy.shouldExclude("/ Bienvenidos al evento"))
        assertFalse(
            TranslationExclusionPolicy.shouldExclude(
                text = "/ Bienvenidos al evento",
                excludeSlashCommands = false,
            ),
        )
        assertTrue(
            TranslationExclusionPolicy.shouldExclude(
                text = "/// 12345",
                excludeSlashCommands = false,
            ),
        )
        assertTrue(
            TranslationExclusionPolicy.shouldExclude(
                text = "secondlife://Ahern/128/128/25",
                excludeSlashCommands = false,
            ),
        )
    }

    @Test
    fun protectAndRestoreUrisPreservesSlurlsAndWebUrlsVerbatim() {
        val original = "Ven a secondlife://New%20Babbage/128/128/25 o mira https://example.com/event?id=42!"
        val protected = TranslationExclusionPolicy.protectUris(original)

        assertEquals(2, protected.tokens.size)
        assertFalse(protected.sanitizedText.contains("secondlife://"))
        assertFalse(protected.sanitizedText.contains("https://example.com"))

        // Simulate ML Kit translating surrounding text and lowercasing the placeholder
        val simulatedTranslated = "Come to ${protected.tokens[0].placeholder.lowercase()} or check ${protected.tokens[1].placeholder}"
        val restored = TranslationExclusionPolicy.restoreUris(simulatedTranslated, protected.tokens)

        assertTrue(restored.contains("secondlife://New%20Babbage/128/128/25"))
        assertTrue(restored.contains("https://example.com/event?id=42!"))
    }

    @Test
    fun boundedTranslationCacheEvictsLeastRecentlyUsedEntries() {
        val cache = BoundedTranslationCache(maxEntries = 2)
        val r1 = TranslationResult.Translated("Hello", "es", "en")
        val r2 = TranslationResult.Translated("Goodbye", "es", "en")
        val r3 = TranslationResult.Translated("Thanks", "es", "en")

        cache.put("Hola", "en", null, r1)
        cache.put("Adios", "en", null, r2)
        assertEquals(2, cache.size())

        // Access "Hola" so "Adios" becomes least recently used
        val hit = cache.get("Hola", "en")
        assertNotNull(hit)
        assertEquals("Hello", hit?.translatedText)
        assertTrue(hit?.fromCache == true)

        // Inserting a third entry should evict "Adios"
        cache.put("Gracias", "en", null, r3)
        assertEquals(2, cache.size())
        assertNotNull(cache.get("Hola", "en"))
        assertNull(cache.get("Adios", "en"))
        assertNotNull(cache.get("Gracias", "en"))

        cache.clear()
        assertEquals(0, cache.size())
    }

    @Test
    fun boundedTranslationCacheUpdateLimitsEvictsEldestEntriesAndSupportsUpwardExpansion() {
        val cache = BoundedTranslationCache(maxEntries = 4)
        val r1 = TranslationResult.Translated("One", "es", "en")
        val r2 = TranslationResult.Translated("Two", "es", "en")
        val r3 = TranslationResult.Translated("Three", "es", "en")
        val r4 = TranslationResult.Translated("Four", "es", "en")
        val r5 = TranslationResult.Translated("Five", "es", "en")

        cache.put("Uno", "en", null, r1)
        cache.put("Dos", "en", null, r2)
        cache.put("Tres", "en", null, r3)
        cache.put("Cuatro", "en", null, r4)
        assertEquals(4, cache.maxEntries)
        assertEquals(4, cache.size())

        // Touch "Uno" so LRU order is Dos, Tres, Cuatro, Uno.
        assertNotNull(cache.get("Uno", "en"))

        // Shrink cap to 2 -> evicts eldest ("Dos" and "Tres"), keeps "Cuatro" and "Uno".
        cache.updateLimits(maxEntries = 2)
        assertEquals(2, cache.maxEntries)
        assertEquals(2, cache.size())
        assertNull(cache.get("Dos", "en"))
        assertNull(cache.get("Tres", "en"))
        assertNotNull(cache.get("Cuatro", "en"))
        assertNotNull(cache.get("Uno", "en"))

        // Subsequent insertions enforce the lowered cap of 2.
        cache.put("Cinco", "en", null, r5)
        assertEquals(2, cache.size())
        assertNull(cache.get("Cuatro", "en"))
        assertNotNull(cache.get("Uno", "en"))
        assertNotNull(cache.get("Cinco", "en"))

        // Upward expansion raises the cap without clearing valid entries.
        cache.updateLimits(maxEntries = 5)
        assertEquals(5, cache.maxEntries)
        assertEquals(2, cache.size())
        assertNotNull(cache.get("Uno", "en"))
        assertNotNull(cache.get("Cinco", "en"))
        cache.put("Dos", "en", null, r2)
        cache.put("Tres", "en", null, r3)
        assertEquals(4, cache.size())

        assertTrue(runCatching { cache.updateLimits(0) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { cache.updateLimits(-3) }.exceptionOrNull() is IllegalArgumentException)
    }
}
