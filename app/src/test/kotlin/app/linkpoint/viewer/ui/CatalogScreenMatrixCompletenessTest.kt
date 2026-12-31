package app.linkpoint.viewer.ui

import app.linkpoint.core.UiSourceRootManifest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CI completeness gate validating 1-to-1 parity across:
 * 1. All 4 sections of `screen-catalog.json` (provenance-verified mirror of
 *    `linkpoint-design/docs/screen-catalog.json`: `screens`, `androidUnmodeledScreens`,
 *    `overlayArchetypes`, and `androidOverlays`) paired with Android-only test metadata in
 *    `android-screen-catalog-bindings.json`.
 * 2. All 23 canonical screens in [CatalogScreenRegistry.ENTRIES] and all 23 Android-only screens
 *    in [CatalogScreenRegistry.EXTENDED_ENTRIES].
 * 3. All 4 overlay archetypes in [OverlayArchetype.entries] and all 22 kebab-case overlays in
 *    [OverlayRegistry.CATALOG_ENTRIES], including strict `androidSource == File(entry.sourceFile).name`
 *    and on-disk existence assertions.
 * 4. Every [MoreScreen] enum route via reflection (`MoreScreen.entries`).
 * 5. Every `*Screen*.kt` file in `app/src/main/kotlin/app/linkpoint/viewer/ui/` against an
 *    explicit non-screen helper allowlist.
 */
class CatalogScreenMatrixCompletenessTest {

    private data class CanonicalScreenCatalogFixture(
        val schemaVersion: Int,
        val sourceCommit: String,
        val contentHash: String,
        val sourceContentHash: String,
        val screens: List<CanonicalScreenFixtureEntry>,
        val extendedScreens: List<AndroidUnmodeledScreenFixtureEntry>,
        val androidUnmodeledScreens: List<AndroidUnmodeledScreenFixtureEntry>,
        val overlayArchetypes: List<OverlayArchetypeFixtureEntry>,
        val androidOverlays: List<AndroidOverlayFixtureEntry>,
    )

    private data class CanonicalScreenFixtureEntry(
        val id: String,
        val label: String,
        val tier: String,
    )

    private data class AndroidUnmodeledScreenFixtureEntry(
        val id: String,
        val label: String,
        val sourceKind: String,
        val androidRoute: String? = null,
        val androidSource: String,
        val tier: String,
    )

    private data class OverlayArchetypeFixtureEntry(
        val id: String,
        val name: String,
    )

    private data class AndroidOverlayFixtureEntry(
        val id: String,
        val label: String,
        val androidSource: String,
        val archetype: String,
    )

    private data class AndroidScreenCatalogBindingsFixture(
        val schemaVersion: Int,
        val canonicalScreens: List<CanonicalScreenBindingEntry>,
        val androidUnmodeledScreens: List<AndroidUnmodeledScreenBindingEntry>,
    )

    private data class CanonicalScreenBindingEntry(
        val catalogId: String,
        val registryId: String,
    )

    private data class AndroidUnmodeledScreenBindingEntry(
        val catalogId: String,
        val registryId: String,
        val routeType: String,
        val moreScreenEnum: String? = null,
        val sourceFile: String,
        val composable: String,
        val displayNameOverride: String? = null,
    )

    private fun JsonObject.requireString(key: String): String = requireNotNull(this[key]) { "Missing required string key '$key'" }.jsonPrimitive.content

    private fun JsonObject.optionalString(key: String): String? = this[key]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content

    private fun JsonObject.requireInt(key: String): Int = requireNotNull(this[key]) { "Missing required int key '$key'" }.jsonPrimitive.int

    private fun JsonObject.requireOnlyKeys(context: String, allowed: Set<String>) {
        val unknown = keys - allowed
        require(unknown.isEmpty()) { "Unexpected keys in $context: ${unknown.sorted()}" }
    }

