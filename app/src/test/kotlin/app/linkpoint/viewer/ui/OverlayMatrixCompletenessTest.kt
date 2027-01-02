package app.linkpoint.viewer.ui

import app.linkpoint.core.EmbeddedOverlayScanner
import app.linkpoint.core.UiSourceRootManifest
import app.linkpoint.viewer.OverlayAllowlistScanner
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Completeness guardrail enforcing 100% parity between:
 * 1. `app/src/test/resources/screen-catalog.json` (provenance-verified mirror of
 *    `linkpoint-design/docs/screen-catalog.json`) and [OverlayRegistry.CATALOG_ENTRIES]
 *    (all 4 `overlayArchetypes` and all 22 `androidOverlays`, including strict `androidSource`
 *    filename parity with `File(entry.sourceFile).name` and on-disk existence).
 * 2. All concrete production overlay files (`*Dialog(s)`, `*Sheet(s)`, `*Modal(s)`, `*Drawer(s)`,
 *    `*Overlay(s)`, `*Deck`) under `app/src/main/kotlin/app/linkpoint/viewer/ui/` (excluding the 3
 *    shared shell primitives under `components/`, multi-overlay coordinator hosts, and the 7
 *    non-interactive 3D viewport/canvas projection overlays) and [OverlayRegistry.CONCRETE_ENTRIES].
 *
 * Mirrors [CatalogScreenMatrixCompletenessTest] so any newly added concrete overlay file or
 * canonical overlay catalog entry fails fast in CI until registered in [OverlayRegistry].
 */
class OverlayMatrixCompletenessTest {

    private data class CatalogOverlaySpec(
        val id: String,
        val archetypeId: String,
        val androidSource: String,
    )

    private fun validateCatalogOverlayParity(
        catalogOverlays: List<CatalogOverlaySpec>,
        registryById: Map<String, CatalogOverlayEntry>,
        repoRoot: File,
        uiRoots: List<File>,
    ): List<String> {
        val issues = mutableListOf<String>()
        for ((id, archetypeId, androidSource) in catalogOverlays) {
            val entry = registryById[id]
            if (entry == null) {
                issues += "Catalog overlay '$id' missing from OverlayRegistry.CATALOG_BY_ID"
                continue
            }
            if (androidSource.isBlank()) {
                issues += "Catalog overlay '$id' must declare non-blank androidSource"
            }
            if (archetypeId != entry.archetype.catalogId) {
                issues += "Archetype mismatch for catalog overlay '$id': expected '$archetypeId', got '${entry.archetype.catalogId}'"
            }
            val registryFileName = File(entry.sourceFile).name
            val expectedAndroidSource = CANONICAL_OVERLAY_SOURCE_ALIASES[androidSource] ?: androidSource
            if (expectedAndroidSource != registryFileName) {
                issues +=
                    "Catalog overlay '$id' androidSource '$androidSource' does not match " +
                    "OverlayRegistry entry sourceFile filename '$registryFileName' ('${entry.sourceFile}')"
            }
            val registrySourceOnDisk = File(repoRoot, entry.sourceFile)
            if (!registrySourceOnDisk.isFile) {
                issues += "Catalog overlay '$id' sourceFile '${entry.sourceFile}' does not exist under ${repoRoot.path}"
            }
            val catalogSourceOnDisk = UiSourceRootManifest.findFileInRoots(expectedAndroidSource, uiRoots)
            if (androidSource.isNotBlank() && catalogSourceOnDisk == null && !registrySourceOnDisk.isFile) {
                issues += "Catalog overlay '$id' androidSource '$androidSource' does not exist in manifest UI source roots"
            } else if (androidSource.isNotBlank() && expectedAndroidSource == registryFileName && !registrySourceOnDisk.isFile) {
                issues += "Catalog overlay '$id' androidSource '$androidSource' does not exist on disk at ${entry.sourceFile}"
            }
            if (!SURFACE_ID_REGEX.matches(entry.surfaceId)) {
                issues += "Catalog overlay '$id' surfaceId '${entry.surfaceId}' must be snake_case"
            }
            if (entry.rootTag.isBlank()) {
                issues += "Catalog overlay '$id' rootTag must be non-blank"
            }
        }
        return issues
    }

    @Test
    fun canonicalOverlayCatalogMatchesAll4ArchetypesAnd22AndroidOverlays() {
        val stream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream(CATALOG_RESOURCE_PATH),
        ) {
            "Missing canonical screen catalog resource at $CATALOG_RESOURCE_PATH"
        }
        val rawJson = stream.use { it.readBytes().decodeToString() }
        val root = Json.parseToJsonElement(rawJson).jsonObject

        val catalogArchetypeIds = root.getValue("overlayArchetypes").jsonArray
            .map { it.jsonObject.getValue("id").jsonPrimitive.content }
        val registeredArchetypeIds = OverlayArchetype.entries.map { it.catalogId }
        assertTrue(
            "Expected non-empty canonical overlay archetypes in screen-catalog.json",
            catalogArchetypeIds.isNotEmpty(),
        )
        assertEquals(
            "OverlayArchetype enum must match screen-catalog.json overlayArchetypes",
            catalogArchetypeIds.toSet(),
            registeredArchetypeIds.toSet(),
        )

        val catalogOverlays = root.getValue("androidOverlays").jsonArray.map { element ->
            val obj = element.jsonObject
            CatalogOverlaySpec(
                id = obj.getValue("id").jsonPrimitive.content,
                archetypeId = obj.getValue("archetype").jsonPrimitive.content,
                androidSource = obj.getValue("androidSource").jsonPrimitive.content,
            )
        }
        assertTrue(
            "Expected non-empty canonical androidOverlays in screen-catalog.json",
            catalogOverlays.isNotEmpty(),
        )
        assertEquals(
            "OverlayRegistry.CATALOG_ENTRIES must match canonical androidOverlays count",
            catalogOverlays.size,
            OverlayRegistry.CATALOG_ENTRIES.size,
        )

