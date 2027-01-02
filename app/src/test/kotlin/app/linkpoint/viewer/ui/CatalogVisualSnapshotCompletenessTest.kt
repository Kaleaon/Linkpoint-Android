package app.linkpoint.viewer.ui

import app.linkpoint.viewer.theme.LayoutPacks
import com.dropbox.differ.ImageComparator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/**
 * CI completeness and deduplication guardrail verifying that:
 * - Every canonical screen in [CatalogScreenRegistry.ENTRIES] has committed, valid Roborazzi golden
 *   PNGs under `app/src/test/snapshots/` for all required dark form factors and the light palette.
 * - Representative core screens have committed golden PNGs for all accessibility & density buckets
 *   (`font_scale_1.5x`, `font_scale_2.0x`, `density_compact`, `foldable_book_font_scale_1.5x`,
 *   `foldable_tabletop_font_scale_1.5x`, `tablet_density_compact`).
 * - All 21 canonical layout packs in [LayoutPacks.ALL] have committed phone and tablet shell PNGs.
 * - All registered overlay, dialog, drawer, and desktop chrome surfaces in
 *   [OverlayAndDesktopVisualSnapshotSpec.REQUIRED_SNAPSHOTS] have committed golden PNGs.
 * - Zero pairs of distinct catalog buckets for the same screen produce byte-identical PNGs.
 */
class CatalogVisualSnapshotCompletenessTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun allVisualSnapshotTestSuitesAreRegisteredInRegistry() {
        val testSourceDir = resolveTestKotlinSourceDirectory()
        val discoveredSuites = testSourceDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith("VisualSnapshotTest.kt") }
            .map { it.name.removeSuffix(".kt") }
            .sorted()
            .toList()
        val registeredSuites = VisualSnapshotSuiteRegistry.ALL_SUITES
            .map { it.suiteClassName }
            .sorted()

        assertEquals(
            "Duplicate suite registrations in VisualSnapshotSuiteRegistry.ALL_SUITES",
            registeredSuites.size,
            registeredSuites.toSet().size,
        )
        assertEquals(
            "Every *VisualSnapshotTest.kt suite must be registered in VisualSnapshotSuiteRegistry.ALL_SUITES.\n" +
                "Unregistered: ${discoveredSuites - registeredSuites.toSet()}\n" +
                "Stale registrations: ${registeredSuites - discoveredSuites.toSet()}",
            discoveredSuites,
            registeredSuites,
        )
    }

    @Test
    fun desktopSnapshotDefaultsEnforceStrictThresholdWhilePreservingPhoneAndTabletDefault() {
        val defaultThreshold = VisualSnapshotTestSupport.DEFAULT_CHANGE_THRESHOLD
        val desktopThreshold = VisualSnapshotTestSupport.DESKTOP_CHANGE_THRESHOLD

        assertEquals(
            "Phone and tablet DEFAULT_CHANGE_THRESHOLD must preserve the 1% (0.01f) threshold",
            0.01f,
            defaultThreshold,
            0.00001f,
        )
        assertTrue(
            "DESKTOP_CHANGE_THRESHOLD must enforce a strict threshold (<= 0.002f) to catch thin desktop chrome regressions, got $desktopThreshold",
            desktopThreshold <= 0.002f && desktopThreshold > 0f,
        )
        assertSame(
            "1440dp desktop viewports must default to DESKTOP_COMPARE_OPTIONS",
            VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS,
            VisualSnapshotTestSupport.defaultCompareOptionsForViewport(1440f),
        )
        assertSame(
            "Wider desktop viewports (>= 1440dp) must default to DESKTOP_COMPARE_OPTIONS",
            VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS,
            VisualSnapshotTestSupport.defaultCompareOptionsForViewport(1920f),
        )
        assertSame(
            "Compact phone viewports (360dp) must keep DEFAULT_COMPARE_OPTIONS",
            VisualSnapshotTestSupport.DEFAULT_COMPARE_OPTIONS,
            VisualSnapshotTestSupport.defaultCompareOptionsForViewport(360f),
        )
        assertSame(
            "Tablet viewports (1024dp) must keep DEFAULT_COMPARE_OPTIONS",
            VisualSnapshotTestSupport.DEFAULT_COMPARE_OPTIONS,
            VisualSnapshotTestSupport.defaultCompareOptionsForViewport(1024f),
        )

        // Verify the actual Roborazzi resultValidator on a 1440x900 canvas (1,296,000 pixels):
        // 0.3% diff (3,888 px) must fail DESKTOP_COMPARE_OPTIONS (0.2% cap = 2,592 px)
        // while still passing phone/tablet DEFAULT_COMPARE_OPTIONS (1% cap = 12,960 px).
        val desktopCanvasPixels = 1440 * 900
        val subtleChromeRegression = ImageComparator.ComparisonResult(
            width = 1440,
            height = 900,
            pixelCount = desktopCanvasPixels,
            pixelDifferences = 3_888,
        )
        val tinyAntialiasJitter = ImageComparator.ComparisonResult(
            width = 1440,
            height = 900,
            pixelCount = desktopCanvasPixels,
            pixelDifferences = 1_000,
        )
        assertFalse(
            "DESKTOP_COMPARE_OPTIONS must reject a 0.3% (3,888 px) chrome regression on 1440x900",
            VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS.resultValidator(subtleChromeRegression),
        )
        assertTrue(
            "DESKTOP_COMPARE_OPTIONS must allow minor sub-threshold antialiasing jitter (< 0.2%)",
            VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS.resultValidator(tinyAntialiasJitter),
        )
        assertTrue(
            "DEFAULT_COMPARE_OPTIONS must still allow a 0.3% diff on non-desktop viewports",
            VisualSnapshotTestSupport.DEFAULT_COMPARE_OPTIONS.resultValidator(subtleChromeRegression),
        )
    }

    @Test
    fun sub1440dpDesktopSnapshotSuitesEnforceStrictDesktopThreshold() {
        assertSame(
            "1440dp desktop viewports must default to DESKTOP_COMPARE_OPTIONS",
            VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS,
            VisualSnapshotTestSupport.defaultCompareOptionsForViewport(1440f),
        )
        assertSame(
            "Sub-1440dp non-desktop viewports must default to DEFAULT_COMPARE_OPTIONS",
            VisualSnapshotTestSupport.DEFAULT_COMPARE_OPTIONS,
            VisualSnapshotTestSupport.defaultCompareOptionsForViewport(1280f),
        )

        val expectedLayoutPackDesktopSnapshots = LayoutPacks.ALL.map { pack ->
            LayoutPackVisualSnapshotSpec.snapshotFileName(
                packKey = pack.key,
                bucket = LayoutPackVisualSnapshotSpec.BUCKET_DESKTOP_1280DP_CHAT,
            )
        }
        assertEquals(21, expectedLayoutPackDesktopSnapshots.size)
        for (fileName in expectedLayoutPackDesktopSnapshots) {
            assertSame(
                "LayoutPackVisualSnapshotSpec.$fileName must resolve to DESKTOP_COMPARE_OPTIONS at 1280dp",
                VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS,
                LayoutPackVisualSnapshotSpec.compareOptionsForSnapshot(fileName, viewportWidthDp = 1280f),
            )
        }
        val phoneLayoutPackFile = LayoutPackVisualSnapshotSpec.snapshotFileName(
            packKey = LayoutPacks.ALL.first().key,
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_PHONE_360DP,
        )
        assertSame(
            "Non-desktop layout-pack snapshot $phoneLayoutPackFile must keep DEFAULT_COMPARE_OPTIONS",
            VisualSnapshotTestSupport.DEFAULT_COMPARE_OPTIONS,
            LayoutPackVisualSnapshotSpec.compareOptionsForSnapshot(phoneLayoutPackFile, viewportWidthDp = 360f),
        )

        val overlayDesktopSnapshots = listOf(
            OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_DARK,
            OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_LIGHT,
            OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_MAC_AQUA_LIGHT,
            OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_MAC_AQUA_DARK,
            OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_STARGATE,
        )
        for (fileName in overlayDesktopSnapshots) {
            assertSame(
                "OverlayAndDesktopVisualSnapshotSpec.$fileName must resolve to DESKTOP_COMPARE_OPTIONS at 1024dp",
                VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS,
                OverlayAndDesktopVisualSnapshotSpec.compareOptionsForSnapshot(fileName, viewportWidthDp = 1024f),
            )
        }

        val lcarsDesktopSnapshots = listOf(
            LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE,
            LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE_RTL_SCALED,
            LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER,
            LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_150,
            LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_200,
            LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_RTL,
            LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD,
            LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD_HIGH_CONTRAST,
        )
        for (fileName in lcarsDesktopSnapshots) {
            assertSame(
                "LcarsVisualSnapshotSpec.$fileName must resolve to DESKTOP_COMPARE_OPTIONS at 1024dp",
                VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS,
                LcarsVisualSnapshotSpec.compareOptionsForSnapshot(fileName, viewportWidthDp = 1024f),
            )
        }

        val m3DesktopSnapshots = listOf(
            M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_DARK_DESKTOP_WORKSPACE,
            M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_DARK_HIGH_CONTRAST_DESKTOP_WORKSPACE,
            M3ExpressiveVisualSnapshotSpec.SNAPSHOT_TABLET_MATERIAL_LIGHT_DESKTOP_WORKSPACE,
        )
        for (fileName in m3DesktopSnapshots) {
            assertSame(
                "M3ExpressiveVisualSnapshotSpec.$fileName must resolve to DESKTOP_COMPARE_OPTIONS at 1024dp",
                VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS,
                M3ExpressiveVisualSnapshotSpec.compareOptionsForSnapshot(fileName, viewportWidthDp = 1024f),
            )
        }

        for (suite in VisualSnapshotSuiteRegistry.ALL_SUITES) {
            val expectedSet = suite.expectedSnapshotFileNames.toSet()
            val invalidStrictEntries = suite.strictDesktopSnapshotFileNames.filter { it !in expectedSet }
            assertTrue(
                "Suite '${suite.suiteClassName}' declared unknown strictDesktopSnapshotFileNames: $invalidStrictEntries",
                invalidStrictEntries.isEmpty(),
            )
        }
    }

    @Test
    fun desktop1440dpSuiteCoversRtlAndScaledFontAccessibilityVariants() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val expectedVariantFiles = DesktopFloaterChromeMatrixVisualSnapshotSpec.ACCESSIBILITY_VARIANT_SNAPSHOT_FILES
        assertEquals(
            "Expected 12 committed 1440x900 desktop accessibility variant goldens (3 packs x 4 variants)",
            12,
            expectedVariantFiles.size,
        )
        assertTrue(
            "DesktopFloaterChromeMatrixVisualSnapshotSpec must include RTL 1440x900 goldens",
            expectedVariantFiles.any { it.endsWith("_rtl.png") },
        )
        assertTrue(
            "DesktopFloaterChromeMatrixVisualSnapshotSpec must include 1.5x font-scale 1440x900 goldens",
            expectedVariantFiles.any { it.endsWith("_font_scale_150.png") },
        )
        assertTrue(
            "DesktopFloaterChromeMatrixVisualSnapshotSpec must include 2.0x font-scale 1440x900 goldens",
            expectedVariantFiles.any { it.endsWith("_font_scale_200.png") },
        )
        assertTrue(
            "DesktopFloaterChromeMatrixVisualSnapshotSpec must include high-contrast 1440x900 goldens",
            expectedVariantFiles.any { it.endsWith("_high_contrast.png") },
        )

        val labeled = expectedVariantFiles.map { fileName ->
            "desktop1440dp_accessibility=$fileName" to fileName
        }
        val missing = findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = labeled)
        assertTrue(
            "Missing or invalid 1440x900 desktop accessibility golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*DesktopFloaterChromeMatrixVisualSnapshotTest.desktop1440dpFloaterAccessibilityVariantsSnapshotsAndInvariants\" --dependency-verification=strict",
            missing.isEmpty(),
        )

        val hashes = expectedVariantFiles.associateWith { fileName ->
            sha256Hex(File(snapshotsDir, fileName))
        }
        assertEquals(
            "Each 1440x900 desktop accessibility variant golden must produce a distinct PNG hash",
            expectedVariantFiles.size,
            hashes.values.toSet().size,
        )
    }

    @Test
    fun allRegisteredVisualSnapshotSuitesHaveCommittedValidGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val missing = mutableListOf<String>()
        for (suite in VisualSnapshotSuiteRegistry.ALL_SUITES) {
            assertTrue(
                "Suite '${suite.suiteClassName}' must declare at least one expected golden PNG",
                suite.expectedSnapshotFileNames.isNotEmpty(),
            )
            val labeled = suite.expectedSnapshotFileNames.map { fileName ->
                "suite=${suite.suiteClassName} file=$fileName" to fileName
            }
            missing += findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = labeled)
        }
        assertTrue(
            "Missing or invalid Roborazzi golden PNGs across registered suites (${missing.size}):\n" +
                missing.joinToString("\n"),
            missing.isEmpty(),
        )
    }

    @Test
    fun allCanonicalScreensWithNonShellChromeBaselineEntriesAreRepresentative() {
        val parsed = LayoutInvariantBaseline.loadParsedShards()
        val missing = findNonShellChromeBaselineScreensMissingFromRepresentativeSet(
            baselineEntries = parsed.entries,
            representativeScreenIds = CatalogScreenRegistry.ALL_ENTRIES.mapTo(linkedSetOf()) { it.id },
        )
        assertTrue(
            "Registered catalog screen(s) with non-shell-chrome layout_invariant_baseline/ entries are missing from " +
                "CatalogScreenRegistry.ALL_ENTRIES: $missing\n" +
                "Record missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*CatalogFormFactorVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun baselineCoverageValidatorDetectsMissingNonShellChromeRepresentativeScreen() {
        val syntheticEntries = setOf(
            "cache|compact_phone_360dp_shell_chrome_font_scale_2.0x|text_visual_overflow|text='Ahern · 128,128'",
            "cache|font_scale_2.0x_360dp|collapsed_node|text='Clear Cache'",
            "asset_upload|compact_phone_360dp_shell_chrome_font_scale_2.0x|collapsed_node|tag='quote_fee_summary'",
            "parcel|compact_phone_360dp_shell_chrome_font_scale_2.0x|sibling_overlap|tag='parcel_action_about_region' <-> tag='parcel_action_teleport_here'",
            "overlay_desktop_workspace_dark|overlay_desktop_workspace_dark|min_touch_target|tag='desktop_dock_btn_ao'",
        )
        val missing = findNonShellChromeBaselineScreensMissingFromRepresentativeSet(
            baselineEntries = syntheticEntries,
            representativeScreenIds = setOf("parcel"),
        )
        assertEquals(listOf("asset_upload", "cache"), missing)
    }

    @Test
    fun allOverlaysWithBaselineEntriesAreCoveredByStressSnapshots() {
        val parsed = LayoutInvariantBaseline.loadParsedShards()
        val missing = findBaselineOverlaysMissingFromStressSet(
            baselineEntries = parsed.entries,
            stressOverlaySurfaceIds = CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS.toSet(),
        )
        assertTrue(
            "Overlay surface(s) with layout_invariant_baseline/ entries are missing from " +
                "CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS: $missing\n" +
                "Add them to CatalogOverlayVisualSnapshotSpec and record missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*CatalogOverlayVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun overlayBaselineCoverageValidatorDetectsMissingViolatingOverlays() {
        val syntheticEntries = setOf(
            "phototools_drawer|overlay_matrix_landscape_640x360dp|collapsed_node|tag='phototools_fmt_jpeg'",
            "world_tools_menu_sheet|overlay_matrix_foldable_book_600dp|collapsed_node|tag='world_area_search_chip'",
            "places_drawer|overlay_matrix_phone_360dp|min_touch_target|tag='places_tab'",
            "asset_upload|compact_phone_360dp_shell_chrome_font_scale_2.0x|collapsed_node|tag='quote_fee_summary'",
        )
        val missing = findBaselineOverlaysMissingFromStressSet(
            baselineEntries = syntheticEntries,
            stressOverlaySurfaceIds = setOf("places_drawer"),
        )
        assertEquals(listOf("phototools_drawer", "world_tools_menu_sheet"), missing)
    }

    @Test
    fun allAccessibilityAndDensityBucketsMapToFullCatalogMatrixConfigs() {
        val unmapped = findAccessibilityBucketsMissingFromMatrixConfigs(
            buckets = CatalogVisualSnapshotSpec.ACCESSIBILITY_AND_DENSITY_BUCKETS,
            fullCatalogMatrixConfigNames = CatalogFormFactorMatrixComposeRobolectricTest.FULL_CATALOG_MATRIX_CONFIG_NAMES,
        )
        assertTrue(
            "Snapshot bucket(s) in CatalogVisualSnapshotSpec.ACCESSIBILITY_AND_DENSITY_BUCKETS do not map to a " +
                "45-screen matrix config in CatalogFormFactorMatrixComposeRobolectricTest.FULL_CATALOG_MATRIX_CONFIG_NAMES " +
                "(${unmapped.size}):\n" +
                unmapped.joinToString("\n") +
                "\nAdd a 45-screen matrix test to CatalogFormFactorMatrixComposeRobolectricTest and map the bucket " +
                "in CatalogVisualSnapshotSpec.invariantConfigNameForBucket.",
            unmapped.isEmpty(),
        )
    }

    @Test
    fun bucketToMatrixParityValidatorDetectsMissingMatrixConfig() {
        val reducedConfigs = CatalogFormFactorMatrixComposeRobolectricTest.FULL_CATALOG_MATRIX_CONFIG_NAMES -
            "compact_phone_360dp_density_compact"
        val unmapped = findAccessibilityBucketsMissingFromMatrixConfigs(
            buckets = CatalogVisualSnapshotSpec.ACCESSIBILITY_AND_DENSITY_BUCKETS,
            fullCatalogMatrixConfigNames = reducedConfigs,
        )
        assertEquals(
            listOf("bucket=density_compact -> invariantConfig=compact_phone_360dp_density_compact"),
            unmapped,
        )
    }

    @Test
    fun allNonProductionShellAndCommerceModalConcreteOverlaysAreSnapshotted() {
        val missing = findTieredConcreteOverlaysMissingFromSnapshots(
            concreteEntries = OverlayRegistry.CONCRETE_ENTRIES,
            snapshottedSurfaceIds = CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS.toSet(),
        )
        assertTrue(
            "Tiered concrete overlay(s) (matching CatalogOverlayVisualSnapshotSpec.isPrimaryTierOverlay) " +
                "are missing from CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nEnsure they are promoted by CatalogOverlayVisualSnapshotSpec.isPrimaryTierOverlay and record " +
                "golden PNGs with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*CatalogOverlayVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun tieredOverlayCompletenessValidatorDetectsMissingNonProductionShellOrCommerceModal() {
        val reducedSnapshotted = CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS.toSet() -
            setOf("friend_detail_sheet", "script_caution_modal")
        val missing = findTieredConcreteOverlaysMissingFromSnapshots(
            concreteEntries = OverlayRegistry.CONCRETE_ENTRIES,
            snapshottedSurfaceIds = reducedSnapshotted,
        )
        assertEquals(2, missing.size)
        assertTrue(
            "Expected missing non-production shell overlay 'friend_detail_sheet'; got: $missing",
            missing.any {
                it.contains("friend_detail_sheet") &&
                    it.contains("WRAPPED_CONTENT_IN_PRODUCTION_SHELL")
            },
        )
        assertTrue(
            "Expected missing commerce modal overlay 'script_caution_modal'; got: $missing",
            missing.any {
                it.contains("script_caution_modal") &&
                    it.contains("COMMERCE_CONFIRMATION_MODAL")
            },
        )
    }

    @Test
    fun all23CanonicalScreensHaveCommittedGoldenPngsAcrossAllFormFactors() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val registeredIds = CatalogScreenRegistry.ALL_ENTRIES.map { it.id }
        CatalogVisualSnapshotSpec.assertRegistryContract()
        assertEquals(
            "Expected 49 registered screens (23 canonical + 24 extended + 2 supplemental) in CatalogScreenRegistry.ALL_ENTRIES",
            49,
            registeredIds.size,
        )
        assertEquals(
            "Expected 1372 catalog screen golden PNGs (49 screens x 28 buckets)",
            1372,
            CatalogVisualSnapshotSpec.expectedSnapshotFileNames.size,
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
    fun all23CanonicalScreensHaveCommittedLightThemeGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val registeredIds = CatalogScreenRegistry.ALL_ENTRIES.map { it.id }
        CatalogVisualSnapshotSpec.assertRegistryContract()
        assertEquals(
            "Expected 49 registered screens (23 canonical + 24 extended + 2 supplemental) in CatalogScreenRegistry.ALL_ENTRIES",
            49,
            registeredIds.size,
        )
        assertTrue(
            "CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE must be a light palette",
            CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE.light,
        )

        val missing = findMissingOrInvalidGoldens(
            snapshotsDir = snapshotsDir,
            screenIds = registeredIds,
            buckets = CatalogVisualSnapshotSpec.REQUIRED_LIGHT_BUCKETS,
        )
        assertTrue(
            "Missing or invalid light-theme catalog Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*CatalogFormFactorVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun representativeCoreScreensHaveCommittedFontScaleAndDensityGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val allScreenIds = CatalogScreenRegistry.ALL_ENTRIES.map { it.id }
        assertEquals(
            "Expected 49 registered screens in CatalogScreenRegistry.ALL_ENTRIES",
            49,
            allScreenIds.size,
        )

        val missing = findMissingOrInvalidGoldens(
            snapshotsDir = snapshotsDir,
            screenIds = allScreenIds,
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
    fun all21CanonicalLayoutPacksHaveCommittedPhoneAndTabletGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val packKeys = LayoutPacks.ALL.map { it.key }
        assertEquals(
            "Expected 21 canonical layout packs in LayoutPacks.ALL",
            21,
            packKeys.size,
        )
        assertEquals(
            "Expected 756 layout-pack golden PNGs (21 packs x 36 buckets)",
            756,
            LayoutPackVisualSnapshotSpec.expectedSnapshotFileNames.size,
        )

        val expectedFiles = buildList {
            for (packKey in packKeys) {
                for (bucket in LayoutPackVisualSnapshotSpec.REQUIRED_BUCKETS) {
                    add(
                        "pack=$packKey bucket=$bucket" to LayoutPackVisualSnapshotSpec.snapshotFileName(
                            packKey = packKey,
                            bucket = bucket,
                        ),
                    )
                }
            }
        }
        val missing = findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = expectedFiles)
        assertTrue(
            "Missing or invalid layout-pack Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*LayoutPackMatrixVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun registeredOverlayAndDesktopSurfacesHaveCommittedGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val expectedFiles = OverlayAndDesktopVisualSnapshotSpec.REQUIRED_SNAPSHOTS.map { fileName ->
            "overlay=$fileName" to fileName
        }
        assertTrue(
            "Expected non-empty overlay/desktop snapshot specification",
            expectedFiles.isNotEmpty(),
        )
        val missing = findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = expectedFiles)
        assertTrue(
            "Missing or invalid overlay/desktop Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*OverlayAndDesktopVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun all22CanonicalOverlaysAndCommerceShellHaveCommittedGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val expectedSnapshotEntries = OverlayRegistry.CATALOG_ENTRIES + OverlayRegistry.COMMERCE_CONFIRMATION_SHELL_ENTRY
        val expectedSnapshotSurfaceIds = expectedSnapshotEntries.map { it.surfaceId }.toSet()
        val actualSnapshotSurfaceIds = OverlayRegistry.SNAPSHOT_ENTRIES.map { it.surfaceId }.toSet()
        assertEquals(
            "Duplicate surfaceId entries detected in OverlayRegistry.SNAPSHOT_ENTRIES",
            actualSnapshotSurfaceIds.size,
            OverlayRegistry.SNAPSHOT_ENTRIES.size,
        )
        assertEquals(
            "OverlayRegistry.SNAPSHOT_ENTRIES must match OverlayRegistry.CATALOG_ENTRIES + COMMERCE_CONFIRMATION_SHELL_ENTRY",
            expectedSnapshotSurfaceIds,
            actualSnapshotSurfaceIds,
        )
        val snapshottedSurfaceIds = CatalogOverlayVisualSnapshotSpec.ALL_SNAPSHOT_SURFACE_IDS.toSet()
        val missingConcreteOverlays = OverlayRegistry.CONCRETE_ENTRIES
            .map { it.surfaceId }
            .filter { it !in snapshottedSurfaceIds }
        assertTrue(
            "Concrete overlay(s) in OverlayRegistry.CONCRETE_ENTRIES lack Roborazzi snapshot coverage: " +
                "$missingConcreteOverlays",
            missingConcreteOverlays.isEmpty(),
        )
        val expectedCount = CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS.size *
            (CatalogOverlayVisualSnapshotSpec.REQUIRED_FORM_FACTOR_BUCKETS.size + CatalogOverlayVisualSnapshotSpec.STRESS_BUCKETS.size) +
            CatalogOverlayVisualSnapshotSpec.CORE_CONCRETE_OVERLAY_SURFACE_IDS.size *
            CatalogOverlayVisualSnapshotSpec.CORE_CONCRETE_OVERLAY_BUCKETS.size
        assertEquals(
            "Expected $expectedCount overlay golden PNGs " +
                "(${CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS.size} primary x 12 buckets + " +
                "${CatalogOverlayVisualSnapshotSpec.CORE_CONCRETE_OVERLAY_SURFACE_IDS.size} core concrete x " +
                "${CatalogOverlayVisualSnapshotSpec.CORE_CONCRETE_OVERLAY_BUCKETS.size} buckets)",
            expectedCount,
            CatalogOverlayVisualSnapshotSpec.ALL_EXPECTED_SNAPSHOTS.size,
        )

        val expectedFiles = CatalogOverlayVisualSnapshotSpec.ALL_EXPECTED_SNAPSHOTS.map { fileName ->
            "catalogOverlay=$fileName" to fileName
        }
        val missing = findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = expectedFiles)
        assertTrue(
            "Missing or invalid catalog overlay Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*CatalogOverlayVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun distinctCatalogOverlayBucketsAndOverlaysProduceDistinctPngHashes() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val duplicateIssues = mutableListOf<String>()
        val primaryBuckets = CatalogOverlayVisualSnapshotSpec.REQUIRED_FORM_FACTOR_BUCKETS +
            CatalogOverlayVisualSnapshotSpec.STRESS_BUCKETS

        for (surfaceId in CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS) {
            val bucketFiles = primaryBuckets.map { bucket ->
                bucket to File(
                    snapshotsDir,
                    CatalogOverlayVisualSnapshotSpec.snapshotFileName(
                        surfaceId = surfaceId,
                        bucket = bucket,
                    ),
                )
            }
            duplicateIssues += findDuplicatePngHashes(
                scopeLabel = "catalogOverlay=$surfaceId",
                labeledFiles = bucketFiles,
            )
        }

        for (surfaceId in CatalogOverlayVisualSnapshotSpec.CORE_CONCRETE_OVERLAY_SURFACE_IDS) {
            val bucketFiles = CatalogOverlayVisualSnapshotSpec.CORE_CONCRETE_OVERLAY_BUCKETS.map { bucket ->
                bucket to File(
                    snapshotsDir,
                    CatalogOverlayVisualSnapshotSpec.snapshotFileName(
                        surfaceId = surfaceId,
                        bucket = bucket,
                    ),
                )
            }
            duplicateIssues += findDuplicatePngHashes(
                scopeLabel = "coreConcreteOverlay=$surfaceId",
                labeledFiles = bucketFiles,
            )
        }

        val coreBucketSet = CatalogOverlayVisualSnapshotSpec.CORE_CONCRETE_OVERLAY_BUCKETS.toSet()
        for (bucket in CatalogOverlayVisualSnapshotSpec.REQUIRED_FORM_FACTOR_BUCKETS) {
            val surfaceIdsForBucket = if (bucket in coreBucketSet) {
                CatalogOverlayVisualSnapshotSpec.ALL_SNAPSHOT_SURFACE_IDS
            } else {
                CatalogOverlayVisualSnapshotSpec.PRIMARY_SNAPSHOT_SURFACE_IDS
            }
            val overlayFiles = surfaceIdsForBucket.map { surfaceId ->
                surfaceId to File(
                    snapshotsDir,
                    CatalogOverlayVisualSnapshotSpec.snapshotFileName(
                        surfaceId = surfaceId,
                        bucket = bucket,
                    ),
                )
            }
            duplicateIssues += findDuplicatePngHashes(
                scopeLabel = "catalogOverlayBucket=$bucket",
                labeledFiles = overlayFiles,
            )
        }

        assertTrue(
            "Detected byte-identical PNGs across catalog overlays or buckets (${duplicateIssues.size}):\n" +
                duplicateIssues.joinToString("\n"),
            duplicateIssues.isEmpty(),
        )
    }

    @Test
    fun lcarsSuiteHasCommittedGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val expectedFiles = LcarsVisualSnapshotSpec.REQUIRED_SNAPSHOTS.map { fileName ->
            "lcars=$fileName" to fileName
        }
        assertTrue(
            "Expected non-empty LCARS snapshot specification",
            expectedFiles.isNotEmpty(),
        )
        val missing = findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = expectedFiles)
        assertTrue(
            "Missing or invalid LCARS Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*LcarsVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun m3ExpressiveSuiteHasCommittedGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val expectedFiles = M3ExpressiveVisualSnapshotSpec.REQUIRED_SNAPSHOTS.map { fileName ->
            "m3_expressive=$fileName" to fileName
        }
        assertTrue(
            "Expected non-empty M3 Expressive snapshot specification",
            expectedFiles.isNotEmpty(),
        )
        val missing = findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = expectedFiles)
        assertTrue(
            "Missing or invalid M3 Expressive Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*M3ExpressiveVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun all23CanonicalScreensHaveCommittedPhoneCatalogGoldenPngs() {
        val snapshotsDir = resolveSnapshotsDirectory()
        CatalogVisualSnapshotSpec.assertRegistryContract()
        val registeredIds = CatalogScreenRegistry.CATALOG_ENTRIES.map { it.id }
        assertEquals(
            "Expected 47 catalog screens (23 canonical + 24 extended) in CatalogScreenRegistry.CATALOG_ENTRIES",
            47,
            registeredIds.size,
        )

        val expectedFiles = buildList {
            for (bucket in PhoneCatalogVisualSnapshotSpec.REQUIRED_BUCKETS) {
                for (screenId in PhoneCatalogVisualSnapshotSpec.expectedScreenIdsForBucket(bucket)) {
                    add(
                        "screen=$screenId phoneBucket=$bucket" to PhoneCatalogVisualSnapshotSpec.snapshotFileName(
                            screenId = screenId,
                            bucket = bucket,
                        ),
                    )
                }
            }
        }
        val missing = findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = expectedFiles)
        assertTrue(
            "Missing or invalid phone-catalog Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*PhoneCatalogVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun distinctCatalogBucketsProduceDistinctPngHashes() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val duplicateIssues = mutableListOf<String>()

        for (entry in CatalogScreenRegistry.ALL_ENTRIES) {
            val bucketFiles = CatalogVisualSnapshotSpec.ALL_BUCKETS.map { bucket ->
                bucket to File(
                    snapshotsDir,
                    CatalogVisualSnapshotSpec.snapshotFileName(screenId = entry.id, bucket = bucket),
                )
            }
            duplicateIssues += findDuplicatePngHashes(
                scopeLabel = "screen=${entry.id}",
                labeledFiles = bucketFiles,
            )
        }

        assertTrue(
            "Detected byte-identical PNGs across distinct catalog buckets (${duplicateIssues.size}):\n" +
                duplicateIssues.joinToString("\n"),
            duplicateIssues.isEmpty(),
        )
    }

    @Test
    fun distinctScreensWithinSameBucketProduceDistinctPngHashes() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val screenIds = CatalogScreenRegistry.ALL_ENTRIES.map { it.id }
        val duplicateIssues = mutableListOf<String>()

        for (bucket in PhoneCatalogVisualSnapshotSpec.REQUIRED_BUCKETS) {
            val screenFiles = PhoneCatalogVisualSnapshotSpec.expectedScreenIdsForBucket(bucket).map { screenId ->
                screenId to File(
                    snapshotsDir,
                    PhoneCatalogVisualSnapshotSpec.snapshotFileName(screenId = screenId, bucket = bucket),
                )
            }
            duplicateIssues += findDuplicatePngHashes(
                scopeLabel = "phoneBucket=$bucket",
                labeledFiles = screenFiles,
            )
        }

        for (bucket in CatalogVisualSnapshotSpec.ALL_BUCKETS) {
            val screenFiles = screenIds.map { screenId ->
                screenId to File(
                    snapshotsDir,
                    CatalogVisualSnapshotSpec.snapshotFileName(screenId = screenId, bucket = bucket),
                )
            }
            duplicateIssues += findDuplicatePngHashes(
                scopeLabel = "catalogBucket=$bucket",
                labeledFiles = screenFiles,
            )
        }

        assertTrue(
            "Detected byte-identical PNGs across distinct screens within the same bucket (${duplicateIssues.size}):\n" +
                duplicateIssues.joinToString("\n"),
            duplicateIssues.isEmpty(),
        )
    }

    @Test
    fun noOrphanedSpecManagedSnapshotPngsExistOnDisk() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val orphans = findOrphanedRegisteredSnapshotPngs(
            snapshotsDir = snapshotsDir,
            expectedFiles = VisualSnapshotSuiteRegistry.ALL_EXPECTED_SNAPSHOT_FILES,
        )
        assertTrue(
            "Found orphaned PNGs in ${snapshotsDir.path} not owned by any registered suite (${orphans.size}):\n" +
                orphans.joinToString("\n"),
            orphans.isEmpty(),
        )
    }

    @Test
    fun noCrossSuiteByteIdenticalSnapshotPngsExist() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val duplicates = findCrossSuiteDuplicatePngHashes(
            snapshotsDir = snapshotsDir,
            allowedCanonicalAnchors = ALLOWED_CROSS_SUITE_CANONICAL_ANCHORS,
        )
        assertTrue(
            "Detected cross-suite byte-identical PNGs across ${snapshotsDir.path} (${duplicates.size}):\n" +
                duplicates.joinToString("\n"),
            duplicates.isEmpty(),
        )
    }

    @Test
    fun fontScale200AndFlipPhoneShellChromeSnapshotsDifferFromBaselineCounterparts() {
        val snapshotsDir = resolveSnapshotsDirectory()
        val identicalPairs = mutableListOf<String>()

        val responsivePrefix = "app.linkpoint.viewer.ui.ResponsiveLayoutsVisualSnapshotTest."
        val fontScale200Pairs = listOf(
            "${responsivePrefix}compactPhone360dpFontScale200NotecardBottomSheet.png" to
                "${responsivePrefix}compactPhone360dpNotecardBottomSheet.png",
            "${responsivePrefix}compactPhone360dpFontScale200AppearanceBottomSheet.png" to
                "${responsivePrefix}compactPhone360dpAppearanceBottomSheet.png",
            "${responsivePrefix}compactPhone360dpFontScale200InventoryCreateMenuBottomSheet.png" to
                "${responsivePrefix}compactPhone360dpInventoryCreateMenuBottomSheet.png",
        ) + ModalSheetVisualSnapshotSpec.REQUIRED_SHEETS.map { sheetId ->
            ModalSheetVisualSnapshotSpec.snapshotFileName(
                bucket = ModalSheetVisualSnapshotSpec.BUCKET_PHONE_360DP_FONT_SCALE_200,
                sheetId = sheetId,
            ) to ModalSheetVisualSnapshotSpec.snapshotFileName(
                bucket = ModalSheetVisualSnapshotSpec.BUCKET_PHONE_360DP,
                sheetId = sheetId,
            )
        }

        for ((scaledName, baseName) in fontScale200Pairs) {
            val scaledFile = File(snapshotsDir, scaledName)
            val baseFile = File(snapshotsDir, baseName)
            assertTrue("Missing FontScale200 snapshot PNG: $scaledName", scaledFile.isFile)
            assertTrue("Missing 1.0x baseline snapshot PNG: $baseName", baseFile.isFile)
            val scaledHash = sha256Hex(scaledFile)
            val baseHash = sha256Hex(baseFile)
            if (scaledHash == baseHash) {
                identicalPairs += "FontScale200 matches 1.0x (sha256=${scaledHash.take(12)}): $scaledName == $baseName"
            }
        }

        val flipScreens = PhoneCatalogVisualSnapshotSpec.expectedScreenIdsForBucket(
            PhoneCatalogVisualSnapshotSpec.BUCKET_FLIP_PHONE_320DP_SHELL_CHROME,
        )
        for (screenId in flipScreens) {
            val flipName = PhoneCatalogVisualSnapshotSpec.snapshotFileName(
                bucket = PhoneCatalogVisualSnapshotSpec.BUCKET_FLIP_PHONE_320DP_SHELL_CHROME,
                screenId = screenId,
            )
            val compactName = PhoneCatalogVisualSnapshotSpec.snapshotFileName(
                bucket = PhoneCatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_320DP,
                screenId = screenId,
            )
            val flipFile = File(snapshotsDir, flipName)
            val compactFile = File(snapshotsDir, compactName)
            assertTrue("Missing flipPhone320dpShellChrome snapshot PNG: $flipName", flipFile.isFile)
            if (!compactFile.isFile) continue
            val flipHash = sha256Hex(flipFile)
            val compactHash = sha256Hex(compactFile)
            if (flipHash == compactHash) {
                identicalPairs += "flipPhone320dpShellChrome matches compactPhone320dp (sha256=${flipHash.take(12)}): $flipName == $compactName"
            }
        }

        val fontScaleBucketsToCompare = listOf(
            PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_1_5X,
            PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_2_0X,
        )
        for (screenId in PhoneCatalogVisualSnapshotSpec.REPRESENTATIVE_PHONE_SCREEN_IDS) {
            val labeled = (listOf(PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP) + fontScaleBucketsToCompare)
                .map { bucket ->
                    bucket to File(
                        snapshotsDir,
                        PhoneCatalogVisualSnapshotSpec.snapshotFileName(bucket = bucket, screenId = screenId),
                    )
                }
            identicalPairs += findDuplicatePngHashes(
                scopeLabel = "phoneCatalogFontScale=$screenId",
                labeledFiles = labeled,
            )
        }

        assertTrue(
            "Detected byte-identical snapshot pairs that must differ (${identicalPairs.size}):\n" +
                identicalPairs.joinToString("\n"),
            identicalPairs.isEmpty(),
        )
    }

    @Test
    fun orphanValidatorDetectsUnexpectedSpecManagedPngs() {
        val dir = tempFolder.newFolder("orphan_check")
        val payload = PNG_SIGNATURE + byteArrayOf(1, 2, 3, 4)
        File(dir, "catalog_chat_compact_phone_360dp.png").writeBytes(payload)
        File(dir, "catalog_chat_density_comfortable.png").writeBytes(payload)
        File(dir, "layout_pack_legacy_phone_360dp.png").writeBytes(payload)
        File(dir, "overlay_retired_modal.png").writeBytes(payload)
        File(dir, "${PhoneCatalogVisualSnapshotSpec.SNAPSHOT_PREFIX}.retiredBucket_chat.png").writeBytes(payload)
        File(dir, "app.linkpoint.viewer.ui.MetroVisualSnapshotTest.tile.png").writeBytes(payload)

        val orphans = findOrphanedSpecManagedPngs(
            snapshotsDir = dir,
            expectedCatalogFiles = setOf("catalog_chat_compact_phone_360dp.png"),
            expectedLayoutPackFiles = emptySet(),
            expectedOverlayFiles = emptySet(),
            expectedPhoneCatalogFiles = emptySet(),
        )
        assertEquals("Expected 4 spec-managed orphan PNGs", 4, orphans.size)
        assertTrue(orphans.any { it.contains("catalog_chat_density_comfortable.png") })
        assertTrue(orphans.any { it.contains("layout_pack_legacy_phone_360dp.png") })
        assertTrue(orphans.any { it.contains("overlay_retired_modal.png") })
        assertTrue(orphans.any { it.contains("retiredBucket_chat.png") })
    }

    @Test
    fun crossSuiteDuplicateHashValidatorDetectsIdenticalPngsAcrossSuites() {
        val dir = tempFolder.newFolder("cross_suite_dup_check")
        val duplicatePayload = PNG_SIGNATURE + byteArrayOf(9, 8, 7, 6)
        val uniquePayload = PNG_SIGNATURE + byteArrayOf(1, 2, 3, 4)
        File(dir, "catalog_chat_compact_phone_360dp.png").writeBytes(duplicatePayload)
        File(dir, "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest.compactPhone360dp_chat.png")
            .writeBytes(duplicatePayload)
        File(dir, "overlay_themed_dialog_dark.png").writeBytes(uniquePayload)

        val duplicates = findCrossSuiteDuplicatePngHashes(
            snapshotsDir = dir,
            allowedCanonicalAnchors = emptySet(),
        )
        assertEquals("Expected one cross-suite duplicate hash collision", 1, duplicates.size)
        assertTrue(duplicates.first().contains("catalog_chat_compact_phone_360dp.png"))
        assertTrue(duplicates.first().contains("PhoneCatalogVisualSnapshotTest.compactPhone360dp_chat.png"))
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
        val fullBucketFiles = PhoneCatalogVisualSnapshotSpec.ALL_23_SCREEN_BUCKETS.flatMap { bucket ->
            registeredIds.map { screenId ->
                "screen=$screenId bucket=$bucket" to
                    PhoneCatalogVisualSnapshotSpec.snapshotFileName(bucket = bucket, screenId = screenId)
            }
        }
        val missing = findMissingOrInvalidFiles(
            snapshotsDir = snapshotsDir,
            labeledFiles = fullBucketFiles,
        )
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
            PhoneCatalogVisualSnapshotSpec.expectedScreenIdsForBucket(bucket).map { screenId ->
                "screen=$screenId bucket=$bucket" to
                    PhoneCatalogVisualSnapshotSpec.snapshotFileName(bucket = bucket, screenId = screenId)
            }
        }
        val navChromeFiles = PhoneCatalogVisualSnapshotSpec.NAV_CHROME_PACK_BUCKET_PREFIXES.flatMap { bucketPrefix ->
            LayoutPacks.ALL.map { pack ->
                "bucket=$bucketPrefix pack=${pack.key} (${pack.navChrome})" to
                    PhoneCatalogVisualSnapshotSpec.navChromePackSnapshotFileName(
                        pack = pack,
                        bucketPrefix = bucketPrefix,
                    )
            }
        }

        val missing = findMissingOrInvalidFiles(
            snapshotsDir = snapshotsDir,
            labeledFiles = expandedFiles + navChromeFiles,
        )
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
        val missing = findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = expectedFiles)
        assertTrue(
            "Missing or invalid modal bottom sheet Roborazzi golden PNGs (${missing.size}):\n" +
                missing.joinToString("\n") +
                "\nRecord missing goldens with: " +
                "./gradlew :app:recordRoborazziDebug --tests \"*ResponsiveLayoutsVisualSnapshotTest\" --dependency-verification=strict",
            missing.isEmpty(),
        )
    }

    @Test
    fun duplicateHashValidatorDetectsByteIdenticalBuckets() {
        val payload = PNG_SIGNATURE + byteArrayOf(1, 2, 3, 4)
        val fileA = tempFolder.newFile("catalog_chat_bucket_a.png").apply { writeBytes(payload) }
        val fileB = tempFolder.newFile("catalog_chat_bucket_b.png").apply { writeBytes(payload) }
        val fileC = tempFolder.newFile("catalog_chat_bucket_c.png").apply {
            writeBytes(PNG_SIGNATURE + byteArrayOf(5, 6, 7, 8))
        }

        val duplicates = findDuplicatePngHashes(
            scopeLabel = "screen=chat",
            labeledFiles = listOf(
                "bucket_a" to fileA,
                "bucket_b" to fileB,
                "bucket_c" to fileC,
            ),
        )
        assertEquals("Expected one duplicate-hash collision", 1, duplicates.size)
        assertTrue(duplicates.first().contains("bucket_a"))
        assertTrue(duplicates.first().contains("bucket_b"))
    }

    @Test
    fun duplicateHashValidatorDetectsByteIdenticalScreensWithinSameBucket() {
        val collapsedRailPayload = PNG_SIGNATURE + byteArrayOf(9, 8, 7, 6)
        val settingsFile = tempFolder.newFile("landscapePhone640dp_settings.png").apply {
            writeBytes(collapsedRailPayload)
        }
        val profileFile = tempFolder.newFile("landscapePhone640dp_profile.png").apply {
            writeBytes(collapsedRailPayload)
        }
        val chatFile = tempFolder.newFile("landscapePhone640dp_chat.png").apply {
            writeBytes(PNG_SIGNATURE + byteArrayOf(1, 2, 3, 4))
        }

        val duplicates = findDuplicatePngHashes(
            scopeLabel = "phoneBucket=${PhoneCatalogVisualSnapshotSpec.BUCKET_LANDSCAPE_PHONE_640DP}",
            labeledFiles = listOf(
                "settings" to settingsFile,
                "profile" to profileFile,
                "chat" to chatFile,
            ),
        )
        assertEquals("Expected one same-bucket cross-screen duplicate collision", 1, duplicates.size)
        assertTrue(duplicates.first().contains("settings"))
        assertTrue(duplicates.first().contains("profile"))
    }

    private fun resolveTestKotlinSourceDirectory(): File {
        val candidates = listOf(
            File("src/test/kotlin"),
            File("app/src/test/kotlin"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error(
                "Unable to locate :app unit-test Kotlin directory. Checked: " +
                    candidates.joinToString { it.absolutePath },
            )
    }

    private fun findNonShellChromeBaselineScreensMissingFromRepresentativeSet(
        baselineEntries: Set<String>,
        representativeScreenIds: Set<String>,
    ): List<String> = baselineEntries
        .mapNotNull { entry ->
            val parts = entry.split('|', limit = 4)
            if (parts.size != 4) return@mapNotNull null
            val screenId = parts[0]
            val nodeDescriptor = parts[3]
            if (screenId !in CatalogScreenRegistry.ALL_BY_ID) return@mapNotNull null
            if (isShellChromeBaselineDescriptor(nodeDescriptor)) return@mapNotNull null
            screenId
        }
        .filter { it !in representativeScreenIds }
        .distinct()
        .sorted()

    private fun findBaselineOverlaysMissingFromStressSet(
        baselineEntries: Set<String>,
        stressOverlaySurfaceIds: Set<String>,
    ): List<String> {
        val knownOverlaySurfaceIds = OverlayRegistry.SNAPSHOT_ENTRIES.mapTo(linkedSetOf()) { it.surfaceId } +
            OverlayRegistry.CONCRETE_ENTRIES.mapTo(linkedSetOf()) { it.surfaceId }
        return baselineEntries
            .mapNotNull { entry ->
                val parts = entry.split('|', limit = 4)
                if (parts.size != 4) return@mapNotNull null
                val surfaceId = parts[0]
                if (surfaceId !in knownOverlaySurfaceIds) return@mapNotNull null
                surfaceId
            }
            .filter { it !in stressOverlaySurfaceIds }
            .distinct()
            .sorted()
    }

    private fun isShellChromeBaselineDescriptor(nodeDescriptor: String): Boolean = nodeDescriptor == SHELL_CHROME_REGION_SUBTITLE_DESCRIPTOR ||
        nodeDescriptor.startsWith("tag='shell_")

    private fun findAccessibilityBucketsMissingFromMatrixConfigs(
        buckets: List<String>,
        fullCatalogMatrixConfigNames: Set<String>,
    ): List<String> = buckets.mapNotNull { bucket ->
        val configName = CatalogVisualSnapshotSpec.invariantConfigNameForBucket(bucket)
        if (configName in fullCatalogMatrixConfigNames) {
            null
        } else {
            "bucket=$bucket -> invariantConfig=$configName"
        }
    }

    private fun findTieredConcreteOverlaysMissingFromSnapshots(
        concreteEntries: List<ConcreteOverlayEntry>,
        snapshottedSurfaceIds: Set<String>,
    ): List<String> = concreteEntries
        .filter(CatalogOverlayVisualSnapshotSpec::isPrimaryTierOverlay)
        .filter { it.surfaceId !in snapshottedSurfaceIds }
        .map { entry ->
            "surfaceId=${entry.surfaceId} (shellPolicy=${entry.shellPolicy}, archetype=${entry.archetype})"
        }
        .sorted()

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
        val labeledFiles = buildList {
            for (screenId in screenIds) {
                for (bucket in buckets) {
                    add(
                        "screen=$screenId bucket=$bucket" to CatalogVisualSnapshotSpec.snapshotFileName(
                            screenId = screenId,
                            bucket = bucket,
                        ),
                    )
                }
            }
        }
        return findMissingOrInvalidFiles(snapshotsDir = snapshotsDir, labeledFiles = labeledFiles)
    }

    private fun findMissingOrInvalidFiles(
        snapshotsDir: File,
        labeledFiles: List<Pair<String, String>>,
    ): List<String> {
        val issues = mutableListOf<String>()
        for ((label, fileName) in labeledFiles) {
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

    private fun findDuplicatePngHashes(
        scopeLabel: String,
        labeledFiles: List<Pair<String, File>>,
    ): List<String> {
        val bucketsByHash = linkedMapOf<String, MutableList<Pair<String, String>>>()
        for ((bucket, file) in labeledFiles) {
            if (!file.isFile) continue
            val digest = sha256Hex(file)
            bucketsByHash.getOrPut(digest) { mutableListOf() }.add(bucket to file.name)
        }
        return bucketsByHash.entries
            .filter { it.value.size > 1 }
            .map { (hash, entries) ->
                val details = entries.joinToString(", ") { (bucket, name) -> "$bucket ($name)" }
                "$scopeLabel: byte-identical PNGs share sha256=${hash.take(12)}: $details"
            }
    }

    private fun findOrphanedRegisteredSnapshotPngs(
        snapshotsDir: File,
        expectedFiles: Set<String>,
    ): List<String> {
        val pngFiles = snapshotsDir.listFiles { file -> file.isFile && file.name.endsWith(".png") }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()
        return pngFiles
            .filter { it !in expectedFiles }
            .map { fileName ->
                val owner = VisualSnapshotSuiteRegistry.resolveSuiteForFileName(fileName)?.suiteClassName
                    ?: "unregistered"
                "$owner orphan: $fileName"
            }
    }

    private fun findOrphanedSpecManagedPngs(
        snapshotsDir: File,
        expectedCatalogFiles: Set<String>,
        expectedLayoutPackFiles: Set<String>,
        expectedOverlayFiles: Set<String>,
        expectedPhoneCatalogFiles: Set<String>,
    ): List<String> {
        val pngFiles = snapshotsDir.listFiles { file -> file.isFile && file.name.endsWith(".png") }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()
        val phoneCatalogPrefix = "${PhoneCatalogVisualSnapshotSpec.SNAPSHOT_PREFIX}."
        val orphans = mutableListOf<String>()
        for (fileName in pngFiles) {
            when {
                fileName.startsWith("catalog_") && fileName !in expectedCatalogFiles -> {
                    orphans += "catalog spec orphan: $fileName"
                }

                fileName.startsWith("layout_pack_") && fileName !in expectedLayoutPackFiles -> {
                    orphans += "layout_pack spec orphan: $fileName"
                }

                fileName.startsWith("overlay_") && fileName !in expectedOverlayFiles -> {
                    orphans += "overlay spec orphan: $fileName"
                }

                fileName.startsWith(phoneCatalogPrefix) && fileName !in expectedPhoneCatalogFiles -> {
                    orphans += "phone_catalog spec orphan: $fileName"
                }
            }
        }
        return orphans
    }

    private fun findCrossSuiteDuplicatePngHashes(
        snapshotsDir: File,
        allowedCanonicalAnchors: Set<Set<String>>,
    ): List<String> {
        val pngFiles = snapshotsDir.listFiles { file -> file.isFile && file.name.endsWith(".png") }
            ?.sortedBy { it.name }
            ?: emptyList()
        val filesByHash = linkedMapOf<String, MutableList<File>>()
        for (file in pngFiles) {
            filesByHash.getOrPut(sha256Hex(file)) { mutableListOf() }.add(file)
        }
        val issues = mutableListOf<String>()
        for ((hash, files) in filesByHash) {
            if (files.size < 2) continue
            val suites = files.mapTo(linkedSetOf()) { resolveSnapshotSuiteName(it.name) }
            if (suites.size < 2) continue
            val fileNames = files.mapTo(linkedSetOf()) { it.name }
            if (allowedCanonicalAnchors.any { anchor -> fileNames.all { it in anchor } }) continue
            val details = files.joinToString(", ") { "${resolveSnapshotSuiteName(it.name)}:${it.name}" }
            issues += "cross-suite duplicate sha256=${hash.take(12)}: $details"
        }
        return issues
    }

    private fun resolveSnapshotSuiteName(fileName: String): String = VisualSnapshotSuiteRegistry.resolveSuiteForFileName(fileName)?.suiteClassName
        ?: fileName.substringBeforeLast('.', missingDelimiterValue = fileName)
            .substringBeforeLast('.', missingDelimiterValue = fileName)

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().toHexString()
    }

    private fun hasPngSignature(file: File): Boolean {
        val header = ByteArray(PNG_SIGNATURE.size)
        val read = file.inputStream().use { it.read(header) }
        return read == PNG_SIGNATURE.size && header.contentEquals(PNG_SIGNATURE)
    }

    private companion object {
        private const val SHELL_CHROME_REGION_SUBTITLE_DESCRIPTOR = "text='Ahern · 128,128'"

        /**
         * Canonical cross-suite anchors where two suites intentionally render the exact same
         * screen, viewport, theme, and layout pack:
         * - `LayoutPackMatrixVisualSnapshotTest`'s default `m3_expressive` pack vs
         *   `CatalogFormFactorVisualSnapshotTest` across shared screens and form factors.
         * - `PhoneCatalogVisualSnapshotTest`'s 21-pack `compactPhone360dpShellChromePack_<pack>_chat`
         *   vs `LayoutPackMatrixVisualSnapshotTest`'s `layout_pack_<pack>_phone_360dp_chat`.
         * - `PhoneCatalogVisualSnapshotTest`'s `flipPhone320dp*` and `landscapePhone640dp*`
         *   captures vs `CatalogFormFactorVisualSnapshotTest`'s matching form-factor buckets.
         */
        val ALLOWED_CROSS_SUITE_CANONICAL_ANCHORS: Set<Set<String>> = buildSet {
            add(
                setOf(
                    "catalog_settings_compact_phone_360dp.png",
                    "layout_pack_m3_expressive_phone_360dp.png",
                ),
            )
            add(
                setOf(
                    "catalog_settings_compact_phone_360dp_light.png",
                    "layout_pack_m3_expressive_phone_360dp_light.png",
                ),
            )
            add(
                setOf(
                    "catalog_settings_foldable_book_600dp.png",
                    "layout_pack_m3_expressive_foldable_book_600dp.png",
                ),
            )
            add(
                setOf(
                    "catalog_settings_foldable_tabletop_600dp_light.png",
                    "layout_pack_m3_expressive_foldable_tabletop_600dp_light.png",
                ),
            )
            add(
                setOf(
                    "catalog_settings_tablet_1024dp.png",
                    "layout_pack_m3_expressive_tablet_1024dp.png",
                ),
            )
            add(
                setOf(
                    "catalog_settings_tablet_1024dp_light.png",
                    "layout_pack_m3_expressive_tablet_1024dp_light.png",
                ),
            )
            add(
                setOf(
                    "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest.flipPhone320dp_login.png",
                    "catalog_login_flip_phone_320dp.png",
                ),
            )
            add(
                setOf(
                    "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest.landscapePhone640dp_login.png",
                    "catalog_login_landscape_640x360dp.png",
                    "layout_pack_m3_expressive_landscape_640dp.png",
                ),
            )
            add(
                setOf(
                    "catalog_login_font_scale_2.0x.png",
                    "layout_pack_m3_expressive_font_scale_2.0x.png",
                ),
            )
            add(
                setOf(
                    "catalog_chat_compact_phone_360dp_ime_open.png",
                    "layout_pack_m3_expressive_phone_360dp_ime_open_chat.png",
                ),
            )
            add(
                setOf(
                    "catalog_chat_tablet_1024dp.png",
                    "layout_pack_m3_expressive_tablet_1024dp_chat.png",
                ),
            )
            for (screenId in listOf("login", "map", "radar", "world")) {
                add(
                    setOf(
                        "catalog_${screenId}_compact_phone_360dp.png",
                        "layout_pack_m3_expressive_phone_360dp_$screenId.png",
                    ),
                )
                add(
                    setOf(
                        "catalog_${screenId}_foldable_book_600dp.png",
                        "layout_pack_m3_expressive_foldable_book_600dp_$screenId.png",
                    ),
                )
                add(
                    setOf(
                        "catalog_${screenId}_tablet_1024dp.png",
                        "layout_pack_m3_expressive_tablet_1024dp_$screenId.png",
                    ),
                )
            }
            for (packId in listOf(
                "brutalist",
                "compact",
                "cyberpunk",
                "frutiger_aero",
                "lcars",
                "liquid_glass",
                "m3_expressive",
                "mac_aqua",
                "metro",
                "orbital",
                "pipboy",
                "polished",
                "press",
                "psp_xmb",
                "rule_rail",
                "skeuomorph",
                "stargate",
                "swiss",
                "terminal",
                "win95",
                "winamp",
            )) {
                add(
                    setOf(
                        "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest.compactPhone360dpShellChromePack_${packId}_chat.png",
                        "layout_pack_${packId}_phone_360dp_chat.png",
                    ),
                )
            }
            add(
                setOf(
                    "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest.landscapePhone640dpShellChromePack_m3_expressive_chat.png",
                    "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest.landscapePhone640dp_chat.png",
                    "catalog_chat_landscape_640x360dp.png",
                ),
            )
            for (screenId in listOf(
                "friends",
                "groups",
                "inventory",
                "map",
                "notices",
                "planet",
                "profile",
                "world",
            )) {
                add(
                    setOf(
                        "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest.landscapePhone640dp_$screenId.png",
                        "catalog_${screenId}_landscape_640x360dp.png",
                    ),
                )
            }
            for (screenId in listOf("friends", "inventory", "map", "more", "settings", "world")) {
                add(
                    setOf(
                        "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest.flipPhone320dpShellChrome_$screenId.png",
                        "catalog_${screenId}_flip_phone_320dp.png",
                    ),
                )
            }
        }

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
