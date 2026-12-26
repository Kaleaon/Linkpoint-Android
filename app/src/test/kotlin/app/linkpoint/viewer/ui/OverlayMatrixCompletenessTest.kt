package app.linkpoint.viewer.ui

import app.linkpoint.core.EmbeddedOverlayScanner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Completeness guardrail enforcing 100% parity between:
 * 1. `app/src/test/resources/canonical-overlay-catalog.json` (synced from
 *    `linkpoint-design/docs/screen-catalog.json`) and [OverlayRegistry.CATALOG_ENTRIES]
 *    (all 4 `overlayArchetypes` and all 22 `androidOverlays`).
 * 2. All concrete production overlay files (`*Dialog(s)`, `*Sheet(s)`, `*Modal(s)`, `*Drawer(s)`)
 *    under `app/src/main/kotlin/app/linkpoint/viewer/ui/` (excluding the 3 shared shell primitives
 *    under `components/`) and [OverlayRegistry.CONCRETE_ENTRIES].
 *
 * Mirrors [CatalogScreenMatrixCompletenessTest] so any newly added concrete overlay file or
 * canonical overlay catalog entry fails fast in CI until registered in [OverlayRegistry].
 */
class OverlayMatrixCompletenessTest {

    @Test
    fun canonicalOverlayCatalogMatchesAll4ArchetypesAnd22AndroidOverlays() {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream(CATALOG_RESOURCE_PATH),
        ) {
            "Missing canonical overlay catalog resource at $CATALOG_RESOURCE_PATH"
        }
        val rawJson = stream.use { it.readBytes().decodeToString() }
        val root = Json.parseToJsonElement(rawJson).jsonObject

        val catalogArchetypeIds = root.getValue("overlayArchetypes").jsonArray
            .map { it.jsonObject.getValue("id").jsonPrimitive.content }
        val registeredArchetypeIds = OverlayArchetype.entries.map { it.catalogId }
        assertEquals(
            "Expected 4 canonical overlay archetypes in canonical-overlay-catalog.json",
            4,
            catalogArchetypeIds.size,
        )
        assertEquals(
            "OverlayArchetype enum must match canonical-overlay-catalog.json overlayArchetypes",
            catalogArchetypeIds.toSet(),
            registeredArchetypeIds.toSet(),
        )

        val catalogOverlays = root.getValue("androidOverlays").jsonArray.map { element ->
            val obj = element.jsonObject
            Triple(
                obj.getValue("id").jsonPrimitive.content,
                obj.getValue("archetype").jsonPrimitive.content,
                obj.getValue("androidSource").jsonPrimitive.content,
            )
        }
        assertEquals(
            "Expected 22 canonical androidOverlays in canonical-overlay-catalog.json",
            22,
            catalogOverlays.size,
        )
        assertEquals(
            "OverlayRegistry.CATALOG_ENTRIES must contain all 22 canonical androidOverlays",
            catalogOverlays.size,
            OverlayRegistry.CATALOG_ENTRIES.size,
        )

        val catalogIds = catalogOverlays.map { it.first }
        val registeredIds = OverlayRegistry.CATALOG_ENTRIES.map { it.catalogId }
        val missingFromRegistry = catalogIds.toSet() - registeredIds.toSet()
        val extraInRegistry = registeredIds.toSet() - catalogIds.toSet()
        assertTrue(
            "Catalog overlays missing from OverlayRegistry.CATALOG_ENTRIES: $missingFromRegistry; " +
                "extra in registry: $extraInRegistry",
            missingFromRegistry.isEmpty() && extraInRegistry.isEmpty(),
        )

