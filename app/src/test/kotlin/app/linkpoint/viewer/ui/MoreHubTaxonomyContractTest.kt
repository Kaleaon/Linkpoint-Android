package app.linkpoint.viewer.ui

import app.linkpoint.viewer.resolveAppLocaleCatalogFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Contract test verifying parity between the bundled `navigation-taxonomy.v1.json` contract
 * (mirrored from `linkpoint-design/docs/navigation-taxonomy.v1.json`) and Android's
 * [MoreSection] / [MoreScreen] definitions.
 */
class MoreHubTaxonomyContractTest {

    private companion object {
        private const val TAXONOMY_RESOURCE = "navigation/navigation-taxonomy.v1.json"
        private const val SCREEN_CATALOG_RESOURCE = "screen-catalog.json"

        private val ANDROID_SOURCE_MODULES: List<String> = listOf(
            "app",
            "feature-build-studio",
            "feature-inventory",
            "feature-settings",
            "feature-social",
            "feature-world-tools",
            "viewer-host-ui",
            "viewer-ui-components",
            "viewer-ui-state",
            "viewer-theme",
            "viewer-host",
            "viewer-data",
            "viewer-contracts",
            "world",
            "media-audio",
            "wear",
        )

        private val TAXONOMY_CATEGORY_TO_SECTION: Map<String, MoreSection> = linkedMapOf(
            "World and Assets" to MoreSection.WORLD_AND_ASSETS,
            "Social and Grid" to MoreSection.SOCIAL_AND_GRID,
            "System and Account" to MoreSection.SYSTEM_AND_ACCOUNT,
        )

        private val SECTION_TO_STRING_NAME: Map<MoreSection, String> = mapOf(
            MoreSection.WORLD_AND_ASSETS to "more_section_world_and_assets",
            MoreSection.SOCIAL_AND_GRID to "more_section_social_and_grid",
            MoreSection.SYSTEM_AND_ACCOUNT to "more_section_system_and_account",
        )

        /**
         * Explicit mapping from canonical `navigation-taxonomy.v1.json` destination IDs
         * (including cross-platform aliases like `Objects -> AREA_SEARCH`, `Mute List -> BLOCKED`,
         * `Search -> GRID_SEARCH`, `Inventory -> INVENTORY`, `Profile -> PROFILE`) to [MoreScreen].
         */
        private val TAXONOMY_ID_TO_MORE_SCREEN: Map<String, MoreScreen> = linkedMapOf(
            "Inventory" to MoreScreen.INVENTORY,
            "Places" to MoreScreen.PLACES,
            "Outfits" to MoreScreen.OUTFITS,
            "Objects" to MoreScreen.AREA_SEARCH,
            "Parcel" to MoreScreen.PARCEL,
            "Profile" to MoreScreen.PROFILE,
            "Groups" to MoreScreen.GROUPS,
            "Notices" to MoreScreen.NOTICES,
            "Transactions" to MoreScreen.TRANSACTIONS,
            "Mute List" to MoreScreen.BLOCKED,
            "Search" to MoreScreen.GRID_SEARCH,
            "Settings" to MoreScreen.SETTINGS,
            "Cache" to MoreScreen.CACHE,
            "Diagnostics" to MoreScreen.DIAGNOSTICS,
            "Offline Grid" to MoreScreen.OFFLINE_GRID,
            "Grid Console" to MoreScreen.GRID_CONSOLE,
            "GESTURES" to MoreScreen.GESTURES,
            "ASSET_UPLOAD" to MoreScreen.ASSET_UPLOAD,
            "CONTROLS" to MoreScreen.CONTROLS,
            "SOUND" to MoreScreen.SOUND,
            "PERFORMANCE_DECK" to MoreScreen.PERFORMANCE_DECK,
            "ASSET_BLACKLIST" to MoreScreen.ASSET_BLACKLIST,
            "AVATAR_RENDER_SETTINGS" to MoreScreen.AVATAR_RENDER_SETTINGS,
            "MY_LAND" to MoreScreen.MY_LAND,
            "EXPERIENCES" to MoreScreen.EXPERIENCES,
            "CALENDAR" to MoreScreen.CALENDAR,
            "MCP_AGENT" to MoreScreen.MCP_AGENT,
            "HELP_GRID_STATUS" to MoreScreen.HELP_GRID_STATUS,
            "EVIDENCE_LOCKER" to MoreScreen.EVIDENCE_LOCKER,
            "REPORT_ABUSE" to MoreScreen.REPORT_ABUSE,
            "DEVELOPER_SETTINGS" to MoreScreen.DEVELOPER_SETTINGS,
        )

        private val TAXONOMY_PRIMARY_ID_TO_NAV_DESTINATION: Map<String, NavDestination> = linkedMapOf(
            "Chat" to NavDestination.CHAT,
            "Friends" to NavDestination.FRIENDS,
            "Radar" to NavDestination.RADAR,
            "Groups" to NavDestination.GROUPS,
            "Map" to NavDestination.MAP,
            "3D View" to NavDestination.WORLD,
            "Inventory" to NavDestination.INVENTORY,
            "Outfits" to NavDestination.OUTFITS,
            "Objects" to NavDestination.OBJECTS,
            "Parcel" to NavDestination.PARCEL,
            "Transactions" to NavDestination.TRANSACTIONS,
            "Mute List" to NavDestination.MUTE_LIST,
            "More" to NavDestination.MORE,
        )

        /**
         * Promotable [MoreScreen] entries deduplicated from More hub sections whenever their
         * corresponding [NavDestination] is visible in the active primary navigation chrome.
         */
        private val DEDUPLICATED_MORE_SCREENS: Map<MoreScreen, NavDestination> = linkedMapOf(
            MoreScreen.INVENTORY to NavDestination.INVENTORY,
            MoreScreen.GROUPS to NavDestination.GROUPS,
            MoreScreen.OUTFITS to NavDestination.OUTFITS,
            MoreScreen.AREA_SEARCH to NavDestination.OBJECTS,
            MoreScreen.PARCEL to NavDestination.PARCEL,
            MoreScreen.TRANSACTIONS to NavDestination.TRANSACTIONS,
            MoreScreen.BLOCKED to NavDestination.MUTE_LIST,
        )

        /** Android-only internal sub-routes launched from another More screen rather than the top-level canonical taxonomy. */
        private val ANDROID_INTERNAL_SUBROUTES: Set<MoreScreen> = setOf(
            MoreScreen.DEBUG_SETTINGS,
        )
    }

