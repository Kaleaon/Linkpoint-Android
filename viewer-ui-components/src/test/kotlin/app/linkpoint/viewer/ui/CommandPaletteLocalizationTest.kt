package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.CommandEntryKind
import app.linkpoint.core.mcp.CommandPaletteCategory
import app.linkpoint.core.mcp.CommandPaletteMatcher
import app.linkpoint.core.mcp.CommandPaletteRegistry
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/**
 * Robolectric verification of [LocalizedCommandPalette] across all 11 shipped locales:
 * 100% resource mapping coverage, non-blank resolution, localized query ranking and slot
 * extraction, English fallback retention, and custom user-authored routine preservation.
 */
@RunWith(RobolectricTestRunner::class)
class CommandPaletteLocalizationTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var baseContext: Context

    private val allSupportedLocales: List<Locale> = listOf(
        Locale.US,
        Locale.forLanguageTag("ar"),
        Locale.forLanguageTag("de"),
        Locale.forLanguageTag("es"),
        Locale.forLanguageTag("fr"),
        Locale.forLanguageTag("it"),
        Locale.forLanguageTag("ja"),
        Locale.forLanguageTag("ko"),
        Locale.forLanguageTag("pt-BR"),
        Locale.forLanguageTag("ru"),
        Locale.forLanguageTag("zh-CN"),
    )

    @Before
    fun setUp() {
        baseContext = ApplicationProvider.getApplicationContext()
        LocalizedCommandPalette.clearCacheForTest()
    }

    private fun localizedContext(locale: Locale): Context {
        val config = Configuration(baseContext.resources.configuration)
        config.setLocales(LocaleList(locale))
        return baseContext.createConfigurationContext(config)
    }

    @Test
    fun allBuiltInToolsRoutinesShortcutsAndSlotsHaveResourceMappings() {
        for (tool in McpCatalog.TOOLS) {
            assertNotNull(
                "Missing title @StringRes for tool '${tool.name}'",
                LocalizedCommandPalette.toolTitleResOrNull(tool.name),
            )
            assertNotNull(
                "Missing description @StringRes for tool '${tool.name}'",
                LocalizedCommandPalette.toolDescriptionResOrNull(tool.name),
            )
            assertNotNull(
                "Missing synonyms @StringRes for tool '${tool.name}'",
                LocalizedCommandPalette.toolSynonymsResOrNull(tool.name),
            )
        }

        for (routine in BuiltInRoutines.ALL) {
            assertNotNull(
                "Missing name @StringRes for routine '${routine.id}'",
                LocalizedQuickRoutines.nameResOrNull(routine.id),
            )
            assertNotNull(
                "Missing summary @StringRes for routine '${routine.id}'",
                LocalizedQuickRoutines.summaryResOrNull(routine.id),
            )
            assertNotNull(
                "Missing synonyms @StringRes for routine '${routine.id}'",
                LocalizedCommandPalette.routineSynonymsResOrNull(routine.id),
            )
        }

        for (shortcut in CommandPaletteRegistry.DEFAULT_SHORTCUTS) {
            assertNotNull(
                "Missing title @StringRes for shortcut '${shortcut.actionId}'",
                LocalizedCommandPalette.shortcutTitleResOrNull(shortcut.actionId),
            )
            assertNotNull(
                "Missing description @StringRes for shortcut '${shortcut.actionId}'",
                LocalizedCommandPalette.shortcutDescriptionResOrNull(shortcut.actionId),
            )
            assertNotNull(
                "Missing synonyms @StringRes for shortcut '${shortcut.actionId}'",
                LocalizedCommandPalette.shortcutSynonymsResOrNull(shortcut.actionId),
            )
        }

        val baseEntries = CommandPaletteRegistry.buildEntries(routines = BuiltInRoutines.ALL)
        val toolEntries = baseEntries.filter { it.kind is CommandEntryKind.McpTool }
        for (entry in toolEntries) {
            val toolName = (entry.kind as CommandEntryKind.McpTool).tool.name
            for (slot in entry.slots) {
                assertNotNull(
                    "Missing slot label @StringRes for $toolName.${slot.key}",
                    LocalizedCommandPalette.slotLabelResOrNull(toolName, slot.key),
                )
                if (slot.placeholder != null) {
                    assertNotNull(
                        "Missing slot placeholder @StringRes for $toolName.${slot.key}",
                        LocalizedCommandPalette.slotPlaceholderResOrNull(toolName, slot.key),
                    )
                }
                for (option in slot.options) {
                    assertNotNull(
                        "Missing slot option label @StringRes for $toolName.${slot.key}=${option.value}",
                        LocalizedCommandPalette.slotOptionLabelResOrNull(toolName, slot.key, option.value),
                    )
                }
            }
        }
    }

    @Test
    fun allElevenLocalesResolveNonBlankTranslatedCatalogEntries() {
        val enCatalog = LocalizedCommandPalette.buildLocalizedCatalog(
            context = localizedContext(Locale.US),
            routines = BuiltInRoutines.ALL,
        )
        val enWeatherTitle = enCatalog.entries.first { it.id == "tool:set_weather" }.title

        for (locale in allSupportedLocales) {
            val ctx = localizedContext(locale)
            val catalog = LocalizedCommandPalette.buildLocalizedCatalog(ctx, BuiltInRoutines.ALL)
            assertEquals(
                "Catalog entry count mismatch for ${locale.toLanguageTag()}",
                enCatalog.entries.size,
                catalog.entries.size,
            )
            for (entry in catalog.entries) {
                assertTrue(
                    "Blank title for ${entry.id} in ${locale.toLanguageTag()}",
                    entry.title.isNotBlank(),
                )
                assertTrue(
                    "Blank description for ${entry.id} in ${locale.toLanguageTag()}",
                    entry.description.isNotBlank(),
                )
                assertTrue(
                    "Empty keywords for ${entry.id} in ${locale.toLanguageTag()}",
                    entry.keywords.isNotEmpty(),
                )
                for (slot in entry.slots) {
                    assertTrue(
                        "Blank slot label for ${entry.id}.${slot.key} in ${locale.toLanguageTag()}",
                        slot.label.isNotBlank(),
                    )
                    for (option in slot.options) {
                        assertTrue(
                            "Blank option label for ${entry.id}.${slot.key}=${option.value} in ${locale.toLanguageTag()}",
                            option.label.isNotBlank(),
                        )
                    }
                }
            }
            if (locale != Locale.US) {
                val localizedWeatherTitle = catalog.entries.first { it.id == "tool:set_weather" }.title
                assertNotEquals(
                    "Expected translated set_weather title in ${locale.toLanguageTag()}",
                    enWeatherTitle,
                    localizedWeatherTitle,
                )
            }
        }
    }

    @Test
    fun localizedQueriesAcrossAllTenNonEnglishLocalesRankAndExtractCanonicalValues() {
        data class LocaleQueryCase(
            val localeTag: String,
            val query: String,
            val expectedEntryId: String,
            val expectedSlotKey: String,
            val expectedSlotValue: String,
        )

        val cases = listOf(
            LocaleQueryCase("es", "clima lluvia", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("fr", "meteo pluie", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("de", "wetter regen", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("it", "meteo pioggia", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("pt-BR", "clima chuva", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("ru", "погода дождь", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("ar", "الطقس مطر", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("ja", "天気 雨", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("ko", "날씨 비", "tool:set_weather", "preset", "light_rain"),
            LocaleQueryCase("zh-CN", "天气 下雨", "tool:set_weather", "preset", "light_rain"),
        )

        for (tc in cases) {
            val locale = Locale.forLanguageTag(tc.localeTag)
            val catalog = LocalizedCommandPalette.buildLocalizedCatalog(
                context = localizedContext(locale),
                routines = BuiltInRoutines.ALL,
            )
            val matches = CommandPaletteMatcher.search(
                query = tc.query,
                entries = catalog.entries,
                category = CommandPaletteCategory.ALL,
                locale = locale,
                slotAliases = catalog.slotAliases,
            )
            assertTrue("Expected matches for '${tc.query}' in ${tc.localeTag}", matches.isNotEmpty())
            assertEquals(
                "Expected top match ${tc.expectedEntryId} for '${tc.query}' in ${tc.localeTag}, got ${matches.first().entry.id}",
                tc.expectedEntryId,
                matches.first().entry.id,
            )
            assertEquals(
                "Expected canonical slot ${tc.expectedSlotKey}=${tc.expectedSlotValue} for '${tc.query}' in ${tc.localeTag}",
                tc.expectedSlotValue,
                matches.first().extractedArgs[tc.expectedSlotKey],
            )
        }
    }

    @Test
    fun englishFallbackQueriesStillMatchAndExtractInNonEnglishLocales() {
        val jaLocale = Locale.forLanguageTag("ja")
        val jaCatalog = LocalizedCommandPalette.buildLocalizedCatalog(
            context = localizedContext(jaLocale),
            routines = BuiltInRoutines.ALL,
        )

        val weatherMatches = CommandPaletteMatcher.search(
            query = "set weather rain",
            entries = jaCatalog.entries,
            locale = jaLocale,
            slotAliases = jaCatalog.slotAliases,
        )
        assertEquals("tool:set_weather", weatherMatches.first().entry.id)
        assertEquals("light_rain", weatherMatches.first().extractedArgs["preset"])

        val tpMatches = CommandPaletteMatcher.search(
            query = "teleport Sandboxes",
            entries = jaCatalog.entries,
            locale = jaLocale,
            slotAliases = jaCatalog.slotAliases,
        )
        assertEquals("tool:teleport_to_slurl", tpMatches.first().entry.id)
        assertEquals("Sandboxes", tpMatches.first().extractedArgs["destination"])

        val rlvaMatches = CommandPaletteMatcher.search(
            query = "rlva",
            entries = jaCatalog.entries,
            locale = jaLocale,
            slotAliases = jaCatalog.slotAliases,
        )
        assertTrue(
            "Expected RLVa query to match in Japanese locale",
            rlvaMatches.any { it.entry.id == "routine:safety_check" || it.entry.id == "tool:configure_viewer_settings" },
        )
    }

    @Test
    fun customUserAuthoredRoutinesPreserveUserTextAndStaySearchableInNonEnglishLocale() {
        val customRoutine = QuickRoutine(
            id = "custom_stage_lights",
            name = "My Stage Preset",
            summary = "Switches sky and pose for Friday show",
            icon = QuickRoutineIcon.PHOTO_CAMERA,
            isBuiltIn = false,
            steps = listOf(
                QuickRoutineStep(
                    toolName = "set_eep_environment",
                    label = "Stage Sky",
                ),
            ),
        )
        val frLocale = Locale.forLanguageTag("fr")
        val catalog = LocalizedCommandPalette.buildLocalizedCatalog(
            context = localizedContext(frLocale),
            routines = BuiltInRoutines.ALL + customRoutine,
        )

        val customEntry = catalog.entries.first { it.id == "routine:custom_stage_lights" }
        assertEquals("My Stage Preset", customEntry.title)
        assertEquals("Switches sky and pose for Friday show", customEntry.description)

        val matches = CommandPaletteMatcher.search(
            query = "Friday show",
            entries = catalog.entries,
            locale = frLocale,
            slotAliases = catalog.slotAliases,
        )
        assertEquals("routine:custom_stage_lights", matches.first().entry.id)
    }

    @Test
    fun localizedToolTitleAndDescriptionCoverAllCatalogToolsAndFallbackForUnknown() {
        val enContext = localizedContext(Locale.US)
        val enWeatherTitle = LocalizedCommandPalette.localizedToolTitle(enContext, "set_weather", "FALLBACK")
        val enWeatherDesc = LocalizedCommandPalette.localizedToolDescription(enContext, "set_weather", "FALLBACK")

        for (locale in allSupportedLocales) {
            val ctx = localizedContext(locale)
            val tag = locale.toLanguageTag()

            for (tool in McpCatalog.TOOLS) {
                val titleRes = LocalizedCommandPalette.toolTitleResOrNull(tool.name)
                val descRes = LocalizedCommandPalette.toolDescriptionResOrNull(tool.name)
                assertNotNull("Missing title @StringRes for '${tool.name}'", titleRes)
                assertNotNull("Missing description @StringRes for '${tool.name}'", descRes)

                val resolvedTitle = LocalizedCommandPalette.localizedToolTitle(
                    context = ctx,
                    toolName = tool.name,
                    fallbackTitle = "__FALLBACK_TITLE__",
                )
                val resolvedDesc = LocalizedCommandPalette.localizedToolDescription(
                    context = ctx,
                    toolName = tool.name,
                    fallbackDescription = "__FALLBACK_DESC__",
                )

                assertTrue("Blank title for '${tool.name}' in $tag", resolvedTitle.isNotBlank())
                assertTrue("Blank description for '${tool.name}' in $tag", resolvedDesc.isNotBlank())
                assertEquals(
                    "localizedToolTitle mismatch for '${tool.name}' in $tag",
                    ctx.getString(titleRes!!),
                    resolvedTitle,
                )
                assertEquals(
                    "localizedToolDescription mismatch for '${tool.name}' in $tag",
                    ctx.getString(descRes!!),
                    resolvedDesc,
                )
            }

            assertEquals(
                "Unknown tool title should return fallback in $tag",
                "Custom Tool Title",
                LocalizedCommandPalette.localizedToolTitle(ctx, "unknown_custom_tool", "Custom Tool Title"),
            )
            assertEquals(
                "Unknown tool description should return fallback in $tag",
                "Custom Tool Description",
                LocalizedCommandPalette.localizedToolDescription(ctx, "unknown_custom_tool", "Custom Tool Description"),
            )

            if (locale != Locale.US) {
                assertNotEquals(
                    "Expected localized set_weather title in $tag",
                    enWeatherTitle,
                    LocalizedCommandPalette.localizedToolTitle(ctx, "set_weather", "FALLBACK"),
                )
                assertNotEquals(
                    "Expected localized set_weather description in $tag",
                    enWeatherDesc,
                    LocalizedCommandPalette.localizedToolDescription(ctx, "set_weather", "FALLBACK"),
                )
            }
        }
    }
}
