package app.linkpoint.viewer.ui

import app.linkpoint.viewer.theme.LayoutPacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CI completeness guardrail verifying that every canonical screen in [CatalogScreenRegistry.ENTRIES]
 * has committed, valid Roborazzi golden PNGs under `app/src/test/snapshots/` for all required
 * form factors (`compact_phone_360dp`, `foldable_book_600dp`, `foldable_tabletop_600dp`,
 * `tablet_1024dp`) and that representative core screens have committed `font_scale_1.5x`,
 * `density_compact`, and `density_comfortable` golden PNGs.
 *
 * Fails immediately with the missing screen ID and bucket names when a new canonical screen is
 * added to [CatalogScreenRegistry.ENTRIES] without recording its golden PNGs via:
 * `./gradlew :app:recordRoborazziDebug --tests "*CatalogFormFactorVisualSnapshotTest" --dependency-verification=strict`
 */
class CatalogVisualSnapshotCompletenessTest {

    @Test
    fun all23CanonicalScreensHaveCommittedGoldenPngsAcrossAllFormFactors() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val registeredIds = CatalogScreenRegistry.ENTRIES.map { it.id }
        assertEquals(
            "Expected 23 canonical screens in CatalogScreenRegistry.ENTRIES",
            23,
            registeredIds.size,
        )

        val missing = findMissingOrInvalidGoldens(
            snapshotsDir = snapshotsDir,
            screenIds = registeredIds,
            buckets = CatalogVisualSnapshotSpec.REQUIRED_FORM_FACTOR_BUCKETS,
        )
        assertTrue(
            "Missing or invalid catalog form-factor Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*CatalogFormFactorVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun representativeCoreScreensHaveCommittedFontScaleAndDensityGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val representativeIds = CatalogVisualSnapshotSpec.REPRESENTATIVE_ACCESSIBILITY_SCREEN_IDS
        assertTrue(
            "Expected non-empty representative accessibility screen list",
            representativeIds.isNotEmpty(),
        )
        for (id in representativeIds) {
            assertTrue(
                "Representative screen '$id' must exist in CatalogScreenRegistry.BY_ID",
                id in CatalogScreenRegistry.BY_ID,
            )
        }

        val missing = findMissingOrInvalidGoldens(
            snapshotsDir = snapshotsDir,
            screenIds = representativeIds,
            buckets = CatalogVisualSnapshotSpec.ACCESSIBILITY_AND_DENSITY_BUCKETS,
        )
        assertTrue(
            "Missing or invalid font-scale/density Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*CatalogFormFactorVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun completenessValidatorDetectsMissingScreenAndFormFactorGoldens() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val missing = findMissingOrInvalidGoldens(
            snapshotsDir = snapshotsDir,
            screenIds = listOf("unrecorded_future_screen"),
            buckets = CatalogVisualSnapshotSpec.REQUIRED_FORM_FACTOR_BUCKETS,
        )
        assertEquals(
            "Expected one failure per required form factor for an unrecorded screen",
            CatalogVisualSnapshotSpec.REQUIRED_FORM_FACTOR_BUCKETS.size,
            missing.size,
        )
        for (bucket in CatalogVisualSnapshotSpec.REQUIRED_FORM_FACTOR_BUCKETS) {
            assertTrue(
                "Failure report must identify screen ID and bucket '$bucket'",
                missing.any { it.contains("unrecorded_future_screen") && it.contains(bucket) },
            )
        }
    }

