package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.resolveAdaptiveSheetSpec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.TimeZone

/**
 * Parameterized catalog form-factor matrix Robolectric suite covering all 23 canonical screens in
 * `linkpoint-design/docs/screen-catalog.json` across:
 * 1. `360dp` compact phone (`w360dp-h800dp`)
 * 2. `600dp` foldable `BOOK` posture (`w600dp-h900dp-port`) with realistic hinge bounds via
 *    [LocalWindowPosture] and [NonWorldSplitHost]
 * 3. `600dp` foldable `TABLETOP` posture (`w600dp-h800dp-port`) with realistic horizontal hinge
 *    bounds via [LocalWindowPosture] and [NonWorldSplitHost] (expanded and collapsed)
 * 4. `720dp` flat unfolded foldable (`w720dp-h900dp-port`) with wide horizontal split verification
 * 5. `1024dp` tablet (`w1024dp-h768dp-land`) with wide split verification at `1.0x`, `1.5x`, and
 *    `2.0x` font scales
 * 6. `800dp` portrait tablet (`w800dp-h1280dp-port`) single-pane and `>= 600.dp` screen splits
 * 7. `840dp` portrait tablet (`w840dp-h1200dp-port`) at the wide split breakpoint
 * 8. `1280dp` wide landscape tablet (`w1280dp-h800dp-land`) with wide split verification
 * 9. `1.5x` and `2.0x` font scales on `360dp` phones via [LocalDensity]
 *
 * Groups tests by shared Robolectric qualifier bucket and swaps the active screen inside a single
 * `key(activeScreen.id)` composition per bucket to keep CI execution fast without sacrificing
 * per-screen diagnostic failure reporting.
 */
