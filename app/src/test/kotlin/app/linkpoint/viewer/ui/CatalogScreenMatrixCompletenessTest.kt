package app.linkpoint.viewer.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CI completeness gate validating 1-to-1 parity across:
 * 1. All 4 sections of `canonical-screen-catalog.json` (`screens`, `androidUnmodeledScreens`,
 *    `overlayArchetypes`, and `androidOverlays`).
 * 2. All 23 canonical screens in [CatalogScreenRegistry.ENTRIES] and all 21 Android-only screens
 *    in [CatalogScreenRegistry.EXTENDED_ENTRIES].
 * 3. Every [MoreScreen] enum route via reflection (`MoreScreen.entries`).
 * 4. Every `*Screen*.kt` file in `app/src/main/kotlin/app/linkpoint/viewer/ui/` against an
 *    explicit non-screen helper allowlist.
 */
class CatalogScreenMatrixCompletenessTest {

    @Serializable
    private data class CanonicalScreenCatalogFixture(
        val schemaVersion: Int,
        val source: String,
        val canonicalScreenCount: Int,
        val screens: List<CanonicalScreenFixtureEntry>,
        val androidUnmodeledScreens: List<AndroidUnmodeledScreenFixtureEntry>,
        val overlayArchetypes: List<OverlayArchetypeFixtureEntry>,
        val androidOverlays: List<AndroidOverlayFixtureEntry>,
    )

    @Serializable
    private data class CanonicalScreenFixtureEntry(
        val id: String,
        val name: String,
        val tier: String,
    )

    @Serializable
    private data class AndroidUnmodeledScreenFixtureEntry(
        val id: String,
        val name: String,
        val tier: String,
        val routeType: String,
        val moreScreenEnum: String? = null,
        val sourceFile: String,
        val composable: String,
    )

    @Serializable
    private data class OverlayArchetypeFixtureEntry(
        val id: String,
        val name: String,
        val presentation: String,
    )

    @Serializable
    private data class AndroidOverlayFixtureEntry(
        val id: String,
        val name: String,
        val archetype: String,
        val sourceFile: String,
    )

    private val json = Json { ignoreUnknownKeys = false }

