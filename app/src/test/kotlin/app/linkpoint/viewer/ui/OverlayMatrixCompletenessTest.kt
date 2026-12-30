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
        uiRoot: File,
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
            if (androidSource != registryFileName) {
                issues +=
                    "Catalog overlay '$id' androidSource '$androidSource' does not match " +
                    "OverlayRegistry entry sourceFile filename '$registryFileName' ('${entry.sourceFile}')"
            }
            val relativePath = entry.sourceFile.removePrefix("app/src/main/kotlin/app/linkpoint/viewer/ui/")
            val registrySourceOnDisk = File(uiRoot, relativePath)
            if (!registrySourceOnDisk.isFile) {
                issues += "Catalog overlay '$id' sourceFile '${entry.sourceFile}' does not exist under ${uiRoot.path}"
            }
            val catalogSourceOnDisk = File(uiRoot, androidSource)
            if (androidSource.isNotBlank() && !catalogSourceOnDisk.isFile && !registrySourceOnDisk.isFile) {
                issues += "Catalog overlay '$id' androidSource '$androidSource' does not exist under ${uiRoot.path}"
            } else if (androidSource.isNotBlank() && androidSource == registryFileName && !registrySourceOnDisk.isFile) {
                issues += "Catalog overlay '$id' androidSource '$androidSource' does not exist on disk at ${registrySourceOnDisk.path}"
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
        assertEquals(
            "Expected 4 canonical overlay archetypes in screen-catalog.json",
            4,
            catalogArchetypeIds.size,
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
        assertEquals(
            "Expected 22 canonical androidOverlays in screen-catalog.json",
            22,
            catalogOverlays.size,
        )
        assertEquals(
            "OverlayRegistry.CATALOG_ENTRIES must contain all 22 canonical androidOverlays",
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

        val uiRoot = resolveUiSourceRoot()
        val issues = validateCatalogOverlayParity(
            catalogOverlays = catalogOverlays,
            registryById = OverlayRegistry.CATALOG_BY_ID,
            uiRoot = uiRoot,
        )
        assertTrue(
            "Catalog overlay parity failures (${issues.size}):\n${issues.joinToString("\n")}",
            issues.isEmpty(),
        )
    }

    @Test
    fun catalogOverlayParityGuardRejectsMismatchedOrMissingAndroidSource() {
        val uiRoot = resolveUiSourceRoot()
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
            uiRoot = uiRoot,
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
            uiRoot = uiRoot,
        )
        assertTrue(
            "Expected missing androidSource file on disk to fail parity check, got: $missingDiskIssues",
            missingDiskIssues.any { it.contains("DoesNotExistOverlaySheet.kt") && it.contains("does not exist") },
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
        val uiRoot = resolveUiSourceRoot()
        val allMatchedPaths = uiRoot.walkTopDown()
            .filter { file -> file.isFile && CONCRETE_OVERLAY_FILENAME_REGEX.matches(file.name) }
            .map { file -> file.relativeTo(uiRoot).invariantSeparatorsPath }
            .sorted()
            .toSet()

        assertTrue(
            "Expected concrete overlay files under ${uiRoot.path}",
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
        val uiRoot = resolveUiSourceRoot()
        val discoveredEmbedded = EmbeddedOverlayScanner.scanDirectory(uiRoot)
            .filterNot { item -> CONCRETE_OVERLAY_FILENAME_REGEX.matches(File(item.relativeFilePath).name) }
        assertTrue(
            "Expected embedded modal overlays inside UI `.kt` files under ${uiRoot.path}",
            discoveredEmbedded.isNotEmpty(),
        )

        val discoveredMultiOverlay = EmbeddedOverlayScanner.scanDirectory(
            uiRoot = uiRoot,
            fileSuffixes = EmbeddedOverlayScanner.MULTI_OVERLAY_FILE_SUFFIXES,
        )
            .filterNot { item ->
                item.relativeFilePath in SHARED_SHELL_PRIMITIVE_PATHS ||
                    item.relativeFilePath in COORDINATOR_HOST_PATHS
            }
            .groupBy { it.relativeFilePath }
            .filterValues { overlays -> overlays.size > 1 }
            .values
            .flatten()

        val discovered = discoveredEmbedded + discoveredMultiOverlay

        assertTrue(
            "EMBEDDED_OVERLAY_HELPER_ALLOWLIST must not exceed ratchet ceiling " +
                "$MAX_EMBEDDED_OVERLAY_HELPER_ALLOWLIST_SIZE (actual: ${EMBEDDED_OVERLAY_HELPER_ALLOWLIST.size})",
            EMBEDDED_OVERLAY_HELPER_ALLOWLIST.size <= MAX_EMBEDDED_OVERLAY_HELPER_ALLOWLIST_SIZE,
        )

        val registeredEmbedded = OverlayRegistry.CONCRETE_ENTRIES.filter { it.composableSymbol != null }
        val registeredKeys = registeredEmbedded.map { it.registryKey }
        assertEquals(
            "Duplicate embedded overlay entries detected in OverlayRegistry.CONCRETE_ENTRIES",
            registeredKeys.size,
            registeredKeys.toSet().size,
        )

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
        const val CATALOG_RESOURCE_PATH = "screen-catalog.json"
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

        /**
         * Multi-overlay coordinator hosts that orchestrate state and dispatch to individual
         * concrete overlay files already registered in [OverlayRegistry.CONCRETE_ENTRIES].
         * Fails CI if any coordinator host is removed or renamed without updating this set.
         */
        val COORDINATOR_HOST_PATHS: Set<String> = setOf(
            "GridSearchInspectorSheets.kt",
            "GroupsListAndDialogsHost.kt",
            "InventoryContextualActionSheetHost.kt",
            "InventoryHygieneSheetHost.kt",
            "InventoryModalsHost.kt",
            "SystemDialogSheetHost.kt",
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
            "DofTapFocusReticleOverlay.kt",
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
        )

        val REQUIRED_EMBEDDED_OVERLAY_KEYS: Set<String> = setOf(
            "RoleplayStudioUi.kt#PersonaStudioSheet",
            "EstatePathfindingTab.kt#PathfindingLinksetEditDialog",
            "EstatePathfindingTab.kt#PathfindingTerrainWalkabilityDialog",
            "SpatialPinSheets.kt#SpatialPinDetailSheet",
            "SpatialPinSheets.kt#SpatialPinEditorSheet",
            "SpatialPinSheets.kt#UriSpatialPinImportSheet",
        )

        /**
         * Ratchet ceiling for [EMBEDDED_OVERLAY_HELPER_ALLOWLIST], lowered from 126 even after
         * widening [EmbeddedOverlayScanner] from 10 hardcoded filename suffixes to all `.kt` files
         * under `app/src/main/kotlin/app/linkpoint/viewer/ui/`; set to the exact union size when
         * merging that widening with newer main-branch allowlist entries.
         */
        const val MAX_EMBEDDED_OVERLAY_HELPER_ALLOWLIST_SIZE = 138

        /**
         * Explicit allowlist of internal helper composables inside UI `.kt` and multi-overlay
         * `*Sheets.kt` / `*Dialogs.kt` / `*Modals.kt` / `*Drawers.kt` / `*Overlays.kt` files that
         * are not standalone user-facing overlays (for example, screen/tab roots with inline
         * dialogs, list-item cards with an inline detail dialog, private inline sub-dialogs,
         * shared component primitives, or thin host-state wrappers around an already-registered
         * overlay).
         * Fails CI if any allowlist entry becomes stale, overlaps with a registered overlay, or
         * exceeds [MAX_EMBEDDED_OVERLAY_HELPER_ALLOWLIST_SIZE].
         */
        val EMBEDDED_OVERLAY_HELPER_ALLOWLIST: Map<String, String> = mapOf(
            "BugReportUi.kt#BugReportCard" to
                "Private list-item card helper that opens an inline detail ThemedDialog on click.",
            "ContactSetsUi.kt#ContactSetsManagerContent" to
                "Internal sheet body helper rendered inside ContactSetsManagerSheet with a create/edit ThemedDialog.",
            "HostTeleportPromptDispatcher.kt#HostTeleportMessageDialog" to
                "Thin ViewerHost state adapter delegating directly to TeleportMessageDialog.",
            "AppearanceEditorTab.kt#AppearanceEditorTab" to
                "Tab root composable hosting inline confirmation ThemedDialog prompts; covered via OutfitsAppearanceScreen.",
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
            "BuildStudioObjectTab.kt#BuildStudioAddItemDialog" to
                "Inline build-studio add-item helper dialog scoped to BuildStudioObjectTab.",
            "CalendarScreen.kt#CalendarScreen" to
                "Screen root composable with inline event detail sheet/dialog; covered via screen matrix.",
            "ChatScreen.kt#ChatScreen" to
                "Screen root composable with inline chat modal helpers; covered via screen matrix.",
            "ContactsScreen.kt#AddContactDialog" to
                "Private inline add-contact dialog helper scoped to ContactsScreen.",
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
            "MapInspectorUi.kt#MapInspectorSheet" to
                "Inline map inspector sheet helper scoped to MapScreen.",
            "OfflineBuildStudioScreen.kt#OfflineBuildStudioScreen" to
                "Screen root composable with inline studio ThemedDialog; covered via screen matrix.",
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
            "BuildStudioTextureTab.kt#BuildStudioTextureTab" to
                "Tab root composable with inline ConfirmDestructiveDialog; covered via BuildStudioSheet.",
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
                "Settings section panel composable with inline graphics preset ThemedDialog.",
            "GroupChatPanels.kt#LiveGroupRosterPanel" to
                "Group chat roster panel composable with inline moderation ThemedDialog.",
            "GroupRoleAndBanDialogs.kt#AssignMemberRolesDialog" to
                "Inline group member role-assignment dialog helper scoped to GroupRoleAndBanDialogs.",
            "GroupRoleAndBanDialogs.kt#BanConfirmDialog" to
                "Inline group ban confirmation dialog helper scoped to GroupRoleAndBanDialogs.",
            "GroupRoleAndBanDialogs.kt#BanResidentDialog" to
                "Inline group resident ban dialog helper scoped to GroupRoleAndBanDialogs.",
            "GroupRoleAndBanDialogs.kt#DeleteRoleConfirmDialog" to
                "Inline delete-role confirmation dialog helper scoped to GroupRoleAndBanDialogs.",
            "GroupSettingsDialogs.kt#CreateGroupDialog" to
                "Inline create-group dialog helper scoped to GroupSettingsDialogs.",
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
            "AreaSearchPanel.kt#AreaSearchPanel" to
                "Panel root composable hosting inline filter ThemedBottomSheet; covered via AreaSearchFilterSheet and screen matrix.",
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
            "WorldActionSheetSections.kt#WorldActionDerenderConfirmDialog" to
                "Internal derender confirmation dialog helper scoped to WorldActionSheet.",
            "WorldActionSheetSections.kt#WorldActionInlineDeleteConfirmDrawer" to
                "Internal inline delete confirmation drawer helper scoped to WorldActionSheet.",
            "WornHudPanel.kt#DeleteHudMacroConfirmDialog" to
                "Internal delete-HUD-macro confirmation dialog helper scoped to WornHudPanel.",
            "WornHudPanel.kt#DetachAllHudsConfirmDialog" to
                "Internal detach-all-HUDs confirmation dialog helper scoped to WornHudPanel.",
            "WornHudPanel.kt#DropHudConfirmDialog" to
                "Internal drop-HUD confirmation dialog helper scoped to WornHudPanel.",
            "AppearancePicker.kt#AppearanceBottomSheet" to
                "Internal theme and appearance picker bottom sheet helper scoped to Settings and Login.",
            "ChatRichContent.kt#ChatMessageActionSheet" to
                "Inline chat message action sheet helper scoped to ChatScreen.",
            "ChatRichContent.kt#ConferenceParticipantPickerSheet" to
                "Inline conference participant picker sheet helper scoped to ChatScreen.",
            "ChatRichContent.kt#ImComposeResidentSheet" to
                "Inline IM compose resident picker sheet helper scoped to ChatScreen.",
            "EstateAdminTabs.kt#EstateAdminTabs" to
                "Tab coordinator composable hosting inline estate ConfirmDestructiveDialog prompts; covered via EstateManagementSheet.",
            "EstateAdminTabs.kt#EstateObjectReturnConfirmDialog" to
                "Inline estate object-return confirmation dialog helper scoped to EstateAdminTabs.",
            "EstateAdminTabs.kt#EstateResidentPickerDialog" to
                "Inline estate resident picker dialog helper scoped to EstateAdminTabs.",
            "LanguagePicker.kt#LanguagePickerSheet" to
                "Inline language picker sheet helper scoped to LoginScreen and SettingsScreen.",
            "OutfitsSavedSubView.kt#OutfitsAndWornFolderActionDialogs" to
                "Inline outfit folder action dialogs coordinator scoped to OutfitsAppearanceScreen.",
            "ProfileInventoryTexturePicker.kt#EditDisplayNameDialog" to
                "Inline display-name editor dialog helper scoped to ProfileScreen.",
            "ProfileInventoryTexturePicker.kt#InventoryTexturePickerDialog" to
                "Inline inventory texture picker dialog helper scoped to ProfileScreen.",
            "ProfileInventoryTexturePicker.kt#ProfileGroupInspectorDialog" to
                "Inline profile group inspector dialog helper scoped to ProfileScreen.",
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
            "OfflineBuildStudioInspectorPane.kt#OfflineBuildStudioInspectorPane" to
                "Inspector pane composable with inline property ThemedDialog; covered via OfflineBuildStudioScreen.",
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
            "components/BlockKeypad.kt#BlockKeypadDialog" to
                "Shared keypad input dialog primitive under components/.",
            "components/ThemedDialogsAndMenus.kt#ThemedAlertDialog" to
                "Shared alert dialog wrapper primitive under components/.",
            "components/ThemedResponsiveContainers.kt#MovableListDetailContainer" to
                "Shared responsive list-detail layout primitive under components/ with inline detail sheet.",
        )
    }
}