@RunWith(RobolectricTestRunner::class)
class CatalogFormFactorMatrixComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var previousTimeZone: TimeZone

    @Before
    fun pinUtcTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(previousTimeZone)
    }

    private fun advanceDeterministicFrames(expectedHostTag: String? = null) {
        val maxAttempts = if (expectedHostTag != null) 16 else 6
        var settledAfterFound = 0
        for (attempt in 0 until maxAttempts) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
            if (expectedHostTag != null) {
                val present = composeRule
                    .onAllNodesWithTag(expectedHostTag, useUnmergedTree = true)
                    .fetchSemanticsNodes()
                    .isNotEmpty()
                if (present) {
                    settledAfterFound++
                    if (settledAfterFound >= 3) break
                }
            }
        }
    }

    private fun runMatrixAcrossAll23CanonicalScreens(config: FormFactorMatrixConfig) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val entries = CatalogScreenRegistry.ENTRIES
        assertTrue("Expected 23 canonical screens in registry, got ${entries.size}", entries.size == 23)

        composeRule.mainClock.autoAdvance = false
        var activeEntry by mutableStateOf(entries.first())
        entries.first().setup(app)

        composeRule.setContent {
            key(activeEntry.id) {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = activeEntry,
                    config = config,
                )
            }
        }

        val allFailures = mutableListOf<String>()
        for ((index, entry) in entries.withIndex()) {
            try {
                if (index > 0) {
                    composeRule.runOnUiThread {
                        entry.setup(app)
                        activeEntry = entry
                    }
                }
                advanceDeterministicFrames(
                    expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${entry.id}",
                )
                allFailures += CatalogScreenRegistry.collectInvariantFailures(
                    composeRule = composeRule,
                    entry = entry,
                    config = config,
                )
            } catch (t: Throwable) {
                allFailures += "[screen=${entry.id} (${entry.displayName}), config=${config.name}, " +
                    "viewport=${config.viewportWidthDp.toInt()}x${config.viewportHeightDp.toInt()}dp, " +
                    "posture=${config.postureKind}, fontScale=${config.fontScale}x]: " +
                    "threw ${t::class.java.simpleName}: ${t.message}"
            }
        }

        assertTrue(
            "Catalog form-factor matrix failures for ${config.name} (${allFailures.size} issue(s)):\n" +
                allFailures.joinToString(separator = "\n"),
            allFailures.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "flip_phone_sc3218_320dp",
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "standard_phone_412dp",
                viewportWidthDp = 412f,
                viewportHeightDp = 915f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscapePhone640dpAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "landscape_phone_640dp",
                viewportWidthDp = 640f,
                viewportHeightDp = 360f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpShellChromeAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp_shell_chrome",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun collectInvariantFailuresReportsOverflowClippingAndSmallTouchTargets() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_check",
            displayName = "Synthetic Check",
            tier = "tooling",
            composableName = "SyntheticCheck",
            primaryRootTag = "synthetic_root",
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_root"),
                ) {
                    Text(
                        text = "Overflowing label",
                        modifier = Modifier
                            .offset(x = 320.dp, y = 16.dp)
                            .size(width = 80.dp, height = 24.dp)
                            .testTag("overflow_child"),
                    )
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 64.dp)
                            .size(width = 24.dp, height = 24.dp)
                            .clickable(onClick = {})
                            .testTag("tiny_touch_target"),
                    )
                    Text(
                        text = "Clipped footer",
                        modifier = Modifier
                            .offset(x = 16.dp, y = 780.dp)
                            .size(width = 120.dp, height = 40.dp)
                            .testTag("clipped_child"),
                    )
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_phone_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = syntheticEntry,
                config = config,
            )
        }
        advanceDeterministicFrames()

        val failures = CatalogScreenRegistry.collectInvariantFailures(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected horizontal overflow failure with screen ID, config name, and node tag; got:\n" +
                failures.joinToString("\n"),
            failures.any {
                it.contains("screen=synthetic_check") &&
                    it.contains("config=synthetic_phone_360dp") &&
                    it.contains("child horizontal overflow") &&
                    it.contains("overflow_child")
            },
        )
        assertTrue(
            "Expected sub-48dp interactive touch target failure with screen ID, config name, and node tag; got:\n" +
                failures.joinToString("\n"),
            failures.any {
                it.contains("screen=synthetic_check") &&
                    it.contains("config=synthetic_phone_360dp") &&
                    it.contains("interactive node smaller than 48dp") &&
                    it.contains("tiny_touch_target")
            },
        )
        assertTrue(
            "Expected vertical clipping failure with screen ID, config name, and node tag; got:\n" +
                failures.joinToString("\n"),
            failures.any {
                it.contains("screen=synthetic_check") &&
                    it.contains("config=synthetic_phone_360dp") &&
                    it.contains("vertical clipping") &&
                    it.contains("clipped_child")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpAll23CanonicalScreensRespectHingeAndSplitHost() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_600dp",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpAll23CanonicalScreensRespectHorizontalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                sidePaneVisible = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpCollapsedAll23CanonicalScreensRespectHorizontalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp_collapsed",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                sidePaneVisible = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun flatFoldable720dpAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "flat_foldable_720dp",
                viewportWidthDp = 720f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_800dp",
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_840dp",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun tablet1280dpAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1280dp",
                viewportWidthDp = 1280f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpFontScale150PercentAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_font_scale_1.5x",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpFontScale200PercentAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_font_scale_2.0x",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    fun landscapePhone640x360dpAll23CanonicalScreensStaySinglePaneWithoutOverflow() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "landscape_phone_640x360dp",
                viewportWidthDp = 640f,
                viewportHeightDp = 360f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    fun landscapePhone800x360dpAll23CanonicalScreensStaySinglePaneWithoutOverflow() {
        RuntimeEnvironment.setQualifiers("w800dp-h360dp-land")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "landscape_phone_800x360dp",
                viewportWidthDp = 800f,
                viewportHeightDp = 360f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    fun landscapePhone915x412dpAll23CanonicalScreensStaySinglePaneWithoutSplitToggleRail() {
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "landscape_phone_915x412dp",
                viewportWidthDp = 915f,
                viewportHeightDp = 412f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
        )
    }

    @Test
    fun customThemeStudioSection_staysSingleColumnOnLandscapePhoneAndTwoColumnOnTablet() {
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land")
        composeRule.mainClock.autoAdvance = false
        var layoutClass by mutableStateOf(classifyWindowLayout(915f, 412f, WindowPostureState.FLAT))

        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides layoutClass,
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CustomThemeStudioTabContent(
                        draftTheme = CustomTheme(name = "Landscape Test", colors = emptyMap()),
                        fallbackColors = emptyMap(),
                        contrastWarnings = emptyList(),
                        errorMessage = null,
                        statusMessage = null,
                        onDismissError = {},
                        onRenameTheme = {},
                        onSelectToken = {},
                    )
                }
            }
        }
        advanceDeterministicFrames()
        assertTrue(
            "Expected single-column theme studio on 915x412dp landscape phone",
            composeRule
                .onAllNodesWithTag("theme_studio_two_column_layout", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )

        composeRule.runOnUiThread {
            layoutClass = classifyWindowLayout(1024f, 768f, WindowPostureState.FLAT)
        }
        advanceDeterministicFrames()
        assertTrue(
            "Expected two-column theme studio on 1024x768dp tablet",
            composeRule
                .onAllNodesWithTag("theme_studio_two_column_layout", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheet_staysBottomSheetOnLandscapePhoneAndUsesSideSheetOnTablet() {
        RuntimeEnvironment.setQualifiers("w915dp-h412dp-land")
        composeRule.mainClock.autoAdvance = false

        // Verify both CONTENT_READER and CREATIVE_STUDIO stay BOTTOM_SHEET on 640x360dp and 915x412dp.
        for ((w, h) in listOf(640.dp to 360.dp, 915.dp to 412.dp)) {
            val readerSpec = resolveAdaptiveSheetSpec(w, AdaptiveSheetArchetype.CONTENT_READER, h)
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, readerSpec.presentation)
            assertFalse(readerSpec.twoColumn)

            val studioSpec = resolveAdaptiveSheetSpec(w, AdaptiveSheetArchetype.CREATIVE_STUDIO, h)
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, studioSpec.presentation)
            assertFalse(studioSpec.twoColumn)
        }

        // Compose ThemedBottomSheet with CREATIVE_STUDIO on 915x412dp landscape phone: must render
        // adaptive_bottom_sheet and NOT adaptive_trailing_side_sheet.
        composeRule.setContent {
            CompositionLocalProvider(
                LocalWindowLayoutClass provides classifyWindowLayout(915f, 412f, WindowPostureState.FLAT),
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Theme Studio",
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                    ) {
                        Text("Landscape studio content")
                    }
                }
            }
        }
        advanceDeterministicFrames()
        assertTrue(
            "Expected adaptive_bottom_sheet on 915x412dp landscape phone",
            composeRule
                .onAllNodesWithTag("adaptive_bottom_sheet", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        assertTrue(
            "Expected no adaptive_trailing_side_sheet on 915x412dp landscape phone",
            composeRule
                .onAllNodesWithTag("adaptive_trailing_side_sheet", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun fontScale150PercentAll23CanonicalScreensRenderWithoutCrashOrOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "font_scale_1.5x_360dp",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun fontScale200PercentAll23CanonicalScreensRenderWithoutCrashOrOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "font_scale_2.0x_360dp",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun consolidatedObjectsAreaSearchPanelRendersAcrossLargeFontScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        var activeFontScale by mutableStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = activeFontScale),
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("consolidated_objects_area_search_root"),
                    ) {
                        AreaSearchPanel(host = app.host)
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnUiThread { activeFontScale = scale }
            advanceDeterministicFrames()
            val nodes = composeRule
                .onAllNodesWithTag("consolidated_objects_area_search_root", useUnmergedTree = true)
                .fetchSemanticsNodes()
            assertTrue("Expected AreaSearchPanel root at fontScale=$scale", nodes.isNotEmpty())
            val bounds = composeRule
                .onNodeWithTag("consolidated_objects_area_search_root", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected non-zero AreaSearchPanel bounds within 360dp at fontScale=$scale (bounds=$bounds)",
                bounds.width.value > 0f && bounds.height.value > 0f && bounds.right.value <= 361.5f,
            )
        }
    }
}