    @Test
    fun phoneCatalogAll23ScreenBucketsHaveCommittedGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val registeredIds = CatalogScreenRegistry.ENTRIES.map { it.id }
        val expectedFiles = PhoneCatalogVisualSnapshotSpec.ALL_23_SCREEN_BUCKETS.flatMap { bucket ->
            registeredIds.map { screenId ->
                "screen=$screenId bucket=$bucket" to
                    PhoneCatalogVisualSnapshotSpec.snapshotFileName(bucket = bucket, screenId = screenId)
            }
        }
        val missing = findMissingOrInvalidNamedGoldens(snapshotsDir, expectedFiles)
        assertTrue(
            "Missing or invalid PhoneCatalogVisualSnapshotTest 23-screen golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*PhoneCatalogVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun phoneCatalogExpandedBucketsAndAll21NavChromePacksHaveCommittedGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val representativeIds = PhoneCatalogVisualSnapshotSpec.REPRESENTATIVE_PHONE_SCREEN_IDS
        for (id in representativeIds) {
            assertTrue(
                "Representative phone screen '$id' must exist in CatalogScreenRegistry.BY_ID",
                id in CatalogScreenRegistry.BY_ID,
            )
        }

        val expandedFiles = PhoneCatalogVisualSnapshotSpec.EXPANDED_REPRESENTATIVE_BUCKETS.flatMap { bucket ->
            representativeIds.map { screenId ->
                "screen=$screenId bucket=$bucket" to
                    PhoneCatalogVisualSnapshotSpec.snapshotFileName(bucket = bucket, screenId = screenId)
            }
        }
        val navChromeFiles = LayoutPacks.ALL.map { pack ->
            "pack=${pack.key} (${pack.navChrome})" to
                PhoneCatalogVisualSnapshotSpec.navChromePackSnapshotFileName(pack)
        }

        val missing = findMissingOrInvalidNamedGoldens(snapshotsDir, expandedFiles + navChromeFiles)
        assertTrue(
            "Missing or invalid expanded phone/NavChrome Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*PhoneCatalogVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun modalBottomSheetsHaveCommittedGoldenPngsAcrossPhoneConfigs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val expectedFiles = ModalSheetVisualSnapshotSpec.REQUIRED_PHONE_BUCKETS.flatMap { bucket ->
            ModalSheetVisualSnapshotSpec.REQUIRED_SHEETS.map { sheetId ->
                "sheet=$sheetId bucket=$bucket" to
                    ModalSheetVisualSnapshotSpec.snapshotFileName(bucket = bucket, sheetId = sheetId)
            }
        }
        val missing = findMissingOrInvalidNamedGoldens(snapshotsDir, expectedFiles)
        assertTrue(
            "Missing or invalid modal bottom sheet Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*ResponsiveLayoutsVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    private fun findMissingOrInvalidNamedGoldens(
        snapshotsDir: File,
        expected: List<Pair<String, String>>,
    ): List<String> {
        val issues = mutableListOf<String>()
        for ((label, fileName) in expected) {
            val file = File(snapshotsDir, fileName)
            when {
                !file.isFile -> {
                    issues += "$label: missing golden PNG '$fileName'"
                }

                file.length() < PNG_SIGNATURE.size -> {
                    issues += "$label: empty or truncated PNG '$fileName' (${file.length()} bytes)"
                }

                !hasPngSignature(file) -> {
                    issues += "$label: invalid PNG header in '$fileName'"
                }
            }
        }
        return issues
    }

    private fun resolveSnapshotsDirectory(): File {
        val candidates = listOf(
            File("src/test/snapshots"),
            File("app/src/test/snapshots"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error(
                "Unable to locate Roborazzi snapshots directory. Checked: " +
                    candidates.joinToString { it.absolutePath },
            )
    }

    private fun findMissingOrInvalidGoldens(
        snapshotsDir: File,
        screenIds: List<String>,
        buckets: List<String>,
    ): List<String> {
        val issues = mutableListOf<String>()
        for (screenId in screenIds) {
            for (bucket in buckets) {
                val fileName = CatalogVisualSnapshotSpec.snapshotFileName(
                    screenId = screenId,
                    bucket = bucket,
                )
                val file = File(snapshotsDir, fileName)
                when {
                    !file.isFile -> {
                        issues += "screen=$screenId bucket=$bucket: missing golden PNG '$fileName'"
                    }

                    file.length() < PNG_SIGNATURE.size -> {
                        issues += "screen=$screenId bucket=$bucket: empty or truncated PNG '$fileName' (${file.length()} bytes)"
                    }

                    !hasPngSignature(file) -> {
                        issues += "screen=$screenId bucket=$bucket: invalid PNG header in '$fileName'"
                    }
                }
            }
        }
        return issues
    }

    private fun hasPngSignature(file: File): Boolean {
        val header = ByteArray(PNG_SIGNATURE.size)
        val read = file.inputStream().use { it.read(header) }
        return read == PNG_SIGNATURE.size && header.contentEquals(PNG_SIGNATURE)
    }

    private companion object {
        val PNG_SIGNATURE = byteArrayOf(
            0x89.toByte(),
            0x50,
            0x4E,
            0x47,
            0x0D,
            0x0A,
            0x1A,
            0x0A,
        )
    }
}