    private fun loadCanonicalCatalog(): CanonicalScreenCatalogFixture {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream("canonical-screen-catalog.json"),
        ) {
            "Missing test resource canonical-screen-catalog.json"
        }
        val raw = stream.use { it.readBytes().decodeToString() }
        return json.decodeFromString(CanonicalScreenCatalogFixture.serializer(), raw)
    }

    private fun resolveUiSourceDirectory(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error(
                "Unable to locate UI source directory. Checked: " +
                    candidates.joinToString { it.absolutePath },
            )
    }

    private fun validateMoreScreenParity(
        enumNames: Set<String>,
        catalog: CanonicalScreenCatalogFixture,
        registeredAllIds: Set<String>,
    ): List<String> {
        val issues = mutableListOf<String>()
        val unmodeledByEnum = catalog.androidUnmodeledScreens
            .filter { it.moreScreenEnum != null }
            .associateBy { it.moreScreenEnum!! }

        val canonicalIds = catalog.screens.mapTo(mutableSetOf()) { it.id }

        for (enumName in enumNames.sorted()) {
            val canonicalId = CANONICAL_MORE_SCREEN_TO_CATALOG_ID[enumName]
            val unmodeledEntry = unmodeledByEnum[enumName]
            when {
                canonicalId != null && unmodeledEntry != null -> {
                    issues += "MoreScreen.$enumName is mapped in both canonical ($canonicalId) and androidUnmodeledScreens (${unmodeledEntry.id})"
                }

                canonicalId != null -> {
                    if (canonicalId !in canonicalIds) {
                        issues += "MoreScreen.$enumName maps to canonical id '$canonicalId' missing from screens[]"
                    }
                    if (canonicalId !in registeredAllIds) {
                        issues += "MoreScreen.$enumName maps to canonical id '$canonicalId' missing from CatalogScreenRegistry"
                    }
                }

                unmodeledEntry != null -> {
                    if (unmodeledEntry.id !in registeredAllIds) {
                        issues += "MoreScreen.$enumName maps to androidUnmodeledScreens id '${unmodeledEntry.id}' missing from CatalogScreenRegistry"
                    }
                }

                else -> {
                    issues += "MoreScreen.$enumName is neither mapped to a canonical screen nor listed in androidUnmodeledScreens"
                }
            }
        }

        val staleCanonicalEnums = CANONICAL_MORE_SCREEN_TO_CATALOG_ID.keys - enumNames
        for (stale in staleCanonicalEnums.sorted()) {
            issues += "Stale canonical MoreScreen mapping for removed enum '$stale'"
        }
        val staleUnmodeledEnums = unmodeledByEnum.keys - enumNames
        for (stale in staleUnmodeledEnums.sorted()) {
            issues += "Stale androidUnmodeledScreens.moreScreenEnum '$stale' not found in MoreScreen.entries"
        }

        return issues
    }

    private fun validateUiScreenFileParity(
        screenFileNames: Set<String>,
        catalog: CanonicalScreenCatalogFixture,
        registeredAllIds: Set<String>,
    ): List<String> {
        val issues = mutableListOf<String>()
        val unmodeledByFile = catalog.androidUnmodeledScreens
            .groupBy { it.sourceFile }

        val canonicalIds = catalog.screens.mapTo(mutableSetOf()) { it.id }

        for (fileName in screenFileNames.sorted()) {
            if (fileName in NON_SCREEN_FILE_ALLOWLIST) continue
            val canonicalMappedIds = CANONICAL_SCREEN_FILE_TO_CATALOG_IDS[fileName].orEmpty()
            val unmodeledEntries = unmodeledByFile[fileName].orEmpty()
            if (canonicalMappedIds.isEmpty() && unmodeledEntries.isEmpty()) {
                issues += "Unmapped UI screen file '$fileName': register it in canonical-screen-catalog.json and CatalogScreenRegistry or add to NON_SCREEN_FILE_ALLOWLIST"
                continue
            }
            for (id in canonicalMappedIds) {
                if (id !in canonicalIds || id !in registeredAllIds) {
                    issues += "Canonical screen file '$fileName' maps to unregistered id '$id'"
                }
            }
            for (entry in unmodeledEntries) {
                if (entry.id !in registeredAllIds) {
                    issues += "Android-only screen file '$fileName' maps to unregistered id '${entry.id}'"
                }
            }
        }

        val staleAllowlist = NON_SCREEN_FILE_ALLOWLIST - screenFileNames
        for (stale in staleAllowlist.sorted()) {
            issues += "Stale NON_SCREEN_FILE_ALLOWLIST entry '$stale' does not exist in ui/"
        }
        val staleCanonicalFiles = CANONICAL_SCREEN_FILE_TO_CATALOG_IDS.keys - screenFileNames
        for (stale in staleCanonicalFiles.sorted()) {
            issues += "Stale CANONICAL_SCREEN_FILE_TO_CATALOG_IDS entry '$stale' does not exist in ui/"
        }

        return issues
    }

    @Test
    fun matrixRegistryMatchesAll23CanonicalAnd21AndroidOnlyCatalogScreens() {
        val catalog = loadCanonicalCatalog()
        assertEquals(
            "Expected canonical-screen-catalog.json to declare 23 canonical screens",
            23,
            catalog.canonicalScreenCount,
        )
        assertEquals(
            "Expected screens array size to match canonicalScreenCount",
            catalog.canonicalScreenCount,
            catalog.screens.size,
        )
        assertEquals(
            "Expected 22 Android-only screens in androidUnmodeledScreens",
            22,
            catalog.androidUnmodeledScreens.size,
        )
        assertEquals(
            "Expected 4 overlay archetypes in overlayArchetypes",
            4,
            catalog.overlayArchetypes.size,
        )
        assertEquals(
            "Expected 22 Android overlays in androidOverlays",
            22,
            catalog.androidOverlays.size,
        )

        val canonicalIds = catalog.screens.map { it.id }
        assertEquals(
            "Duplicate canonical screen IDs found in canonical-screen-catalog.json",
            canonicalIds.size,
            canonicalIds.toSet().size,
        )
        val unmodeledIds = catalog.androidUnmodeledScreens.map { it.id }
        assertEquals(
            "Duplicate Android-only screen IDs found in canonical-screen-catalog.json",
            unmodeledIds.size,
            unmodeledIds.toSet().size,
        )
        val overlappingIds = canonicalIds.toSet().intersect(unmodeledIds.toSet())
        assertTrue(
            "Screen IDs must not appear in both screens[] and androidUnmodeledScreens[]: $overlappingIds",
            overlappingIds.isEmpty(),
        )

        val archetypeIds = catalog.overlayArchetypes.map { it.id }
        assertEquals(
            "Duplicate overlay archetype IDs found in canonical-screen-catalog.json",
            archetypeIds.size,
            archetypeIds.toSet().size,
        )
        val overlayIds = catalog.androidOverlays.map { it.id }
        assertEquals(
            "Duplicate Android overlay IDs found in canonical-screen-catalog.json",
            overlayIds.size,
            overlayIds.toSet().size,
        )
        val unknownOverlayArchetypes = catalog.androidOverlays
            .filter { it.archetype !in archetypeIds.toSet() }
            .map { "${it.id}->${it.archetype}" }
        assertTrue(
            "Android overlays reference unknown overlayArchetypes: $unknownOverlayArchetypes",
            unknownOverlayArchetypes.isEmpty(),
        )

        val registeredCanonicalIds = CatalogScreenRegistry.ENTRIES.map { it.id }
        assertEquals(
            "Duplicate screen IDs found in CatalogScreenRegistry.ENTRIES",
            registeredCanonicalIds.size,
            registeredCanonicalIds.toSet().size,
        )
        val missingCanonicalIds = canonicalIds.toSet() - registeredCanonicalIds.toSet()
        val extraCanonicalIds = registeredCanonicalIds.toSet() - canonicalIds.toSet()
        assertTrue(
            "Missing canonical screen IDs in CatalogScreenRegistry.ENTRIES: $missingCanonicalIds",
            missingCanonicalIds.isEmpty(),
        )
        assertTrue(
            "Unmapped extra screen IDs in CatalogScreenRegistry.ENTRIES: $extraCanonicalIds",
            extraCanonicalIds.isEmpty(),
        )

        val registeredExtendedIds = CatalogScreenRegistry.EXTENDED_ENTRIES.map { it.id }
        assertEquals(
            "Duplicate screen IDs found in CatalogScreenRegistry.EXTENDED_ENTRIES",
            registeredExtendedIds.size,
            registeredExtendedIds.toSet().size,
        )
        val missingExtendedIds = unmodeledIds.toSet() - registeredExtendedIds.toSet()
        val extraExtendedIds = registeredExtendedIds.toSet() - unmodeledIds.toSet()
        assertTrue(
            "Missing Android-only screen IDs in CatalogScreenRegistry.EXTENDED_ENTRIES: $missingExtendedIds",
            missingExtendedIds.isEmpty(),
        )
        assertTrue(
            "Unmapped extra screen IDs in CatalogScreenRegistry.EXTENDED_ENTRIES: $extraExtendedIds",
            extraExtendedIds.isEmpty(),
        )

        assertEquals(
            "Expected CATALOG_ENTRIES to equal 23 canonical + 22 extended = 45 screens",
            45,
            CatalogScreenRegistry.CATALOG_ENTRIES.size,
        )
        assertEquals(
            "Expected ALL_ENTRIES to equal 23 canonical + 22 extended + 2 supplemental route states = 47 screens",
            47,
            CatalogScreenRegistry.ALL_ENTRIES.size,
        )

        for (catalogScreen in catalog.screens) {
            val entry = CatalogScreenRegistry.BY_ID[catalogScreen.id]
            assertNotNull("Missing canonical registry entry for '${catalogScreen.id}'", entry)
            assertEquals(
                "Display name mismatch for '${catalogScreen.id}'",
                catalogScreen.name,
                entry!!.displayName,
            )
            assertEquals(
                "Tier mismatch for '${catalogScreen.id}'",
                catalogScreen.tier,
                entry.tier,
            )
            assertFalse(
                "Registry entry '${entry.id}' must declare a non-blank composableName",
                entry.composableName.isBlank(),
            )
            assertFalse(
                "Registry entry '${entry.id}' must declare a non-blank primaryRootTag",
                entry.primaryRootTag.isBlank(),
            )
        }

        for (androidScreen in catalog.androidUnmodeledScreens) {
            val entry = CatalogScreenRegistry.EXTENDED_BY_ID[androidScreen.id]
            assertNotNull("Missing extended registry entry for '${androidScreen.id}'", entry)
            assertEquals(
                "Display name mismatch for '${androidScreen.id}'",
                androidScreen.name,
                entry!!.displayName,
            )
            assertEquals(
                "Tier mismatch for '${androidScreen.id}'",
                androidScreen.tier,
                entry.tier,
            )
            assertEquals(
                "Composable mismatch for '${androidScreen.id}'",
                androidScreen.composable,
                entry.composableName,
            )
            assertFalse(
                "Registry entry '${entry.id}' must declare a non-blank primaryRootTag",
                entry.primaryRootTag.isBlank(),
            )
        }
    }

    @Test
    fun reflectionOverMoreScreenEntriesMatchesCatalogAndRegistryOneToOne() {
        val catalog = loadCanonicalCatalog()
        val liveEnumNames = MoreScreen.entries.mapTo(linkedSetOf()) { it.name }
        val issues = validateMoreScreenParity(
            enumNames = liveEnumNames,
            catalog = catalog,
            registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
        )
        assertTrue(
            "MoreScreen reflection parity failures (${issues.size}):\n${issues.joinToString("\n")}",
            issues.isEmpty(),
        )
    }

    @Test
    fun uiScreenFilesMatchCatalogAndRegistryAgainstExplicitNonScreenAllowlist() {
        val catalog = loadCanonicalCatalog()
        val uiDir = resolveUiSourceDirectory()
        val screenFileNames = uiDir
            .listFiles { file -> file.isFile && file.name.endsWith(".kt") && file.name.contains("Screen") }
            ?.mapTo(linkedSetOf()) { it.name }
            .orEmpty()
        assertTrue("Expected *Screen*.kt files in ${uiDir.path}", screenFileNames.isNotEmpty())

        val issues = validateUiScreenFileParity(
            screenFileNames = screenFileNames,
            catalog = catalog,
            registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
        )
        assertTrue(
            "UI *Screen*.kt file parity failures (${issues.size}):\n${issues.joinToString("\n")}",
            issues.isEmpty(),
        )
    }

    @Test
    fun parityGuardsRejectUnmappedMoreScreenEnumAndStandaloneScreenFile() {
        val catalog = loadCanonicalCatalog()
        val enumIssues = validateMoreScreenParity(
            enumNames = MoreScreen.entries.mapTo(linkedSetOf()) { it.name } + "UNREGISTERED_DUMMY_ROUTE",
            catalog = catalog,
            registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
        )
        assertTrue(
            "Expected dummy MoreScreen enum to fail parity check, got: $enumIssues",
            enumIssues.any { it.contains("UNREGISTERED_DUMMY_ROUTE") },
        )

        val uiDir = resolveUiSourceDirectory()
        val liveScreenFiles = uiDir
            .listFiles { file -> file.isFile && file.name.endsWith(".kt") && file.name.contains("Screen") }
            ?.mapTo(linkedSetOf()) { it.name }
            .orEmpty()
        val fileIssues = validateUiScreenFileParity(
            screenFileNames = liveScreenFiles + "UnregisteredDummyScreen.kt",
            catalog = catalog,
            registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
        )
        assertTrue(
            "Expected dummy *Screen.kt file to fail parity check, got: $fileIssues",
            fileIssues.any { it.contains("UnregisteredDummyScreen.kt") },
        )
    }

    @Test
    fun registryExplicitlyDocumentsObjectsWorldAndDiagnosticsMappings() {
        val objectsEntry = requireNotNull(CatalogScreenRegistry.BY_ID["objects"])
        assertEquals("RadarScreen", objectsEntry.composableName)
        assertTrue(
            "Objects entry must document consolidation into RadarScreen and AreaSearchPanel",
            objectsEntry.consolidationNote?.contains("AreaSearchPanel") == true,
        )

        val worldEntry = requireNotNull(CatalogScreenRegistry.BY_ID["world"])
        assertEquals("WorldScreenHudTestHost", worldEntry.composableName)
        assertEquals("world_screen_hud_root", worldEntry.primaryRootTag)

        val diagnosticsEntry = requireNotNull(CatalogScreenRegistry.BY_ID["diagnostics"])
        assertEquals("DiagnosticsScreen", diagnosticsEntry.composableName)
        assertEquals("diagnostics_bug_list", diagnosticsEntry.primaryRootTag)
    }

    private companion object {
        val CANONICAL_MORE_SCREEN_TO_CATALOG_ID: Map<String, String> = mapOf(
            "INVENTORY" to "inventory",
            "OUTFITS" to "outfits",
            "TELEPORT" to "teleport",
            "AREA_SEARCH" to "objects",
            "PARCEL" to "parcel",
            "PROFILE" to "profile",
            "GROUPS" to "groups",
            "NOTICES" to "notices",
            "TRANSACTIONS" to "transactions",
            "BLOCKED" to "mute_list",
            "GRID_SEARCH" to "search",
            "SETTINGS" to "settings",
            "CACHE" to "cache",
            "DIAGNOSTICS" to "diagnostics",
            "OFFLINE_GRID" to "offline_grid",
            "GRID_CONSOLE" to "grid_console",
        )

        val CANONICAL_SCREEN_FILE_TO_CATALOG_IDS: Map<String, List<String>> = mapOf(
            "BlockedListScreen.kt" to listOf("mute_list"),
            "ChatScreen.kt" to listOf("chat"),
            "GridSearchScreen.kt" to listOf("search"),
            "GroupsScreen.kt" to listOf("groups"),
            "InfoScreens.kt" to listOf("notices", "transactions", "offline_grid", "grid_console"),
            "InventoryScreen.kt" to listOf("inventory"),
            "LoginScreen.kt" to listOf("login"),
            "MapScreen.kt" to listOf("map"),
            "MoreScreens.kt" to listOf("more", "cache", "diagnostics"),
            "OutfitsAppearanceScreen.kt" to listOf("outfits"),
            "ParcelAdminScreen.kt" to listOf("parcel"),
            "PeopleScreens.kt" to listOf("friends", "radar", "objects"),
            "ProfileScreen.kt" to listOf("profile"),
            "SettingsScreen.kt" to listOf("settings"),
            "TeleportScreen.kt" to listOf("teleport"),
            "WorldScreen.kt" to listOf("world"),
        )

        val NON_SCREEN_FILE_ALLOWLIST: Set<String> = setOf(
            "ChatScreenTopBanners.kt",
            "LoginScreenLogic.kt",
            "MapScreenAccessibility.kt",
            "MapScreenDialogs.kt",
            "PlanetScreenAccessibility.kt",
            "WorldScreenActiveContent.kt",
            "WorldScreenHudClusterLayout.kt",
            "WorldScreenHudTestHostAndSnapshot.kt",
            "WorldScreenStateHost.kt",
            "WorldScreenStateSyncEffects.kt",
        )
    }
}
