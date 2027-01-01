package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.view.ViewCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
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
import org.robolectric.annotation.GraphicsMode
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
 * 4. `720dp` flat unfolded foldable (`w720dp-h900dp-port`) with single-pane flat verification
 *    below the `768dp` split threshold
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
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogFormFactorMatrixComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        RuntimeEnvironment.setFontScale(1.0f)
        TimeZone.setDefault(previousTimeZone)
    }

    private fun advanceDeterministicFrames(expectedHostTag: String? = null) {
        val maxAttempts = if (expectedHostTag != null) 16 else 6
        var settledAfterFound = 0
        fun pumpFrame(): Boolean {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
            ShadowLooper.idleMainLooper()
            if (expectedHostTag == null) return false
            val present = composeRule
                .onAllNodesWithTag(expectedHostTag, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
            if (present) {
                settledAfterFound++
                return settledAfterFound >= 3
            }
            return false
        }
        for (attempt in 0 until maxAttempts) {
            if (pumpFrame()) return
        }
        if (expectedHostTag != null && settledAfterFound < 3) {
            // Bounded deterministic fallback (240 frames): no wall-clock
            // polling; pumpFrame idles the looper and advances one frame.
            repeat(240) {
                if (pumpFrame()) return
            }
        }
    }

    private fun runMatrixAcrossAll23CanonicalScreens(config: FormFactorMatrixConfig) {
        assertTrue(
            "Matrix config '${config.name}' must be registered in FULL_CATALOG_MATRIX_CONFIG_NAMES",
            config.name in FULL_CATALOG_MATRIX_CONFIG_NAMES,
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val entries = CatalogScreenRegistry.ALL_ENTRIES
        val expectedEntryCount = CatalogScreenRegistry.ENTRIES.size +
            CatalogScreenRegistry.EXTENDED_ENTRIES.size +
            CatalogScreenRegistry.TABLET_ROUTE_ENTRIES.size
        assertTrue(
            "Expected $expectedEntryCount catalog screens " +
                "(${CatalogScreenRegistry.ENTRIES.size} canonical + " +
                "${CatalogScreenRegistry.EXTENDED_ENTRIES.size} extended + " +
                "${CatalogScreenRegistry.TABLET_ROUTE_ENTRIES.size} supplemental route states) " +
                "in registry, got ${entries.size}",
            entries.size == expectedEntryCount,
        )

        composeRule.mainClock.autoAdvance = false
        var activeEntry by mutableStateOf(entries.first())
        var hostView: View? = null
        entries.first().setup(app)

        composeRule.setContent {
            hostView = LocalView.current
            key(activeEntry.id) {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = activeEntry,
                    config = config,
                )
            }
        }

        val allViolations = mutableListOf<LayoutInvariantViolation>()
        val unexpectedExceptions = mutableListOf<String>()
        try {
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
                    if (config.hasDispatchedWindowInsets) {
                        val view = hostView
                        if (view != null) {
                            val dispatchedInsets = CatalogScreenRegistry.buildWindowInsetsCompat(
                                density = view.resources.displayMetrics.density,
                                statusBarTopDp = config.statusBarTopDp,
                                navigationBarBottomDp = config.navigationBarBottomDp,
                                displayCutoutTopDp = config.displayCutoutTopDp,
                                displayCutoutStartDp = config.displayCutoutStartDp,
                                displayCutoutEndDp = config.displayCutoutEndDp,
                                imeBottomDp = config.imeBottomDp,
                                layoutDirection = config.layoutDirection,
                            )
                            composeRule.runOnUiThread {
                                val _ = ViewCompat.dispatchApplyWindowInsets(view, dispatchedInsets)
                            }
                            advanceDeterministicFrames()
                        }
                    }
                    allViolations += CatalogScreenRegistry.collectInvariantViolations(
                        composeRule = composeRule,
                        entry = entry,
                        config = config,
                    )
                } catch (t: Throwable) {
                    unexpectedExceptions += "[screen=${entry.id} (${entry.displayName}), config=${config.name}, " +
                        "viewport=${config.viewportWidthDp.toInt()}x${config.viewportHeightDp.toInt()}dp, " +
                        "posture=${config.postureKind}, fontScale=${config.fontScale}x]: " +
                        "threw ${t::class.java.simpleName}: ${t.message}"
                }
            }
        } finally {
            if (config.hasDispatchedWindowInsets) {
                hostView?.let { view ->
                    val cleared = CatalogScreenRegistry.clearedWindowInsetsCompat()
                    composeRule.runOnUiThread {
                        val _ = ViewCompat.dispatchApplyWindowInsets(view, cleared)
                    }
                }
            }
        }

        assertTrue(
            "Catalog form-factor matrix exceptions for ${config.name} (${unexpectedExceptions.size} issue(s)):\n" +
                unexpectedExceptions.joinToString(separator = "\n"),
            unexpectedExceptions.isEmpty(),
        )

        val evaluation = LayoutInvariantBaseline.evaluate(
            configName = config.name,
            observedViolations = allViolations,
        )
        assertTrue(
            evaluation.formatFailureReport(),
            evaluation.isClean,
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
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpShellChromeAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "flip_phone_sc3218_320dp_shell_chrome",
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpShellChromeKeypadAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "flip_phone_sc3218_320dp_shell_chrome_keypad",
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                keypadActive = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpShellChromeKeypadFontScale150PercentAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "flip_phone_sc3218_320dp_shell_chrome_keypad_font_scale_1.5x",
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = false,
                useShellChrome = true,
                keypadActive = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpShellChromeKeypadFontScale200PercentAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "flip_phone_sc3218_320dp_shell_chrome_keypad_font_scale_2.0x",
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = false,
                useShellChrome = true,
                keypadActive = true,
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
                useShellChrome = true,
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
    fun compactPhone360dpShellChromeImeOpenAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp_shell_chrome_ime_open",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpShellChromeFontScale150PercentAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp_shell_chrome_font_scale_1.5x",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpShellChromeFontScale200PercentAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp_shell_chrome_font_scale_2.0x",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpShellChromeM3ExpressiveFontScale200PercentAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp_shell_chrome_m3_expressive_font_scale_2.0x",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = false,
                useShellChrome = true,
                layoutPack = LayoutPacks.M3_EXPRESSIVE,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpShellChromeWideSplitAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_shell_chrome_wide_split",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpShellChromeLcarsCompactAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp_shell_chrome_lcars_compact",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                layoutPack = LayoutPacks.LCARS,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpShellChromeTerminalStandardAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_shell_chrome_terminal_standard",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutPack = LayoutPacks.TERMINAL,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpRtlAll23CanonicalScreensRenderWithoutOverflow() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp_rtl",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpWideSplitRtlAll23CanonicalScreensRenderWithoutOverflow() {
        RuntimeEnvironment.setQualifiers("ldrtl-w1024dp-h768dp-land")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_wide_split_rtl",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpRtlAll23CanonicalScreensRenderWithoutOverflow() {
        RuntimeEnvironment.setQualifiers("ldrtl-w600dp-h900dp-port")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_600dp_rtl",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpRtlAll23CanonicalScreensRenderWithoutOverflow() {
        RuntimeEnvironment.setQualifiers("ldrtl-w600dp-h800dp-port")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp_rtl",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpLightAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "flip_phone_sc3218_320dp_light",
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                keypadActive = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscapePhone640dpLightAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "landscape_phone_640dp_light",
                viewportWidthDp = 640f,
                viewportHeightDp = 360f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpLightAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_600dp_light",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpLightAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp_light",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLightAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_light",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpDensityCompactAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "compact_phone_360dp_density_compact",
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                densityProfile = DensityProfile.COMPACT,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpDensityCompactAll23CanonicalScreensRenderWithinViewportAndWideSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_density_compact",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                densityProfile = DensityProfile.COMPACT,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpFontScale150PercentAll23CanonicalScreensRespectHingeAndSplitHost() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_600dp_font_scale_1.5x",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.5f,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpFontScale150PercentAll23CanonicalScreensRespectHorizontalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp_font_scale_1.5x",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.5f,
                useSplitHost = true,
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
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerCatchesInnerVerticalClippingInsideLazyColumnAndVerticalScroll() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_scroll_inner_clip",
            displayName = "Synthetic Scroll Inner Clip",
            tier = "tooling",
            composableName = "SyntheticScrollInnerClip",
            primaryRootTag = "synthetic_scroll_root",
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_scroll_root"),
                ) {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                            .testTag("synthetic_lazy_column"),
                    ) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(24.dp)
                                    .clipToBounds(),
                            ) {
                                Text(
                                    text = "Clipped inside LazyColumn card",
                                    modifier = Modifier
                                        .offset(y = 14.dp)
                                        .size(width = 220.dp, height = 32.dp)
                                        .testTag("lazy_inner_clipped_text"),
                                )
                            }
                        }
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(600.dp),
                            )
                        }
                        item {
                            Text(
                                text = "Legitimately off-screen LazyColumn footer",
                                modifier = Modifier
                                    .size(width = 220.dp, height = 24.dp)
                                    .testTag("lazy_offscreen_text"),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                            .verticalScroll(rememberScrollState())
                            .testTag("synthetic_vertical_scroll"),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(24.dp)
                                .clipToBounds(),
                        ) {
                            Text(
                                text = "Clipped inside verticalScroll card",
                                modifier = Modifier
                                    .offset(y = 14.dp)
                                    .size(width = 220.dp, height = 32.dp)
                                    .testTag("vscroll_inner_clipped_text"),
                            )
                        }
                        Box(modifier = Modifier.height(600.dp))
                        Text(
                            text = "Off-screen verticalScroll footer",
                            modifier = Modifier
                                .size(width = 220.dp, height = 24.dp)
                                .testTag("vscroll_offscreen_text"),
                        )
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_scroll_360dp",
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected inner vertical clipping inside LazyColumn; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor.contains("lazy_inner_clipped_text")
            },
        )
        assertTrue(
            "Expected inner vertical clipping inside verticalScroll; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor.contains("vscroll_inner_clipped_text")
            },
        )
        assertFalse(
            "Did not expect off-screen verticalScroll footer to be flagged as collapsed or clipped; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any { it.nodeDescriptor.contains("vscroll_offscreen_text") },
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun layoutInvariantCheckerCatchesSplitPaneHorizontalOverflowAndClipping() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_split_overflow",
            displayName = "Synthetic Split Overflow",
            tier = "tooling",
            composableName = "SyntheticSplitOverflow",
            primaryRootTag = "synthetic_split_root",
            content = {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_split_root"),
                ) {
                    Box(
                        modifier = Modifier
                            .width(500.dp)
                            .height(400.dp)
                            .testTag("non_world_split_primary_pane"),
                    ) {
                        Text(
                            text = "Spills past primary pane edge",
                            modifier = Modifier
                                .offset(x = 460.dp, y = 16.dp)
                                .size(width = 120.dp, height = 24.dp)
                                .testTag("pane_overflow_child"),
                        )
                        Box(
                            modifier = Modifier
                                .offset(x = 16.dp, y = 64.dp)
                                .size(width = 80.dp, height = 32.dp)
                                .clipToBounds(),
                        ) {
                            Text(
                                text = "Clipped horizontally inside box",
                                modifier = Modifier
                                    .offset(x = 50.dp)
                                    .size(width = 100.dp, height = 24.dp)
                                    .testTag("pane_horizontal_clipped_child"),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .width(500.dp)
                            .height(400.dp)
                            .testTag("non_world_split_secondary_pane"),
                    ) {
                        Text(
                            text = "Secondary pane content",
                            modifier = Modifier
                                .offset(x = 16.dp, y = 16.dp)
                                .size(width = 200.dp, height = 24.dp),
                        )
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_split_1024dp",
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected primary-pane horizontal overflow even though child stays within 1024dp viewport; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor.contains("pane_overflow_child")
            },
        )
        assertTrue(
            "Expected horizontal visibleBounds clipping inside primary pane; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor.contains("pane_horizontal_clipped_child")
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerCatchesCollapsedZeroSizeAndFullyClippedOutNodes() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_collapsed",
            displayName = "Synthetic Collapsed",
            tier = "tooling",
            composableName = "SyntheticCollapsed",
            primaryRootTag = "synthetic_collapsed_root",
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_collapsed_root"),
                ) {
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 16.dp)
                            .size(width = 0.dp, height = 48.dp)
                            .clickable(onClick = {})
                            .testTag("zero_width_button"),
                    )
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 96.dp)
                            .size(width = 120.dp, height = 48.dp)
                            .clipToBounds(),
                    ) {
                        Box(
                            modifier = Modifier
                                .offset(x = 160.dp, y = 0.dp)
                                .size(width = 48.dp, height = 48.dp)
                                .clickable(onClick = {})
                                .testTag("fully_clipped_out_button"),
                        )
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_collapsed_360dp",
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected collapsed zero-size violation for zero_width_button; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.COLLAPSED_NODE &&
                    it.nodeDescriptor.contains("zero_width_button")
            },
        )
        assertTrue(
            "Expected fully clipped-out violation for fully_clipped_out_button; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.COLLAPSED_NODE &&
                    it.nodeDescriptor.contains("fully_clipped_out_button")
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerCatchesSiblingOverlapsAndRespectsOverlayOptOut() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_overlap",
            displayName = "Synthetic Overlap",
            tier = "tooling",
            composableName = "SyntheticOverlap",
            primaryRootTag = "synthetic_overlap_root",
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_overlap_root"),
                ) {
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 16.dp)
                            .size(width = 160.dp, height = 80.dp)
                            .testTag("regular_container"),
                    ) {
                        Box(
                            modifier = Modifier
                                .offset(x = 0.dp, y = 0.dp)
                                .size(width = 64.dp, height = 48.dp)
                                .clickable(onClick = {})
                                .testTag("overlap_btn_a"),
                        )
                        Box(
                            modifier = Modifier
                                .offset(x = 32.dp, y = 0.dp)
                                .size(width = 64.dp, height = 48.dp)
                                .clickable(onClick = {})
                                .testTag("overlap_btn_b"),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 140.dp)
                            .size(width = 160.dp, height = 80.dp)
                            .testTag("badge_overlay_container"),
                    ) {
                        Box(
                            modifier = Modifier
                                .offset(x = 0.dp, y = 0.dp)
                                .size(width = 64.dp, height = 48.dp)
                                .clickable(onClick = {})
                                .testTag("opted_out_btn_a"),
                        )
                        Box(
                            modifier = Modifier
                                .offset(x = 32.dp, y = 0.dp)
                                .size(width = 64.dp, height = 48.dp)
                                .clickable(onClick = {})
                                .testTag("opted_out_btn_b"),
                        )
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_overlap_360dp",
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected sibling overlap between overlap_btn_a and overlap_btn_b; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.SIBLING_OVERLAP &&
                    it.nodeDescriptor.contains("overlap_btn_a") &&
                    it.nodeDescriptor.contains("overlap_btn_b")
            },
        )
        assertFalse(
            "Expected badge_overlay_container siblings to be opted out of sibling overlap; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.SIBLING_OVERLAP &&
                    (it.nodeDescriptor.contains("opted_out_btn_a") || it.nodeDescriptor.contains("opted_out_btn_b"))
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerCatchesTextVisualOverflowAndAllowsExplicitEllipsis() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_text_overflow",
            displayName = "Synthetic Text Overflow",
            tier = "tooling",
            composableName = "SyntheticTextOverflow",
            primaryRootTag = "synthetic_text_root",
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_text_root"),
                ) {
                    Text(
                        text = "This text is intentionally much too long for a 48dp single line box",
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier
                            .width(48.dp)
                            .testTag("clipped_text_label"),
                    )
                    Text(
                        text = "This text explicitly opts into ellipsis truncation for a 48dp single line box",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .width(48.dp)
                            .testTag("ellipsized_text_label"),
                    )
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_text_360dp",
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected text visual overflow violation on clipped_text_label; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.TEXT_VISUAL_OVERFLOW &&
                    it.nodeDescriptor.contains("clipped_text_label")
            },
        )
        assertFalse(
            "Did not expect explicitly ellipsized label to be flagged for text visual overflow; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.TEXT_VISUAL_OVERFLOW &&
                    it.nodeDescriptor.contains("ellipsized_text_label")
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerEnforcesHudOverlapsInnerHScrollClippingCousinOverlapsAndCriticalEllipsis() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_tightened_checks",
            displayName = "Synthetic Tightened Checks",
            tier = "tooling",
            composableName = "SyntheticTightenedChecks",
            primaryRootTag = "world_screen_hud_root",
            primaryControlTags = listOf("critical_ellipsis_btn"),
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("world_screen_hud_root"),
                ) {
                    // 1. Overlapping HUD controls inside world_screen_hud_root must now be caught.
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 16.dp)
                            .size(width = 64.dp, height = 48.dp)
                            .clickable(onClick = {})
                            .testTag("hud_control_a"),
                    )
                    Box(
                        modifier = Modifier
                            .offset(x = 40.dp, y = 16.dp)
                            .size(width = 64.dp, height = 48.dp)
                            .clickable(onClick = {})
                            .testTag("hud_control_b"),
                    )

                    // 2. Cross-container (cousin) sibling overlap across wrapper containers.
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 96.dp)
                            .size(width = 160.dp, height = 64.dp),
                    ) {
                        Box(modifier = Modifier.size(width = 80.dp, height = 48.dp)) {
                            Box(
                                modifier = Modifier
                                    .size(width = 64.dp, height = 48.dp)
                                    .clickable(onClick = {})
                                    .testTag("cousin_btn_a"),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .offset(x = 32.dp, y = 0.dp)
                                .size(width = 80.dp, height = 48.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 64.dp, height = 48.dp)
                                    .clickable(onClick = {})
                                    .testTag("cousin_btn_b"),
                            )
                        }
                    }

                    // 3. Inner horizontal clipping inside a horizontalScroll viewport.
                    Row(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 192.dp)
                            .width(240.dp)
                            .height(64.dp)
                            .horizontalScroll(rememberScrollState())
                            .testTag("synthetic_hscroll"),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(60.dp)
                                .height(48.dp)
                                .clipToBounds(),
                        ) {
                            Text(
                                text = "Inner clipped label",
                                modifier = Modifier
                                    .offset(x = 32.dp)
                                    .size(width = 100.dp, height = 24.dp)
                                    .testTag("hscroll_inner_clipped_text"),
                            )
                        }
                        Box(modifier = Modifier.width(300.dp).height(48.dp))
                    }

                    // 4. Clipped TextOverflow.Ellipsis label on a critical control.
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 280.dp)
                            .size(width = 56.dp, height = 48.dp)
                            .semantics { role = Role.Button }
                            .clickable(onClick = {})
                            .testTag("critical_ellipsis_btn"),
                    ) {
                        Text(
                            text = "Teleport Now",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(48.dp)
                                .testTag("critical_ellipsis_label"),
                        )
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_tightened_360dp",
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected HUD root sibling overlap between hud_control_a and hud_control_b; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.SIBLING_OVERLAP &&
                    it.nodeDescriptor.contains("hud_control_a") &&
                    it.nodeDescriptor.contains("hud_control_b")
            },
        )
        assertTrue(
            "Expected cross-container cousin overlap between cousin_btn_a and cousin_btn_b; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.SIBLING_OVERLAP &&
                    it.nodeDescriptor.contains("cousin_btn_a") &&
                    it.nodeDescriptor.contains("cousin_btn_b")
            },
        )
        assertTrue(
            "Expected inner horizontal clipping inside horizontalScroll; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor.contains("hscroll_inner_clipped_text")
            },
        )
        assertTrue(
            "Expected critical-control ellipsis clipping on critical_ellipsis_label; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.TEXT_VISUAL_OVERFLOW &&
                    it.nodeDescriptor.contains("critical_ellipsis_label")
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun syntheticMidWordWrapIsDetectedWhileCleanWrapHyphensAndTechnicalTokensPass() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_mid_word_wrap",
            displayName = "Synthetic Mid-Word Wrap",
            tier = "tooling",
            composableName = "SyntheticMidWordWrap",
            primaryRootTag = "synthetic_mid_word_root",
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_mid_word_root"),
                ) {
                    Text(
                        text = "Places",
                        modifier = Modifier
                            .width(36.dp)
                            .testTag("broken_mid_word_label"),
                    )
                    Text(
                        text = "ACCOUNT SETUP",
                        modifier = Modifier
                            .width(96.dp)
                            .testTag("clean_word_wrap_label"),
                    )
                    Text(
                        text = "Alpha-beta",
                        modifier = Modifier
                            .width(52.dp)
                            .testTag("hyphen_wrap_label"),
                    )
                    Text(
                        text = "https://example.invalid/very/long/path/segment",
                        modifier = Modifier
                            .width(96.dp)
                            .testTag("exempt_url_label"),
                    )
                    Text(
                        text = "22222222-3333-4444-5555-666666666666",
                        modifier = Modifier
                            .width(96.dp)
                            .testTag("exempt_uuid_label"),
                    )
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_mid_word_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            checkMidWordWrap = true,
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected mid-word wrap violation on broken_mid_word_label; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.TEXT_MID_WORD_WRAP &&
                    it.nodeDescriptor.contains("broken_mid_word_label")
            },
        )
        for (exemptTag in listOf("clean_word_wrap_label", "hyphen_wrap_label", "exempt_url_label", "exempt_uuid_label")) {
            assertFalse(
                "Did not expect mid-word wrap violation on $exemptTag; got:\n" +
                    violations.joinToString("\n") { it.formatMessage() },
                violations.any {
                    it.rule == LayoutInvariantRule.TEXT_MID_WORD_WRAP &&
                        it.nodeDescriptor.contains(exemptTag)
                },
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerCatchesEllipsisVerticalHeightOverflowWhileAllowingHorizontalEllipsis() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_ellipsis_vertical_overflow",
            displayName = "Synthetic Ellipsis Vertical Overflow",
            tier = "tooling",
            composableName = "SyntheticEllipsisVerticalOverflow",
            primaryRootTag = "synthetic_ellipsis_root",
            content = {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_ellipsis_root"),
                ) {
                    Text(
                        text = "Line one\nLine two\nLine three\nLine four\nLine five",
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .width(200.dp)
                            .height(14.dp)
                            .testTag("vertical_overflow_ellipsis_text"),
                    )
                    Text(
                        text = "Single-line horizontal ellipsis label that truncates cleanly",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .width(64.dp)
                            .testTag("horizontal_only_ellipsis_text"),
                    )
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_ellipsis_vertical_360dp",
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected TEXT_VISUAL_OVERFLOW on vertical_overflow_ellipsis_text; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.TEXT_VISUAL_OVERFLOW &&
                    it.nodeDescriptor.contains("vertical_overflow_ellipsis_text")
            },
        )
        assertFalse(
            "Did not expect TEXT_VISUAL_OVERFLOW on horizontal_only_ellipsis_text; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.TEXT_VISUAL_OVERFLOW &&
                    it.nodeDescriptor.contains("horizontal_only_ellipsis_text")
            },
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun matrixScreenHostComposesShellChromeAroundSplitHostWhenBothEnabled() {
        val chatEntry = requireNotNull(CatalogScreenRegistry.BY_ID["chat"]) {
            "Expected 'chat' entry in CatalogScreenRegistry.BY_ID"
        }
        val config = FormFactorMatrixConfig(
            name = "synthetic_shell_plus_split_1024dp",
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            postureKind = DevicePostureKind.FLAT,
            fontScale = 1.0f,
            useSplitHost = true,
            useShellChrome = true,
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        chatEntry.setup(app)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = chatEntry,
                config = config,
            )
        }
        advanceDeterministicFrames(
            expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${chatEntry.id}",
        )

        assertTrue(
            "Expected NonWorldSplitHost primary pane when both useShellChrome and useSplitHost are true",
            composeRule
                .onAllNodesWithTag("non_world_split_primary_pane", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        assertTrue(
            "Expected NonWorldSplitHost secondary pane when both useShellChrome and useSplitHost are true",
            composeRule
                .onAllNodesWithTag("non_world_split_secondary_pane", useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty(),
        )
        val primaryBounds = composeRule
            .onNodeWithTag("non_world_split_primary_pane", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected shell chrome to inset the split host (left > 0 or top > 0); primaryBounds=$primaryBounds",
            primaryBounds.left.value > 0f || primaryBounds.top.value > 0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun matrixScreenHostNonWorldWithShellChromeReservesBottomDockClearanceOnce() {
        var reportedBottomInsetDp = 0f
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_non_world_shell_insets",
            displayName = "Synthetic Non-World Shell Insets",
            tier = "tooling",
            composableName = "SyntheticNonWorldShellInsets",
            primaryRootTag = "synthetic_non_world_root",
            splitDestination = NavDestination.MAP,
            content = {
                reportedBottomInsetDp = LocalShellOverlayInsets.current.calculateBottomPadding().value
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_non_world_root"),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .shellOverlayBottomPadding(),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 120.dp, height = 48.dp)
                                .testTag("synthetic_non_world_footer"),
                        )
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_non_world_shell_insets_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            useShellChrome = true,
            layoutPack = LayoutPacks.LIQUID_GLASS,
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
        advanceDeterministicFrames(
            expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${syntheticEntry.id}",
        )

        assertTrue(
            "Expected LiquidGlassShell to report non-zero bottom overlay inset; got ${reportedBottomInsetDp}dp",
            reportedBottomInsetDp > 0f,
        )
        val hostBounds = composeRule
            .onNodeWithTag("${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${syntheticEntry.id}", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val rootBounds = composeRule
            .onNodeWithTag("synthetic_non_world_root", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val footerBounds = composeRule
            .onNodeWithTag("synthetic_non_world_footer", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        assertEquals(
            "Expected non-World screen root bottom to reach host bottom without pre-applying bottom overlay inset; " +
                "hostBounds=$hostBounds rootBounds=$rootBounds",
            hostBounds.bottom.value,
            rootBounds.bottom.value,
            1.5f,
        )
        val actualBottomClearanceDp = hostBounds.bottom.value - footerBounds.bottom.value
        assertEquals(
            "Expected footer bottom clearance to equal one bottom dock inset (${reportedBottomInsetDp}dp), not twice; " +
                "hostBounds=$hostBounds footerBounds=$footerBounds",
            reportedBottomInsetDp,
            actualBottomClearanceDp,
            1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun matrixScreenHostDoesNotDoubleCountBottomDockOverlayInsetsOnNonWorldScreen() {
        val chatEntry = requireNotNull(CatalogScreenRegistry.BY_ID["chat"]) {
            "Expected 'chat' entry in CatalogScreenRegistry.BY_ID"
        }
        val config = FormFactorMatrixConfig(
            name = "synthetic_shell_chrome_single_dock_inset_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            postureKind = DevicePostureKind.FLAT,
            fontScale = 1.0f,
            useSplitHost = false,
            useShellChrome = true,
            layoutPack = LayoutPacks.POLISHED,
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        chatEntry.setup(app)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = chatEntry,
                config = config,
            )
        }
        advanceDeterministicFrames(
            expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${chatEntry.id}",
        )

        val composerBounds = composeRule
            .onNodeWithTag("chat_composer_bar", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val dockBounds = composeRule
            .onNodeWithTag("shell_polished_dock", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        val gapAboveDockDp = (dockBounds.top - composerBounds.bottom).value
        assertTrue(
            "Expected chat_composer_bar to sit above shell_polished_dock without overlapping; " +
                "composerBounds=$composerBounds, dockBounds=$dockBounds",
            composerBounds.bottom <= dockBounds.top + 1.dp,
        )
        assertTrue(
            "Expected chat_composer_bar to sit directly above shell_polished_dock once (not double-counted); " +
                "gapAboveDockDp=$gapAboveDockDp, dockHeight=${dockBounds.height}, " +
                "composerBounds=$composerBounds, dockBounds=$dockBounds",
            gapAboveDockDp <= 12f,
        )
    }

    @Test
    fun layoutInvariantBaselineRatchetRejectsNewRegressionsAndStaleEntries() {
        val existingViolation = LayoutInvariantViolation(
            screenId = "chat",
            screenDisplayName = "Chat",
            configName = "compact_phone_360dp",
            rule = LayoutInvariantRule.VERTICAL_CLIPPING,
            nodeDescriptor = "tag='chat_card'",
            detail = "inner vertical clipping",
            cellLabel = "[screen=chat, config=compact_phone_360dp]",
        )
        val newRegression = LayoutInvariantViolation(
            screenId = "inventory",
            screenDisplayName = "Inventory",
            configName = "compact_phone_360dp",
            rule = LayoutInvariantRule.SIBLING_OVERLAP,
            nodeDescriptor = "tag='btn_a' <-> tag='btn_b'",
            detail = "sibling overlap",
            cellLabel = "[screen=inventory, config=compact_phone_360dp]",
        )
        val baseline = setOf(existingViolation.baselineKey)

        val cleanEval = LayoutInvariantBaseline.evaluate(
            configName = "compact_phone_360dp",
            observedViolations = listOf(existingViolation),
            baselineEntries = baseline,
        )
        assertTrue("Expected exact baseline match to pass", cleanEval.isClean)
        assertEquals(1, cleanEval.matchedCount)

        val regressionEval = LayoutInvariantBaseline.evaluate(
            configName = "compact_phone_360dp",
            observedViolations = listOf(existingViolation, newRegression),
            baselineEntries = baseline,
        )
        assertFalse("Expected unbaselined regression to fail", regressionEval.isClean)
        assertEquals(listOf(newRegression), regressionEval.newViolations)
        assertTrue(regressionEval.staleBaselineKeys.isEmpty())

        val staleEval = LayoutInvariantBaseline.evaluate(
            configName = "compact_phone_360dp",
            observedViolations = emptyList(),
            baselineEntries = baseline,
        )
        assertFalse("Expected stale baseline entry to fail so baseline shrinks", staleEval.isClean)
        assertTrue(staleEval.newViolations.isEmpty())
        assertEquals(listOf(existingViolation.baselineKey), staleEval.staleBaselineKeys)
    }

    @Test
    fun checkedInLayoutInvariantBaselineIsSortedWellFormedAndMatchesKnownConfigs() {
        val parsed = LayoutInvariantBaseline.loadParsedShards()
        assertTrue(
            "Invalid layout baseline shard filename(s):\n${parsed.invalidShardFileNames.joinToString("\n")}",
            parsed.invalidShardFileNames.isEmpty(),
        )
        assertTrue(
            "Empty stale layout baseline shard file(s) (delete them):\n${parsed.emptyShardFiles.joinToString("\n")}",
            parsed.emptyShardFiles.isEmpty(),
        )
        assertTrue(
            "Malformed baseline lines:\n${parsed.malformedLines.joinToString("\n")}",
            parsed.malformedLines.isEmpty(),
        )
        assertTrue(
            "Cross-screen mismatched baseline entries:\n${parsed.mismatchedScreenEntries.joinToString("\n")}",
            parsed.mismatchedScreenEntries.isEmpty(),
        )
        assertTrue(
            "Duplicate baseline entries:\n${parsed.duplicateEntries.joinToString("\n")}",
            parsed.duplicateEntries.isEmpty(),
        )
        assertTrue(
            "Unsorted layout baseline shard file(s):\n${parsed.unsortedShards.joinToString("\n")}",
            parsed.unsortedShards.isEmpty(),
        )
        val unknownConfigs = parsed.entries
            .map { it.split('|', limit = 4)[1] }
            .filter { it !in KNOWN_MATRIX_CONFIG_NAMES }
            .distinct()
        assertTrue(
            "Baseline contains unknown config name(s): $unknownConfigs",
            unknownConfigs.isEmpty(),
        )
    }

    @Test
    fun layoutInvariantBaselineShardsRejectUnsortedWrongScreenAndEmptyFiles() {
        val parsed = LayoutInvariantBaseline.parseShards(
            mapOf(
                "chat.txt" to
                    "chat|compact_phone_360dp|text_visual_overflow|text='B'\n" +
                    "chat|compact_phone_360dp|text_visual_overflow|text='A'\n",
                "profile.txt" to
                    "chat|compact_phone_360dp|text_visual_overflow|text='A'\n",
                "empty_screen.txt" to
                    "# Only a comment\n\n",
                "BadName.txt" to
                    "BadName|compact_phone_360dp|text_visual_overflow|text='C'\n",
            ),
        )
        assertEquals(listOf("chat.txt"), parsed.unsortedShards)
        assertEquals(1, parsed.mismatchedScreenEntries.size)
        assertTrue(
            "Expected cross-screen mismatch to name profile.txt",
            parsed.mismatchedScreenEntries.single().contains("profile.txt"),
        )
        assertEquals(listOf("empty_screen.txt"), parsed.emptyShardFiles)
        assertEquals(listOf("BadName.txt"), parsed.invalidShardFileNames)
        assertEquals(1, parsed.duplicateEntries.size)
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
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpCollapsedAll23CanonicalScreensRespectHingeAndSplitHost() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_600dp_collapsed",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun flat600dpAll23CanonicalScreensRenderWithoutViolations() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "flat_600dp",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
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
                useShellChrome = true,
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
                useShellChrome = true,
                sidePaneVisible = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableBook840dpAll23CanonicalScreensRespectVerticalHingeAndShellChrome() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_840dp",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableTabletop840dpAll23CanonicalScreensRespectHorizontalHingeAndShellChrome() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_840dp",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpOrbitalHudFloatingChromeClearsVerticalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_600dp_orbital_hud",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutPack = LayoutPacks.ORBITAL,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpPolishedGlassFloatingChromeClearsVerticalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_600dp_polished_glass",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutPack = LayoutPacks.POLISHED,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableBook840dpOrbitalHudFloatingChromeClearsVerticalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_840dp_orbital_hud",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
                layoutPack = LayoutPacks.ORBITAL,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableBook840dpPolishedGlassFloatingChromeClearsVerticalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_840dp_polished_glass",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
                layoutPack = LayoutPacks.POLISHED,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableTabletop840dpOrbitalHudFloatingChromeClearsHorizontalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_840dp_orbital_hud",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
                layoutPack = LayoutPacks.ORBITAL,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableTabletop840dpPolishedGlassFloatingChromeClearsHorizontalHinge() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_840dp_polished_glass",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
                layoutPack = LayoutPacks.POLISHED,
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
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun unfoldedFoldable768dpFontScale150All23CanonicalScreensRenderWithinPortraitStackedSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "unfolded_foldable_768dp_font_scale_1.5x",
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun unfoldedFoldable768dpShellChromeImeOpenAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "unfolded_foldable_768dp_shell_chrome_ime_open",
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                imeBottomDp = 220f,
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
                useShellChrome = true,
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
                useShellChrome = true,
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
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun tabletPortrait768dpAll23CanonicalScreensRenderWithinPortraitStackedSplit() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_768dp",
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpFontScale150All23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_800dp_font_scale_1.5x",
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpFontScale200All23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_800dp_font_scale_2.0x",
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpRtlAll23CanonicalScreensRenderWithoutOverflow() {
        RuntimeEnvironment.setQualifiers("ldrtl-w800dp-h1280dp-port")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_800dp_rtl",
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpFontScale150All23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_840dp_font_scale_1.5x",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpFontScale200All23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_840dp_font_scale_2.0x",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpRtlAll23CanonicalScreensRenderWithoutOverflow() {
        RuntimeEnvironment.setQualifiers("ldrtl-w840dp-h1200dp-port")
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_840dp_rtl",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpShellChromeImeOpenWithSystemInsetsAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_shell_chrome_ime_open",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                imeBottomDp = 280f,
                statusBarTopDp = 24f,
                navigationBarBottomDp = 24f,
                displayCutoutTopDp = 24f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpShellChromeImeOpenWithSystemInsetsAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_800dp_shell_chrome_ime_open",
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                imeBottomDp = 280f,
                statusBarTopDp = 24f,
                navigationBarBottomDp = 24f,
                displayCutoutTopDp = 24f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpShellChromeImeOpenWithSystemInsetsAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_840dp_shell_chrome_ime_open",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                imeBottomDp = 280f,
                statusBarTopDp = 24f,
                navigationBarBottomDp = 24f,
                displayCutoutTopDp = 24f,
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
                useShellChrome = true,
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
                useShellChrome = true,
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
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpSinglePaneAllCanonicalAndExtendedScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_single_pane",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpSinglePaneAllCanonicalAndExtendedScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_800dp_single_pane",
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpSinglePaneAllCanonicalAndExtendedScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_portrait_840dp_single_pane",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun tablet1280dpSinglePaneAllCanonicalAndExtendedScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1280dp_single_pane",
                viewportWidthDp = 1280f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpSinglePaneFontScale150PercentAllCanonicalAndExtendedScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_single_pane_font_scale_1.5x",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpSinglePaneFontScale200PercentAllCanonicalAndExtendedScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_single_pane_font_scale_2.0x",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPressWideSplitAllCanonicalAndExtendedScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_press_wide_split",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutPack = LayoutPacks.PRESS,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPressSinglePaneAllCanonicalAndExtendedScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "tablet_1024dp_press_single_pane",
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                layoutPack = LayoutPacks.PRESS,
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
                useShellChrome = true,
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
                useShellChrome = true,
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
                useShellChrome = true,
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
        var activeFontScale by mutableFloatStateOf(1.0f)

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

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun consolidatedObjectsAreaSearchPanelWrappedInResponsiveContainerAtTabletWidths() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        CatalogScreenRegistry.seedConnectedSessionBaseline(app)
        CatalogScreenRegistry.seedNearbyFixture(app)
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "nearby")

        composeRule.mainClock.autoAdvance = false
        var activeFontScale by mutableFloatStateOf(1.0f)
        var activePack by mutableStateOf(LayoutPacks.DEFAULT)
        var activeWidthDp by mutableFloatStateOf(1024f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = activeFontScale),
                LocalWindowLayoutClass provides classifyWindowLayout(activeWidthDp, 768f, WindowPostureState.FLAT),
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = activePack) {
                    Box(
                        modifier = Modifier
                            .size(width = activeWidthDp.dp, height = 768.dp)
                            .testTag("tablet_wrapped_area_search_host"),
                    ) {
                        ResponsiveScreenContainer(
                            contentModifier = Modifier.testTag("tablet_wrapped_area_search_container"),
                        ) {
                            AreaSearchPanel(host = app.host)
                        }
                    }
                }
            }
        }

        val cases = listOf(
            Triple(1024f, LayoutPacks.DEFAULT, 760f),
            Triple(1024f, LayoutPacks.PRESS, 520f),
            Triple(1280f, LayoutPacks.DEFAULT, 760f),
            Triple(1280f, LayoutPacks.PRESS, 520f),
        )
        for ((widthDp, pack, expectedMaxWidthDp) in cases) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnUiThread {
                    activeWidthDp = widthDp
                    activePack = pack
                    activeFontScale = scale
                }
                advanceDeterministicFrames(expectedHostTag = "area_search_panel")

                val panelBounds = composeRule
                    .onNodeWithTag("area_search_panel", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Expected non-zero wrapped AreaSearchPanel bounds at ${widthDp}dp pack=${pack.key} fontScale=$scale (bounds=$panelBounds)",
                    panelBounds.width.value > 0f && panelBounds.height.value > 0f,
                )
                assertTrue(
                    "Expected ResponsiveScreenContainer-wrapped AreaSearchPanel width (${panelBounds.width}) <= ${expectedMaxWidthDp}dp " +
                        "at ${widthDp}dp pack=${pack.key} fontScale=$scale",
                    panelBounds.width.value <= expectedMaxWidthDp + 1.5f,
                )
                assertTrue(
                    "Expected wrapped AreaSearchPanel right (${panelBounds.right}) <= ${widthDp}dp at pack=${pack.key} fontScale=$scale",
                    panelBounds.right.value <= widthDp + 1.5f,
                )
            }
        }
    }

    private fun runAll21NavChromePacksOnPhone(
        configNamePrefix: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        label: String,
        keypadActive: Boolean = false,
    ) {
        val packs = LayoutPacks.ALL
        assertEquals("Expected all 21 NavChrome layout packs in LayoutPacks.ALL", 21, packs.size)
        assertEquals(
            "Expected LayoutPacks.ALL to cover every NavChrome enum value",
            NavChrome.entries.toSet(),
            packs.map { it.navChrome }.toSet(),
        )
        val chatEntry = requireNotNull(CatalogScreenRegistry.BY_ID["chat"]) {
            "Expected canonical 'chat' screen in CatalogScreenRegistry.BY_ID"
        }
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false

        var activePack by mutableStateOf(packs.first())
        chatEntry.setup(app)

        composeRule.setContent {
            key(activePack.key) {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = chatEntry,
                    config = FormFactorMatrixConfig(
                        name = "${configNamePrefix}_${activePack.key}",
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        postureKind = DevicePostureKind.FLAT,
                        fontScale = 1.0f,
                        useSplitHost = false,
                        useShellChrome = true,
                        keypadActive = keypadActive,
                        layoutPack = activePack,
                    ),
                )
            }
        }

        val allViolations = mutableListOf<String>()
        for ((index, pack) in packs.withIndex()) {
            if (index > 0) {
                composeRule.runOnUiThread {
                    chatEntry.setup(app)
                    activePack = pack
                }
            }
            val config = FormFactorMatrixConfig(
                name = "${configNamePrefix}_${pack.key}",
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                keypadActive = keypadActive,
                layoutPack = pack,
            )
            advanceDeterministicFrames(
                expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${chatEntry.id}",
            )
            val violations = CatalogScreenRegistry.collectInvariantViolations(
                composeRule = composeRule,
                entry = chatEntry,
                config = config,
            )
            for (v in violations) {
                allViolations += "[pack=${pack.key} (${pack.navChrome})] ${v.formatMessage()}"
            }
        }
        assertTrue(
            "Expected zero layout invariant violations across all ${packs.size} NavChrome packs on $label; got ${allViolations.size}:\n" +
                allViolations.joinToString("\n"),
            allViolations.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnPhone(
            configNamePrefix = "compact_phone_360dp_shell_chrome_pack",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            label = "360dp phone shell chrome",
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactPhoneLandscape640x360dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnPhone(
            configNamePrefix = "compact_phone_landscape_640x360dp_shell_chrome_pack",
            viewportWidthDp = 640f,
            viewportHeightDp = 360f,
            label = "640x360dp landscape phone shell chrome",
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun narrowPhone320dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnPhone(
            configNamePrefix = "narrow_phone_320dp_shell_chrome_pack",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            label = "320x533dp narrow phone shell chrome",
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun narrowPhone320dpKeypadAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnPhone(
            configNamePrefix = "narrow_phone_320dp_keypad_shell_chrome_pack",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            label = "320x533dp narrow phone keypad shell chrome",
            keypadActive = true,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnFoldablePosture(
            configNamePrefix = "foldable_book_600dp_shell_chrome_pack",
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            postureKind = DevicePostureKind.BOOK,
            screenIds = listOf("chat", "world", "inventory"),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpAll21NavChromeLayoutPacksFontScale150RenderWithoutViolations() {
        runAll21NavChromePacksOnFoldablePosture(
            configNamePrefix = "foldable_book_600dp_shell_chrome_font_scale_1.5x_pack",
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            postureKind = DevicePostureKind.BOOK,
            screenIds = listOf("chat", "world", "inventory", "more"),
            fontScale = 1.5f,
            checkMidWordWrap = true,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnFoldablePosture(
            configNamePrefix = "foldable_tabletop_600dp_shell_chrome_pack",
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            postureKind = DevicePostureKind.TABLETOP,
            screenIds = listOf("chat", "world", "inventory", "more"),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableBook840dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnFoldablePosture(
            configNamePrefix = "foldable_book_840dp_shell_chrome_pack",
            viewportWidthDp = 840f,
            viewportHeightDp = 1200f,
            postureKind = DevicePostureKind.BOOK,
            screenIds = listOf("chat", "world", "inventory", "more"),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableTabletop840dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnFoldablePosture(
            configNamePrefix = "foldable_tabletop_840dp_shell_chrome_pack",
            viewportWidthDp = 840f,
            viewportHeightDp = 1200f,
            postureKind = DevicePostureKind.TABLETOP,
            screenIds = listOf("chat", "world", "inventory", "more"),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun flatTabletLandscape1024dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnFlatTablet(
            configNamePrefix = "tablet_1024dp_shell_chrome_pack",
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            screenIds = listOf("chat", "world", "inventory", "settings"),
            statusBarTopDp = 24f,
            navigationBarBottomDp = 24f,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun flatTabletPortrait800dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnFlatTablet(
            configNamePrefix = "tablet_portrait_800dp_shell_chrome_pack",
            viewportWidthDp = 800f,
            viewportHeightDp = 1280f,
            screenIds = listOf("chat", "world", "inventory", "settings"),
            statusBarTopDp = 24f,
            navigationBarBottomDp = 24f,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun flatTabletPortrait840dpAll21NavChromeLayoutPacksShellChromeRenderWithoutViolations() {
        runAll21NavChromePacksOnFlatTablet(
            configNamePrefix = "tablet_portrait_840dp_shell_chrome_pack",
            viewportWidthDp = 840f,
            viewportHeightDp = 1200f,
            screenIds = listOf("chat", "world", "inventory", "settings"),
            statusBarTopDp = 24f,
            navigationBarBottomDp = 24f,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpShellChromeImeOpenAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_600dp_shell_chrome_ime_open",
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableBook840dpShellChromeImeOpenAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_book_840dp_shell_chrome_ime_open",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpShellChromeImeOpenAll23CanonicalScreensRenderWithoutOverflow() {
        // On a 600x800dp tabletop foldable, a 280dp IME leaves < DEFAULT_MIN_PANE_SIZE_DP (120dp)
        // below the horizontal hinge, so starting with sidePaneVisible = true exercises automatic
        // NonWorldSplitHost / FoldableTwoPaneScaffold tabletop IME side-pane collapse above the hinge.
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_600dp_shell_chrome_ime_open",
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun foldableTabletop840dpShellChromeImeOpenAll23CanonicalScreensRenderWithoutOverflow() {
        runMatrixAcrossAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = "foldable_tabletop_840dp_shell_chrome_ime_open",
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                sidePaneVisible = true,
                imeBottomDp = 280f,
            ),
        )
    }

    private fun runAll21NavChromePacksOnFlatTablet(
        configNamePrefix: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        screenIds: List<String>,
        fontScale: Float = 1.0f,
        imeBottomDp: Float = 0f,
        statusBarTopDp: Float = 0f,
        navigationBarBottomDp: Float = 0f,
        displayCutoutTopDp: Float = 0f,
        checkMidWordWrap: Boolean = false,
    ) {
        val packs = LayoutPacks.ALL
        assertEquals("Expected all 21 NavChrome layout packs in LayoutPacks.ALL", 21, packs.size)
        assertEquals(
            "Expected LayoutPacks.ALL to cover every NavChrome enum value",
            NavChrome.entries.toSet(),
            packs.map { it.navChrome }.toSet(),
        )
        val entries = screenIds.map { id ->
            requireNotNull(CatalogScreenRegistry.BY_ID[id]) {
                "Expected canonical '$id' screen in CatalogScreenRegistry.BY_ID"
            }
        }
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false

        var activeEntry by mutableStateOf(entries.first())
        var activePack by mutableStateOf(packs.first())
        var hostView: View? = null
        activeEntry.setup(app)

        fun buildConfig(pack: LayoutPack): FormFactorMatrixConfig = FormFactorMatrixConfig(
            name = "${configNamePrefix}_${pack.key}",
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            postureKind = DevicePostureKind.FLAT,
            fontScale = fontScale,
            useSplitHost = true,
            useShellChrome = true,
            sidePaneVisible = true,
            layoutPack = pack,
            imeBottomDp = imeBottomDp,
            statusBarTopDp = statusBarTopDp,
            navigationBarBottomDp = navigationBarBottomDp,
            displayCutoutTopDp = displayCutoutTopDp,
            checkMidWordWrap = checkMidWordWrap,
        )

        composeRule.setContent {
            hostView = LocalView.current
            key("${activeEntry.id}_${activePack.key}") {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = activeEntry,
                    config = buildConfig(activePack),
                )
            }
        }

        val allViolations = mutableListOf<String>()
        var isFirst = true
        try {
            for (entry in entries) {
                for (pack in packs) {
                    if (!isFirst) {
                        composeRule.runOnUiThread {
                            entry.setup(app)
                            activeEntry = entry
                            activePack = pack
                        }
                    }
                    isFirst = false
                    val config = buildConfig(pack)
                    advanceDeterministicFrames(
                        expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${entry.id}",
                    )
                    if (config.hasDispatchedWindowInsets) {
                        hostView?.let { view ->
                            val insets = CatalogScreenRegistry.buildWindowInsetsCompat(
                                density = view.resources.displayMetrics.density,
                                statusBarTopDp = config.statusBarTopDp,
                                navigationBarBottomDp = config.navigationBarBottomDp,
                                displayCutoutTopDp = config.displayCutoutTopDp,
                                imeBottomDp = config.imeBottomDp,
                                layoutDirection = config.layoutDirection,
                            )
                            composeRule.runOnUiThread {
                                val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
                            }
                            advanceDeterministicFrames()
                        }
                    }
                    val violations = CatalogScreenRegistry.collectInvariantViolations(
                        composeRule = composeRule,
                        entry = entry,
                        config = config,
                    )
                    for (v in violations) {
                        allViolations += "[screen=${entry.id}, pack=${pack.key} (${pack.navChrome})] ${v.formatMessage()}"
                    }
                }
            }
        } finally {
            hostView?.let { view ->
                composeRule.runOnUiThread {
                    val _ = ViewCompat.dispatchApplyWindowInsets(view, CatalogScreenRegistry.clearedWindowInsetsCompat())
                }
            }
        }
        assertTrue(
            "Expected zero layout invariant violations across all ${packs.size} NavChrome packs on flat tablet " +
                "(${viewportWidthDp.toInt()}x${viewportHeightDp.toInt()}dp, fontScale=${fontScale}x, screens=$screenIds); " +
                "got ${allViolations.size}:\n" + allViolations.joinToString("\n"),
            allViolations.isEmpty(),
        )
    }

    private fun runAll21NavChromePacksOnFoldablePosture(
        configNamePrefix: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        postureKind: DevicePostureKind,
        screenIds: List<String>,
        fontScale: Float = 1.0f,
        checkMidWordWrap: Boolean = true,
    ) {
        val packs = LayoutPacks.ALL
        assertEquals("Expected all 21 NavChrome layout packs in LayoutPacks.ALL", 21, packs.size)
        assertEquals(
            "Expected LayoutPacks.ALL to cover every NavChrome enum value",
            NavChrome.entries.toSet(),
            packs.map { it.navChrome }.toSet(),
        )
        val entries = screenIds.map { id ->
            requireNotNull(CatalogScreenRegistry.BY_ID[id]) {
                "Expected canonical '$id' screen in CatalogScreenRegistry.BY_ID"
            }
        }
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false

        var activeEntry by mutableStateOf(entries.first())
        var activePack by mutableStateOf(packs.first())
        activeEntry.setup(app)

        composeRule.setContent {
            key("${activeEntry.id}_${activePack.key}") {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = activeEntry,
                    config = FormFactorMatrixConfig(
                        name = "${configNamePrefix}_${activePack.key}",
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        postureKind = postureKind,
                        fontScale = fontScale,
                        useSplitHost = true,
                        useShellChrome = true,
                        sidePaneVisible = true,
                        layoutPack = activePack,
                        checkMidWordWrap = checkMidWordWrap,
                    ),
                )
            }
        }

        val allViolations = mutableListOf<String>()
        var isFirst = true
        for (entry in entries) {
            for (pack in packs) {
                if (!isFirst) {
                    composeRule.runOnUiThread {
                        entry.setup(app)
                        activeEntry = entry
                        activePack = pack
                    }
                }
                isFirst = false
                val config = FormFactorMatrixConfig(
                    name = "${configNamePrefix}_${pack.key}",
                    viewportWidthDp = viewportWidthDp,
                    viewportHeightDp = viewportHeightDp,
                    postureKind = postureKind,
                    fontScale = fontScale,
                    useSplitHost = true,
                    useShellChrome = true,
                    sidePaneVisible = true,
                    layoutPack = pack,
                    checkMidWordWrap = checkMidWordWrap,
                )
                advanceDeterministicFrames(
                    expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${entry.id}",
                )
                val violations = CatalogScreenRegistry.collectInvariantViolations(
                    composeRule = composeRule,
                    entry = entry,
                    config = config,
                )
                for (v in violations) {
                    allViolations += "[screen=${entry.id}, pack=${pack.key} (${pack.navChrome})] ${v.formatMessage()}"
                }
            }
        }
        assertTrue(
            "Expected zero layout invariant violations across all ${packs.size} NavChrome packs on $postureKind " +
                "(${viewportWidthDp.toInt()}x${viewportHeightDp.toInt()}dp, fontScale=${fontScale}x, screens=$screenIds); " +
                "got ${allViolations.size}:\n" + allViolations.joinToString("\n"),
            allViolations.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerCatchesControlOccludedByImeBottomInset() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_ime_occlusion",
            displayName = "Synthetic IME Occlusion",
            tier = "synthetic",
            composableName = "SyntheticImeOcclusion",
            primaryRootTag = "synthetic_ime_root",
            splitDestination = null,
            setup = {},
            content = { _ ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_ime_root"),
                ) {
                    Button(
                        onClick = {},
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .testTag("synthetic_ime_occluded_button"),
                    ) {
                        Text("Occluded Action")
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_ime_occlusion_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            postureKind = DevicePostureKind.FLAT,
            fontScale = 1.0f,
            useSplitHost = false,
            useShellChrome = false,
            imeBottomDp = 280f,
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
        advanceDeterministicFrames(
            expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${syntheticEntry.id}",
        )
        val violations = LayoutInvariantChecker.collectViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected VERTICAL_CLIPPING violation for control occluded behind 280dp IME; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor.contains("synthetic_ime_occluded_button")
            },
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun layoutInvariantCheckerCatchesVerticalSplitPaneOverflowIntoHorizontalHinge() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_vertical_pane_overflow",
            displayName = "Synthetic Vertical Pane Overflow",
            tier = "core",
            composableName = "SyntheticVerticalPaneOverflow",
            primaryRootTag = "world_split_primary_pane",
            content = {
                Box(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp)
                            .testTag("world_split_primary_pane"),
                    ) {
                        Box(
                            modifier = Modifier
                                .offset(y = 350.dp)
                                .size(width = 120.dp, height = 60.dp)
                                .clickable(onClick = {})
                                .testTag("overflowing_top_pane_control"),
                        )
                    }
                }
            },
        )
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val config = FormFactorMatrixConfig(
            name = "synthetic_tabletop_vertical_overflow",
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            postureKind = DevicePostureKind.TABLETOP,
            fontScale = 1.0f,
            useSplitHost = false,
            useShellChrome = false,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CatalogScreenRegistry.MatrixScreenHost(
                host = app.host,
                entry = syntheticEntry,
                config = config,
            )
        }
        advanceDeterministicFrames(
            expectedHostTag = "${CatalogScreenRegistry.HOST_ROOT_TAG_PREFIX}${syntheticEntry.id}",
        )
        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected VERTICAL_CLIPPING violation when top split pane child overflows into horizontal hinge; " +
                "got: ${violations.map { it.formatMessage() }}",
            violations.any {
                it.rule == LayoutInvariantRule.VERTICAL_CLIPPING &&
                    it.nodeDescriptor.contains("overflowing_top_pane_control")
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerCatchesHudSiblingOverlapInsideWorldScreenHudRoot() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_hud_overlap",
            displayName = "Synthetic HUD Overlap",
            tier = "core",
            composableName = "SyntheticHudOverlap",
            primaryRootTag = "world_screen_hud_root",
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("world_screen_hud_root"),
                ) {
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 16.dp)
                            .size(width = 96.dp, height = 48.dp)
                            .clickable(onClick = {})
                            .testTag("hud_fly_chip"),
                    )
                    Box(
                        modifier = Modifier
                            .offset(x = 48.dp, y = 16.dp)
                            .size(width = 96.dp, height = 48.dp)
                            .clickable(onClick = {})
                            .testTag("hud_camera_chip"),
                    )
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_hud_overlap_360dp",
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected SIBLING_OVERLAP inside world_screen_hud_root now that HUD opt-out is removed; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.SIBLING_OVERLAP &&
                    it.nodeDescriptor.contains("hud_fly_chip") &&
                    it.nodeDescriptor.contains("hud_camera_chip")
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerRetainsCrossScrollSiblingOverlapCoverage() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_cross_scroll",
            displayName = "Synthetic Cross Scroll",
            tier = "tooling",
            composableName = "SyntheticCrossScroll",
            primaryRootTag = "synthetic_cross_scroll_root",
            content = {
                Box(
                    modifier = Modifier.fillMaxSize().testTag("synthetic_cross_scroll_root"),
                ) {
                    for ((index, siblingX) in listOf(48.dp, 160.dp).withIndex()) {
                        val y = (16 + index * 100).dp
                        Row(
                            modifier = Modifier
                                .offset(x = 0.dp, y = y)
                                .size(width = 120.dp, height = 64.dp)
                                .horizontalScroll(rememberScrollState())
                                .testTag("scroll_branch_$index"),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 240.dp, height = 64.dp)
                                    .testTag("scroll_wrapper_$index"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 200.dp, height = 48.dp)
                                        .clickable(onClick = {})
                                        .testTag("scroll_child_$index"),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .offset(x = siblingX, y = y)
                                .size(width = 96.dp, height = 48.dp)
                                .clickable(onClick = {})
                                .testTag("sibling_control_$index"),
                        )
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_cross_scroll_360dp",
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

        val clippedChild = composeRule.onNodeWithTag("scroll_child_1", useUnmergedTree = true)
        val disjointSibling = composeRule.onNodeWithTag("sibling_control_1", useUnmergedTree = true)
        assertTrue(
            "The negative control must overlap before viewport clipping",
            clippedChild.getUnclippedBoundsInRoot().right > disjointSibling.getUnclippedBoundsInRoot().left,
        )
        assertTrue(
            "The visible child must end before the sibling",
            clippedChild.fetchSemanticsNode().boundsInRoot.right <
                disjointSibling.fetchSemanticsNode().boundsInRoot.left,
        )

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        ).filter { it.rule == LayoutInvariantRule.SIBLING_OVERLAP }
        assertTrue(
            "Expected cross-scroll overlap; got:\n" + violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.nodeDescriptor.contains("scroll_child_0") &&
                    it.nodeDescriptor.contains("sibling_control_0")
            },
        )
        assertTrue(
            "Disjoint scroll child and sibling must not be reported as overlapping",
            violations.none {
                it.nodeDescriptor.contains("scroll_child_1") &&
                    it.nodeDescriptor.contains("sibling_control_1")
            },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun layoutInvariantCheckerCatchesInnerHorizontalScrollClippingCousinOverlapsAndCriticalEllipsis() {
        val syntheticEntry = CatalogScreenEntry(
            id = "synthetic_tightened_rules",
            displayName = "Synthetic Tightened Rules",
            tier = "tooling",
            composableName = "SyntheticTightenedRules",
            primaryRootTag = "synthetic_tightened_root",
            content = {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("synthetic_tightened_root"),
                ) {
                    // 1. Inner horizontal scroll clipping: child is clipped inside an inner
                    //    non-scroll clipToBounds box inside a horizontally scrollable strip.
                    Row(
                        modifier = Modifier
                            .offset(x = 0.dp, y = 16.dp)
                            .width(320.dp)
                            .height(56.dp)
                            .horizontalScroll(rememberScrollState()),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 64.dp, height = 48.dp)
                                .clipToBounds(),
                        ) {
                            Box(
                                modifier = Modifier
                                    .offset(x = 24.dp, y = 0.dp)
                                    .size(width = 96.dp, height = 48.dp)
                                    .clickable(onClick = {})
                                    .testTag("inner_hscroll_clipped_control"),
                            )
                        }
                    }

                    // 2. Cross-container (cousin) sibling overlap: two wrapper boxes whose
                    //    descendant interactive controls overlap in root coordinates.
                    Box(
                        modifier = Modifier
                            .offset(x = 16.dp, y = 100.dp)
                            .size(width = 120.dp, height = 48.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 120.dp, height = 48.dp)
                                .clickable(onClick = {})
                                .testTag("cousin_control_a"),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .offset(x = 60.dp, y = 100.dp)
                            .size(width = 120.dp, height = 48.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 120.dp, height = 48.dp)
                                .clickable(onClick = {})
                                .testTag("cousin_control_b"),
                        )
                    }

                    // 3. Critical-control TextOverflow.Ellipsis clipping inside a narrow Button.
                    Button(
                        onClick = {},
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .offset(x = 16.dp, y = 180.dp)
                            .size(width = 96.dp, height = 48.dp)
                            .testTag("critical_action_button"),
                    ) {
                        Text(
                            text = "Confirm Critical Teleport Action",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
        )
        val config = FormFactorMatrixConfig(
            name = "synthetic_tightened_360dp",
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

        val violations = CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = syntheticEntry,
            config = config,
        )
        assertTrue(
            "Expected HORIZONTAL_OVERFLOW for inner horizontal-scroll clipped control; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.HORIZONTAL_OVERFLOW &&
                    it.nodeDescriptor.contains("inner_hscroll_clipped_control")
            },
        )
        assertTrue(
            "Expected SIBLING_OVERLAP for cross-container cousin controls; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.SIBLING_OVERLAP &&
                    it.nodeDescriptor.contains("cousin_control_a") &&
                    it.nodeDescriptor.contains("cousin_control_b")
            },
        )
        assertTrue(
            "Expected TEXT_VISUAL_OVERFLOW for ellipsized critical Button label; got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.any {
                it.rule == LayoutInvariantRule.TEXT_VISUAL_OVERFLOW &&
                    it.detail.contains("Ellipsis")
            },
        )
    }

    companion object {
        /**
         * Config names executed across all 45 screens in [CatalogScreenRegistry.ALL_ENTRIES]
         * by [CatalogFormFactorMatrixComposeRobolectricTest].
         */
        val FULL_CATALOG_MATRIX_CONFIG_NAMES: Set<String> = setOf(
            "flip_phone_sc3218_320dp",
            "flip_phone_sc3218_320dp_shell_chrome",
            "flip_phone_sc3218_320dp_shell_chrome_keypad",
            "flip_phone_sc3218_320dp_shell_chrome_keypad_font_scale_1.5x",
            "flip_phone_sc3218_320dp_shell_chrome_keypad_font_scale_2.0x",
            "compact_phone_360dp",
            "standard_phone_412dp",
            "landscape_phone_640dp",
            "compact_phone_360dp_shell_chrome",
            "compact_phone_360dp_shell_chrome_font_scale_1.5x",
            "compact_phone_360dp_shell_chrome_font_scale_2.0x",
            "compact_phone_360dp_shell_chrome_m3_expressive_font_scale_2.0x",
            "compact_phone_360dp_density_compact",
            "tablet_1024dp_shell_chrome_wide_split",
            "tablet_1024dp_density_compact",
            "compact_phone_360dp_shell_chrome_lcars_compact",
            "tablet_1024dp_shell_chrome_terminal_standard",
            "foldable_book_600dp",
            "foldable_book_600dp_collapsed",
            "foldable_book_600dp_font_scale_1.5x",
            "foldable_book_600dp_orbital_hud",
            "foldable_book_600dp_polished_glass",
            "foldable_book_840dp",
            "foldable_book_840dp_orbital_hud",
            "foldable_book_840dp_polished_glass",
            "foldable_tabletop_600dp",
            "foldable_tabletop_600dp_font_scale_1.5x",
            "foldable_tabletop_600dp_collapsed",
            "foldable_tabletop_840dp",
            "foldable_tabletop_840dp_orbital_hud",
            "foldable_tabletop_840dp_polished_glass",
            "flat_600dp",
            "flat_foldable_720dp",
            "unfolded_foldable_768dp_font_scale_1.5x",
            "unfolded_foldable_768dp_shell_chrome_ime_open",
            "tablet_1024dp",
            "tablet_portrait_768dp",
            "tablet_portrait_800dp",
            "tablet_portrait_800dp_font_scale_1.5x",
            "tablet_portrait_800dp_font_scale_2.0x",
            "tablet_portrait_800dp_rtl",
            "tablet_portrait_840dp",
            "tablet_portrait_840dp_font_scale_1.5x",
            "tablet_portrait_840dp_font_scale_2.0x",
            "tablet_portrait_840dp_rtl",
            "tablet_1024dp_shell_chrome_ime_open",
            "tablet_portrait_800dp_shell_chrome_ime_open",
            "tablet_portrait_840dp_shell_chrome_ime_open",
            "tablet_1280dp",
            "tablet_1024dp_font_scale_1.5x",
            "tablet_1024dp_font_scale_2.0x",
            "tablet_1024dp_single_pane",
            "tablet_portrait_800dp_single_pane",
            "tablet_portrait_840dp_single_pane",
            "tablet_1280dp_single_pane",
            "tablet_1024dp_single_pane_font_scale_1.5x",
            "tablet_1024dp_single_pane_font_scale_2.0x",
            "tablet_1024dp_press_wide_split",
            "tablet_1024dp_press_single_pane",
            "landscape_phone_640x360dp",
            "landscape_phone_800x360dp",
            "landscape_phone_915x412dp",
            "font_scale_1.5x_360dp",
            "font_scale_2.0x_360dp",
            "compact_phone_360dp_rtl",
            "tablet_1024dp_wide_split_rtl",
            "foldable_book_600dp_rtl",
            "foldable_tabletop_600dp_rtl",
            "flip_phone_sc3218_320dp_light",
            "landscape_phone_640dp_light",
            "foldable_book_600dp_light",
            "foldable_tabletop_600dp_light",
            "tablet_1024dp_light",
            "compact_phone_360dp_shell_chrome_ime_open",
            "foldable_book_600dp_shell_chrome_ime_open",
            "foldable_book_840dp_shell_chrome_ime_open",
            "foldable_tabletop_600dp_shell_chrome_ime_open",
            "foldable_tabletop_840dp_shell_chrome_ime_open",
        )

        private val KNOWN_MATRIX_CONFIG_NAMES: Set<String> by lazy {
            FULL_CATALOG_MATRIX_CONFIG_NAMES +
                VisualSnapshotSuiteRegistry.ALL_INVARIANT_CONFIG_NAMES +
                OverlayFormFactorMatrixSpec.INVARIANT_CONFIG_NAMES
        }
    }
}
