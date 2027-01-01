package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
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
import java.io.File
import java.util.TimeZone

/**
 * Shared specification for the parameterized catalog Roborazzi snapshot matrix and its
 * completeness guardrail test ([CatalogVisualSnapshotCompletenessTest]).
 */
object CatalogVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "CatalogFormFactorVisualSnapshotTest"

    /**
     * Assert the exact registry IDs against the independent checked-in catalog fixture.
     * A duplicate or missing ID fails even if the total count happens to match.
     */
    fun assertRegistryContract() {
        val fixture = requireNotNull(javaClass.classLoader?.getResourceAsStream("android-screen-catalog-bindings.json"))
            .use { Json.parseToJsonElement(it.readBytes().decodeToString()).jsonObject }
        val expectedCanonical = fixture.getValue("canonicalScreens").jsonArray.map { it.jsonObject.getValue("registryId").jsonPrimitive.content }
        val expectedExtended = fixture.getValue("androidUnmodeledScreens").jsonArray.map { it.jsonObject.getValue("registryId").jsonPrimitive.content }
        val canonicalIds = CatalogScreenRegistry.ENTRIES.map { it.id }
        val extendedIds = CatalogScreenRegistry.EXTENDED_ENTRIES.map { it.id }
        assertEquals("Canonical fixture IDs must be unique", expectedCanonical.size, expectedCanonical.toSet().size)
        assertEquals("Extended fixture IDs must be unique", expectedExtended.size, expectedExtended.toSet().size)
        assertEquals("Expected canonical catalog screen IDs", expectedCanonical.toSet(), canonicalIds.toSet())
        assertEquals("Expected extended catalog screen IDs", expectedExtended.toSet(), extendedIds.toSet())
        assertEquals("Canonical registry IDs must be unique", expectedCanonical.size, canonicalIds.size)
        assertEquals("Extended registry IDs must be unique", expectedExtended.size, extendedIds.size)
        val catalogIds = CatalogScreenRegistry.CATALOG_ENTRIES.map { it.id }
        assertEquals("Expected catalog screen IDs", (expectedCanonical + expectedExtended).toSet(), catalogIds.toSet())
        assertEquals("Catalog screen IDs must be unique", catalogIds.size, catalogIds.toSet().size)
        val allIds = CatalogScreenRegistry.ALL_ENTRIES.map { it.id }
        assertEquals("All catalog screen IDs must be unique", allIds.size, allIds.toSet().size)
        assertEquals(
            "Expected full catalog size",
            expectedCanonical.size + expectedExtended.size + CatalogScreenRegistry.TABLET_ROUTE_ENTRIES.size,
            allIds.size,
        )
    }

    const val BUCKET_FLIP_PHONE_320DP = "flip_phone_320dp"
    const val BUCKET_COMPACT_PHONE_360DP = "compact_phone_360dp"
    const val BUCKET_COMPACT_PHONE_360DP_LIGHT = "compact_phone_360dp_light"
    const val BUCKET_FOLDABLE_BOOK_600DP = "foldable_book_600dp"
    const val BUCKET_FOLDABLE_TABLETOP_600DP = "foldable_tabletop_600dp"
    const val BUCKET_TABLET_1024DP = "tablet_1024dp"
    const val BUCKET_TABLET_PORTRAIT_768DP = "tablet_portrait_768dp"
    const val BUCKET_TABLET_PORTRAIT_800DP = "tablet_portrait_800dp"
    const val BUCKET_TABLET_PORTRAIT_840DP = "tablet_portrait_840dp"

    const val BUCKET_FONT_SCALE_1_5X = "font_scale_1.5x"
    const val BUCKET_FONT_SCALE_2_0X = "font_scale_2.0x"
    const val BUCKET_DENSITY_COMPACT = "density_compact"
    const val BUCKET_FOLDABLE_BOOK_FONT_SCALE_1_5X = "foldable_book_font_scale_1.5x"
    const val BUCKET_FOLDABLE_TABLETOP_FONT_SCALE_1_5X = "foldable_tabletop_font_scale_1.5x"
    const val BUCKET_TABLET_DENSITY_COMPACT = "tablet_density_compact"
    const val BUCKET_COMPACT_PHONE_360DP_RTL = "compact_phone_360dp_rtl"
    const val BUCKET_TABLET_1024DP_RTL = "tablet_1024dp_rtl"
    const val BUCKET_TABLET_1024DP_LIGHT = "tablet_1024dp_light"
    const val BUCKET_FOLDABLE_BOOK_600DP_LIGHT = "foldable_book_600dp_light"
    const val BUCKET_FOLDABLE_BOOK_600DP_RTL = "foldable_book_600dp_rtl"
    const val BUCKET_FOLDABLE_TABLETOP_600DP_RTL = "foldable_tabletop_600dp_rtl"
    const val BUCKET_TABLET_1024DP_FONT_SCALE_2_0X = "tablet_1024dp_font_scale_2.0x"
    const val BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_1_5X = "tablet_portrait_800dp_font_scale_1.5x"
    const val BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_2_0X = "tablet_portrait_800dp_font_scale_2.0x"
    const val BUCKET_TABLET_PORTRAIT_800DP_RTL = "tablet_portrait_800dp_rtl"
    const val BUCKET_COMPACT_PHONE_360DP_IME_OPEN = "compact_phone_360dp_ime_open"
    const val BUCKET_LANDSCAPE_640X360DP = "landscape_640x360dp"
    const val BUCKET_FOLDABLE_TABLETOP_600DP_LIGHT = "foldable_tabletop_600dp_light"

    /**
     * Verified light palette from [Palettes.ALL] used for the 23-screen light-theme catalog sweep.
     */
    val LIGHT_CATALOG_PALETTE: PaletteDef = Palettes.byKey("material_design").also {
        require(it.light) { "Expected 'material_design' palette to be a light palette" }
    }

    /**
     * The five required dark form-factor and posture buckets captured for every registered screen in
     * [CatalogScreenRegistry.ALL_ENTRIES].
     */
    val REQUIRED_FORM_FACTOR_BUCKETS: List<String> = listOf(
        BUCKET_FLIP_PHONE_320DP,
        BUCKET_COMPACT_PHONE_360DP,
        BUCKET_FOLDABLE_BOOK_600DP,
        BUCKET_FOLDABLE_TABLETOP_600DP,
        BUCKET_TABLET_1024DP,
        BUCKET_TABLET_PORTRAIT_768DP,
        BUCKET_TABLET_PORTRAIT_800DP,
        BUCKET_TABLET_PORTRAIT_840DP,
    )

    /**
     * Required light-palette buckets captured for every registered screen in
     * [CatalogScreenRegistry.ALL_ENTRIES].
     */
    val REQUIRED_LIGHT_BUCKETS: List<String> = listOf(
        BUCKET_COMPACT_PHONE_360DP_LIGHT,
    )

    /**
     * All primary form-factor and light-palette buckets captured for every registered screen in
     * [CatalogScreenRegistry.ALL_ENTRIES].
     */
    val ALL_FULL_CATALOG_BUCKETS: List<String> = REQUIRED_FORM_FACTOR_BUCKETS + REQUIRED_LIGHT_BUCKETS

    /**
     * Accessibility, density, RTL, foldable-light, and tablet-light buckets captured for every
     * registered screen in [CatalogScreenRegistry.ALL_ENTRIES].
     */
    val ACCESSIBILITY_AND_DENSITY_BUCKETS: List<String> = listOf(
        BUCKET_FONT_SCALE_1_5X,
        BUCKET_FONT_SCALE_2_0X,
        BUCKET_DENSITY_COMPACT,
        BUCKET_FOLDABLE_BOOK_FONT_SCALE_1_5X,
        BUCKET_FOLDABLE_TABLETOP_FONT_SCALE_1_5X,
        BUCKET_TABLET_DENSITY_COMPACT,
        BUCKET_COMPACT_PHONE_360DP_RTL,
        BUCKET_TABLET_1024DP_RTL,
        BUCKET_TABLET_1024DP_LIGHT,
        BUCKET_FOLDABLE_BOOK_600DP_LIGHT,
        BUCKET_FOLDABLE_BOOK_600DP_RTL,
        BUCKET_FOLDABLE_TABLETOP_600DP_RTL,
        BUCKET_TABLET_1024DP_FONT_SCALE_2_0X,
        BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_1_5X,
        BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_2_0X,
        BUCKET_TABLET_PORTRAIT_800DP_RTL,
        BUCKET_COMPACT_PHONE_360DP_IME_OPEN,
        BUCKET_LANDSCAPE_640X360DP,
        BUCKET_FOLDABLE_TABLETOP_600DP_LIGHT,
    )

    /**
     * All 28 buckets captured for every registered screen in [CatalogScreenRegistry.ALL_ENTRIES].
     */
    val ALL_BUCKETS: List<String> = ALL_FULL_CATALOG_BUCKETS + ACCESSIBILITY_AND_DENSITY_BUCKETS

    fun invariantConfigNameForBucket(bucket: String): String = when (bucket) {
        BUCKET_FLIP_PHONE_320DP -> "flip_phone_sc3218_320dp_shell_chrome_keypad"
        BUCKET_COMPACT_PHONE_360DP -> "compact_phone_360dp_shell_chrome"
        BUCKET_FOLDABLE_TABLETOP_600DP -> "foldable_tabletop_600dp"
        BUCKET_TABLET_1024DP -> "tablet_1024dp_shell_chrome_wide_split"
        BUCKET_TABLET_PORTRAIT_768DP -> "tablet_portrait_768dp"
        BUCKET_TABLET_PORTRAIT_800DP -> "tablet_portrait_800dp"
        BUCKET_TABLET_PORTRAIT_840DP -> "tablet_portrait_840dp"
        BUCKET_FONT_SCALE_1_5X -> "compact_phone_360dp_shell_chrome_font_scale_1.5x"
        BUCKET_FONT_SCALE_2_0X -> "compact_phone_360dp_shell_chrome_font_scale_2.0x"
        BUCKET_DENSITY_COMPACT -> "compact_phone_360dp_density_compact"
        BUCKET_FOLDABLE_BOOK_FONT_SCALE_1_5X -> "foldable_book_600dp_font_scale_1.5x"
        BUCKET_FOLDABLE_TABLETOP_FONT_SCALE_1_5X -> "foldable_tabletop_600dp_font_scale_1.5x"
        BUCKET_TABLET_DENSITY_COMPACT -> "tablet_1024dp_density_compact"
        BUCKET_COMPACT_PHONE_360DP_RTL -> "compact_phone_360dp_rtl"
        BUCKET_TABLET_1024DP_RTL -> "tablet_1024dp_wide_split_rtl"
        BUCKET_TABLET_1024DP_LIGHT -> "tablet_1024dp_light"
        BUCKET_FOLDABLE_BOOK_600DP_LIGHT -> "foldable_book_600dp_light"
        BUCKET_FOLDABLE_BOOK_600DP_RTL -> "foldable_book_600dp_rtl"
        BUCKET_FOLDABLE_TABLETOP_600DP_RTL -> "foldable_tabletop_600dp_rtl"
        BUCKET_TABLET_1024DP_FONT_SCALE_2_0X -> "tablet_1024dp_font_scale_2.0x"
        BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_1_5X -> "tablet_portrait_800dp_font_scale_1.5x"
        BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_2_0X -> "tablet_portrait_800dp_font_scale_2.0x"
        BUCKET_TABLET_PORTRAIT_800DP_RTL -> "tablet_portrait_800dp_rtl"
        BUCKET_COMPACT_PHONE_360DP_IME_OPEN -> "compact_phone_360dp_shell_chrome_ime_open"
        BUCKET_LANDSCAPE_640X360DP -> "landscape_phone_640x360dp"
        BUCKET_FOLDABLE_TABLETOP_600DP_LIGHT -> "foldable_tabletop_600dp_light"
        else -> "catalog_snapshot_$bucket"
    }

    override val invariantConfigNames: Set<String>
        get() = ALL_BUCKETS.mapTo(linkedSetOf()) { invariantConfigNameForBucket(it) }

    override val expectedSnapshotFileNames: List<String>
        get() = buildList {
            for (entry in CatalogScreenRegistry.ALL_ENTRIES) {
                for (bucket in ALL_BUCKETS) {
                    add(snapshotFileName(screenId = entry.id, bucket = bucket))
                }
            }
        }

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith("catalog_")

    fun snapshotFileName(screenId: String, bucket: String): String = "catalog_${screenId}_$bucket.png"
}

