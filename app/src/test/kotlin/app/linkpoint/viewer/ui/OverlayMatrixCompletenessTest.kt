package app.linkpoint.viewer.ui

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

        val staleAdditionalOverlays = ADDITIONAL_CONCRETE_OVERLAY_PATHS.filterNot { File(uiRoot, it).isFile }
        assertTrue(
            "Additional concrete overlay paths no longer exist under ${uiRoot.path} " +
                "(${staleAdditionalOverlays.size}): $staleAdditionalOverlays",
            staleAdditionalOverlays.isEmpty(),
        )

        val discoveredFiles = (allMatchedPaths + ADDITIONAL_CONCRETE_OVERLAY_PATHS)
            .filterNot { relativePath ->
                relativePath in SHARED_SHELL_PRIMITIVE_PATHS || relativePath in COORDINATOR_HOST_PATHS
            }
            .sorted()

        assertTrue(
            "Expected concrete overlay files under ${uiRoot.path}",
            discoveredFiles.isNotEmpty(),
        )

        val registeredPaths = OverlayRegistry.CONCRETE_ENTRIES.map { it.relativeFilePath }
        assertEquals(
            "Duplicate relativeFilePath entries detected in OverlayRegistry.CONCRETE_ENTRIES",
            registeredPaths.size,
            registeredPaths.toSet().size,
        )

        val missingFiles = discoveredFiles.toSet() - registeredPaths.toSet()
        val staleEntries = registeredPaths.toSet() - discoveredFiles.toSet()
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
                "Concrete overlay '${entry.relativeFilePath}' surfaceId '${entry.surfaceId}' must be snake_case",
                SURFACE_ID_REGEX.matches(entry.surfaceId),
            )
            assertTrue(
                "Concrete overlay '${entry.relativeFilePath}' rootTag must be non-blank",
                entry.rootTag.isNotBlank(),
            )
            if (entry.shellPolicy == OverlayShellPolicy.EXPLICIT_UNWRAPPED_OPT_OUT) {
                assertTrue(
                    "Concrete overlay '${entry.relativeFilePath}' with EXPLICIT_UNWRAPPED_OPT_OUT " +
                        "must declare a non-blank shellOptOutReason",
                    !entry.shellOptOutReason.isNullOrBlank(),
                )
            } else {
                assertTrue(
                    "Concrete overlay '${entry.relativeFilePath}' should only set shellOptOutReason " +
                        "when shellPolicy is EXPLICIT_UNWRAPPED_OPT_OUT",
                    entry.shellOptOutReason == null,
                )
            }
        }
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

        /**
         * Concrete overlay files whose filenames do not match [CONCRETE_OVERLAY_FILENAME_REGEX]
         * (e.g., `RoleplayStudioUi.kt` defining `PersonaStudioSheet`) that are explicitly
         * registered in [OverlayRegistry.CONCRETE_ENTRIES].
         */
        val ADDITIONAL_CONCRETE_OVERLAY_PATHS: Set<String> = setOf(
            "RoleplayStudioUi.kt",
        )
    }
}