        val catalogIds = catalogOverlays.map { it.id }
        val registeredIds = OverlayRegistry.CATALOG_ENTRIES.map { it.catalogId }
        val missingFromRegistry = catalogIds.toSet() - registeredIds.toSet()
        val extraInRegistry = registeredIds.toSet() - catalogIds.toSet()
        assertTrue(
            "Catalog overlays missing from OverlayRegistry.CATALOG_ENTRIES: $missingFromRegistry; " +
                "extra in registry: $extraInRegistry",
            missingFromRegistry.isEmpty() && extraInRegistry.isEmpty(),
        )

        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiRoots = UiSourceRootManifest.resolveViewerUiDirs(repoRoot)
        val issues = validateCatalogOverlayParity(
            catalogOverlays = catalogOverlays,
            registryById = OverlayRegistry.CATALOG_BY_ID,
            repoRoot = repoRoot,
            uiRoots = uiRoots,
        )
        assertTrue(
            "Catalog overlay parity failures (${issues.size}):\n${issues.joinToString("\n")}",
            issues.isEmpty(),
        )
    }

    @Test
    fun catalogOverlayParityGuardRejectsMismatchedOrMissingAndroidSource() {
        val repoRoot = UiSourceRootManifest.resolveRepoRoot()
        val uiRoots = UiSourceRootManifest.resolveViewerUiDirs(repoRoot)
        val sampleEntry = requireNotNull(OverlayRegistry.CATALOG_BY_ID["notecard-viewer-sheet"])

        val mismatchIssues = validateCatalogOverlayParity(
            catalogOverlays = listOf(
                CatalogOverlaySpec(
                    id = sampleEntry.catalogId,
                    archetypeId = sampleEntry.archetype.catalogId,
                    androidSource = "NonExistentNotecardViewerSheet.kt",
                ),
            ),
            registryById = mapOf(sampleEntry.catalogId to sampleEntry),
            repoRoot = repoRoot,
            uiRoots = uiRoots,
        )
        assertTrue(
            "Expected mismatched androidSource to fail parity check, got: $mismatchIssues",
            mismatchIssues.any {
                it.contains("NonExistentNotecardViewerSheet.kt") &&
                    it.contains(File(sampleEntry.sourceFile).name)
            },
        )

        val missingOnDiskEntry = sampleEntry.copy(
            sourceFile = "app/src/main/kotlin/app/linkpoint/viewer/ui/DoesNotExistOverlaySheet.kt",
        )
        val missingDiskIssues = validateCatalogOverlayParity(
            catalogOverlays = listOf(
                CatalogOverlaySpec(
                    id = missingOnDiskEntry.catalogId,
                    archetypeId = missingOnDiskEntry.archetype.catalogId,
                    androidSource = "DoesNotExistOverlaySheet.kt",
                ),
            ),
            registryById = mapOf(missingOnDiskEntry.catalogId to missingOnDiskEntry),
            repoRoot = repoRoot,
            uiRoots = uiRoots,
        )
        assertTrue(
            "Expected missing androidSource file on disk to fail parity check, got: $missingDiskIssues",
            missingDiskIssues.any { it.contains("DoesNotExistOverlaySheet.kt") && it.contains("does not exist") },
        )
    }

    private fun validateCatalogConcreteArchetypeParity(
        catalogEntries: List<CatalogOverlayEntry>,
        concreteEntries: List<ConcreteOverlayEntry>,
    ): List<String> {
        val concreteBySurfaceId = concreteEntries.associateBy { it.surfaceId }
        val issues = mutableListOf<String>()
        for (catalogEntry in catalogEntries) {
            val concreteEntry = concreteBySurfaceId[catalogEntry.surfaceId] ?: continue
            if (concreteEntry.archetype != catalogEntry.archetype) {
                issues += "Archetype mismatch for canonical overlay '${catalogEntry.catalogId}' " +
                    "(surfaceId='${catalogEntry.surfaceId}'): CATALOG_ENTRIES has ${catalogEntry.archetype}, " +
                    "CONCRETE_ENTRIES has ${concreteEntry.archetype}"
            }
        }
        return issues
    }

    @Test
    fun canonicalOverlayArchetypesMatchConcreteEntries() {
        val concreteBySurfaceId = OverlayRegistry.CONCRETE_ENTRIES.associateBy { it.surfaceId }
        val missingExtended = OverlayRegistry.EXTENDED_CATALOG_ENTRIES
            .filter { it.surfaceId !in concreteBySurfaceId }
            .map { "${it.catalogId} (${it.surfaceId})" }
        assertTrue(
            "Extended canonical overlays missing from OverlayRegistry.CONCRETE_ENTRIES: $missingExtended",
            missingExtended.isEmpty(),
        )
        val issues = validateCatalogConcreteArchetypeParity(
            catalogEntries = OverlayRegistry.CATALOG_ENTRIES,
            concreteEntries = OverlayRegistry.CONCRETE_ENTRIES,
        )
        assertTrue(
            "Canonical overlay archetype parity failures (${issues.size}):\n${issues.joinToString("\n")}",
            issues.isEmpty(),
        )
    }

    @Test
    fun catalogConcreteArchetypeParityGuardRejectsMismatch() {
        val sampleCatalog = requireNotNull(OverlayRegistry.CATALOG_BY_SURFACE_ID["shared_media_sheet"])
        val sampleConcrete = requireNotNull(
            OverlayRegistry.CONCRETE_ENTRIES.firstOrNull { it.surfaceId == sampleCatalog.surfaceId },
        )
        val mismatchedArchetype = OverlayArchetype.entries.first { it != sampleCatalog.archetype }
        val issues = validateCatalogConcreteArchetypeParity(
            catalogEntries = listOf(sampleCatalog),
            concreteEntries = listOf(sampleConcrete.copy(archetype = mismatchedArchetype)),
        )
        assertTrue(
            "Expected archetype mismatch between CATALOG_ENTRIES and CONCRETE_ENTRIES to fail parity check, got: $issues",
            issues.any {
                it.contains(sampleCatalog.catalogId) &&
                    it.contains(sampleCatalog.archetype.name) &&
                    it.contains(mismatchedArchetype.name)
            },
        )
    }

    private fun evaluateConcreteOverlayCoverage(
        allMatchedPaths: Set<String>,
        registeredConcretePaths: Set<String>,
        coordinatorHostPaths: Set<String> = COORDINATOR_HOST_PATHS,
        sharedShellPrimitivePaths: Set<String> = SHARED_SHELL_PRIMITIVE_PATHS,
        viewportCanvasExemptionPaths: Set<String> = VIEWPORT_CANVAS_EXEMPTION_PATHS,
    ): List<String> {
        val diagnostics = mutableListOf<String>()

        val staleCoordinatorHosts = coordinatorHostPaths - allMatchedPaths
        if (staleCoordinatorHosts.isNotEmpty()) {
            diagnostics += "Coordinator host paths no longer exist or no longer match " +
                "CONCRETE_OVERLAY_FILENAME_REGEX (${staleCoordinatorHosts.size}): $staleCoordinatorHosts"
        }

        val stalePrimitives = sharedShellPrimitivePaths - allMatchedPaths
        if (stalePrimitives.isNotEmpty()) {
            diagnostics += "Shared shell primitive paths no longer exist or no longer match " +
                "CONCRETE_OVERLAY_FILENAME_REGEX (${stalePrimitives.size}): $stalePrimitives"
        }

        val staleViewportCanvasExemptions = viewportCanvasExemptionPaths - allMatchedPaths
        if (staleViewportCanvasExemptions.isNotEmpty()) {
            diagnostics += "Viewport-canvas exemption paths no longer exist or no longer match " +
                "CONCRETE_OVERLAY_FILENAME_REGEX (${staleViewportCanvasExemptions.size}): " +
                "$staleViewportCanvasExemptions"
        }

        val coordinatorPrimitiveOverlap = coordinatorHostPaths.intersect(sharedShellPrimitivePaths)
        if (coordinatorPrimitiveOverlap.isNotEmpty()) {
            diagnostics += "COORDINATOR_HOST_PATHS and SHARED_SHELL_PRIMITIVE_PATHS must not overlap: " +
                "$coordinatorPrimitiveOverlap"
        }

        val coordinatorCanvasOverlap = coordinatorHostPaths.intersect(viewportCanvasExemptionPaths)
        if (coordinatorCanvasOverlap.isNotEmpty()) {
            diagnostics += "COORDINATOR_HOST_PATHS and VIEWPORT_CANVAS_EXEMPTION_PATHS must not overlap: " +
                "$coordinatorCanvasOverlap"
        }

        val primitiveCanvasOverlap = sharedShellPrimitivePaths.intersect(viewportCanvasExemptionPaths)
        if (primitiveCanvasOverlap.isNotEmpty()) {
            diagnostics += "SHARED_SHELL_PRIMITIVE_PATHS and VIEWPORT_CANVAS_EXEMPTION_PATHS must not overlap: " +
                "$primitiveCanvasOverlap"
        }

        val discoveredFiles = allMatchedPaths
            .filterNot { relativePath ->
                relativePath in sharedShellPrimitivePaths ||
                    relativePath in coordinatorHostPaths ||
                    relativePath in viewportCanvasExemptionPaths
            }
            .toSet()

        val missingFiles = (discoveredFiles - registeredConcretePaths).sorted()
        val staleEntries = (registeredConcretePaths - discoveredFiles).sorted()
        if (missingFiles.isNotEmpty() || staleEntries.isNotEmpty()) {
            diagnostics += "Concrete overlay files missing from OverlayRegistry.CONCRETE_ENTRIES " +
                "(${missingFiles.size}): $missingFiles\nStale entries no longer on disk " +
                "(${staleEntries.size}): $staleEntries"
        }

        return diagnostics
    }

    @Test
    fun allConcreteOverlayFilesAreRegisteredInOverlayRegistry() {
        val uiRoots = resolveUiSourceRoots()
        val allMatchedPaths = uiRoots.flatMap { uiRoot ->
            uiRoot.walkTopDown()
                .filter { file -> file.isFile && CONCRETE_OVERLAY_FILENAME_REGEX.matches(file.name) }
                .map { file -> file.relativeTo(uiRoot).invariantSeparatorsPath }
                .toList()
        }.sorted().toSet()

        assertTrue(
            "Expected concrete overlay files under manifest UI source roots",
            allMatchedPaths.isNotEmpty(),
        )

        val standaloneEntries = OverlayRegistry.CONCRETE_ENTRIES.filter { it.composableSymbol == null }
        val standalonePaths = standaloneEntries.map { it.relativeFilePath }
        assertEquals(
            "Duplicate relativeFilePath entries detected among standalone entries in OverlayRegistry.CONCRETE_ENTRIES",
            standalonePaths.size,
            standalonePaths.toSet().size,
        )

        val registeredConcretePaths = OverlayRegistry.CONCRETE_ENTRIES
            .filter { entry -> CONCRETE_OVERLAY_FILENAME_REGEX.matches(File(entry.relativeFilePath).name) }
            .map { it.relativeFilePath }
            .toSet()

        val coverageDiagnostics = evaluateConcreteOverlayCoverage(
            allMatchedPaths = allMatchedPaths,
            registeredConcretePaths = registeredConcretePaths,
        )
        assertTrue(
            coverageDiagnostics.joinToString("\n"),
            coverageDiagnostics.isEmpty(),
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
    fun concreteOverlayGuardRejectsUnregisteredOverlayAndStaleViewportCanvasExemption() {
        assertTrue(
            "CONCRETE_OVERLAY_FILENAME_REGEX must match *Overlay.kt files",
            CONCRETE_OVERLAY_FILENAME_REGEX.matches("SampleHudBannerOverlay.kt"),
        )
        assertTrue(
            "CONCRETE_OVERLAY_FILENAME_REGEX must match *Overlays.kt files",
            CONCRETE_OVERLAY_FILENAME_REGEX.matches("SampleHudOverlays.kt"),
        )

        val missingDiagnostics = evaluateConcreteOverlayCoverage(
            allMatchedPaths = setOf(
                "SampleHudBannerOverlay.kt",
                "SampleHudOverlays.kt",
                "SampleCanvasOverlay.kt",
            ),
            registeredConcretePaths = emptySet(),
            coordinatorHostPaths = emptySet(),
            sharedShellPrimitivePaths = emptySet(),
            viewportCanvasExemptionPaths = setOf("SampleCanvasOverlay.kt"),
        )
        assertTrue(
            "Expected unregistered *Overlay.kt and *Overlays.kt files to fail completeness check; got: $missingDiagnostics",
            missingDiagnostics.any {
                it.contains("SampleHudBannerOverlay.kt") && it.contains("SampleHudOverlays.kt")
            },
        )

        val staleCanvasDiagnostics = evaluateConcreteOverlayCoverage(
            allMatchedPaths = setOf("SampleHudBannerOverlay.kt"),
            registeredConcretePaths = setOf("SampleHudBannerOverlay.kt"),
            coordinatorHostPaths = emptySet(),
            sharedShellPrimitivePaths = emptySet(),
            viewportCanvasExemptionPaths = setOf("DeletedCanvasOverlay.kt"),
        )
        assertTrue(
            "Expected stale viewport-canvas exemption path to fail completeness check; got: $staleCanvasDiagnostics",
            staleCanvasDiagnostics.any { it.contains("DeletedCanvasOverlay.kt") },
        )

        val overlapDiagnostics = evaluateConcreteOverlayCoverage(
            allMatchedPaths = setOf("SharedCanvasHost.kt"),
            registeredConcretePaths = emptySet(),
            coordinatorHostPaths = setOf("SharedCanvasHost.kt"),
            sharedShellPrimitivePaths = emptySet(),
            viewportCanvasExemptionPaths = setOf("SharedCanvasHost.kt"),
        )
        assertTrue(
            "Expected overlapping coordinator and viewport-canvas exemptions to fail completeness check; got: $overlapDiagnostics",
            overlapDiagnostics.any { it.contains("SharedCanvasHost.kt") && it.contains("must not overlap") },
        )
    }

    @Test
    fun allEmbeddedOverlaysInUiFilesAreRegisteredInOverlayRegistry() {
        val uiRoots = resolveUiSourceRoots()
        val discoveredEmbedded = EmbeddedOverlayScanner.scanDirectories(uiRoots)
            .filterNot { item -> CONCRETE_OVERLAY_FILENAME_REGEX.matches(File(item.relativeFilePath).name) }
        assertTrue(
            "Expected embedded modal overlays inside UI `.kt` files under manifest UI source roots",
            discoveredEmbedded.isNotEmpty(),
        )

        val standaloneRegisteredPaths = OverlayRegistry.CONCRETE_ENTRIES
            .filter { it.composableSymbol == null }
            .mapTo(hashSetOf()) { it.relativeFilePath }

        val discoveredMultiOverlay = EmbeddedOverlayScanner.scanDirectories(
            uiRoots = uiRoots,
            fileSuffixes = EmbeddedOverlayScanner.MULTI_OVERLAY_FILE_SUFFIXES,
        )
            .filterNot { item ->
                item.relativeFilePath in SHARED_SHELL_PRIMITIVE_PATHS ||
                    item.relativeFilePath in COORDINATOR_HOST_PATHS
            }
            .groupBy { it.relativeFilePath }
            .filter { (relativePath, overlays) ->
                overlays.size > 1 || relativePath !in standaloneRegisteredPaths
            }
            .values
            .flatten()

        val discoveredUnexemptedHosts = EmbeddedOverlayScanner.scanDirectories(
            uiRoots = uiRoots,
            fileSuffixes = UNEXEMPTED_HOST_FILE_SUFFIXES,
        )
            .filterNot { item ->
                item.relativeFilePath in SHARED_SHELL_PRIMITIVE_PATHS ||
                    item.relativeFilePath in COORDINATOR_HOST_PATHS
            }

        val singularOverlayScan = collectSecondaryModalsFromSingularOverlayFiles(
            uiRoots = uiRoots,
            primarySymbolOverrides = SINGULAR_OVERLAY_PRIMARY_SYMBOL_OVERRIDES,
        )
        assertTrue(
            "Stale or invalid SINGULAR_OVERLAY_PRIMARY_SYMBOL_OVERRIDES entries:\n" +
                singularOverlayScan.overrideDiagnostics.joinToString("\n"),
            singularOverlayScan.overrideDiagnostics.isEmpty(),
        )

        val discovered = discoveredEmbedded +
            discoveredMultiOverlay +
            discoveredUnexemptedHosts +
            singularOverlayScan.secondaryModals

        val registeredEmbedded = OverlayRegistry.CONCRETE_ENTRIES.filter { it.composableSymbol != null }
        val registeredUniqueKeys = registeredEmbedded.map { it.uniqueRegistrationKey }
        assertEquals(
            "Duplicate embedded overlay entries detected in OverlayRegistry.CONCRETE_ENTRIES",
            registeredUniqueKeys.size,
            registeredUniqueKeys.toSet().size,
        )
        val registeredKeys = registeredEmbedded.map { it.registryKey }

        for (nonModalKey in MULTI_OVERLAY_NON_MODAL_KEYS) {
            assertTrue(
                "Expected multi-overlay HUD composable '$nonModalKey' to be registered in OverlayRegistry.CONCRETE_ENTRIES",
                nonModalKey in registeredKeys,
            )
        }

        val diagnostics = evaluateEmbeddedOverlayCoverage(
            discovered = discovered,
            registeredKeys = registeredKeys.toSet() - MULTI_OVERLAY_NON_MODAL_KEYS,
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
        assertTrue(
            "Expected 'ChatLogHistorySheet.kt' to be registered in OverlayRegistry.CONCRETE_ENTRIES",
            OverlayRegistry.CONCRETE_ENTRIES.any { it.relativeFilePath == "ChatLogHistorySheet.kt" },
        )
    }

    @Test
    fun embeddedOverlayScannerDetectsTabAndScreenDirectoryFilesAndMissingDiagnostics() {
        val tempRoot = Files.createTempDirectory("embedded-overlay-scanner-test").toFile()
        try {
            File(tempRoot, "SampleFeatureTab.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleTabEditDialog() {
                    ThemedDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleFeatureScreen.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleScreenConfirmSheet() {
                    ThemedBottomSheet(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleSettingsSection.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleSectionResetControls() {
                    ConfirmDestructiveDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleWorkspacePanels.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SamplePanelsQuickSheet() {
                    ThemedBottomSheet(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleShieldOverlays.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleShieldSheet() {
                    ThemedBottomSheet(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleDetailSections.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleDetailConfirmDialog() {
                    ThemedDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleModalComponents.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleRecoveryModal() {
                    ThemedDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SamplePromoCards.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleCardFeeDialog() {
                    ThemedDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleSearchPanel.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleSearchPanel() {
                    ThemedBottomSheet(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleThemePicker.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleThemePickerSheet() {
                    ThemedBottomSheet(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleDatePickers.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleDatePickerRow() {
                    ThemedDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleEstateTabs.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleEstateTabs() {
                    ConfirmDestructiveDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleOutfitsSubView.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleSubViewDialogs() {
                    ThemedDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleRichContent.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleRichActionSheet() {
                    ThemedBottomSheet(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleCautionModals.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun FirstCautionModal() {
                    ThemedDialog(onDismissRequest = {}) {}
                }

                @Composable
                internal fun SecondCautionModal() {
                    ThemedDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleSupportHelper.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun SampleSupportDialog() {
                    ThemedDialog(onDismissRequest = {}) {}
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "PlainFormattingHelper.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun PlainLabelHelper() {
                    Text("Not an overlay")
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )

            val discovered = EmbeddedOverlayScanner.scanDirectory(tempRoot)
            assertEquals(
                listOf(
                    "SampleCautionModals.kt#FirstCautionModal",
                    "SampleCautionModals.kt#SecondCautionModal",
                    "SampleDatePickers.kt#SampleDatePickerRow",
                    "SampleDetailSections.kt#SampleDetailConfirmDialog",
                    "SampleEstateTabs.kt#SampleEstateTabs",
                    "SampleFeatureScreen.kt#SampleScreenConfirmSheet",
                    "SampleFeatureTab.kt#SampleTabEditDialog",
                    "SampleModalComponents.kt#SampleRecoveryModal",
                    "SampleOutfitsSubView.kt#SampleSubViewDialogs",
                    "SamplePromoCards.kt#SampleCardFeeDialog",
                    "SampleRichContent.kt#SampleRichActionSheet",
                    "SampleSearchPanel.kt#SampleSearchPanel",
                    "SampleSettingsSection.kt#SampleSectionResetControls",
                    "SampleShieldOverlays.kt#SampleShieldSheet",
                    "SampleSupportHelper.kt#SampleSupportDialog",
                    "SampleThemePicker.kt#SampleThemePickerSheet",
                    "SampleWorkspacePanels.kt#SamplePanelsQuickSheet",
                ),
                discovered.map { it.key },
            )
            val discoveredModals = EmbeddedOverlayScanner.scanDirectory(
                uiRoot = tempRoot,
                fileSuffixes = EmbeddedOverlayScanner.MULTI_OVERLAY_FILE_SUFFIXES,
            )
            assertEquals(
                listOf(
                    "SampleCautionModals.kt#FirstCautionModal",
                    "SampleCautionModals.kt#SecondCautionModal",
                    "SampleShieldOverlays.kt#SampleShieldSheet",
                ),
                discoveredModals.map { it.key },
            )
            val sectionMatch = discovered.first { it.key == "SampleSettingsSection.kt#SampleSectionResetControls" }
            assertTrue(
                "Expected ConfirmDestructiveDialog match reason; got: ${sectionMatch.matchReasons}",
                "ConfirmDestructiveDialog" in sectionMatch.matchReasons,
            )

            val missingDiagnostics = evaluateEmbeddedOverlayCoverage(
                discovered = discovered,
                registeredKeys = emptySet(),
                allowlist = emptyMap(),
            )
            assertEquals(1, missingDiagnostics.size)
            val report = missingDiagnostics.single()
            assertTrue(
                "Expected missing diagnostic to name SampleFeatureTab.kt#SampleTabEditDialog; got: $report",
                report.contains("SampleFeatureTab.kt") && report.contains("SampleTabEditDialog"),
            )
            assertTrue(
                "Expected missing diagnostic to name SampleFeatureScreen.kt#SampleScreenConfirmSheet; got: $report",
                report.contains("SampleFeatureScreen.kt") && report.contains("SampleScreenConfirmSheet"),
            )
        } finally {
            tempRoot.deleteRecursively()
        }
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

    @Test
    fun singularOverlayScannerDetectsSecondaryModalsAndRejectsStalePrimaryOverrides() {
        val tempRoot = Files.createTempDirectory("singular-overlay-completeness-test").toFile()
        try {
            File(tempRoot, "SampleFeatureSheet.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                fun SampleFeatureSheet() {
                    ThemedBottomSheet(onDismissRequest = {}) {}
                }

                @Composable
                private fun SampleFeatureFeeDialog() {
                    ThemedAlertDialog(onDismissRequest = {}, confirmButton = {})
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            File(tempRoot, "SampleHudOverlay.kt").writeText(
                """
                package app.linkpoint.viewer.ui

                @Composable
                internal fun WorldScreenState.SampleHudOverlay() {
                    // HUD chrome
                }

                @Composable
                internal inline fun SampleHudMacroDialog() {
                    AlertDialog(onDismissRequest = {}, confirmButton = {})
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )

            val scan = collectSecondaryModalsFromSingularOverlayFiles(
                uiRoots = listOf(tempRoot),
                primarySymbolOverrides = emptyMap(),
            )
            assertTrue(
                "Expected no override diagnostics, got: ${scan.overrideDiagnostics}",
                scan.overrideDiagnostics.isEmpty(),
            )
            assertEquals(
                listOf(
                    "SampleFeatureSheet.kt#SampleFeatureFeeDialog",
                    "SampleHudOverlay.kt#SampleHudMacroDialog",
                ),
                scan.secondaryModals.map { it.key },
            )

            val staleScan = collectSecondaryModalsFromSingularOverlayFiles(
                uiRoots = listOf(tempRoot),
                primarySymbolOverrides = mapOf("DeletedSheet.kt" to "DeletedBottomSheet"),
            )
            assertTrue(
                "Expected stale primary symbol override diagnostic, got: ${staleScan.overrideDiagnostics}",
                staleScan.overrideDiagnostics.any { it.contains("DeletedSheet.kt") },
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private data class SingularOverlayScanResult(
        val secondaryModals: List<EmbeddedOverlayScanner.DiscoveredEmbeddedOverlay>,
        val overrideDiagnostics: List<String>,
    )

    private fun collectSecondaryModalsFromSingularOverlayFiles(
        uiRoots: List<File>,
        primarySymbolOverrides: Map<String, String>,
    ): SingularOverlayScanResult {
        val grouped = EmbeddedOverlayScanner.scanDirectories(
            uiRoots = uiRoots,
            fileSuffixes = EmbeddedOverlayScanner.SINGULAR_OVERLAY_FILE_SUFFIXES,
        )
            .filterNot { item ->
                item.relativeFilePath in SHARED_SHELL_PRIMITIVE_PATHS ||
                    item.relativeFilePath in COORDINATOR_HOST_PATHS ||
                    item.relativeFilePath in VIEWPORT_CANVAS_EXEMPTION_PATHS
            }
            .groupBy { it.relativeFilePath }

        val overrideDiagnostics = mutableListOf<String>()
        for ((path, expectedPrimarySymbol) in primarySymbolOverrides.toSortedMap()) {
            val discoveredInFile = grouped[path]
            when {
                discoveredInFile == null || discoveredInFile.size <= 1 -> {
                    overrideDiagnostics += "Stale SINGULAR_OVERLAY_PRIMARY_SYMBOL_OVERRIDES entry '$path': " +
                        "file no longer has multiple discovered modal composables."
                }

                discoveredInFile.none { it.composableSymbol == expectedPrimarySymbol } -> {
                    overrideDiagnostics += "Invalid SINGULAR_OVERLAY_PRIMARY_SYMBOL_OVERRIDES entry '$path': " +
                        "symbol '$expectedPrimarySymbol' not found among ${discoveredInFile.map { it.composableSymbol }}"
                }

                File(path).nameWithoutExtension == expectedPrimarySymbol -> {
                    overrideDiagnostics += "Redundant SINGULAR_OVERLAY_PRIMARY_SYMBOL_OVERRIDES entry '$path': " +
                        "symbol matches filename stem '$expectedPrimarySymbol'."
                }
            }
        }

        val secondaryModals = grouped.entries
            .sortedBy { it.key }
            .flatMap { (relativePath, overlays) ->
                val fileName = File(relativePath).name
                if (fileName.endsWith("Overlay.kt")) {
                    overlays
                } else if (overlays.size > 1) {
                    val primarySymbol = primarySymbolOverrides[relativePath]
                        ?: File(relativePath).nameWithoutExtension
                    overlays.filterNot { it.composableSymbol == primarySymbol }
                } else {
                    emptyList()
                }
            }

        return SingularOverlayScanResult(
            secondaryModals = secondaryModals,
            overrideDiagnostics = overrideDiagnostics,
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
            diagnostics += "Stale EMBEDDED_OVERLAY_HELPER_ALLOWLIST entries no longer discovered in scanned UI files " +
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
            diagnostics += "Embedded modal composables in UI `.kt` or multi-overlay " +
                "*Sheets.kt/*Dialogs.kt/*Modals.kt/*Drawers.kt/*Overlays.kt files missing from " +
                "OverlayRegistry.CONCRETE_ENTRIES (${missingEmbedded.size}):\n$details\n" +
                "Register each user-facing overlay in OverlayRegistryConcreteEntries.kt / " +
                "OverlayRegistryEmbeddedEntries.kt or document non-standalone internal helpers in " +
                "EMBEDDED_OVERLAY_HELPER_ALLOWLIST."
        }

        val staleRegistered = (registeredKeys - expectedRegisteredKeys).sorted()
        if (staleRegistered.isNotEmpty()) {
            diagnostics += "Stale embedded overlay entries in OverlayRegistry.CONCRETE_ENTRIES no longer " +
                "found in scanned UI files (${staleRegistered.size}): $staleRegistered"
        }

        return diagnostics
    }

    @Test
    fun mirroredOverlayAllowlistEnforcesFileLevelParityAndStaleEntries() {
        val resourceStream = requireNotNull(
            javaClass.classLoader?.getResourceAsStream(OVERLAY_ALLOWLIST_RESOURCE_PATH),
        ) {
            "Missing mirrored overlay allowlist resource at $OVERLAY_ALLOWLIST_RESOURCE_PATH"
        }
        val allowlistRoot = Json.parseToJsonElement(
            resourceStream.use { it.readBytes().decodeToString() },
        ).jsonObject
        assertTrue(
            "Expected mirrored android-overlay-allowlist.json to declare viewportAndHudPrimitives",
            allowlistRoot["viewportAndHudPrimitives"] != null,
        )
        assertTrue(
            "Expected mirrored android-overlay-allowlist.json to declare legacyNonArchetypeOverlays",
            allowlistRoot["legacyNonArchetypeOverlays"] != null,
        )
        assertTrue(
            "Expected mirrored android-overlay-allowlist.json to declare legacyArchetypeExemptions",
            allowlistRoot["legacyArchetypeExemptions"] != null,
        )

        val violations = OverlayAllowlistScanner.validateLiveRepository(
            repoRoot = UiSourceRootManifest.resolveRepoRoot(),
        )
        assertTrue(
            "Overlay allowlist parity violations (${violations.size}):\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun overlayAllowlistGuardRejectsUnallowlistedDuplicatesMissingAndStaleEntries() {
        val appUi = "app/src/main/kotlin/app/linkpoint/viewer/ui"
        val worldToolsUi = "feature-world-tools/src/main/kotlin/app/linkpoint/viewer/ui"

        val baseSources = mapOf(
            "$appUi/qr/QrPairingSheet.kt" to """
                @Composable fun QrPairingSheet() {
                    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CONTENT_READER) {}
                }
            """.trimIndent(),
            "$appUi/qr/ResidentPassSheet.kt" to """
                @Composable fun ResidentPassSheet() {
                    QrPairingSheet()
                }
            """.trimIndent(),
            "$appUi/LegacyNoticeDialog.kt" to """
                @Composable fun LegacyNoticeDialog() {
                    LegacyNoticeContent(picker = { QrPairingSheet() })
                }
            """.trimIndent(),
            "$appUi/ViewportHudOverlay.kt" to "@Composable fun ViewportHudOverlay() {}",
            "$worldToolsUi/ScriptDebugConsoleSheet.kt" to "@Composable fun ScriptDebugConsoleSheet() {}",
            "$worldToolsUi/LegacyWorldToolSheet.kt" to "@Composable fun LegacyWorldToolSheet() {}",
        )
        val baseCatalog = Json.parseToJsonElement(
            """
            {
              "androidOverlays": [
                {"id": "qr-pairing-sheet", "androidSource": "QrPairingSheet.kt"},
                {"id": "resident-pass-sheet", "androidSource": "ResidentPassSheet.kt"},
                {"id": "script-debug-console-sheet", "androidSource": "ScriptDebugConsoleSheet.kt"}
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val baseAllowlist = Json.parseToJsonElement(
            """
            {
              "viewportAndHudPrimitives": [
                {"androidSource": "ViewportHudOverlay.kt", "reason": "HUD primitive"}
              ],
              "legacyNonArchetypeOverlays": [
                {"androidSource": "LegacyNoticeDialog.kt", "reason": "Legacy dialog"}
              ],
              "legacyArchetypeExemptions": [
                {"androidSource": "ScriptDebugConsoleSheet.kt", "reason": "Pending migration"}
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val baseFeatureAllowlist = Json.parseToJsonElement(
            """
            {
              "viewportAndHudPrimitives": [],
              "legacyNonArchetypeOverlays": [
                {
                  "androidSource": "LegacyWorldToolSheet.kt",
                  "repoPath": "$worldToolsUi/LegacyWorldToolSheet.kt",
                  "reason": "Pre-existing feature module overlay"
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val cleanViolations = OverlayAllowlistScanner.findViolations(
            viewerUiSources = baseSources,
            screenCatalog = baseCatalog,
            overlayAllowlist = baseAllowlist,
            featureModuleAllowlist = baseFeatureAllowlist,
        )
        assertTrue("Expected clean fixture to pass, got: $cleanViolations", cleanViolations.isEmpty())

        // 1. Un-allowlisted non-archetype overlays in app/ and feature-world-tools/ must fail.
        val unallowlistedViolations = OverlayAllowlistScanner.findViolations(
            viewerUiSources = baseSources + mapOf(
                "$appUi/SneakyNewSheet.kt" to "@Composable fun SneakyNewSheet() { ThemedDialog {} }",
                "$worldToolsUi/SneakyFeatureDialog.kt" to "@Composable fun SneakyFeatureDialog() { ThemedDialog {} }",
            ),
            screenCatalog = baseCatalog,
            overlayAllowlist = baseAllowlist,
            featureModuleAllowlist = baseFeatureAllowlist,
        )
        assertTrue(
            "Expected un-allowlisted app overlay to fail: $unallowlistedViolations",
            unallowlistedViolations.any { it.contains("SneakyNewSheet.kt") && it.contains("un-allowlisted") },
        )
        assertTrue(
            "Expected un-allowlisted feature-module overlay to fail: $unallowlistedViolations",
            unallowlistedViolations.any { it.contains("SneakyFeatureDialog.kt") && it.contains("un-allowlisted") },
        )

        // 2. Duplicate entry across screen-catalog.json and android-overlay-allowlist.json must fail.
        val duplicateAllowlist = Json.parseToJsonElement(
            """
            {
              "viewportAndHudPrimitives": [
                {"androidSource": "ViewportHudOverlay.kt", "reason": "HUD primitive"}
              ],
              "legacyNonArchetypeOverlays": [
                {"androidSource": "LegacyNoticeDialog.kt", "reason": "Legacy dialog"},
                {"androidSource": "ResidentPassSheet.kt", "reason": "Duplicate"}
              ],
              "legacyArchetypeExemptions": [
                {"androidSource": "ScriptDebugConsoleSheet.kt", "reason": "Pending migration"}
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val duplicateViolations = OverlayAllowlistScanner.findViolations(
            viewerUiSources = baseSources,
            screenCatalog = baseCatalog,
            overlayAllowlist = duplicateAllowlist,
            featureModuleAllowlist = baseFeatureAllowlist,
        )
        assertTrue(
            "Expected duplicate catalog/allowlist entry to fail: $duplicateViolations",
            duplicateViolations.any { it.contains("ResidentPassSheet.kt") && it.contains("both") },
        )

        // 3. Missing allowlist file must fail.
        val missingAllowlist = Json.parseToJsonElement(
            """
            {
              "viewportAndHudPrimitives": [
                {"androidSource": "ViewportHudOverlay.kt", "reason": "HUD primitive"}
              ],
              "legacyNonArchetypeOverlays": [
                {"androidSource": "LegacyNoticeDialog.kt", "reason": "Legacy dialog"},
                {"androidSource": "DeletedOverlayDialog.kt", "reason": "Deleted"}
              ],
              "legacyArchetypeExemptions": [
                {"androidSource": "ScriptDebugConsoleSheet.kt", "reason": "Pending migration"}
              ]
            }
            """.trimIndent(),
        ).jsonObject
        val missingViolations = OverlayAllowlistScanner.findViolations(
            viewerUiSources = baseSources,
            screenCatalog = baseCatalog,
            overlayAllowlist = missingAllowlist,
            featureModuleAllowlist = baseFeatureAllowlist,
        )
        assertTrue(
            "Expected missing allowlist file to fail: $missingViolations",
            missingViolations.any { it.contains("DeletedOverlayDialog.kt") && it.contains("not found") },
        )

        // 4. Stale legacyNonArchetypeOverlays and legacyArchetypeExemptions entries must fail.
        val migratedSources = baseSources + mapOf(
            "$appUi/LegacyNoticeDialog.kt" to """
                @Composable fun LegacyNoticeDialog() {
                    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.CONTENT_READER) {}
                }
            """.trimIndent(),
            "$worldToolsUi/ScriptDebugConsoleSheet.kt" to """
                @Composable fun ScriptDebugConsoleSheet() {
                    ThemedBottomSheet(archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER) {}
                }
            """.trimIndent(),
        )
        val staleViolations = OverlayAllowlistScanner.findViolations(
            viewerUiSources = migratedSources,
            screenCatalog = baseCatalog,
            overlayAllowlist = baseAllowlist,
            featureModuleAllowlist = baseFeatureAllowlist,
        )
        assertTrue(
            "Expected stale legacyNonArchetypeOverlays entry to fail: $staleViolations",
            staleViolations.any { it.contains("LegacyNoticeDialog.kt") && it.contains("stale legacyNonArchetypeOverlays") },
        )
        assertTrue(
            "Expected stale legacyArchetypeExemptions entry to fail: $staleViolations",
            staleViolations.any { it.contains("ScriptDebugConsoleSheet.kt") && it.contains("stale legacyArchetypeExemptions") },
        )
    }

    private fun resolveUiSourceRoots(): List<File> = UiSourceRootManifest.resolveViewerUiDirs()

    private companion object {
        const val CATALOG_RESOURCE_PATH = "screen-catalog.json"
        const val OVERLAY_ALLOWLIST_RESOURCE_PATH = "android-overlay-allowlist.json"
        val SURFACE_ID_REGEX = Regex("^[a-z0-9_]+$")
        val CONCRETE_OVERLAY_FILENAME_REGEX = Regex(
            ".*((Dialog|Dialogs|Sheet|Sheets|Modal|Modals|Drawer|Drawers)(Host)?|Overlay|Overlays|Deck)\\.kt$",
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

        val UNEXEMPTED_HOST_FILE_SUFFIXES: Set<String> = setOf(
            "DialogsHost.kt",
            "ModalsHost.kt",
        )

        /**
         * Multi-overlay coordinator hosts that orchestrate state and dispatch to individual
         * concrete overlay files already registered in [OverlayRegistry.CONCRETE_ENTRIES].
         * Fails CI if any coordinator host is removed or renamed without updating this set.
         */
        val COORDINATOR_HOST_PATHS: Set<String> = setOf(
            "AreaSearchDialogsHost.kt",
            "InventoryContextualActionSheetHost.kt",
            "InventoryHygieneSheetHost.kt",
            "SystemDialogSheetHost.kt",
            "WorldActionSheetDialogs.kt",
            "WorldOverlaySheetHost.kt",
        )

        /**
         * Non-interactive 3D viewport projection and canvas-only overlays that draw reticles,
         * marquee boxes, projected world labels, gizmos, or pass-through camera overlays without
         * standalone interactive UI surfaces.
         * Fails CI if any listed file is renamed or deleted, or overlaps with another exclusion set.
         */
        val VIEWPORT_CANVAS_EXEMPTION_PATHS: Set<String> = setOf(
            "BuildMarqueeOverlay.kt",
            "ProjectedLookAtCrosshairOverlay.kt",
            "ProjectedPointAtBeamOverlay.kt",
            "ProjectedWorldLabelOverlay.kt",
            "StylusHoverReticleOverlay.kt",
            "ViewportGizmoOverlay.kt",
            "ViewportHoverTooltipOverlay.kt",
            "WorldPhototoolsOverlay.kt",
        )

        /**
         * Non-modal HUD composables registered from multi-overlay `*Overlays.kt` files that are
         * verified directly by [OverlayFormFactorMatrixComposeRobolectricTest] rather than matched
         * by [EmbeddedOverlayScanner]'s modal-shell suffix scan.
         */
        val MULTI_OVERLAY_NON_MODAL_KEYS: Set<String> = setOf(
            "GriefGuardOverlays.kt#GriefGuardHudBanner",
            "McpHudOverlays.kt#McpHudKillSwitchChip",
            "McpHudOverlays.kt#McpApprovalOverlayCard",
            "SystemDialogRestartAndAlertSheets.kt#RegionRestartEvacuationSheet",
        )

        val REQUIRED_EMBEDDED_OVERLAY_KEYS: Set<String> = setOf(
            "RoleplayStudioUi.kt#PersonaStudioSheet",
            "EstatePathfindingTab.kt#PathfindingLinksetEditDialog",
            "EstatePathfindingTab.kt#PathfindingTerrainWalkabilityDialog",
            "SpatialPinSheets.kt#SpatialPinDetailSheet",
            "SpatialPinSheets.kt#SpatialPinEditorSheet",
            "SpatialPinSheets.kt#UriSpatialPinImportSheet",
            "SystemDialogRestartAndAlertSheets.kt#RegionRestartEvacuationSheet",
            "InventoryModalsHost.kt#InventoryOrganizeDialogsHost",
            "InventoryModalsHost.kt#InventoryPreviewAndEditorModalsHost",
            "InventoryModalsHost.kt#InventoryCreateFolderFromSelectionDialog",
            "InventoryModalsHost.kt#InventoryUngroupFolderDialog",
            "GroupsListAndDialogsHost.kt#GroupsDialogsHost",
            "LandmarkDialogs.kt#LandmarkDialogsHost",
        )

        /**
         * Explicit map of singular multi-modal overlay files whose primary standalone composable
         * name differs from the filename stem, so secondary modals in the same file are scanned
         * without duplicating the already-registered standalone file entry.
         * Fails CI if any entry becomes stale, redundant, or names a missing symbol.
         */
        val SINGULAR_OVERLAY_PRIMARY_SYMBOL_OVERRIDES: Map<String, String> = mapOf(
            "AltMonitorSheet.kt" to "AltMonitorBottomSheet",
            "EventReminderDialog.kt" to "EventReminderPickerDialog",
            "ShoppingWishlistDrawer.kt" to "ShoppingWishlistDrawerHost",
        )

        /**
         * Explicit allowlist of internal helper composables inside UI `.kt`, multi-overlay
         * `*Sheets.kt` / `*Dialogs.kt` / `*Modals.kt` / `*Drawers.kt` / `*Overlays.kt`, and
         * singular `*Sheet.kt` / `*Dialog.kt` / `*Modal.kt` / `*Drawer.kt` / `*Overlay.kt` files
         * that are not standalone user-facing overlays (for example, screen/tab roots with inline
         * dialogs, list-item cards with an inline detail dialog, private inline sub-dialogs,
         * shared component primitives, or thin host-state wrappers around an already-registered
         * overlay).
         * Fails CI if any allowlist entry becomes stale or overlaps with a registered overlay.
         */
        val EMBEDDED_OVERLAY_HELPER_ALLOWLIST: Map<String, String> = mapOf(
            "BugReportUi.kt#BugReportCard" to
                "Private list-item card helper that opens an inline detail ThemedDialog on click.",
            "ContactSetsUi.kt#ContactSetsManagerContent" to
                "Internal sheet body helper rendered inside ContactSetsManagerSheet with a create/edit ThemedDialog.",
            "HostTeleportPromptDispatcher.kt#HostTeleportMessageDialog" to
                "Thin ViewerHost state adapter delegating directly to TeleportMessageDialog.",
            "AppearanceEditorSections.kt#AppearanceEditorDialogs" to
                "Internal dialog host composable hosting inline confirmation ThemedDialog prompts; covered via OutfitsAppearanceScreen.",
            "AutoReplaceSettingsScreen.kt#AutoReplaceDeleteListDialog" to
                "Private inline confirmation dialog helper scoped to AutoReplaceSettingsScreen.",
            "AutoReplaceSettingsScreen.kt#NewAutoReplaceListDialog" to
                "Private inline list-creation dialog helper scoped to AutoReplaceSettingsScreen.",
            "AutoReplaceSettingsScreen.kt#AutoReplaceEntryEditorDialog" to
                "Private inline entry-editor dialog helper scoped to AutoReplaceSettingsScreen.",
            "AvatarRenderSettingsScreen.kt#AvatarRenderSettingsScreen" to
                "Screen root composable with inline reset/preset ThemedDialog; covered via screen matrix.",
            "BlockedListScreen.kt#AddBlockDialog" to
                "Private inline resident/object block entry dialog helper scoped to BlockedListScreen.",
            "BuildStudioContentsTab.kt#BuildStudioBulkScriptConfirmDialog" to
                "Private inline bulk-script confirmation dialog helper scoped to BuildStudioContentsTab.",
            "BuildStudioContentsTab.kt#BuildStudioPreflightFixAllDialog" to
                "Private inline preflight fix-all confirmation dialog helper scoped to BuildStudioContentsTab.",
            "ChatImInboxSection.kt#ImSnoozePresetSheet" to
                "Private inline IM snooze preset picker sheet helper scoped to ChatImInboxSection.",
            "RezStudioPlanWizardDialog.kt#RezStudioPlanWizardDialogFrame" to
                "Private internal dialog frame helper rendered inside RezStudioPlanWizardDialog.",
            "BuildStudioObjectTab.kt#BuildStudioAddItemDialog" to
                "Inline build-studio add-item helper dialog scoped to BuildStudioObjectTab.",
            "CalendarScreen.kt#CalendarScreen" to
                "Screen root composable with inline event detail sheet/dialog; covered via screen matrix.",
            "ChatScreen.kt#ChatScreen" to
                "Screen root composable with inline chat modal helpers; covered via screen matrix.",
            "ContactsScreen.kt#ContactEditorSheet" to
                "Private inline unified add/edit contact bottom sheet helper scoped to ContactsScreen.",
            "ControlsSettingsScreen.kt#ControlsSettingsScreen" to
                "Screen root composable with inline control-mapping ThemedDialog; covered via screen matrix.",
            "EstateCovenantTab.kt#EstateCovenantTabContent" to
                "Tab root composable with inline covenant edit ThemedDialog; covered via EstateManagementSheet.",
            "EstateTerrainTab.kt#InventoryMaterialPickerDialog" to
                "Private inline terrain material picker dialog helper scoped to EstateTerrainTab.",
            "ExperiencesScreen.kt#ExperiencesScreen" to
                "Screen root composable with inline experience detail ThemedBottomSheet; covered via screen matrix.",
            "GridSearchDetailDialogs.kt#GridSearchGroupDetailDialog" to
                "Inline group-detail helper dialog scoped to GridSearchScreen requiring GroupJoinController.",
            "PostGroupNoticeDialogContent.kt#PostGroupNoticeDialogContent" to
                "Internal dialog body helper rendered inside PostGroupNoticeDialog.",
            "InventorySmartCollectionsAndTagsUi.kt#InventoryItemTagEditorDialog" to
                "Inline inventory item tag and color-label editor dialog helper scoped to InventoryScreen.",
            "InventorySmartCollectionsAndTagsUi.kt#ManageSmartCollectionDialog" to
                "Inline smart collection manager dialog helper scoped to InventoryScreen.",
            "InventorySmartCollectionsAndTagsUi.kt#SaveSmartCollectionDialog" to
                "Inline save smart collection dialog helper scoped to InventoryScreen.",
            "MapInspectorUi.kt#MapInspectorSheet" to
                "Inline map inspector sheet helper scoped to MapScreen.",
            "MaterialEditorCards.kt#MaterialColorPickerDialog" to
                "Inline material color picker dialog helper scoped to BuildStudioMaterialTab.",
            "PlacesRegionTrackerTabContent.kt#RegionTrackerAddDialog" to
                "Private inline add-region dialog helper scoped to PlacesRegionTrackerTabContent.",
            "PlacesRegionTrackerTabContent.kt#RegionTrackerTrackDialog" to
                "Inline edit/track region dialog helper scoped to PlacesRegionTrackerTabContent.",
            "components/UnifiedSoundSheetHostAdapter.kt#UnifiedSoundSheetDialog" to
                "Thin ViewerHost state adapter delegating directly to UnifiedSoundSheetDialog.",
            "OfflineBuildStudioScreen.kt#OfflineBuildStudioDialogs" to
                "Internal studio dialog host composable with inline ThemedDialog prompts; covered via OfflineBuildStudioScreen.",
            "OfflineGridScreen.kt#OfflineGridScreen" to
                "Screen root composable with inline ConfirmDestructiveDialog; covered via screen matrix.",
            "OfflineGridScreen.kt#OfflineGridClearGridDialog" to
                "Private inline grid-cache clear confirmation dialog helper scoped to OfflineGridScreen.",
            "OfflineInventoryTab.kt#OfflineNotecardReaderSheet" to
                "Private inline offline notecard reader sheet helper scoped to OfflineInventoryTab.",
            "OutfitsAppearanceScreen.kt#OutfitsAndWornTab" to
                "Private tab composable with inline outfit action ThemedDialog; covered via screen matrix.",
            "RecentPeopleScreen.kt#RecentPeopleScreen" to
                "Screen root composable with inline resident detail ThemedBottomSheet; covered via screen matrix.",
            "RoleplayStudioUi.kt#PersonaOptionPickerDialog" to
                "Private generic inline option-picker ThemedDialog helper scoped to PersonaStudioSheet.",
            "RoutinesAndRulesScreen.kt#AutomationRuleEditorSheet" to
                "Private inline automation rule editor sheet helper scoped to RoutinesAndRulesScreen.",
            "RoutineStudioDryRunAndRecipeUi.kt#RoutineRecipeShareSheet" to
                "Inline routine recipe QR/deep-link/JSON share sheet helper scoped to RoutinesAndRulesScreen.",
            "RoutineStudioDryRunAndRecipeUi.kt#RoutineRecipeImportSheet" to
                "Inline routine recipe import review & dry-run confirmation sheet helper scoped to RoutinesAndRulesScreen.",
            "RoutineStudioDryRunAndRecipeUi.kt#AutomationRuleDryRunSheet" to
                "Inline automation rule dry-run simulator sheet helper scoped to RoutinesAndRulesScreen.",
            "SoundParcelStreamSection.kt#BookmarkEditDialog" to
                "Private inline stream bookmark edit dialog helper scoped to SoundScreen.",
            "ViewerUriActionSheets.kt#UriExperienceInspectorSheetHost" to
                "Thin ViewerHost state adapter wrapping ExperienceInspectorSheet in ViewerUriActionSheets.kt.",
            "ViewerUriActionSheets.kt#UriClassifiedInspectorSheetHost" to
                "Thin ViewerHost state adapter wrapping ClassifiedInspectorSheet in ViewerUriActionSheets.kt.",
            "ViewerUriActionSheets.kt#UriEventInspectorSheetHost" to
                "Thin ViewerHost state adapter wrapping EventInspectorSheet in ViewerUriActionSheets.kt.",
            "AssetBlacklistScreen.kt#AssetBlacklistScreen" to
                "Screen root composable with inline ConfirmDestructiveDialog; covered via screen matrix.",
            "AttachmentOccupancyUi.kt#AttachmentConflictResolverSheet" to
                "Internal attachment slot conflict resolver helper scoped to OutfitsAppearanceScreen and InventoryActionBottomSheet.",
            "GestureStepEditorDialogs.kt#GestureAssetStepEditorDialog" to
                "Internal asset-picker sub-dialog helper in GestureStepEditorDialogs.kt alongside GestureStepEditorDialog.",
            "BackupRestoreResetSection.kt#BackupRestoreResetSection" to
                "Settings section composable with inline backup/reset confirmation and export sheet helpers.",
            "BomLayerManagerTab.kt#BomLayerManagerTab" to
                "Tab root composable with inline ConfirmDestructiveDialog; covered via OutfitsAppearanceScreen.",
            "BuildStudioContentsTab.kt#BuildStudioContentsTab" to
                "Tab root composable with inline ConfirmDestructiveDialog; covered via BuildStudioSheet.",
            "BuildStudioMediaSection.kt#BuildStudioMediaRemoveConfirmDialog" to
                "Private inline media-removal confirmation dialog helper scoped to BuildStudioMediaSection.",
            "BuildStudioTextureTab.kt#BuildStudioTextureSwatchSection" to
                "Internal texture swatch section composable with inline ConfirmDestructiveDialog; covered via BuildStudioSheet.",
            "DebugSettingsScreen.kt#DebugSettingEditorSheet" to
                "Private inline debug setting editor sheet helper scoped to DebugSettingsScreen.",
            "EstatePathfindingTab.kt#EstatePathfindingTabContent" to
                "Tab root composable with inline ConfirmDestructiveDialog; covered via EstateManagementSheet.",
            "EstateTerrainTab.kt#EstateTerrainTabContent" to
                "Tab root composable with inline ConfirmDestructiveDialog; covered via EstateManagementSheet.",
            "EstateToolsSection.kt#EstateToolsSection" to
                "Settings section composable with inline estate confirmation dialogs.",
            "FavoriteWearablesTab.kt#FavoriteWearablesTab" to
                "Tab root composable with inline wearable action ThemedDialog; covered via OutfitsAppearanceScreen.",
            "GraphicsSettingsSection.kt#GraphicsSettingsPanel" to
                "Settings section composable with inline saved graphics preset delete ConfirmDestructiveDialog.",
            "GraphicsSettingsTabs.kt#GraphicsSavePresetDialog" to
                "Internal graphics preset save ThemedDialog helper scoped to GraphicsSettingsTabs.",
            "GroupChatPanels.kt#LiveGroupRosterPanel" to
                "Group chat roster panel composable with inline moderation ThemedDialog.",
            "InventoryUnpackStatusBanner.kt#InventoryUnpackStatusBanner" to
                "Inline inventory unpack status banner helper with ConfirmDestructiveDialog.",
            "McpControlCenterScreen.kt#McpControlCenterScreen" to
                "Screen root composable with inline ConfirmDestructiveDialog; covered via screen matrix.",
            "OfflineTravelJournalTab.kt#OfflineTravelJournalTab" to
                "Tab root composable with inline ConfirmDestructiveDialog; covered via screen matrix.",
            "PeopleRadarTab.kt#RadarScreenContent" to
                "Tab content composable with inline radar action dialogs; covered via PeopleScreen.",
            "PlanetScreen.kt#PlanetScreen" to
                "Screen root composable with inline ConfirmDestructiveDialog; covered via screen matrix.",
            "QuickRoutinesSection.kt#QuickRoutinePreviewDialog" to
                "Private inline quick-routine preview dialog helper scoped to QuickRoutinesSection.",
            "ResidentIdentityLinksUi.kt#LinkAltPickerDialog" to
                "Private inline resident alt-link picker dialog helper scoped to ResidentIdentityLinksUi.",
            "SoundScreen.kt#SoundScreen" to
                "Screen root composable with inline ConfirmDestructiveDialog; covered via screen matrix.",
            "SoundParcelStreamSection.kt#SoundStreamLibraryDialogs" to
                "Inline stream library confirmation dialog coordinator scoped to SoundScreen.",
            "SoundUiSoundsTab.kt#UiSoundInventoryPickerDialog" to
                "Inline UI sound inventory picker dialog helper scoped to SoundUiSoundsTab.",
            "WorldGesturesSoundboardUi.kt#CreateSoundboardPackDialog" to
                "Private inline create soundboard pack dialog helper scoped to WorldGesturesSoundboardUi.",
            "WorldGesturesSoundboardUi.kt#GestureTileCustomizeDialog" to
                "Private inline gesture tile customization dialog helper scoped to WorldGesturesSoundboardUi.",
            "BugReportDiagnosticsSections.kt#DiagnosticsAndBugReportsListHost" to
                "Diagnostics section list host with inline ConfirmDestructiveDialog; covered via DiagnosticsScreen.",
            "BuildStudioSections.kt#BuildStudioDeedConfirmDialog" to
                "Private inline deed-confirmation dialog helper scoped to BuildStudioSheet.",
            "BuildStudioSections.kt#BuildStudioGroupPickerDialog" to
                "Private inline group-picker dialog helper scoped to BuildStudioSheet.",
            "ErrorRecoveryComponents.kt#ErrorRecoveryModal" to
                "Host-driven error-recovery dialog coordinator rendered conditionally on active recovery state.",
            "HopItineraryPanel.kt#HopItineraryImportDialog" to
                "Private inline hop-itinerary import dialog helper scoped to HopItineraryPanel.",
            "HopItineraryPanel.kt#HopItineraryNameDialog" to
                "Private inline hop-itinerary rename dialog helper scoped to HopItineraryPanel.",
            "InventoryBulkActionDialogsSections.kt#InventoryBulkCreateFolderDialog" to
                "Internal bulk create-folder dialog helper scoped to InventoryScreen.",
            "InventoryBulkActionDialogsSections.kt#InventoryBulkDeleteToTrashDialog" to
                "Internal bulk delete-to-trash dialog helper scoped to InventoryScreen.",
            "InventoryBulkActionDialogsSections.kt#InventoryBulkMoveDemosDialog" to
                "Internal bulk move-demos dialog helper scoped to InventoryScreen.",
            "InventoryBulkActionDialogsSections.kt#InventoryBulkMovePickerDialog" to
                "Internal bulk move-picker dialog helper scoped to InventoryScreen.",
            "InventoryBulkActionDialogsSections.kt#InventoryBulkPermanentDeleteDialog" to
                "Internal bulk permanent-delete dialog helper scoped to InventoryScreen.",
            "InventoryBulkActionDialogsSections.kt#InventoryBulkSharePickerDialog" to
                "Internal bulk share-picker dialog helper scoped to InventoryScreen.",
            "InventoryBulkActionDialogsSections.kt#InventoryNoCopyRestoreGuardDialog" to
                "Internal no-copy restore guard dialog helper scoped to InventoryScreen.",
            "InventoryBulkActionDialogsSections.kt#InventoryUngroupFolderDialog" to
                "Internal ungroup-folder dialog helper scoped to InventoryScreen.",
            "LandExperiencesPanel.kt#AddLandExperienceDialog" to
                "Private inline add-land-experience dialog helper scoped to LandExperiencesPanel.",
            "LandExperiencesPanel.kt#LandExperiencesPanel" to
                "Panel root composable with inline ConfirmDestructiveDialog; covered via ParcelAdminScreen and EstateManagementSheet.",
            "LandWatchdogPanel.kt#ParcelGeneralLandWatchdogAction" to
                "Internal land watchdog action composable with inline ThemedDialog.",
            "LandWatchdogPanel.kt#RentLeaseConfirmDialog" to
                "Internal rent-lease confirmation dialog helper scoped to LandWatchdogPanel.",
            "LindenPaymentModalSections.kt#LindenPaymentModalDialogSurface" to
                "Internal dialog surface section helper rendered inside LindenPaymentModal.",
            "NotificationAlertsPanel.kt#NotificationDndRotationGuardDialog" to
                "Internal DND rotation guard dialog helper scoped to NotificationAlertsPanel.",
            "OfflineGridCards.kt#OfflineGridAssetUploadFeeDialog" to
                "Private inline asset-upload fee dialog helper scoped to OfflineGridCards.",
            "PeopleRadarListSections.kt#RadarAvatarCard" to
                "List-item avatar card section helper with inline detail ThemedBottomSheet.",
            "SharedMultiGridCacheComponents.kt#SharedClearGridDialog" to
                "Shared internal per-grid cache-clear confirmation dialog helper.",
            "SharedMultiGridCacheComponents.kt#SharedSessionAwareCacheClearDialog" to
                "Private internal session-aware cache-clear dialog helper.",
            "ShoppingWishlistComparisonCards.kt#ShoppingWishlistDemoPickerDialog" to
                "Internal demo-picker dialog helper scoped to ShoppingWishlistDrawer.",
            "WorldActionSheetSections.kt#WorldActionConfirmationDialogs" to
                "Internal confirmation dialog coordinator section scoped to WorldActionSheet.",
            "EstateAdminTabs.kt#EstateAdminTabs" to
                "Tab coordinator composable hosting inline estate ConfirmDestructiveDialog prompts; covered via EstateManagementSheet.",
            "EstateAdminTabs.kt#EstateObjectReturnConfirmDialog" to
                "Inline estate object-return confirmation dialog helper scoped to EstateAdminTabs.",
            "EstateAdminTabs.kt#EstateResidentPickerDialog" to
                "Inline estate resident picker dialog helper scoped to EstateAdminTabs.",
            "SharedEepAdminSection.kt#SharedEepAdminSection" to
                "Shared parcel/estate EEP admin section hosting inline ConfirmDestructiveDialog and modal EepEditorDialog.",
            "OutfitsSavedSubView.kt#OutfitsAndWornFolderActionDialogs" to
                "Inline outfit folder action dialogs coordinator scoped to OutfitsAppearanceScreen.",
            "UriRoutineTriggerConfirmDialogContent.kt#UriRoutineTriggerConfirmDialogContent" to
                "Internal dialog content helper rendered inside UriRoutineTriggerConfirmDialog.",
            "components/ThemedDateTimePickers.kt#ThemedDateTimePickerRow" to
                "Shared date/time picker row primitive hosting inline ThemedDialog pickers.",
            // Newly discovered non-standalone helpers, screen/pane roots, private sub-dialogs, and shared primitives:
            "AppearanceEditorSupport.kt#AppearanceTexturePickerDialog" to
                "Internal wearable texture slot picker dialog helper scoped to AppearanceEditorTab.",
            "AreaSearchResultRow.kt#AreaSearchBulkConfirmDialog" to
                "Internal bulk-action confirmation dialog helper scoped to AreaSearchPanel.",
            "AreaSearchResultRow.kt#AreaSearchInlineInspectContent" to
                "Internal inline object-inspect content helper with ConfirmDestructiveDialog.",
            "BuildStudioLinksetOutliner.kt#BuildStudioLinksetOutliner" to
                "Pane root composable with inline ConfirmDestructiveDialog; covered via BuildStudioSheet.",
            "ConferenceConversation.kt#ConferenceConversationView" to
                "Conversation pane composable with inline participant ThemedBottomSheet; covered via ChatScreen.",
            "DesktopFloatersHost.kt#DesktopModalOverlayDialog" to
                "Desktop floater modal overlay host wrapper dispatching registered floater content.",
            "DetailInspectorActionCoordinator.kt#DetailInspectorConfirmationDialogHost" to
                "Internal detail-inspector confirmation dialog coordinator host.",
            "HopItineraryHudPill.kt#CrossGridHopStopConfirmDialog" to
                "Inline cross-grid hop confirmation dialog helper scoped to HopItineraryHudPill.",
            "LslScriptEditorToolbars.kt#LslScriptEditorConfirmDialogs" to
                "Internal confirmation dialog coordinator helper scoped to LslScriptEditorDialog.",
            "MapInspectorTeleportHeader.kt#MapInspectorTeleportHeader" to
                "Header helper composable hosting inline landmark/teleport sheet triggers.",
            "MarketplaceListingsView.kt#MarketplaceConfirmStatusDialog" to
                "Private inline listing status confirmation dialog helper scoped to MarketplaceListingsView.",
            "MarketplaceListingsView.kt#MarketplaceAssociateListingDialog" to
                "Private inline associate-listing dialog helper scoped to MarketplaceListingsView.",
            "MultiGridHealthAndPassportSections.kt#HypergridPassportPanel" to
                "Settings section panel composable with inline reset-confirmation ThemedDialog; covered via screen matrix.",
            "OfflineBuildStudioInspectorPane.kt#OfflineBuildStudioShapeTabSection" to
                "Internal inspector shape tab section composable with inline property ThemedDialog; covered via OfflineBuildStudioScreen.",
            "ParcelBoundsSelector.kt#ParcelBoundsSelectorSection" to
                "Section helper composable with inline ConfirmDestructiveDialog for parcel bounds edits.",
            "QuickPrefsEditMode.kt#QuickPrefsEditPinnedDialog" to
                "Internal quick-prefs pinned control editor dialog helper scoped to QuickPrefsEditMode.",
            "RlvaInventoryGuard.kt#RlvaLockedModalDialog" to
                "Private shared RLVa locked modal base dialog wrapped by RlvaInventoryLockedModalDialog.",
            "RootHeaderActions.kt#HeaderActionIcons" to
                "Shell header action bar composable with inline overflow/disconnect confirmation dialogs.",
            "RootModalAndOverlayHosts.kt#RootModalDialogs" to
                "Top-level modal coordinator host dispatching registered root dialogs.",
            "RootModalAndOverlayHosts.kt#UriChatCommandConfirmDialog" to
                "Host-state adapter dialog rendered conditionally when ViewerHost has a pending URI chat command.",
            "RootModalAndOverlayHosts.kt#UriRoutineTriggerConfirmDialog" to
                "Host-state adapter dialog rendered conditionally when ViewerHost has a pending URI routine trigger.",
            "RootModalAndOverlayHosts.kt#ExternalLocalRegionPairingDialog" to
                "Host-state adapter dialog rendered conditionally for pending local region pairing requests.",
            "RootModalAndOverlayHosts.kt#CrossGridReminderTeleportConfirmDialog" to
                "Host-state adapter dialog rendered conditionally for cross-grid calendar reminder teleports.",
            "ShellHeaderFrames.kt#ShellCompactHeaderOverflowMenu" to
                "Shell compact header overflow menu helper with inline disconnect ConfirmDestructiveDialog.",
            "VoiceActionCoordinator.kt#VoiceLiveCaptionsMixerSection" to
                "Voice mixer section helper with inline ConfirmDestructiveDialog.",
            "components/AccessiblePrecisionSliders.kt#SliderNumericEntryDialog" to
                "Private shared numeric-entry ThemedDialog helper inside AccessiblePrecisionSliders.",
            "components/AccessibleModalOverlayHost.kt#AccessibleModalOverlayHost" to
                "Shared modal overlay accessibility wrapper primitive under components/.",
            "components/BlockKeypad.kt#BlockKeypadDialog" to
                "Shared keypad input dialog primitive under components/.",
            "components/ThemedDialogsAndMenus.kt#ThemedAlertDialog" to
                "Shared alert dialog wrapper primitive under components/.",
            "components/ThemedResponsiveContainers.kt#MovableListDetailContainer" to
                "Shared responsive list-detail layout primitive under components/ with inline detail sheet.",
            // Newly discovered AlertDialog/ThemedAlertDialog, receiver-type/inline, and singular-file secondary modals:
            "ChatIntelligenceUi.kt#PausedAiThreadsSection" to
                "Chat intelligence settings section with inline ThemedAlertDialog confirmation; covered via ChatScreen.",
            "DestinationScreens.kt#TransactionReceiptDialog" to
                "Private inline transaction receipt ThemedAlertDialog helper scoped to TransactionsScreen; covered via screen matrix.",
            "DestinationScreens.kt#TransactionsClearHistoryDialog" to
                "Private inline clear-history ThemedAlertDialog helper scoped to TransactionsScreen; covered via screen matrix.",
            "HopItineraryPanel.kt#HopItineraryPanel" to
                "Panel root composable with inline ConfirmDestructiveDialog; covered via screen matrix.",
            "ParcelAdminStateUi.kt#ConfirmationDialogs" to
                "ParcelAdminScreenState receiver helper hosting inline parcel confirmation dialogs; covered via ParcelAdminScreen.",
            "PeopleRadarListSections.kt#RadarObjectListSection" to
                "List section helper with inline object detail ThemedBottomSheet; covered via RadarScreen.",
            "PhototoolsCaptureTab.kt#WorldPhototoolsDrawer" to
                "Thin WorldScreenState receiver adapter delegating directly to PhototoolsDrawer.",
            "RoutinesAndRulesScreen.kt#RoutinesAndRulesOverlayHosts" to
                "Screen overlay host composable with inline ThemedAlertDialog confirmation; covered via RoutinesAndRulesScreen.",
            "update/UpdateGate.kt#UpdateGate" to
                "Host-state update coordinator conditionally rendering an update ThemedAlertDialog.",
            "AltMonitorSheet.kt#AltMonitorSheetContent" to
                "Internal sheet body helper rendered inside AltMonitorBottomSheet with inline ConfirmDestructiveDialog.",
            "AvatarHealthSheet.kt#AvatarHealthCharacterTestConfirmDialog" to
                "Private inline character-test confirmation dialog helper scoped to AvatarHealthSheet.",
            "BuildStudioSheet.kt#BuildStudioSheetModals" to
                "Internal modal coordinator helper rendered inside BuildStudioSheet.",
            "ChangeThumbnailSheet.kt#ChangeThumbnailFeeConfirmDialog" to
                "Private inline thumbnail upload fee confirmation dialog helper scoped to ChangeThumbnailSheet.",
            "ChangeThumbnailSheet.kt#ChangeThumbnailSourceChooserDialog" to
                "Private inline thumbnail source chooser dialog helper scoped to ChangeThumbnailSheet.",
            "CombatSettingsDialog.kt#CombatSettingsDialogContent" to
                "Internal dialog body helper rendered inside CombatSettingsDialog.",
            "InventoryGiftBundleComposerSheet.kt#InventoryGiftBundleComposerContent" to
                "Internal sheet body helper rendered inside InventoryGiftBundleComposerSheet.",
            "EepEditorDialog.kt#EepSaveToInventoryDialog" to
                "Internal save-to-inventory sub-dialog helper scoped to EepEditorDialog.",
            "EventReminderDialog.kt#ReadyKitFriendsPickerDialog" to
                "Private inline friends-picker sub-dialog helper scoped to EventReminderPickerDialog.",
            "EventReminderDialog.kt#ReadyKitLookPresetPickerDialog" to
                "Private inline look-preset-picker sub-dialog helper scoped to EventReminderPickerDialog.",
            "EventReminderDialog.kt#ReadyKitOutfitPickerDialog" to
                "Private inline outfit-picker sub-dialog helper scoped to EventReminderPickerDialog.",
            "GestureEditorDialog.kt#GestureEditorDialogContent" to
                "Internal dialog body helper rendered inside GestureEditorDialog.",
            "GestureEditorDialog.kt#GestureEditorLoaderDialog" to
                "Async inventory loader wrapper delegating directly to GestureEditorDialog.",
            "GestureEditorDialog.kt#GestureEditorLoaderDialogContent" to
                "Internal loader dialog body helper rendered inside GestureEditorLoaderDialog.",
            "HudPrecisionLoupeOverlay.kt#HudTapMacroNameDialog" to
                "Inline HUD tap-macro name ThemedAlertDialog helper scoped to HudPrecisionLoupeOverlay.",
            "InboundShareDestinationSheet.kt#InboundShareDestinationSheetContent" to
                "Internal sheet body helper rendered inside InboundShareDestinationSheet.",
            "InventoryHygieneSheet.kt#InventoryHygieneSheetContent" to
                "Internal sheet body helper rendered inside InventoryHygieneSheet.",
            "InventoryLinkManagerSheet.kt#InventoryLinkManagerSheetContent" to
                "Internal sheet body helper rendered inside InventoryLinkManagerSheet.",
            "InventorySharePickerSheet.kt#GroupNoticeAttachmentPickerSheet" to
                "Thin specialization wrapper around InventorySharePickerSheet for group notice attachments.",
            "InventorySharePickerSheet.kt#InventorySharePickerSheetContent" to
                "Internal sheet body helper rendered inside InventorySharePickerSheet.",
            "LindenPaymentModal.kt#BalanceAndPaymentsDialog" to
                "Secondary balance-and-payments dialog host co-located in LindenPaymentModal.kt.",
            "LindenPaymentModal.kt#BalanceAndPaymentsDialogContent" to
                "Internal dialog body helper rendered inside BalanceAndPaymentsDialog.",
            "LslScriptEditorDialog.kt#LslScriptEditorDialogContent" to
                "Internal dialog body helper rendered inside LslScriptEditorDialog.",
            "MaterialEditorDialog.kt#MaterialEditorContent" to
                "Internal dialog body helper rendered inside MaterialEditorDialog.",
            "RegionDebugConsoleSheet.kt#RegionDebugConsoleHostSheet" to
                "Thin ViewerHost state adapter delegating directly to RegionDebugConsoleSheet.",
            "ShoppingWishlistDrawer.kt#ShoppingWishlistOpenDrawerHost" to
                "Internal open-drawer host helper rendered inside ShoppingWishlistDrawerHost.",
            "TextureConsoleSheet.kt#TextureConsoleHostSheet" to
                "Thin ViewerHost state adapter delegating directly to TextureConsoleSheet.",
            "WorldAoDrawer.kt#AddAnimationToAoDialog" to
                "Secondary add-animation dialog helper co-located in WorldAoDrawer.kt.",
            "WorldAoDrawer.kt#AoImportResultDialog" to
                "Internal AO import result summary dialog helper scoped to WorldAoDrawer.",
            "WorldAoDrawer.kt#AoRenameSetDialog" to
                "Private inline AO rename-set dialog helper scoped to WorldAoDrawer.",
            "components/ConfirmDestructiveDialog.kt#ConfirmDiscardChangesDialog" to
                "Shared discard-changes convenience wrapper delegating to ConfirmDestructiveDialog.",
            "qr/QrPairingSheet.kt#ScannedLocalRegionConfirmDialog" to
                "Secondary local-region QR confirmation dialog helper co-located in qr/QrPairingSheet.kt.",
            "qr/ResidentPassSheet.kt#GroupPassSheet" to
                "Secondary group pass QR sheet co-located in qr/ResidentPassSheet.kt.",
            "AlphaBodyMapSheet.kt#AlphaBodyMapConfirmSaveDialog" to
                "Private inline save confirmation dialog helper scoped to AlphaBodyMapSheet.",
            "LandWatchdogPanel.kt#LandWatchdogPanel" to
                "Panel root composable with inline ConfirmDestructiveDialog; covered via ParcelAdminScreen.",
            "MarketplaceListingsView.kt#MarketplaceConfirmDisassociateDialog" to
                "Private inline listing disassociate confirmation dialog helper scoped to MarketplaceListingsView.",
            "ParcelVenueProfileSheet.kt#ParcelVenueQuickPrefsCard" to
                "Internal venue quick-prefs card helper with inline confirmation dialog scoped to ParcelVenueProfileSheet.",
            "PoserDrawer.kt#PoserPublishAndCaptureSection" to
                "Internal poser publish/capture section helper with inline confirmation dialog scoped to PoserDrawer.",
            "ScriptDebugConsoleSheet.kt#ScriptDebugConsoleDialogsHost" to
                "Internal dialog host helper rendered inside ScriptDebugConsoleSheet.",
            "ScriptDialogInteractionContent.kt#ScriptDialogShortcutDeck" to
                "Internal shortcut-deck helper with inline confirmation dialog scoped to ScriptDialogSheet.",
        )

        private val CANONICAL_OVERLAY_SOURCE_ALIASES: Map<String, String> = mapOf(
            "NotecardViewerSheet.kt" to "NotecardReaderSheet.kt",
            "TexturePreviewSheet.kt" to "InventoryMediaPreviewSheet.kt",
            "InventoryTexturePreviewDialog.kt" to "InventoryMediaPreviewSheet.kt",
            "LandmarkDetailSheet.kt" to "InventoryLandmarkInspectorSheet.kt",
            "ScriptOutputSheet.kt" to "ScriptDebugConsoleSheet.kt",
            "ObjectInspectSheet.kt" to "ObjectInspectorCards.kt",
            "ObjectsDetailInspector.kt" to "ObjectInspectorCards.kt",
            "GroupNoticeReaderSheet.kt" to "GroupNoticeCard.kt",
            "ParcelInfoSheet.kt" to "UriParcelInspectorDialog.kt",
            "ParcelBudgetInspectorSheet.kt" to "UriParcelInspectorDialog.kt",
        )
    }
}