    private fun loadCanonicalCatalog(): CanonicalScreenCatalogFixture {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream(CATALOG_RESOURCE_PATH),
        ) {
            "Missing test resource $CATALOG_RESOURCE_PATH"
        }
        val raw = stream.use { it.readBytes().decodeToString() }
        val root = Json.parseToJsonElement(raw).jsonObject
        return CanonicalScreenCatalogFixture(
            schemaVersion = root.requireInt("schemaVersion"),
            sourceCommit = root.requireString("sourceCommit"),
            contentHash = root.requireString("contentHash"),
            sourceContentHash = root.requireString("sourceContentHash"),
            screens = requireNotNull(root["screens"]).jsonArray.map { element ->
                val obj = element.jsonObject
                CanonicalScreenFixtureEntry(
                    id = obj.requireString("id"),
                    label = obj.requireString("label"),
                    tier = obj.requireString("tier"),
                )
            },
            extendedScreens = requireNotNull(root["extendedScreens"]).jsonArray.map { element ->
                val obj = element.jsonObject
                AndroidUnmodeledScreenFixtureEntry(
                    id = obj.requireString("id"),
                    label = obj.requireString("label"),
                    sourceKind = obj.requireString("sourceKind"),
                    androidRoute = obj.optionalString("androidRoute"),
                    androidSource = obj.requireString("androidSource"),
                    tier = obj.requireString("tier"),
                )
            },
            androidUnmodeledScreens = requireNotNull(root["androidUnmodeledScreens"]).jsonArray.map { element ->
                val obj = element.jsonObject
                AndroidUnmodeledScreenFixtureEntry(
                    id = obj.requireString("id"),
                    label = obj.requireString("label"),
                    sourceKind = obj.requireString("sourceKind"),
                    androidRoute = obj.optionalString("androidRoute"),
                    androidSource = obj.requireString("androidSource"),
                    tier = obj.requireString("tier"),
                )
            },
            overlayArchetypes = requireNotNull(root["overlayArchetypes"]).jsonArray.map { element ->
                val obj = element.jsonObject
                OverlayArchetypeFixtureEntry(
                    id = obj.requireString("id"),
                    name = obj.requireString("name"),
                )
            },
            androidOverlays = requireNotNull(root["androidOverlays"]).jsonArray.map { element ->
                val obj = element.jsonObject
                AndroidOverlayFixtureEntry(
                    id = obj.requireString("id"),
                    label = obj.requireString("label"),
                    androidSource = obj.requireString("androidSource"),
                    archetype = obj.requireString("archetype"),
                )
            },
        )
    }

    private fun loadAndroidBindings(): AndroidScreenCatalogBindingsFixture {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream(BINDINGS_RESOURCE_PATH),
        ) {
            "Missing test resource $BINDINGS_RESOURCE_PATH"
        }
        val raw = stream.use { it.readBytes().decodeToString() }
        val root = Json.parseToJsonElement(raw).jsonObject
        root.requireOnlyKeys(
            context = BINDINGS_RESOURCE_PATH,
            allowed = setOf("schemaVersion", "canonicalScreens", "androidUnmodeledScreens"),
        )
        return AndroidScreenCatalogBindingsFixture(
            schemaVersion = root.requireInt("schemaVersion"),
            canonicalScreens = requireNotNull(root["canonicalScreens"]).jsonArray.map { element ->
                val obj = element.jsonObject
                obj.requireOnlyKeys(
                    context = "$BINDINGS_RESOURCE_PATH.canonicalScreens[]",
                    allowed = setOf("catalogId", "registryId"),
                )
                CanonicalScreenBindingEntry(
                    catalogId = obj.requireString("catalogId"),
                    registryId = obj.requireString("registryId"),
                )
            },
            androidUnmodeledScreens = requireNotNull(root["androidUnmodeledScreens"]).jsonArray.map { element ->
                val obj = element.jsonObject
                obj.requireOnlyKeys(
                    context = "$BINDINGS_RESOURCE_PATH.androidUnmodeledScreens[]",
                    allowed = setOf(
                        "catalogId",
                        "registryId",
                        "routeType",
                        "moreScreenEnum",
                        "sourceFile",
                        "composable",
                        "displayNameOverride",
                    ),
                )
                AndroidUnmodeledScreenBindingEntry(
                    catalogId = obj.requireString("catalogId"),
                    registryId = obj.requireString("registryId"),
                    routeType = obj.requireString("routeType"),
                    moreScreenEnum = obj.optionalString("moreScreenEnum"),
                    sourceFile = obj.requireString("sourceFile"),
                    composable = obj.requireString("composable"),
                    displayNameOverride = obj.optionalString("displayNameOverride"),
                )
            },
        )
    }

    private fun resolveRepoRoot(): File = UiSourceRootManifest.resolveRepoRoot()

    private fun resolveUiSourceDirectories(repoRoot: File = resolveRepoRoot()): List<File> = UiSourceRootManifest.resolveUiDirs(repoRoot)

    private fun collectUiScreenFileNames(uiDirs: List<File>): Set<String> = uiDirs.flatMap { uiDir ->
        uiDir.walkTopDown()
            .filter { file -> file.isFile && file.name.endsWith(".kt") && file.name.contains("Screen") }
            .map { file -> file.relativeTo(uiDir).invariantSeparatorsPath }
            .toList()
    }.toCollection(linkedSetOf())

    private fun resolveOverlaySourceFile(
        sourceFile: String,
        repoRoot: File,
        uiDirs: List<File>,
    ): File? {
        val direct = File(repoRoot, sourceFile)
        if (direct.isFile) return direct
        val normalized = sourceFile.replace('\\', '/')
        for (relRoot in UiSourceRootManifest.loadUiKotlinSourceRootRelPaths(repoRoot)) {
            val prefix = "$relRoot/"
            if (normalized.startsWith(prefix)) {
                val relPath = normalized.removePrefix(prefix)
                UiSourceRootManifest.findFileInRoots(relPath, uiDirs)?.let { return it }
            }
        }
        return UiSourceRootManifest.findFileInRoots(normalized, uiDirs)
    }

    private fun validateMoreScreenParity(
        enumNames: Set<String>,
        bindings: AndroidScreenCatalogBindingsFixture,
        registeredAllIds: Set<String>,
    ): List<String> {
        val issues = mutableListOf<String>()
        val unmodeledByEnum = bindings.androidUnmodeledScreens
            .filter { it.moreScreenEnum != null }
            .associateBy { it.moreScreenEnum!! }

        val canonicalIds = bindings.canonicalScreens.mapTo(mutableSetOf()) { it.registryId }

        for (enumName in enumNames.sorted()) {
            val canonicalId = CANONICAL_MORE_SCREEN_TO_CATALOG_ID[enumName]
            val unmodeledEntry = unmodeledByEnum[enumName]
            when {
                canonicalId != null && unmodeledEntry != null -> {
                    issues += "MoreScreen.$enumName is mapped in both canonical ($canonicalId) and androidUnmodeledScreens (${unmodeledEntry.registryId})"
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
                    if (unmodeledEntry.registryId !in registeredAllIds) {
                        issues += "MoreScreen.$enumName maps to androidUnmodeledScreens id '${unmodeledEntry.registryId}' missing from CatalogScreenRegistry"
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
        bindings: AndroidScreenCatalogBindingsFixture,
        registeredAllIds: Set<String>,
    ): List<String> {
        val issues = mutableListOf<String>()
        val unmodeledByFile = bindings.androidUnmodeledScreens
            .groupBy { it.sourceFile }

        val canonicalIds = bindings.canonicalScreens.mapTo(mutableSetOf()) { it.registryId }

        for (fileName in screenFileNames.sorted()) {
            if (fileName in NON_SCREEN_FILE_ALLOWLIST) continue
            val canonicalMappedIds = CANONICAL_SCREEN_FILE_TO_CATALOG_IDS[fileName].orEmpty()
            val unmodeledEntries = unmodeledByFile[fileName].orEmpty()
            if (canonicalMappedIds.isEmpty() && unmodeledEntries.isEmpty()) {
                issues += "Unmapped UI screen file '$fileName': register it in screen-catalog.json, android-screen-catalog-bindings.json, and CatalogScreenRegistry or add to NON_SCREEN_FILE_ALLOWLIST"
                continue
            }
            for (id in canonicalMappedIds) {
                if (id !in canonicalIds || id !in registeredAllIds) {
                    issues += "Canonical screen file '$fileName' maps to unregistered id '$id'"
                }
            }
            for (entry in unmodeledEntries) {
                if (entry.registryId !in registeredAllIds) {
                    issues += "Android-only screen file '$fileName' maps to unregistered id '${entry.registryId}'"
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
    fun matrixRegistryMatchesAll23CanonicalAnd23AndroidOnlyCatalogScreens() {
        val catalog = loadCanonicalCatalog()
        val bindings = loadAndroidBindings()
        assertEquals("Expected screen-catalog.json schemaVersion == 1", 1, catalog.schemaVersion)
        assertEquals("Expected android-screen-catalog-bindings.json schemaVersion == 1", 1, bindings.schemaVersion)
        assertTrue(
            "Expected screen-catalog.json sourceCommit to be a 40-char hex Git SHA",
            GIT_SHA_REGEX.matches(catalog.sourceCommit),
        )
        assertEquals(
            "Expected screen-catalog.json contentHash and sourceContentHash to match",
            catalog.contentHash,
            catalog.sourceContentHash,
        )
        assertEquals(
            "Expected screen-catalog.json to declare 23 canonical screens",
            23,
            catalog.screens.size,
        )
        assertEquals(
            "Expected 13 cross-platform extended screens in extendedScreens",
            13,
            catalog.extendedScreens.size,
        )
        assertEquals(
            "Expected 1 Android-only screen in androidUnmodeledScreens",
            1,
            catalog.androidUnmodeledScreens.size,
        )
        assertEquals(
            "Expected 5 overlay archetypes in overlayArchetypes",
            5,
            catalog.overlayArchetypes.size,
        )
        assertEquals(
            "Expected 22 Android overlays in androidOverlays",
            22,
            catalog.androidOverlays.size,
        )

        val canonicalCatalogIds = catalog.screens.map { it.id }
        assertEquals(
            "Duplicate canonical screen IDs found in screen-catalog.json",
            canonicalCatalogIds.size,
            canonicalCatalogIds.toSet().size,
        )
        val catalogedExtendedScreens = catalog.extendedScreens + catalog.androidUnmodeledScreens
        val unmodeledCatalogIds = catalogedExtendedScreens.map { it.id }
        assertEquals(
            "Duplicate extended/Android-only screen IDs found in screen-catalog.json",
            unmodeledCatalogIds.size,
            unmodeledCatalogIds.toSet().size,
        )
        val overlappingCatalogIds = canonicalCatalogIds.toSet().intersect(unmodeledCatalogIds.toSet())
        assertTrue(
            "Screen IDs must not appear in both screens[] and extendedScreens[]/androidUnmodeledScreens[]: $overlappingCatalogIds",
            overlappingCatalogIds.isEmpty(),
        )

        val canonicalBindingByCatalogId = bindings.canonicalScreens.associateBy { it.catalogId }
        assertEquals(
            "Canonical screen bindings must match screen-catalog.json screens[] 1-to-1",
            canonicalCatalogIds.toSet(),
            canonicalBindingByCatalogId.keys,
        )
        val unmodeledBindingByCatalogId = bindings.androidUnmodeledScreens.associateBy { it.catalogId }
        val missingExtendedBindings = unmodeledCatalogIds.toSet() - unmodeledBindingByCatalogId.keys
        assertTrue(
            "Every extendedScreens[]/androidUnmodeledScreens[] entry must have an Android binding: $missingExtendedBindings",
            missingExtendedBindings.isEmpty(),
        )
        val localOnlyBindings = unmodeledBindingByCatalogId.keys - unmodeledCatalogIds.toSet()
        assertEquals(
            "Android-only bindings beyond upstream extendedScreens[]/androidUnmodeledScreens[] must match explicit set",
            ANDROID_LOCAL_ONLY_BINDING_IDS,
            localOnlyBindings,
        )

        val canonicalRegistryIds = bindings.canonicalScreens.map { it.registryId }
        val unmodeledRegistryIds = bindings.androidUnmodeledScreens.map { it.registryId }
        val overlappingRegistryIds = canonicalRegistryIds.toSet().intersect(unmodeledRegistryIds.toSet())
        assertTrue(
            "Registry IDs must not overlap between canonical and Android-only bindings: $overlappingRegistryIds",
            overlappingRegistryIds.isEmpty(),
        )

        val archetypeIds = catalog.overlayArchetypes.map { it.id }
        assertEquals(
            "Duplicate overlay archetype IDs found in screen-catalog.json",
            archetypeIds.size,
            archetypeIds.toSet().size,
        )
        assertEquals(
            "OverlayArchetype.entries (+ non-Android archetypes) must match screen-catalog.json overlayArchetypes",
            archetypeIds.toSet(),
            OverlayArchetype.entries.map { it.catalogId }.toSet() + NON_ANDROID_OVERLAY_ARCHETYPE_IDS,
        )

        val overlayIds = catalog.androidOverlays.map { it.id }
        assertEquals(
            "Duplicate Android overlay IDs found in screen-catalog.json",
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

        val registeredOverlayIds = OverlayRegistry.CATALOG_ENTRIES.map { it.catalogId }
        assertEquals(
            "OverlayRegistry.CATALOG_ENTRIES must match screen-catalog.json androidOverlays 1-to-1",
            overlayIds.toSet(),
            registeredOverlayIds.toSet(),
        )
        val repoRoot = resolveRepoRoot()
        val uiDirs = resolveUiSourceDirectories(repoRoot)
        for (overlay in catalog.androidOverlays) {
            val overlayEntry = requireNotNull(OverlayRegistry.CATALOG_BY_ID[overlay.id]) {
                "Missing OverlayRegistry entry for '${overlay.id}'"
            }
            assertEquals(
                "Overlay archetype mismatch for '${overlay.id}'",
                overlay.archetype,
                overlayEntry.archetype.catalogId,
            )
            val expectedSource = CATALOG_OVERLAY_SOURCE_ALIASES[overlay.androidSource] ?: overlay.androidSource
            assertEquals(
                "Overlay androidSource mismatch for '${overlay.id}'",
                expectedSource,
                File(overlayEntry.sourceFile).name,
            )
            val resolvedSource = resolveOverlaySourceFile(
                sourceFile = overlayEntry.sourceFile,
                repoRoot = repoRoot,
                uiDirs = uiDirs,
            )
            assertTrue(
                "Overlay '${overlay.id}' sourceFile '${overlayEntry.sourceFile}' must exist on disk",
                resolvedSource?.isFile == true,
            )
        }

        val registeredCanonicalIds = CatalogScreenRegistry.ENTRIES.map { it.id }
        assertEquals(
            "Duplicate screen IDs found in CatalogScreenRegistry.ENTRIES",
            registeredCanonicalIds.size,
            registeredCanonicalIds.toSet().size,
        )
        val missingCanonicalIds = canonicalRegistryIds.toSet() - registeredCanonicalIds.toSet()
        val extraCanonicalIds = registeredCanonicalIds.toSet() - canonicalRegistryIds.toSet()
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
        val missingExtendedIds = unmodeledRegistryIds.toSet() - registeredExtendedIds.toSet()
        val extraExtendedIds = registeredExtendedIds.toSet() - unmodeledRegistryIds.toSet()
        assertTrue(
            "Missing Android-only screen IDs in CatalogScreenRegistry.EXTENDED_ENTRIES: $missingExtendedIds",
            missingExtendedIds.isEmpty(),
        )
        assertTrue(
            "Unmapped extra screen IDs in CatalogScreenRegistry.EXTENDED_ENTRIES: $extraExtendedIds",
            extraExtendedIds.isEmpty(),
        )

        assertEquals(
            "Expected CATALOG_ENTRIES to equal 23 canonical + 23 extended = 46 screens",
            46,
            CatalogScreenRegistry.CATALOG_ENTRIES.size,
        )
        assertEquals(
            "Expected ALL_ENTRIES to equal 23 canonical + 23 extended + 2 supplemental route states = 48 screens",
            48,
            CatalogScreenRegistry.ALL_ENTRIES.size,
        )

        for (catalogScreen in catalog.screens) {
            val binding = requireNotNull(canonicalBindingByCatalogId[catalogScreen.id])
            val entry = CatalogScreenRegistry.BY_ID[binding.registryId]
            assertNotNull("Missing canonical registry entry for '${binding.registryId}'", entry)
            val expectedDisplayName = CATALOG_DISPLAY_NAME_ALIASES[catalogScreen.id] ?: catalogScreen.label
            assertEquals(
                "Display name mismatch for '${binding.registryId}'",
                expectedDisplayName,
                entry!!.displayName,
            )
            assertEquals(
                "Tier mismatch for '${binding.registryId}'",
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

        for (androidScreen in catalogedExtendedScreens) {
            val binding = requireNotNull(unmodeledBindingByCatalogId[androidScreen.id])
            val entry = CatalogScreenRegistry.EXTENDED_BY_ID[binding.registryId]
            assertNotNull("Missing extended registry entry for '${binding.registryId}'", entry)
            val expectedDisplayName = binding.displayNameOverride ?: androidScreen.label
            assertEquals(
                "Display name mismatch for '${binding.registryId}'",
                expectedDisplayName,
                entry!!.displayName,
            )
            assertEquals(
                "Tier mismatch for '${binding.registryId}'",
                "android_only",
                entry.tier,
            )
            assertEquals(
                "Composable mismatch for '${binding.registryId}'",
                binding.composable,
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
        val bindings = loadAndroidBindings()
        val liveEnumNames = MoreScreen.entries.mapTo(linkedSetOf()) { it.name }
        val issues = validateMoreScreenParity(
            enumNames = liveEnumNames,
            bindings = bindings,
            registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
        )
        assertTrue(
            "MoreScreen reflection parity failures (${issues.size}):\n${issues.joinToString("\n")}",
            issues.isEmpty(),
        )
    }

    @Test
    fun uiScreenFilesMatchCatalogAndRegistryAgainstExplicitNonScreenAllowlist() {
        val bindings = loadAndroidBindings()
        val uiDirs = resolveUiSourceDirectories()
        val screenFileNames = collectUiScreenFileNames(uiDirs)
        assertTrue("Expected *Screen*.kt files in manifest UI source roots", screenFileNames.isNotEmpty())

        val issues = validateUiScreenFileParity(
            screenFileNames = screenFileNames,
            bindings = bindings,
            registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
        )
        assertTrue(
            "UI *Screen*.kt file parity failures (${issues.size}):\n${issues.joinToString("\n")}",
            issues.isEmpty(),
        )
    }

    @Test
    fun parityGuardsRejectUnmappedMoreScreenEnumAndStandaloneScreenFile() {
        val bindings = loadAndroidBindings()
        val enumIssues = validateMoreScreenParity(
            enumNames = MoreScreen.entries.mapTo(linkedSetOf()) { it.name } + "UNREGISTERED_DUMMY_ROUTE",
            bindings = bindings,
            registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
        )
        assertTrue(
            "Expected dummy MoreScreen enum to fail parity check, got: $enumIssues",
            enumIssues.any { it.contains("UNREGISTERED_DUMMY_ROUTE") },
        )

        val uiDirs = resolveUiSourceDirectories()
        val liveScreenFiles = collectUiScreenFileNames(uiDirs)
        val fileIssues = validateUiScreenFileParity(
            screenFileNames = liveScreenFiles + "UnregisteredDummyScreen.kt",
            bindings = bindings,
            registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
        )
        assertTrue(
            "Expected dummy *Screen.kt file to fail parity check, got: $fileIssues",
            fileIssues.any { it.contains("UnregisteredDummyScreen.kt") },
        )

        val tempUiRoot = java.nio.file.Files.createTempDirectory("catalog-screen-subpackage-test").toFile()
        try {
            val nestedSubpackageDir = File(tempUiRoot, "qr")
            assertTrue(nestedSubpackageDir.mkdirs())
            File(nestedSubpackageDir, "UnregisteredNestedScreen.kt").writeText(
                "package app.linkpoint.viewer.ui.qr\n",
                Charsets.UTF_8,
            )
            val discoveredNested = collectUiScreenFileNames(listOf(tempUiRoot))
            assertEquals(
                setOf("qr/UnregisteredNestedScreen.kt"),
                discoveredNested,
            )
            val nestedIssues = validateUiScreenFileParity(
                screenFileNames = liveScreenFiles + discoveredNested,
                bindings = bindings,
                registeredAllIds = CatalogScreenRegistry.ALL_BY_ID.keys,
            )
            assertTrue(
                "Expected unregistered nested subpackage *Screen.kt file to fail parity check, got: $nestedIssues",
                nestedIssues.any { it.contains("qr/UnregisteredNestedScreen.kt") },
            )
        } finally {
            tempUiRoot.deleteRecursively()
        }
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
        const val CATALOG_RESOURCE_PATH = "screen-catalog.json"
        const val BINDINGS_RESOURCE_PATH = "android-screen-catalog-bindings.json"
        val GIT_SHA_REGEX = Regex("^[0-9a-f]{40}$")
        val ANDROID_LOCAL_ONLY_BINDING_IDS: Set<String> = setOf(
            "PERFORMANCE_DECK",
            "MY_LAND",
            "AVATAR_RENDER_SETTINGS",
            "EXPERIENCES",
            "DEBUG_SETTINGS",
            "AutoReplaceSettingsScreen",
            "OfflineBuildStudioScreen",
            "OfflineCompanionHubScreen",
            "RecentPeopleScreen",
        )
        val NON_ANDROID_OVERLAY_ARCHETYPE_IDS: Set<String> = setOf(
            "top-overlay-notifications",
        )
        val CANONICAL_MORE_SCREEN_TO_CATALOG_ID: Map<String, String> = mapOf(
            "INVENTORY" to "inventory",
            "OUTFITS" to "outfits",
            "PLACES" to "teleport",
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
            "GridConsoleScreen.kt" to listOf("grid_console"),
            "GridSearchScreen.kt" to listOf("search"),
            "GroupsScreen.kt" to listOf("groups"),
            "InfoScreens.kt" to listOf("notices", "transactions"),
            "InventoryScreen.kt" to listOf("inventory"),
            "LoginScreen.kt" to listOf("login"),
            "MapScreen.kt" to listOf("map"),
            "MoreScreens.kt" to listOf("more"),
            "MoreUtilityScreens.kt" to listOf("cache", "diagnostics"),
            "OfflineGridScreen.kt" to listOf("offline_grid"),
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
            "InventoryScreenActionRunners.kt",
            "LoginScreenLogic.kt",
            "MapScreenAccessibility.kt",
            "MapScreenDialogs.kt",
            "MoreScreenResolvers.kt",
            "OfflineBuildStudioScreenState.kt",
            "PlanetScreenAccessibility.kt",
            "SettingsScreenPanels.kt",
            "SettingsScreenState.kt",
            "WorldScreenActiveContent.kt",
            "WorldScreenHudClusterLayout.kt",
            "WorldScreenSnapshot.kt",
            "WorldScreenStateHost.kt",
            "WorldScreenStateSyncEffects.kt",
        )

        /** Upstream screen-catalog.json canonical screen IDs whose display label differs from Android's registry label. */
        val CATALOG_DISPLAY_NAME_ALIASES: Map<String, String> = mapOf(
            "Teleport" to "Teleport",
        )

        /** Upstream screen-catalog.json overlay androidSource filenames that were renamed in Android. */
        val CATALOG_OVERLAY_SOURCE_ALIASES: Map<String, String> = mapOf(
            "NotecardViewerSheet.kt" to "NotecardReaderSheet.kt",
            "TexturePreviewSheet.kt" to "InventoryMediaPreviewSheet.kt",
            "LandmarkDetailSheet.kt" to "InventoryLandmarkInspectorSheet.kt",
            "ScriptOutputSheet.kt" to "ScriptDebugConsoleSheet.kt",
            "ObjectInspectSheet.kt" to "ObjectInspectorCards.kt",
            "GroupNoticeReaderSheet.kt" to "GroupNoticeCard.kt",
            "ParcelInfoSheet.kt" to "UriParcelInspectorDialog.kt",
        )
    }
}
