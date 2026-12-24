package app.linkpoint.core.mcp

import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CommandPaletteEngineTest {

    @Test
    fun registryIndexesAll42McpToolsAllBuiltInRoutinesAndCoreShortcutsWithUniqueIds() {
        val entries = CommandPaletteRegistry.buildEntries()

        val ids = entries.map { it.id }
        assertEquals("Every CommandPaletteEntry must have a unique semantic ID", ids.size, ids.toSet().size)

        // All 42 McpCatalog.TOOLS are indexed
        assertEquals(42, McpCatalog.TOOLS.size)
        for (tool in McpCatalog.TOOLS) {
            val entry = entries.firstOrNull { it.id == CommandPaletteRegistry.toolEntryId(tool.name) }
            assertNotNull("Tool '${tool.name}' must be indexed in CommandPaletteRegistry", entry)
            assertEquals(tool.requireConfirmationFloor, entry!!.requireConfirmationFloor)
        }

        // All BuiltInRoutines.ALL are indexed
        assertTrue(BuiltInRoutines.ALL.size >= 6)
        for (routine in BuiltInRoutines.ALL) {
            val entry = entries.firstOrNull { it.id == CommandPaletteRegistry.routineEntryId(routine.id) }
            assertNotNull("Built-in routine '${routine.id}' must be indexed in CommandPaletteRegistry", entry)
            assertEquals(CommandPaletteCategory.ROUTINES, entry!!.category)
        }

        // Core shortcuts are indexed
        assertTrue(CommandPaletteRegistry.DEFAULT_SHORTCUTS.isNotEmpty())
        for (shortcut in CommandPaletteRegistry.DEFAULT_SHORTCUTS) {
            val entry = entries.firstOrNull { it.id == CommandPaletteRegistry.shortcutEntryId(shortcut.actionId) }
            assertNotNull("Shortcut '${shortcut.actionId}' must be indexed", entry)
        }
    }

    @Test
    fun registryIncludesCustomRoutinesAlongsideBuiltIns() {
        val custom = QuickRoutine(
            id = "custom_midnight_walk",
            name = "Midnight Walk",
            summary = "Switch to midnight sky and behind camera",
            icon = QuickRoutineIcon.SHIELD,
            steps = listOf(
                QuickRoutineStep("Midnight Sky", "set_eep_environment"),
            ),
        )
        val entries = CommandPaletteRegistry.buildEntries(routines = BuiltInRoutines.ALL + custom)
        val matches = CommandPaletteMatcher.search("midnight walk", entries)
        assertTrue(matches.isNotEmpty())
        assertEquals("routine:custom_midnight_walk", matches.first().entry.id)
    }

    @Test
    fun fuzzyMatcherAndSlSynonymsRankExpectedActionsFirst() {
        val entries = CommandPaletteRegistry.buildEntries()

        // Weather + rain slot
        val rainMatches = CommandPaletteMatcher.search("set weather rain", entries)
        assertTrue(rainMatches.isNotEmpty())
        assertEquals("tool:set_weather", rainMatches.first().entry.id)
        assertEquals("light_rain", rainMatches.first().extractedArgs["preset"])

        // Sunset synonym -> EEP environment or Photo Studio
        val sunsetMatches = CommandPaletteMatcher.search("sunset", entries)
        assertTrue(sunsetMatches.isNotEmpty())
        assertTrue(
            "Expected set_eep_environment or photo_studio in top 2 for 'sunset', got ${sunsetMatches.take(3).map { it.entry.id }}",
            sunsetMatches.take(2).any { it.entry.id == "tool:set_eep_environment" || it.entry.id == "routine:photo_studio" },
        )

        // Photo Studio routine
        val photoMatches = CommandPaletteMatcher.search("photo studio", entries)
        assertTrue(photoMatches.isNotEmpty())
        assertEquals("routine:photo_studio", photoMatches.first().entry.id)

        // Fuzzy prefix "priv" -> Privacy Shield
        val privMatches = CommandPaletteMatcher.search("priv", entries)
        assertTrue(privMatches.isNotEmpty())
        assertEquals("routine:privacy_shield", privMatches.first().entry.id)

        // Fuzzy prefix "cam" -> Camera preset
        val camMatches = CommandPaletteMatcher.search("cam", entries)
        assertTrue(camMatches.isNotEmpty())
        assertTrue(
            "Expected set_camera_preset in top 2 for 'cam', got ${camMatches.take(3).map { it.entry.id }}",
            camMatches.take(2).any { it.entry.id == "tool:set_camera_preset" },
        )

        // Sit / stand synonym
        val standMatches = CommandPaletteMatcher.search("stand", entries)
        assertTrue(standMatches.isNotEmpty())
        assertEquals("tool:sit_or_stand", standMatches.first().entry.id)
        assertEquals("stand", standMatches.first().extractedArgs["action"])

        // Home synonym
        val homeMatches = CommandPaletteMatcher.search("home", entries)
        assertTrue(homeMatches.isNotEmpty())
        assertTrue(
            homeMatches.take(3).any {
                it.entry.id == "tool:teleport_history_action" || it.entry.id == "shortcut:teleport_home"
            },
        )

        // World-build confirmation floor tool
        val rezMatches = CommandPaletteMatcher.search("rez prim sphere", entries)
        assertTrue(rezMatches.isNotEmpty())
        assertEquals("tool:rez_prim", rezMatches.first().entry.id)
        assertTrue(rezMatches.first().entry.requireConfirmationFloor)
        assertEquals("sphere", rezMatches.first().extractedArgs["shape"])
    }

    @Test
    fun deterministicSlotExtractorParsesCommonArgumentsAndBuildsValidJson() {
        val entries = CommandPaletteRegistry.buildEntries()

        // Weather
        val weatherEntry = entries.first { it.id == "tool:set_weather" }
        assertEquals(mapOf("preset" to "misty_fog"), CommandSlotExtractor.extract(weatherEntry, "fog"))
        assertEquals(mapOf("preset" to "gentle_snow"), CommandSlotExtractor.extract(weatherEntry, "snow"))
        val weatherJson = CommandSlotExtractor.buildArgumentsJson(weatherEntry, mapOf("preset" to "light_rain"))
        assertEquals("light_rain", weatherJson["preset"]?.jsonPrimitive?.content)

        // EEP sky -> shared vs preset mode
        val eepEntry = entries.first { it.id == "tool:set_eep_environment" }
        val sunsetJson = CommandSlotExtractor.buildArgumentsJson(eepEntry, mapOf("preset" to "sunset"))
        assertEquals("preset", sunsetJson["mode"]?.jsonPrimitive?.content)
        assertEquals("sunset", sunsetJson["preset"]?.jsonPrimitive?.content)
        val sharedJson = CommandSlotExtractor.buildArgumentsJson(eepEntry, mapOf("preset" to "shared"))
        assertEquals("shared", sharedJson["mode"]?.jsonPrimitive?.content)
        assertFalse(sharedJson.containsKey("preset"))

        // SLURL extraction
        val tpEntry = entries.first { it.id == "tool:teleport_to_slurl" }
        assertEquals(
            mapOf("destination" to "secondlife://Bellisseria/128/128/25"),
            CommandSlotExtractor.extract(tpEntry, "tp secondlife://Bellisseria/128/128/25"),
        )
        assertEquals(
            mapOf("destination" to "Ahern"),
            CommandSlotExtractor.extract(tpEntry, "teleport to Ahern"),
        )

        // Detach inventory item
        val wearEntry = entries.first { it.id == "tool:wear_or_detach_inventory" }
        assertEquals(
            mapOf("action" to "detach_item", "query" to "red hat"),
            CommandSlotExtractor.extract(wearEntry, "detach red hat"),
        )

        // Object & inventory search
        val objEntry = entries.first { it.id == "tool:search_scene_objects" }
        assertEquals(
            mapOf("query" to "fountain"),
            CommandSlotExtractor.extract(objEntry, "search objects fountain"),
        )

        // Boolean conversion in viewer settings
        val settingsEntry = entries.first { it.id == "tool:configure_viewer_settings" }
        val settingsJson = CommandSlotExtractor.buildArgumentsJson(
            settingsEntry,
            mapOf("privacyShieldEnabled" to "true", "graphicsPreset" to "low"),
        )
        assertTrue(settingsJson["privacyShieldEnabled"]!!.jsonPrimitive.boolean)
        assertEquals("low", settingsJson["graphicsPreset"]?.jsonPrimitive?.content)
    }

    @Test
    fun categoryFilteringAndRecencyHistoryWorkDeterministically() {
        val entries = CommandPaletteRegistry.buildEntries()

        val routineOnly = CommandPaletteMatcher.search("", entries, category = CommandPaletteCategory.ROUTINES)
        assertTrue(routineOnly.isNotEmpty())
        assertTrue(routineOnly.all { it.entry.category == CommandPaletteCategory.ROUTINES })

        val camAndSky = CommandPaletteMatcher.search("", entries, category = CommandPaletteCategory.CAMERA_AND_SKY)
        assertTrue(camAndSky.any { it.entry.id == "tool:set_weather" })
        assertTrue(camAndSky.any { it.entry.id == "tool:set_camera_preset" })
        assertTrue(camAndSky.all { it.entry.category == CommandPaletteCategory.CAMERA_AND_SKY })

        // History caps at 5 unique items in MRU order
        var history = emptyList<String>()
        listOf("a", "b", "c", "d", "e", "f", "c").forEach { id ->
            history = CommandPaletteHistory.record(history, id)
        }
        assertEquals(listOf("c", "f", "e", "d", "b"), history)
    }

    @Test
    fun rankingCompletesWellUnder15Milliseconds() {
        val entries = CommandPaletteRegistry.buildEntries()
        // Warm up JIT
        repeat(50) {
            val _ = CommandPaletteMatcher.search("set weather rain", entries)
        }
        val startNs = System.nanoTime()
        val matches = CommandPaletteMatcher.search("set weather rain", entries)
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        assertTrue(matches.isNotEmpty())
        assertTrue("Expected search latency < 15 ms, got ${elapsedMs}ms", elapsedMs < 15.0)
    }

    @Test
    fun textNormalizerFoldsDiacriticsAndArabicWhilePreservingCjkAndHangul() {
        assertEquals("camara", CommandPaletteTextNormalizer.normalize("Cámara", Locale.forLanguageTag("es")))
        assertEquals("meteo", CommandPaletteTextNormalizer.normalize("Météo", Locale.FRENCH))
        assertEquals("configuracoes", CommandPaletteTextNormalizer.normalize("Configurações", Locale.forLanguageTag("pt-BR")))
        assertEquals("uber", CommandPaletteTextNormalizer.normalize("Über", Locale.GERMAN))
        assertEquals("اعدادات", CommandPaletteTextNormalizer.normalize("إعدادات", Locale.forLanguageTag("ar")))
        assertEquals("حاله", CommandPaletteTextNormalizer.normalize("حالة", Locale.forLanguageTag("ar")))
        // Japanese voiced kana and Korean Hangul syllables stay intact
        assertEquals("カメラが動く", CommandPaletteTextNormalizer.normalize("カメラが動く", Locale.JAPANESE))
        assertEquals("날씨 비", CommandPaletteTextNormalizer.normalize("날씨 비", Locale.KOREAN))
    }

    @Test
    fun localeAwareSearchAndSlotAliasesMatchDiacriticsCjkAndRetainEnglishFallback() {
        val baseEntries = CommandPaletteRegistry.buildEntries()

        // Simulate Spanish localized weather + teleport entries
        val spanishEntries = baseEntries.map { entry ->
            when (entry.id) {
                "tool:set_weather" -> entry.copy(
                    title = "Configurar clima dinámico",
                    description = "Cambiar el ajuste de clima dinámico",
                    keywords = entry.keywords + listOf("clima", "lluvia", "tormenta", "niebla"),
                    slots = entry.slots.map { slot ->
                        if (slot.key == "preset") {
                            slot.copy(
                                label = "Ajuste",
                                options = slot.options.map { opt ->
                                    when (opt.value) {
                                        "light_rain" -> opt.copy(label = "Lluvia")
                                        "thunderstorm" -> opt.copy(label = "Tormenta")
                                        else -> opt
                                    }
                                },
                            )
                        } else {
                            slot
                        }
                    },
                )

                "tool:teleport_to_slurl" -> entry.copy(
                    title = "Teletransportar a SLURL / Región",
                    keywords = entry.keywords + listOf("teletransportar", "región", "viajar"),
                )

                else -> entry
            }
        }
        val spanishAliases = CommandSlotAliasTable(
            choiceAliases = mapOf(
                "set_weather" to mapOf(
                    "preset" to listOf("llovizna" to "light_rain", "tormenta eléctrica" to "thunderstorm"),
                ),
            ),
            tailPrefixes = mapOf(
                "teleport_to_slurl" to listOf("teletransportar a", "teletransportar", "ir a"),
            ),
        )
        val esLocale = Locale.forLanguageTag("es")

        // Diacritic-insensitive Spanish query + localized slot label extraction
        val esWeather = CommandPaletteMatcher.search(
            query = "clima dinamico lluvia",
            entries = spanishEntries,
            locale = esLocale,
            slotAliases = spanishAliases,
        )
        assertTrue(esWeather.isNotEmpty())
        assertEquals("tool:set_weather", esWeather.first().entry.id)
        assertEquals("light_rain", esWeather.first().extractedArgs["preset"])

        // Localized tail prefix extraction with original destination casing preserved
        val esTp = CommandPaletteMatcher.search(
            query = "teletransportar a Bellisseria",
            entries = spanishEntries,
            locale = esLocale,
            slotAliases = spanishAliases,
        )
        assertTrue(esTp.isNotEmpty())
        assertEquals("tool:teleport_to_slurl", esTp.first().entry.id)
        assertEquals("Bellisseria", esTp.first().extractedArgs["destination"])

        // English fallback still succeeds in Spanish locale
        val enFallback = CommandPaletteMatcher.search(
            query = "set weather rain",
            entries = spanishEntries,
            locale = esLocale,
            slotAliases = spanishAliases,
        )
        assertTrue(enFallback.isNotEmpty())
        assertEquals("tool:set_weather", enFallback.first().entry.id)
        assertEquals("light_rain", enFallback.first().extractedArgs["preset"])

        // Japanese unspaced compound CJK query ("天気雨") matches set_weather and extracts light_rain
        val jaEntries = baseEntries.map { entry ->
            if (entry.id == "tool:set_weather") {
                entry.copy(
                    title = "動的天気を設定",
                    description = "動的天気プリセットを切り替え",
                    keywords = entry.keywords + listOf("天気", "雨", "雪", "霧"),
                    slots = entry.slots.map { slot ->
                        if (slot.key == "preset") {
                            slot.copy(
                                label = "プリセット",
                                options = slot.options.map { opt ->
                                    if (opt.value == "light_rain") opt.copy(label = "雨") else opt
                                },
                            )
                        } else {
                            slot
                        }
                    },
                )
            } else {
                entry
            }
        }
        val jaWeather = CommandPaletteMatcher.search(
            query = "天気雨",
            entries = jaEntries,
            locale = Locale.JAPANESE,
        )
        assertTrue(jaWeather.isNotEmpty())
        assertEquals("tool:set_weather", jaWeather.first().entry.id)
        assertEquals("light_rain", jaWeather.first().extractedArgs["preset"])
    }
}