        val uiRoot = resolveUiSourceRoot()
        for ((id, archetypeId, androidSource) in catalogOverlays) {
            val entry = requireNotNull(OverlayRegistry.CATALOG_BY_ID[id]) {
                "Catalog overlay '$id' missing from OverlayRegistry.CATALOG_BY_ID"
            }
            assertTrue(
                "Catalog overlay '$id' must declare non-blank androidSource",
                androidSource.isNotBlank(),
            )
            assertEquals(
                "Archetype mismatch for catalog overlay '$id'",
                archetypeId,
                entry.archetype.catalogId,
            )
            val relativePath = entry.sourceFile.removePrefix("app/src/main/kotlin/app/linkpoint/viewer/ui/")
            assertTrue(
                "Catalog overlay '$id' sourceFile '${entry.sourceFile}' does not exist under ${uiRoot.path}",
                File(uiRoot, relativePath).isFile,
            )
            assertTrue(
                "Catalog overlay '$id' surfaceId '${entry.surfaceId}' must be snake_case",
                SURFACE_ID_REGEX.matches(entry.surfaceId),
            )
            assertTrue(
                "Catalog overlay '$id' rootTag must be non-blank",
                entry.rootTag.isNotBlank(),
            )
        }
    }

    @Test
    fun allConcreteOverlayFilesAreRegisteredInOverlayRegistry() {
        val uiRoot = resolveUiSourceRoot()
        val allMatchedPaths = uiRoot.walkTopDown()
            .filter { file -> file.isFile && CONCRETE_OVERLAY_FILENAME_REGEX.matches(file.name) }
            .map { file -> file.relativeTo(uiRoot).invariantSeparatorsPath }
            .sorted()
            .toSet()

        val staleCoordinatorHosts = COORDINATOR_HOST_PATHS - allMatchedPaths
        assertTrue(
            "Coordinator host paths no longer exist or no longer match CONCRETE_OVERLAY_FILENAME_REGEX " +
                "(${staleCoordinatorHosts.size}): $staleCoordinatorHosts",
            staleCoordinatorHosts.isEmpty(),
        )

        val stalePrimitives = SHARED_SHELL_PRIMITIVE_PATHS - allMatchedPaths
        assertTrue(
            "Shared shell primitive paths no longer exist under ${uiRoot.path} " +
                "(${stalePrimitives.size}): $stalePrimitives",
            stalePrimitives.isEmpty(),
        )

        val overlappingExclusions = COORDINATOR_HOST_PATHS.intersect(SHARED_SHELL_PRIMITIVE_PATHS)
        assertTrue(
            "COORDINATOR_HOST_PATHS and SHARED_SHELL_PRIMITIVE_PATHS must not overlap: $overlappingExclusions",
            overlappingExclusions.isEmpty(),
        )

        val discoveredFiles = allMatchedPaths
            .filterNot { relativePath ->
                relativePath in SHARED_SHELL_PRIMITIVE_PATHS || relativePath in COORDINATOR_HOST_PATHS
            }
            .sorted()

        assertTrue(
            "Expected concrete overlay files under ${uiRoot.path}",
            discoveredFiles.isNotEmpty(),
        )

        val concreteFileEntries = OverlayRegistry.CONCRETE_ENTRIES.filterNot {
            it.relativeFilePath.endsWith("Ui.kt")
        }
        val concreteRegistryKeys = concreteFileEntries.map { it.registryKey }
        assertEquals(
            "Duplicate registryKey entries detected among concrete overlay entries in OverlayRegistry.CONCRETE_ENTRIES",
            concreteRegistryKeys.size,
            concreteRegistryKeys.toSet().size,
        )
        val standaloneEntries = concreteFileEntries.filter { it.composableSymbol == null }
        val standalonePaths = standaloneEntries.map { it.relativeFilePath }
        assertEquals(
            "Duplicate relativeFilePath entries without composableSymbol detected in OverlayRegistry.CONCRETE_ENTRIES",
            standalonePaths.size,
            standalonePaths.toSet().size,
        )

        val registeredPaths = concreteFileEntries.map { it.relativeFilePath }.toSet()
        val missingFiles = discoveredFiles.toSet() - registeredPaths
        val staleEntries = registeredPaths - discoveredFiles.toSet()
        assertTrue(
            "Concrete overlay files missing from OverlayRegistry.CONCRETE_ENTRIES (${missingFiles.size}): " +
                "$missingFiles\nStale entries no longer on disk (${staleEntries.size}): $staleEntries",
            missingFiles.isEmpty() && staleEntries.isEmpty(),
        )

        val surfaceIds = OverlayRegistry.CONCRETE_ENTRIES.map { it.surfaceId }
        assertEquals(
            "Duplicate surfaceId entries detected in OverlayRegistry.CONCRETE_ENTRIES",
            surfaceIds.size,
            surfaceIds.toSet().size,
        )
        for (entry in OverlayRegistry.CONCRETE_ENTRIES) {
            assertTrue(
                "Concrete overlay '${entry.registryKey}' surfaceId '${entry.surfaceId}' must be snake_case",
                SURFACE_ID_REGEX.matches(entry.surfaceId),
            )
            assertTrue(
                "Concrete overlay '${entry.registryKey}' rootTag must be non-blank",
                entry.rootTag.isNotBlank(),
            )
            if (entry.shellPolicy == OverlayShellPolicy.EXPLICIT_UNWRAPPED_OPT_OUT) {
                assertTrue(
                    "Concrete overlay '${entry.registryKey}' with EXPLICIT_UNWRAPPED_OPT_OUT " +
                        "must declare a non-blank shellOptOutReason",
                    !entry.shellOptOutReason.isNullOrBlank(),
                )
            } else {
                assertTrue(
                    "Concrete overlay '${entry.registryKey}' should only set shellOptOutReason " +
                        "when shellPolicy is EXPLICIT_UNWRAPPED_OPT_OUT",
                    entry.shellOptOutReason == null,
                )
            }
        }
    }

    @Test
    fun allEmbeddedOverlaysInUiFilesAreRegisteredInOverlayRegistry() {
        val uiRoot = resolveUiSourceRoot()
        val discovered = EmbeddedOverlayScanner.scanDirectory(uiRoot)
        assertTrue(
            "Expected embedded modal overlays inside *Ui.kt files under ${uiRoot.path}",
            discovered.isNotEmpty(),
        )

        val registeredEmbedded = OverlayRegistry.CONCRETE_ENTRIES.filter {
            it.composableSymbol != null && it.relativeFilePath.endsWith("Ui.kt")
        }
        val registeredKeys = registeredEmbedded.map { it.registryKey }
        assertEquals(
            "Duplicate embedded overlay entries detected in OverlayRegistry.CONCRETE_ENTRIES",
            registeredKeys.size,
            registeredKeys.toSet().size,
        )

        val diagnostics = evaluateEmbeddedOverlayCoverage(
            discovered = discovered,
            registeredKeys = registeredKeys.toSet(),
            allowlist = EMBEDDED_OVERLAY_HELPER_ALLOWLIST,
        )
        assertTrue(
            diagnostics.joinToString("\n"),
            diagnostics.isEmpty(),
        )

        for (requiredKey in REQUIRED_EMBEDDED_OVERLAY_KEYS) {
            assertTrue(
                "Expected '$requiredKey' to be registered in OverlayRegistry.CONCRETE_ENTRIES",
                requiredKey in registeredKeys,
            )
        }
        assertTrue(
            "Expected 'DefaultCreationPermissionsDialog.kt' to be registered in OverlayRegistry.CONCRETE_ENTRIES",
            OverlayRegistry.CONCRETE_ENTRIES.any { it.relativeFilePath == "DefaultCreationPermissionsDialog.kt" },
        )
    }

    @Test
    fun embeddedOverlayScannerDetectsSuffixesShellInvocationsAndMissingRegistrationDiagnostics() {
        val sampleSource = """
            package app.linkpoint.viewer.ui

            // @Composable fun CommentedOutSheet() { ThemedDialog() }
            private const val DOC = "@Composable fun QuotedModal() { ModalBottomSheet() }"

            @OptIn(ExperimentalMaterial3Api::class)
            @Composable
            internal fun SampleFeatureSheet() {
                ThemedBottomSheet(onDismissRequest = {}) {}
            }

            @Composable
            fun SampleCommerceFlow() {
                ThemedCommerceConfirmationDialog(onDismissRequest = {}) {}
            }

            @Composable
            private fun SampleInlineHelper() {
                ThemedDialog(onDismissRequest = {}) {}
            }
        """.trimIndent()

        val discovered = EmbeddedOverlayScanner.scanSource("SampleFeatureUi.kt", sampleSource)
        assertEquals(
            listOf(
                "SampleFeatureUi.kt#SampleFeatureSheet",
                "SampleFeatureUi.kt#SampleCommerceFlow",
                "SampleFeatureUi.kt#SampleInlineHelper",
            ),
            discovered.map { it.key },
        )

        val missingDiagnostics = evaluateEmbeddedOverlayCoverage(
            discovered = discovered,
            registeredKeys = setOf("SampleFeatureUi.kt#SampleCommerceFlow"),
            allowlist = mapOf("SampleFeatureUi.kt#SampleInlineHelper" to "Internal inline helper"),
        )
        assertEquals(1, missingDiagnostics.size)
        assertTrue(
            "Expected diagnostic to name both file and composable symbol; got: ${missingDiagnostics.single()}",
            missingDiagnostics.single().contains("SampleFeatureUi.kt") &&
                missingDiagnostics.single().contains("SampleFeatureSheet"),
        )

        val staleAllowlistDiagnostics = evaluateEmbeddedOverlayCoverage(
            discovered = discovered,
            registeredKeys = setOf(
                "SampleFeatureUi.kt#SampleFeatureSheet",
                "SampleFeatureUi.kt#SampleCommerceFlow",
            ),
            allowlist = mapOf(
                "SampleFeatureUi.kt#SampleInlineHelper" to "Internal inline helper",
                "RemovedFeatureUi.kt#DeletedHelper" to "Stale entry",
            ),
        )
        assertTrue(
            "Expected stale allowlist diagnostic naming RemovedFeatureUi.kt#DeletedHelper; got: $staleAllowlistDiagnostics",
            staleAllowlistDiagnostics.any { it.contains("RemovedFeatureUi.kt#DeletedHelper") },
        )
    }

    private fun evaluateEmbeddedOverlayCoverage(
        discovered: List<EmbeddedOverlayScanner.DiscoveredEmbeddedOverlay>,
        registeredKeys: Set<String>,
        allowlist: Map<String, String>,
    ): List<String> {
        val diagnostics = mutableListOf<String>()
        val discoveredByKey = discovered.associateBy { it.key }

        val blankReasonAllowlist = allowlist.filterValues { it.isBlank() }.keys
        if (blankReasonAllowlist.isNotEmpty()) {
            diagnostics += "EMBEDDED_OVERLAY_HELPER_ALLOWLIST entries must declare a non-blank reason: " +
                blankReasonAllowlist.sorted()
        }

        val staleAllowlist = allowlist.keys - discoveredByKey.keys
        if (staleAllowlist.isNotEmpty()) {
            diagnostics += "Stale EMBEDDED_OVERLAY_HELPER_ALLOWLIST entries no longer discovered in *Ui.kt " +
                "(${staleAllowlist.size}): ${staleAllowlist.sorted()}"
        }

        val overlappingAllowlist = allowlist.keys.intersect(registeredKeys)
        if (overlappingAllowlist.isNotEmpty()) {
            diagnostics += "Entries cannot appear in both OverlayRegistry.CONCRETE_ENTRIES and " +
                "EMBEDDED_OVERLAY_HELPER_ALLOWLIST (${overlappingAllowlist.size}): ${overlappingAllowlist.sorted()}"
        }

        val expectedRegisteredKeys = discoveredByKey.keys - allowlist.keys
        val missingEmbedded = (expectedRegisteredKeys - registeredKeys).sorted()
        if (missingEmbedded.isNotEmpty()) {
            val details = missingEmbedded.joinToString("\n") { key ->
                val item = discoveredByKey.getValue(key)
                "  - ${item.relativeFilePath} :: ${item.composableSymbol} (matched: ${item.matchReasons.sorted()})"
            }
            diagnostics += "Embedded modal composables in *Ui.kt files missing from " +
                "OverlayRegistry.CONCRETE_ENTRIES (${missingEmbedded.size}):\n$details\n" +
                "Register each user-facing overlay in OverlayRegistryConcreteEntries.kt or document " +
                "non-standalone internal helpers in EMBEDDED_OVERLAY_HELPER_ALLOWLIST."
        }

        val staleRegistered = (registeredKeys - expectedRegisteredKeys).sorted()
        if (staleRegistered.isNotEmpty()) {
            diagnostics += "Stale embedded overlay entries in OverlayRegistry.CONCRETE_ENTRIES no longer " +
                "found in *Ui.kt (${staleRegistered.size}): $staleRegistered"
        }

        return diagnostics
    }

    private fun resolveUiSourceRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error(
                "Unable to locate viewer/ui source directory. Checked: " +
                    candidates.joinToString { it.absolutePath },
            )
    }

    private companion object {
        const val CATALOG_RESOURCE_PATH = "canonical-overlay-catalog.json"
        val SURFACE_ID_REGEX = Regex("^[a-z0-9_]+$")
        val CONCRETE_OVERLAY_FILENAME_REGEX = Regex(
            ".*((Dialog|Dialogs|Sheet|Sheets|Modal|Modals|Drawer|Drawers)(Host)?|Deck)\\.kt$",
        )

        /**
         * Shared overlay shell primitives (not concrete feature overlays); verified directly via
         * [OverlayAndDesktopVisualSnapshotTest] and [OverlayRegistry.COMMERCE_CONFIRMATION_SHELL_ENTRY].
         */
        val SHARED_SHELL_PRIMITIVE_PATHS: Set<String> = setOf(
            "components/ThemedBottomSheet.kt",
            "components/ThemedCommerceConfirmationDialog.kt",
            "components/ThemedDialog.kt",
        )

        /**
         * Multi-overlay coordinator hosts that orchestrate state and dispatch to individual
         * concrete overlay files already registered in [OverlayRegistry.CONCRETE_ENTRIES].
         * Fails CI if any coordinator host is removed or renamed without updating this set.
         */
        val COORDINATOR_HOST_PATHS: Set<String> = setOf(
            "GroupsListAndDialogsHost.kt",
            "InventoryContextualActionSheetHost.kt",
            "InventoryModalsHost.kt",
            "SystemDialogSheetHost.kt",
            "WorldOverlaySheetHost.kt",
        )

        val REQUIRED_EMBEDDED_OVERLAY_KEYS: Set<String> = setOf(
            "RoleplayStudioUi.kt#PersonaStudioSheet",
            "PresenceAndLogsUi.kt#ChatLogHistorySheet",
        )

        /**
         * Explicit allowlist of internal helper composables inside `*Ui.kt` files that are not
         * standalone user-facing overlays (for example, list item cards with an inline detail
         * dialog or thin host-state wrappers around an already-registered overlay).
         * Fails CI if any allowlist entry becomes stale or overlaps with a registered overlay.
         */
        val EMBEDDED_OVERLAY_HELPER_ALLOWLIST: Map<String, String> = mapOf(
            "BugReportUi.kt#BugReportCard" to
                "Private list-item card helper that opens an inline detail ThemedDialog on click.",
            "ContactSetsUi.kt#ContactSetsManagerContent" to
                "Internal sheet body helper rendered inside ContactSetsManagerSheet with a create/edit ThemedDialog.",
            "ContactSetsUi.kt#HostTeleportMessageDialog" to
                "Thin ViewerHost state adapter delegating directly to TeleportMessageDialog.",
            "RoleplayStudioUi.kt#PersonaPickerSelectorRow" to
                "Private selector-row helper inside PersonaStudioSheet that opens an inline picker dialog.",
        )
    }
}