/**
 * Parameterized Roborazzi visual snapshot suite wired directly to [CatalogScreenRegistry.ENTRIES].
 *
 * Captures deterministic golden PNGs under `app/src/test/snapshots/` for:
 * - All 23 canonical screens across compact phone (`w360dp-h800dp`), foldable BOOK
 *   (`w600dp-h900dp-port`), foldable TABLETOP (`w600dp-h800dp-port`), and tablet
 *   (`w1024dp-h768dp-land`).
 * - Representative core screens (`chat`, `friends`, `inventory`, `settings`, `more`) at `1.5x`
 *   font scale and under [DensityProfile.COMPACT] and [DensityProfile.COMFORTABLE].
 *
 * Local commands:
 * - Record / update catalog golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*CatalogFormFactorVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogFormFactorVisualSnapshotTest {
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

    private fun advanceDeterministicFrames(frameCount: Int = 4) {
        repeat(frameCount) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun snapshotOutputPath(screenId: String, bucket: String): String = File(
        roborazziSystemPropertyOutputDirectory(),
        CatalogVisualSnapshotSpec.snapshotFileName(screenId = screenId, bucket = bucket),
    ).path

    private fun captureCatalogEntries(
        entries: List<CatalogScreenEntry>,
        config: FormFactorMatrixConfig,
        bucket: String,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val deterministicZeroCacheOverview = app.host.cacheOverview.value.copy(
            totalBytesUsed = 0L,
            allGridsBytesUsed = 0L,
            activeGridBytesUsed = 0L,
            externalContributorBytes = emptyMap(),
            externalContributorsTotalBytes = 0L,
            sharedExternalBytesUsed = 0L,
            sharedExternalContributorBytes = emptyMap(),
            activeGridReclaimableBytes = 0L,
            activeGridPreservedBytes = 0L,
            allGridsReclaimableBytes = 0L,
            allGridsPreservedBytes = 0L,
            sharedReclaimableExternalBytes = 0L,
            sharedPreservedExternalBytes = 0L,
            clearAllReclaimableBytes = 0L,
        )
        composeRule.mainClock.autoAdvance = false

        val invariantConfigName = CatalogVisualSnapshotSpec.invariantConfigNameForBucket(bucket)
        val effectiveConfig = config.copy(name = invariantConfigName)

        var activeEntry by mutableStateOf(entries.first())
        var hostView: View? = null
        CatalogScreenRegistry.resetTransientSessionFixtures(app)
        entries.first().setup(app)

        composeRule.setContent {
            hostView = LocalView.current
            Box(modifier = Modifier.fillMaxSize()) {
                key(activeEntry.id) {
                    CatalogScreenRegistry.MatrixScreenHost(
                        host = app.host,
                        entry = activeEntry,
                        config = effectiveConfig,
                    )
                }
                if (effectiveConfig.imeBottomDp > 0f) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(effectiveConfig.imeBottomDp.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                            .testTag("ime_keyboard_scrim"),
                    )
                }
            }
        }

        val allViolations = mutableListOf<LayoutInvariantViolation>()
        val snapshotFailures = mutableListOf<String>()
        try {
            for ((index, entry) in entries.withIndex()) {
                if (index > 0) {
                    composeRule.runOnUiThread {
                        CatalogScreenRegistry.resetTransientSessionFixtures(app)
                        entry.setup(app)
                        activeEntry = entry
                    }
                }
                advanceDeterministicFrames()
                if (effectiveConfig.hasDispatchedWindowInsets) {
                    hostView?.let { view ->
                        val dispatchedInsets = CatalogScreenRegistry.buildWindowInsetsCompat(
                            density = view.resources.displayMetrics.density,
                            statusBarTopDp = effectiveConfig.statusBarTopDp,
                            navigationBarBottomDp = effectiveConfig.navigationBarBottomDp,
                            displayCutoutTopDp = effectiveConfig.displayCutoutTopDp,
                            displayCutoutStartDp = effectiveConfig.displayCutoutStartDp,
                            displayCutoutEndDp = effectiveConfig.displayCutoutEndDp,
                            imeBottomDp = effectiveConfig.imeBottomDp,
                            layoutDirection = effectiveConfig.layoutDirection,
                        )
                        composeRule.runOnUiThread {
                            val _ = ViewCompat.dispatchApplyWindowInsets(view, dispatchedInsets)
                        }
                        advanceDeterministicFrames()
                    }
                }
                if (entry.id == "cache") {
                    kotlinx.coroutines.runBlocking {
                        app.host.lastCacheOverviewRefreshJob?.join()
                    }
                    app.host.setCacheOverviewForTest(deterministicZeroCacheOverview)
                    advanceDeterministicFrames(frameCount = 2)
                }
                allViolations += VisualSnapshotTestSupport.captureAndCollectCatalogViolations(
                    composeRule = composeRule,
                    entry = entry,
                    config = effectiveConfig,
                    filePath = snapshotOutputPath(screenId = entry.id, bucket = bucket),
                    collectFailures = snapshotFailures,
                )
            }
        } finally {
            if (effectiveConfig.hasDispatchedWindowInsets) {
                hostView?.let { view ->
                    val cleared = CatalogScreenRegistry.clearedWindowInsetsCompat()
                    composeRule.runOnUiThread {
                        val _ = ViewCompat.dispatchApplyWindowInsets(view, cleared)
                    }
                }
            }
        }

        val evaluation = LayoutInvariantBaseline.evaluate(
            configName = invariantConfigName,
            observedViolations = allViolations,
            screenIds = entries.mapTo(linkedSetOf()) { it.id },
        )
        val layoutFailures = mutableListOf<String>()
        VisualSnapshotTestSupport.enforceLayoutInvariantEvaluation(
            evaluation = evaluation,
            collectFailures = layoutFailures,
        )
        val failureMessage = buildString {
            if (layoutFailures.isNotEmpty()) {
                append(layoutFailures.joinToString("\n"))
            }
            if (snapshotFailures.isNotEmpty()) {
                if (isNotEmpty() && !endsWith('\n')) {
                    appendLine()
                }
                appendLine("Snapshot failures (${snapshotFailures.size}):")
                append(snapshotFailures.joinToString("\n"))
            }
        }
        assertTrue(
            failureMessage,
            layoutFailures.isEmpty() && snapshotFailures.isEmpty(),
        )
    }

    private fun allCatalogEntries(): List<CatalogScreenEntry> {
        val entries = CatalogScreenRegistry.ALL_ENTRIES
        assertEquals("Expected 48 registered screens in CatalogScreenRegistry.ALL_ENTRIES", 48, entries.size)
        return entries
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpAll23CanonicalScreensSnapshots() {
        CatalogVisualSnapshotSpec.assertRegistryContract()
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FLIP_PHONE_320DP,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                keypadActive = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FLIP_PHONE_320DP,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAll23CanonicalScreensSnapshots() {
        CatalogVisualSnapshotSpec.assertRegistryContract()
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLightAll23CanonicalScreensSnapshots() {
        CatalogVisualSnapshotSpec.assertRegistryContract()
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP_LIGHT,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP_LIGHT,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpAll23CanonicalScreensSnapshots() {
        CatalogVisualSnapshotSpec.assertRegistryContract()
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP,
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpAll23CanonicalScreensSnapshots() {
        CatalogVisualSnapshotSpec.assertRegistryContract()
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP,
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpAll23CanonicalScreensSnapshots() {
        CatalogVisualSnapshotSpec.assertRegistryContract()
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun representativeCoreScreensFontScale150PercentSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FONT_SCALE_1_5X,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = false,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FONT_SCALE_1_5X,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun representativeCoreScreensFontScale200PercentSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FONT_SCALE_2_0X,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FONT_SCALE_2_0X,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun representativeCoreScreensCompactDensitySnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_DENSITY_COMPACT,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                densityProfile = DensityProfile.COMPACT,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_DENSITY_COMPACT,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun representativeCoreScreensFoldableBookFontScale150PercentSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_FONT_SCALE_1_5X,
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.5f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_FONT_SCALE_1_5X,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun representativeCoreScreensFoldableTabletopFontScale150PercentSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_FONT_SCALE_1_5X,
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.5f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_FONT_SCALE_1_5X,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun representativeCoreScreensTabletCompactDensitySnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_DENSITY_COMPACT,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                densityProfile = DensityProfile.COMPACT,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_DENSITY_COMPACT,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun representativeCoreScreensCompactPhone360dpRtlSnapshots() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP_RTL,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP_RTL,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun representativeCoreScreensTablet1024dpRtlSnapshots() {
        RuntimeEnvironment.setQualifiers("ldrtl-w1024dp-h768dp-land")
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP_RTL,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP_RTL,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun representativeCoreScreensTablet1024dpLightSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP_LIGHT,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP_LIGHT,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun representativeCoreScreensFoldableBook600dpLightSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP_LIGHT,
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP_LIGHT,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun representativeCoreScreensFoldableBook600dpRtlSnapshots() {
        RuntimeEnvironment.setQualifiers("ldrtl-w600dp-h900dp-port")
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP_RTL,
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP_RTL,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun representativeCoreScreensFoldableTabletop600dpRtlSnapshots() {
        RuntimeEnvironment.setQualifiers("ldrtl-w600dp-h800dp-port")
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP_RTL,
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP_RTL,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun representativeCoreScreensTablet1024dpFontScale200PercentSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP_FONT_SCALE_2_0X,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP_FONT_SCALE_2_0X,
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun tabletPortrait768dpAllCanonicalScreensSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_768DP,
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_768DP,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpAllCanonicalScreensSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP,
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tabletPortrait840dpAllCanonicalScreensSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_840DP,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_840DP,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpFontScale150PercentSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_1_5X,
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_1_5X,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpFontScale200PercentSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_2_0X,
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP_FONT_SCALE_2_0X,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun tabletPortrait800dpRtlSnapshots() {
        RuntimeEnvironment.setQualifiers("ldrtl-w800dp-h1280dp-port")
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP_RTL,
                viewportWidthDp = 800f,
                viewportHeightDp = 1280f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                layoutDirection = LayoutDirection.Rtl,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP_RTL,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpImeOpenSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP_IME_OPEN,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                imeBottomDp = 280f,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP_IME_OPEN,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscape640x360dpSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_LANDSCAPE_640X360DP,
                viewportWidthDp = 640f,
                viewportHeightDp = 360f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_LANDSCAPE_640X360DP,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpLightSnapshots() {
        captureCatalogEntries(
            entries = allCatalogEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP_LIGHT,
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP_LIGHT,
        )
    }
}