    private fun loadBundledTaxonomyJson(): String {
        val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(TAXONOMY_RESOURCE)) {
            "Missing bundled taxonomy resource: $TAXONOMY_RESOURCE"
        }
        return stream.use { it.readBytes().decodeToString() }
    }

    private fun loadBundledScreenCatalogJson(): String {
        val stream = requireNotNull(javaClass.classLoader?.getResourceAsStream(SCREEN_CATALOG_RESOURCE)) {
            "Missing bundled screen catalog resource: $SCREEN_CATALOG_RESOURCE"
        }
        return stream.use { it.readBytes().decodeToString() }
    }

    private fun resolveRepoRoot(): File {
        val candidates = listOf(
            File("."),
            File(".."),
        ).map { it.canonicalFile }
        return candidates.firstOrNull { dir ->
            File(dir, "settings.gradle.kts").isFile && File(dir, "app").isDirectory
        } ?: error("Unable to locate repository root from ${File(".").absolutePath}")
    }

    private fun collectAndroidMainSourceFileNames(): Set<String> {
        val repoRoot = resolveRepoRoot()
        val fileNames = linkedSetOf<String>()
        for (moduleName in ANDROID_SOURCE_MODULES) {
            val moduleMainDir = File(repoRoot, "$moduleName/src/main")
            if (!moduleMainDir.isDirectory) continue
            moduleMainDir.walkTopDown()
                .filter { it.isFile }
                .forEach { fileNames += it.name }
        }
        return fileNames
    }

    private fun loadEnglishShellStrings(): Map<String, String> {
        val xmlFile = resolveAppLocaleCatalogFile("src/main/res/values/strings_shell.xml")
        check(xmlFile.isFile) { "Could not locate values/strings_shell.xml from ${File(".").absolutePath}" }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val nodes = doc.getElementsByTagName("string")
        val map = mutableMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as org.w3c.dom.Element
            map[el.getAttribute("name")] = el.textContent
        }
        return map
    }

    private fun JsonArray.toStringList(): List<String> = map { it.jsonPrimitive.content }

    private fun validateTaxonomyParity(
        taxonomyJson: String,
        visibleNavDestinations: List<NavDestination> = NavDestination.COMPACT_ITEMS,
    ): List<String> {
        val violations = mutableListOf<String>()
        val root = Json.parseToJsonElement(taxonomyJson).jsonObject

        val wideRailIds = root.getValue("wideRailIds").jsonArray.toStringList()
        val mappedWideRail = mutableListOf<NavDestination>()
        for (id in wideRailIds) {
            val dest = TAXONOMY_PRIMARY_ID_TO_NAV_DESTINATION[id]
            if (dest == null) {
                violations += "Unmapped wideRailIds entry: '$id'"
            } else {
                mappedWideRail += dest
            }
        }
        if (mappedWideRail != NavDestination.PRIMARY_ITEMS) {
            violations += "wideRailIds parity mismatch: expected $mappedWideRail from taxonomy, actual ${NavDestination.PRIMARY_ITEMS}"
        }
        if (NavigationLayoutProjection.DEFAULT.wideItems != NavDestination.PRIMARY_ITEMS) {
            violations +=
                "NavigationLayoutProjection.DEFAULT.wideItems mismatch: expected ${NavDestination.PRIMARY_ITEMS}, " +
                "actual ${NavigationLayoutProjection.DEFAULT.wideItems}"
        }

        val compactTabIds = root.getValue("compactTabIds").jsonArray.toStringList()
        val mappedCompactTabs = mutableListOf<NavDestination>()
        for (id in compactTabIds) {
            val dest = TAXONOMY_PRIMARY_ID_TO_NAV_DESTINATION[id]
            if (dest == null) {
                violations += "Unmapped compactTabIds entry: '$id'"
            } else {
                mappedCompactTabs += dest
            }
        }
        val unexpectedCompactTabs = mappedCompactTabs.filterNot { it in NavDestination.COMPACT_ITEMS }
        if (unexpectedCompactTabs.isNotEmpty() || NavDestination.COMPACT_ITEMS.filter { it in mappedCompactTabs } != mappedCompactTabs) {
            violations += "compactTabIds parity mismatch: expected $mappedCompactTabs to be an ordered subset of ${NavDestination.COMPACT_ITEMS}"
        }

        val androidWideRailIds = root.getValue("androidWideRailIds").jsonArray.toStringList()
        val mappedAndroidWideRail = mutableListOf<NavDestination>()
        for (id in androidWideRailIds) {
            val dest = TAXONOMY_PRIMARY_ID_TO_NAV_DESTINATION[id]
            if (dest == null) {
                violations += "Unmapped androidWideRailIds entry: '$id'"
            } else {
                mappedAndroidWideRail += dest
            }
        }
        if (mappedAndroidWideRail.size != 12 || mappedAndroidWideRail.toSet().size != 12) {
            violations += "androidWideRailIds must declare 12 unique Android wide-rail destinations, actual $mappedAndroidWideRail"
        }
        if (!mappedAndroidWideRail.containsAll(mappedWideRail)) {
            violations += "androidWideRailIds must contain all wideRailIds ($mappedWideRail), actual $mappedAndroidWideRail"
        }

        val androidCompactTabIds = root.getValue("androidCompactTabIds").jsonArray.toStringList()
        val mappedAndroidCompactTabs = mutableListOf<NavDestination>()
        for (id in androidCompactTabIds) {
            val dest = TAXONOMY_PRIMARY_ID_TO_NAV_DESTINATION[id]
            if (dest == null) {
                violations += "Unmapped androidCompactTabIds entry: '$id'"
            } else {
                mappedAndroidCompactTabs += dest
            }
        }
        if (mappedAndroidCompactTabs.size != 6 || mappedAndroidCompactTabs.toSet().size != 6) {
            violations += "androidCompactTabIds must declare 6 unique Android compact tab destinations, actual $mappedAndroidCompactTabs"
        }
        if (!mappedAndroidCompactTabs.containsAll(mappedCompactTabs) || NavDestination.INVENTORY !in mappedAndroidCompactTabs) {
            violations +=
                "androidCompactTabIds must include all compactTabIds ($mappedCompactTabs) plus INVENTORY, actual $mappedAndroidCompactTabs"
        }

        val compactPivotSections = root.getValue("compactPivotSections").jsonArray
        val mappedCompactPivots = mutableListOf<NavDestination>()
        for (pivotElem in compactPivotSections) {
            val pivot = pivotElem.jsonObject
            val screenId = pivot.getValue("screen").jsonPrimitive.content
            val dest = TAXONOMY_PRIMARY_ID_TO_NAV_DESTINATION[screenId]
            if (dest == null) {
                violations += "Unmapped compactPivotSections screen entry: '$screenId'"
            } else {
                mappedCompactPivots += dest
            }
        }
        if (mappedCompactPivots != NavDestination.COMPACT_PIVOT_ITEMS) {
            violations +=
                "compactPivotSections parity mismatch: expected $mappedCompactPivots from taxonomy, actual ${NavDestination.COMPACT_PIVOT_ITEMS}"
        }

        val categories = root.getValue("moreCategories").jsonArray

        val mappedSections = mutableListOf<MoreSection>()
        for (categoryElem in categories) {
            val categoryObj = categoryElem.jsonObject
            val category = categoryObj.getValue("id").jsonPrimitive.content
            val defaultExpanded = categoryObj.getValue("defaultExpanded").jsonPrimitive.boolean
            val section = TAXONOMY_CATEGORY_TO_SECTION[category]
            if (section == null) {
                violations += "Unmapped canonical category: '$category'"
            } else {
                mappedSections += section
                val actualExpanded = defaultMoreSectionExpanded(section)
                if (actualExpanded != defaultExpanded) {
                    violations +=
                        "Category '$category' ($section) defaultExpanded mismatch: expected $defaultExpanded, actual $actualExpanded"
                }
            }
        }
        if (mappedSections != MoreSection.entries) {
            violations += "MoreSection order mismatch: expected $mappedSections from taxonomy, actual ${MoreSection.entries}"
        }

        val destinations = root.getValue("moreHubDestinations").jsonArray
        val seenAndroidScreens = mutableSetOf<MoreScreen>()
        for (destElem in destinations) {
            val entry = destElem.jsonObject
            val id = entry.getValue("id").jsonPrimitive.content
            val category = entry.getValue("category").jsonPrimitive.content
            val platforms = entry.getValue("platforms").jsonArray.toStringList()
            val requiresDeveloperMode = entry.getValue("requiresDeveloperMode").jsonPrimitive.boolean

            if ("android" !in platforms) {
                if (id in TAXONOMY_ID_TO_MORE_SCREEN) {
                    violations += "Non-Android taxonomy entry '$id' must not be mapped to MoreScreen"
                }
                if (MoreScreen.entries.any { it.name.equals(id, ignoreCase = true) }) {
                    violations += "Non-Android taxonomy entry '$id' must not exist in MoreScreen"
                }
                continue
            }

            val expectedSection = TAXONOMY_CATEGORY_TO_SECTION[category]
            if (expectedSection == null) {
                violations += "Android destination '$id' references unknown category '$category'"
                continue
            }

            val screen = TAXONOMY_ID_TO_MORE_SCREEN[id]
            if (screen == null) {
                violations += "Android destination '$id' (category '$category') is unmapped in TAXONOMY_ID_TO_MORE_SCREEN"
                continue
            }

            seenAndroidScreens += screen
            if (screen.requiresDeveloperMode != requiresDeveloperMode) {
                violations +=
                    "Destination '$id' (${screen.name}) requiresDeveloperMode=${screen.requiresDeveloperMode}, expected $requiresDeveloperMode"
            }

            val resolvedWithDevMode = resolveMoreScreenSection(
                screen = screen,
                visibleNavDestinations = visibleNavDestinations,
                developerModeEnabled = true,
            )
            val resolvedWithoutDevMode = resolveMoreScreenSection(
                screen = screen,
                visibleNavDestinations = visibleNavDestinations,
                developerModeEnabled = false,
            )
            val promotedDestination = DEDUPLICATED_MORE_SCREENS[screen]
            when {
                promotedDestination != null && promotedDestination in visibleNavDestinations -> {
                    if (screen.section != expectedSection) {
                        violations += "Deduplicated screen ${screen.name} ('$id') must declare static section=$expectedSection, actual=${screen.section}"
                    }
                    if (resolvedWithDevMode != null || resolvedWithoutDevMode != null) {
                        violations +=
                            "Deduplicated screen ${screen.name} ('$id') must resolve to null when $promotedDestination is visible in primary nav"
                    }
                }

                else -> {
                    if (resolvedWithDevMode != expectedSection) {
                        violations += "Destination '$id' (${screen.name}) resolved to $resolvedWithDevMode with devMode=true, expected $expectedSection ('$category')"
                    }
                    val expectedWithoutDev = if (requiresDeveloperMode) null else expectedSection
                    if (resolvedWithoutDevMode != expectedWithoutDev) {
                        violations += "Destination '$id' (${screen.name}) resolved to $resolvedWithoutDevMode with devMode=false, expected $expectedWithoutDev"
                    }
                }
            }
        }

        val unaccountedScreens = MoreScreen.entries.toSet() - seenAndroidScreens - ANDROID_INTERNAL_SUBROUTES
        if (unaccountedScreens.isNotEmpty()) {
            violations += "MoreScreen entries not accounted for in taxonomy contract: $unaccountedScreens"
        }

        return violations
    }

    private fun validateScreenCatalogNavFlagsParity(
        taxonomyJson: String,
        screenCatalogJson: String,
    ): List<String> {
        val violations = mutableListOf<String>()
        val taxonomyRoot = Json.parseToJsonElement(taxonomyJson).jsonObject
        val wideRailIds = taxonomyRoot.getValue("wideRailIds").jsonArray.toStringList().toSet()
        val compactTabIds = taxonomyRoot.getValue("compactTabIds").jsonArray.toStringList().toSet()

        val catalogRoot = Json.parseToJsonElement(screenCatalogJson).jsonObject
        val screens = catalogRoot.getValue("screens").jsonArray
        val catalogScreenIds = linkedSetOf<String>()
        for (screenElem in screens) {
            val screen = screenElem.jsonObject
            val id = screen.getValue("id").jsonPrimitive.content
            catalogScreenIds += id
            val inTabs = screen.getValue("inTabs").jsonPrimitive.boolean
            val inRail = screen.getValue("inRail").jsonPrimitive.boolean
            val expectedInTabs = id in compactTabIds
            val expectedInRail = id in wideRailIds
            if (inTabs != expectedInTabs) {
                violations += "screen-catalog.json screen '$id' has inTabs=$inTabs, expected $expectedInTabs from compactTabIds"
            }
            if (inRail != expectedInRail) {
                violations += "screen-catalog.json screen '$id' has inRail=$inRail, expected $expectedInRail from wideRailIds"
            }
        }

        for (id in compactTabIds) {
            if (id !in catalogScreenIds) {
                violations += "compactTabIds entry '$id' is missing from screen-catalog.json screens[]"
            }
        }
        for (id in wideRailIds) {
            if (id !in catalogScreenIds) {
                violations += "wideRailIds entry '$id' is missing from screen-catalog.json screens[]"
            }
        }

        return violations
    }

    private fun findMissingOverlaySources(
        screenCatalogJson: String,
        availableSourceFiles: Set<String>,
    ): List<String> {
        val catalogRoot = Json.parseToJsonElement(screenCatalogJson).jsonObject
        val overlays = catalogRoot.getValue("androidOverlays").jsonArray
        val missing = mutableListOf<String>()
        for (overlayElem in overlays) {
            val overlay = overlayElem.jsonObject
            val id = overlay.getValue("id").jsonPrimitive.content
            val androidSource = overlay.getValue("androidSource").jsonPrimitive.content
            if (androidSource !in availableSourceFiles) {
                missing += "androidOverlays '$id' references missing Kotlin source file '$androidSource'"
            }
        }
        return missing
    }

    @Test
    fun bundledNavigationTaxonomyMatchesMoreSectionsAndMoreScreenEnum() {
        val rawJson = loadBundledTaxonomyJson()
        val violations = validateTaxonomyParity(rawJson)
        assertTrue(
            "Taxonomy parity violations found:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )

        val root = Json.parseToJsonElement(rawJson).jsonObject
        val expectedCategoryTitles = root.getValue("moreCategories").jsonArray.map {
            it.jsonObject.getValue("id").jsonPrimitive.content
        }
        val englishStrings = loadEnglishShellStrings()
        val actualCategoryTitles = MoreSection.entries.map { section ->
            val key = requireNotNull(SECTION_TO_STRING_NAME[section]) { "Missing string key for $section" }
            requireNotNull(englishStrings[key]) { "Missing English string '$key' in values/strings_shell.xml" }
        }
        assertEquals(
            "English strings_shell.xml More section titles must match canonical moreCategories in order",
            expectedCategoryTitles,
            actualCategoryTitles,
        )
        assertEquals(
            setOf(
                MoreScreen.DIAGNOSTICS,
                MoreScreen.GRID_CONSOLE,
                MoreScreen.MCP_AGENT,
                MoreScreen.DEVELOPER_SETTINGS,
                MoreScreen.DEBUG_SETTINGS,
            ),
            MoreScreen.entries.filter { it.requiresDeveloperMode }.toSet(),
        )

        val destinationsById = root.getValue("moreHubDestinations").jsonArray
            .map { it.jsonObject }
            .associateBy { it.getValue("id").jsonPrimitive.content }
        for (sharedId in listOf("Places", "Profile", "Notices", "Transactions", "Cache", "Offline Grid", "Grid Console")) {
            val platforms = destinationsById.getValue(sharedId).getValue("platforms").jsonArray.toStringList()
            assertTrue(
                "Expected '$sharedId' to declare android and apple platform support, actual $platforms",
                "android" in platforms && "apple" in platforms,
            )
        }
    }

    @Test
    fun bundledNavigationTaxonomySurfacesInventoryUnderWorldAndAssetsByDefaultAndDeduplicatesWhenPromoted() {
        val rawJson = loadBundledTaxonomyJson()
        val defaultViolations = validateTaxonomyParity(
            taxonomyJson = rawJson,
            visibleNavDestinations = NavDestination.COMPACT_ITEMS,
        )
        assertTrue(
            "Default 5-slot taxonomy parity violations found:\n${defaultViolations.joinToString("\n")}",
            defaultViolations.isEmpty(),
        )
        assertEquals(
            MoreSection.WORLD_AND_ASSETS,
            MoreScreen.INVENTORY.section,
        )
        assertEquals(
            MoreSection.WORLD_AND_ASSETS,
            resolveMoreScreenSection(MoreScreen.INVENTORY, NavDestination.COMPACT_ITEMS),
        )
        assertTrue(
            "MoreScreen.INVENTORY must surface under WORLD_AND_ASSETS by default in 5-slot navigation",
            MoreScreen.INVENTORY in resolveMoreSectionScreens(MoreSection.WORLD_AND_ASSETS, NavDestination.COMPACT_ITEMS),
        )

        val withPromotedInventory = NavDestination.COMPACT_ITEMS + NavDestination.INVENTORY
        val promotedViolations = validateTaxonomyParity(
            taxonomyJson = rawJson,
            visibleNavDestinations = withPromotedInventory,
        )
        assertTrue(
            "Promoted-inventory nav taxonomy parity violations found:\n${promotedViolations.joinToString("\n")}",
            promotedViolations.isEmpty(),
        )
        assertEquals(
            null,
            resolveMoreScreenSection(MoreScreen.INVENTORY, withPromotedInventory),
        )
        assertFalse(
            "MoreScreen.INVENTORY must remain deduplicated when promoted into primary nav",
            MoreScreen.INVENTORY in resolveMoreSectionScreens(MoreSection.WORLD_AND_ASSETS, withPromotedInventory),
        )
    }

    @Test
    fun bundledNavigationTaxonomyDeduplicatesAllSevenPromotableDestinationsWhenVisibleInPrimaryNav() {
        val rawJson = loadBundledTaxonomyJson()

        for ((screen, promotedDest) in DEDUPLICATED_MORE_SCREENS) {
            val expectedSection = requireNotNull(screen.section) { "Expected static section for $screen" }
            assertEquals(
                "resolvePromotableNavDestination($screen) must map to $promotedDest",
                promotedDest,
                resolvePromotableNavDestination(screen),
            )
            assertEquals(
                "$screen must surface under $expectedSection in default 5-slot navigation",
                expectedSection,
                resolveMoreScreenSection(screen, NavDestination.COMPACT_ITEMS),
            )
            assertTrue(
                "$screen must appear in $expectedSection when not promoted",
                screen in resolveMoreSectionScreens(expectedSection, NavDestination.COMPACT_ITEMS),
            )

            val visibleWithPromoted = NavDestination.COMPACT_ITEMS + promotedDest
            val violations = validateTaxonomyParity(
                taxonomyJson = rawJson,
                visibleNavDestinations = visibleWithPromoted,
            )
            assertTrue(
                "Taxonomy parity violations with promoted $promotedDest:\n${violations.joinToString("\n")}",
                violations.isEmpty(),
            )
            assertEquals(
                "$screen must resolve to null when $promotedDest is visible in primary nav",
                null,
                resolveMoreScreenSection(screen, visibleWithPromoted),
            )
            assertFalse(
                "$screen must be omitted from $expectedSection when $promotedDest is visible in primary nav",
                screen in resolveMoreSectionScreens(expectedSection, visibleWithPromoted),
            )
        }

        val allPromotedVisible = NavDestination.COMPACT_ITEMS + DEDUPLICATED_MORE_SCREENS.values
        val allPromotedViolations = validateTaxonomyParity(
            taxonomyJson = rawJson,
            visibleNavDestinations = allPromotedVisible,
        )
        assertTrue(
            "Taxonomy parity violations with all seven promotable destinations visible:\n${allPromotedViolations.joinToString("\n")}",
            allPromotedViolations.isEmpty(),
        )
        val desktopEmptyViolations = validateTaxonomyParity(
            taxonomyJson = rawJson,
            visibleNavDestinations = emptyList(),
        )
        assertTrue(
            "Taxonomy parity violations with empty desktop visibleNavDestinations:\n${desktopEmptyViolations.joinToString("\n")}",
            desktopEmptyViolations.isEmpty(),
        )
    }

    @Test
    fun designOnlyLoginEntryIsExcludedFromAndroidMoreHub() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject
        val destinations = root.getValue("moreHubDestinations").jsonArray
        val loginEntry = destinations
            .map { it.jsonObject }
            .firstOrNull { it.getValue("id").jsonPrimitive.content == "Login" }
        assertTrue("Bundled taxonomy must retain design-only Login entry", loginEntry != null)
        val platforms = loginEntry!!.getValue("platforms").jsonArray.toStringList()
        assertEquals(listOf("design"), platforms)
        assertFalse("Login must not be mapped in Android taxonomy map", "Login" in TAXONOMY_ID_TO_MORE_SCREEN)
        assertFalse("Login must not exist in MoreScreen enum", MoreScreen.entries.any { it.name == "LOGIN" })
    }

    @Test
    fun validatorFailsWhenMockCategoryMismatchesCanonicalTaxonomy() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject.toMutableMap()
        root["moreCategories"] = buildJsonArray {
            add(
                buildJsonObject {
                    put("id", "Avatar & Creation")
                    put("defaultExpanded", true)
                },
            )
            add(
                buildJsonObject {
                    put("id", "Social and Grid")
                    put("defaultExpanded", true)
                },
            )
            add(
                buildJsonObject {
                    put("id", "System and Account")
                    put("defaultExpanded", false)
                },
            )
        }
        val violations = validateTaxonomyParity(JsonObject(root).toString())
        assertTrue(
            "Expected validator to fail on legacy/mismatched category name",
            violations.any { it.contains("Avatar & Creation") },
        )
    }

    @Test
    fun validatorFailsWhenMockCategoryDefaultExpandedDrifts() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject.toMutableMap()
        root["moreCategories"] = buildJsonArray {
            add(
                buildJsonObject {
                    put("id", "World and Assets")
                    put("defaultExpanded", true)
                },
            )
            add(
                buildJsonObject {
                    put("id", "Social and Grid")
                    put("defaultExpanded", true)
                },
            )
            add(
                buildJsonObject {
                    put("id", "System and Account")
                    put("defaultExpanded", true)
                },
            )
        }
        val violations = validateTaxonomyParity(JsonObject(root).toString())
        assertTrue(
            "Expected validator to fail when System and Account defaultExpanded drifts",
            violations.any { it.contains("System and Account") && it.contains("defaultExpanded") },
        )
    }

    @Test
    fun validatorFailsWhenMockDestinationIsUnmapped() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject.toMutableMap()
        val destinations = root.getValue("moreHubDestinations").jsonArray.toMutableList()
        destinations += buildJsonObject {
            put("id", "UNMAPPED_TOOL")
            put("label", "Unmapped Tool")
            put("category", "System and Account")
            put("platforms", buildJsonArray { add(JsonPrimitive("android")) })
            put("requiresDeveloperMode", false)
        }
        root["moreHubDestinations"] = JsonArray(destinations)
        val violations = validateTaxonomyParity(JsonObject(root).toString())
        assertTrue(
            "Expected validator to fail on unmapped Android-visible destination",
            violations.any { it.contains("UNMAPPED_TOOL") && it.contains("unmapped") },
        )
    }

    @Test
    fun validatorFailsWhenMockDestinationHasWrongSection() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject.toMutableMap()
        val destinations = root.getValue("moreHubDestinations").jsonArray.map { elem ->
            val entry = elem.jsonObject
            if (entry.getValue("id").jsonPrimitive.content == "Cache") {
                JsonObject(entry.toMutableMap().apply { put("category", JsonPrimitive("World and Assets")) })
            } else {
                entry
            }
        }
        root["moreHubDestinations"] = JsonArray(destinations)
        val violations = validateTaxonomyParity(JsonObject(root).toString())
        assertTrue(
            "Expected validator to fail when destination category disagrees with MoreScreen.section",
            violations.any { it.contains("Cache") && it.contains("WORLD_AND_ASSETS") },
        )
    }

    @Test
    fun validatorFailsWhenMockDestinationDeveloperModeDrifts() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject.toMutableMap()
        val destinations = root.getValue("moreHubDestinations").jsonArray.map { elem ->
            val entry = elem.jsonObject
            if (entry.getValue("id").jsonPrimitive.content == "Diagnostics") {
                JsonObject(entry.toMutableMap().apply { put("requiresDeveloperMode", JsonPrimitive(false)) })
            } else {
                entry
            }
        }
        root["moreHubDestinations"] = JsonArray(destinations)
        val violations = validateTaxonomyParity(JsonObject(root).toString())
        assertTrue(
            "Expected validator to fail when requiresDeveloperMode disagrees with MoreScreen",
            violations.any { it.contains("Diagnostics") && it.contains("requiresDeveloperMode") },
        )
    }

    @Test
    fun validatorFailsWhenWideRailIdsDriftFromNavDestinationPrimaryItems() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject.toMutableMap()
        val wideRailWithoutMap = root.getValue("wideRailIds").jsonArray
            .filterNot { it.jsonPrimitive.content == "Map" }
        root["wideRailIds"] = JsonArray(wideRailWithoutMap)
        val violations = validateTaxonomyParity(JsonObject(root).toString())
        assertTrue(
            "Expected validator to fail when wideRailIds omits Map",
            violations.any { it.contains("wideRailIds parity mismatch") },
        )
    }

    @Test
    fun validatorFailsWhenCompactTabIdsDriftFromNavDestinationCompactItems() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject.toMutableMap()
        val driftedCompact = root.getValue("compactTabIds").jsonArray.map { elem ->
            if (elem.jsonPrimitive.content == "Map") JsonPrimitive("Radar") else elem
        }
        root["compactTabIds"] = JsonArray(driftedCompact)
        val violations = validateTaxonomyParity(JsonObject(root).toString())
        assertTrue(
            "Expected validator to fail when compactTabIds drifts from NavDestination.COMPACT_ITEMS",
            violations.any { it.contains("compactTabIds parity mismatch") },
        )
    }

    @Test
    fun validatorFailsWhenCompactPivotSectionsDriftFromNavDestinationCompactPivotItems() {
        val root = Json.parseToJsonElement(loadBundledTaxonomyJson()).jsonObject.toMutableMap()
        val driftedPivots = root.getValue("compactPivotSections").jsonArray.toMutableList()
        driftedPivots += buildJsonObject {
            put("id", "radar")
            put("screen", "Radar")
        }
        root["compactPivotSections"] = JsonArray(driftedPivots)
        val violations = validateTaxonomyParity(JsonObject(root).toString())
        assertTrue(
            "Expected validator to fail when compactPivotSections drifts from NavDestination.COMPACT_PIVOT_ITEMS",
            violations.any { it.contains("compactPivotSections parity mismatch") },
        )
    }

    @Test
    fun screenCatalogInTabsAndInRailMatchBundledNavigationTaxonomy() {
        val violations = validateScreenCatalogNavFlagsParity(
            taxonomyJson = loadBundledTaxonomyJson(),
            screenCatalogJson = loadBundledScreenCatalogJson(),
        )
        assertTrue(
            "screen-catalog.json inTabs/inRail parity violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun validatorFailsWhenScreenCatalogNavFlagsDriftFromTaxonomy() {
        val catalogRoot = Json.parseToJsonElement(loadBundledScreenCatalogJson()).jsonObject.toMutableMap()
        val driftedScreens = catalogRoot.getValue("screens").jsonArray.map { elem ->
            val entry = elem.jsonObject
            if (entry.getValue("id").jsonPrimitive.content == "Radar") {
                JsonObject(
                    entry.toMutableMap().apply {
                        put("inTabs", JsonPrimitive(true))
                        put("inRail", JsonPrimitive(true))
                    },
                )
            } else {
                entry
            }
        }
        catalogRoot["screens"] = JsonArray(driftedScreens)
        val violations = validateScreenCatalogNavFlagsParity(
            taxonomyJson = loadBundledTaxonomyJson(),
            screenCatalogJson = JsonObject(catalogRoot).toString(),
        )
        assertTrue(
            "Expected validator to fail when screen-catalog.json Radar inTabs/inRail drifts from taxonomy",
            violations.any { it.contains("Radar") && it.contains("inTabs=true") } &&
                violations.any { it.contains("Radar") && it.contains("inRail=true") },
        )
    }

    @Test
    fun everyAndroidOverlaySourceFileExistsInAndroidSourceTrees() {
        val catalogJson = loadBundledScreenCatalogJson()
        val overlays = Json.parseToJsonElement(catalogJson).jsonObject.getValue("androidOverlays").jsonArray
        assertTrue("Expected non-empty androidOverlays in screen-catalog.json", overlays.isNotEmpty())

        val availableSourceFiles = collectAndroidMainSourceFileNames()
        assertTrue("Expected Android main source trees to contain source files", availableSourceFiles.isNotEmpty())

        val missing = findMissingOverlaySources(catalogJson, availableSourceFiles)
        assertTrue(
            "Missing androidOverlays[].androidSource Kotlin files:\n${missing.joinToString("\n")}",
            missing.isEmpty(),
        )
    }

    @Test
    fun validatorDetectsMissingAndroidOverlaySourceFiles() {
        val catalogRoot = Json.parseToJsonElement(loadBundledScreenCatalogJson()).jsonObject.toMutableMap()
        val driftedOverlays = catalogRoot.getValue("androidOverlays").jsonArray.mapIndexed { index, elem ->
            val entry = elem.jsonObject
            if (index == 0) {
                JsonObject(
                    entry.toMutableMap().apply {
                        put("androidSource", JsonPrimitive("NonExistentOverlaySourceFile.kt"))
                    },
                )
            } else {
                entry
            }
        }
        catalogRoot["androidOverlays"] = JsonArray(driftedOverlays)
        val missing = findMissingOverlaySources(
            screenCatalogJson = JsonObject(catalogRoot).toString(),
            availableSourceFiles = collectAndroidMainSourceFileNames(),
        )
        assertTrue(
            "Expected validator to report missing overlay Kotlin file",
            missing.any { it.contains("NonExistentOverlaySourceFile.kt") },
        )
    }
}
