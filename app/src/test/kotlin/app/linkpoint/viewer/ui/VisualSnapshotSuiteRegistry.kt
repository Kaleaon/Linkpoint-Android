package app.linkpoint.viewer.ui

import android.content.Context
import android.view.View
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import java.io.File
import java.util.Locale

/**
 * Contract implemented by every `*VisualSnapshotTest.kt` suite specification so
 * [CatalogVisualSnapshotCompletenessTest] can enforce golden PNG existence, validity,
 * orphan detection, and suite registration uniformly across all 16 visual snapshot suites.
 */
interface VisualSnapshotSuiteSpec {
    /** Simple class name of the `*VisualSnapshotTest` suite (e.g. `"LcarsVisualSnapshotTest"`). */
    val suiteClassName: String

    /** All golden PNG filenames (relative to `app/src/test/snapshots/`) owned by this suite. */
    val expectedSnapshotFileNames: List<String>

    /** All layout-invariant config names evaluated by this suite. */
    val invariantConfigNames: Set<String>
        get() = expectedSnapshotFileNames.mapTo(linkedSetOf()) {
            VisualSnapshotTestSupport.invariantConfigNameForSnapshot(it)
        }

    /**
     * Snapshot filenames in this suite that explicitly enforce
     * [VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS] (0.2% perceptual diff threshold),
     * including sub-1440dp desktop workspace/floater captures.
     */
    val strictDesktopSnapshotFileNames: Set<String>
        get() = emptySet()

    /**
     * Returns [VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS] if [fileName] is registered in
     * [strictDesktopSnapshotFileNames], or `null` to defer to viewport-width defaults.
     */
    fun strictDesktopRoborazziOptionsOrNull(fileName: String): RoborazziOptions? = if (fileName in strictDesktopSnapshotFileNames) {
        VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS
    } else {
        null
    }

    /**
     * Resolves the effective [RoborazziOptions.CompareOptions] for [fileName] at [viewportWidthDp],
     * applying [VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS] for any snapshot in
     * [strictDesktopSnapshotFileNames] or any viewport `>= 1440dp` wide.
     */
    fun compareOptionsForSnapshot(
        fileName: String,
        viewportWidthDp: Float = 0f,
    ): RoborazziOptions.CompareOptions = if (fileName in strictDesktopSnapshotFileNames) {
        VisualSnapshotTestSupport.DESKTOP_COMPARE_OPTIONS
    } else {
        VisualSnapshotTestSupport.defaultCompareOptionsForViewport(viewportWidthDp)
    }

    /**
     * Resolves the effective [RoborazziOptions] for [fileName] at [viewportWidthDp], applying
     * [VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS] for any snapshot in
     * [strictDesktopSnapshotFileNames] or any viewport `>= 1440dp` wide.
     */
    fun roborazziOptionsForSnapshot(
        fileName: String,
        viewportWidthDp: Float = 0f,
    ): RoborazziOptions = strictDesktopRoborazziOptionsOrNull(fileName)
        ?: VisualSnapshotTestSupport.defaultSnapshotOptionsForViewport(viewportWidthDp)

    /** Returns true if [fileName] belongs to this suite's filename namespace. */
    fun ownsSnapshotFile(fileName: String): Boolean = fileName in expectedSnapshotFileNames
}

/**
 * Convenience base spec for suites that use Roborazzi's default
 * `app.linkpoint.viewer.ui.<SuiteClass>.<testMethod>.png` filename convention.
 */
abstract class DefaultRoborazziVisualSnapshotSpec(
    final override val suiteClassName: String,
    private val testMethodNames: List<String>,
) : VisualSnapshotSuiteSpec {
    private val snapshotPrefix: String = "app.linkpoint.viewer.ui.$suiteClassName."

    final override val expectedSnapshotFileNames: List<String> = testMethodNames.map { methodName ->
        "$snapshotPrefix$methodName.png"
    }

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith(snapshotPrefix)

    fun invariantConfigNameForTest(methodName: String): String = VisualSnapshotTestSupport.invariantConfigNameForSnapshot("$snapshotPrefix$methodName.png")
}

/**
 * Central registry of all `*VisualSnapshotTest.kt` suites in `:app`.
 *
 * [CatalogVisualSnapshotCompletenessTest] asserts a 1-to-1 match between `*VisualSnapshotTest.kt`
 * files under `app/src/test/kotlin/` and [ALL_SUITES].
 */
object VisualSnapshotSuiteRegistry {
    val ALL_SUITES: List<VisualSnapshotSuiteSpec> = listOf(
        ArtDecoVisualSnapshotSpec,
        CatalogVisualSnapshotSpec,
        CatalogOverlayVisualSnapshotSpec,
        CompactDockVisualSnapshotSpec,
        DesktopFloaterChromeMatrixVisualSnapshotSpec,
        DesktopRealPanelsVisualSnapshotSpec,
        LayoutPackVisualSnapshotSpec,
        LcarsVisualSnapshotSpec,
        M3ExpressiveVisualSnapshotSpec,
        MacAquaVisualSnapshotSpec,
        MetroVisualSnapshotSpec,
        OverlayAndDesktopVisualSnapshotSpec,
        PhoneCatalogVisualSnapshotSpec,
        PipBoyVisualSnapshotSpec,
        PressVisualSnapshotSpec,
        ResponsiveLayoutsVisualSnapshotSpec,
        SkeuomorphVisualSnapshotSpec,
        StargateVisualSnapshotSpec,
        SwissVisualSnapshotSpec,
        TerminalVisualSnapshotSpec,
        Win95VisualSnapshotSpec,
        WinampVisualSnapshotSpec,
    )

    val ALL_EXPECTED_SNAPSHOT_FILES: Set<String> by lazy {
        ALL_SUITES.flatMapTo(linkedSetOf()) { it.expectedSnapshotFileNames }
    }

    val ALL_INVARIANT_CONFIG_NAMES: Set<String> by lazy {
        ALL_SUITES.flatMapTo(linkedSetOf()) { it.invariantConfigNames }
    }

    fun resolveSuiteForFileName(fileName: String): VisualSnapshotSuiteSpec? = ALL_SUITES.firstOrNull { it.ownsSnapshotFile(fileName) }
}

/**
 * Shared snapshot-capture and layout-invariant assertion helper adopted by all registered
 * `*VisualSnapshotTest.kt` suites.
 *
 * Wraps `captureRoboImage`, [LayoutInvariantChecker.collectSurfaceViolations], and
 * [LayoutInvariantBaseline.evaluate] with the canonical 1% perceptual diff threshold
 * (`changeThreshold = 0.01f`) for phone/tablet viewports and the strict 0.2% perceptual diff
 * threshold (`changeThreshold = 0.002f`) for desktop viewports (`>= 1440dp` wide).
 */
object VisualSnapshotTestSupport {

    const val DESKTOP_SNAPSHOT_MIN_WIDTH_DP: Float = 1440f
    const val DEFAULT_CHANGE_THRESHOLD: Float = 0.01f
    const val DESKTOP_CHANGE_THRESHOLD: Float = 0.002f
    const val ROBORAZZI_RECORD_SYSTEM_PROPERTY: String = "roborazzi.test.record"

    fun isRoborazziRecordMode(): Boolean = System.getProperty(ROBORAZZI_RECORD_SYSTEM_PROPERTY).equals("true", ignoreCase = true)

    /**
     * Enforces [evaluation] during normal/verify runs, or logs a warning to `System.err` when
     * Roborazzi is running in record mode (`roborazzi.test.record=true`) so
     * `:app:recordRoborazziDebug` can finish capturing golden PNGs while still surfacing layout
     * invariant regressions for follow-up.
     */
    fun enforceLayoutInvariantEvaluation(
        evaluation: LayoutInvariantBaselineEvaluation,
        collectFailures: MutableList<String>? = null,
    ) {
        if (evaluation.isClean) return
        val report = evaluation.formatFailureReport()
        if (isRoborazziRecordMode()) {
            System.err.println(
                "[VisualSnapshotTestSupport] WARNING: layout invariant baseline violations detected during " +
                    "Roborazzi record mode ($ROBORAZZI_RECORD_SYSTEM_PROPERTY=true); continuing snapshot capture.\n$report",
            )
            return
        }
        if (collectFailures != null) {
            collectFailures += report
        } else {
            assertTrue(report, false)
        }
    }

    val DEFAULT_COMPARE_OPTIONS: RoborazziOptions.CompareOptions = RoborazziOptions.CompareOptions(
        changeThreshold = DEFAULT_CHANGE_THRESHOLD,
    )

    val DESKTOP_COMPARE_OPTIONS: RoborazziOptions.CompareOptions = RoborazziOptions.CompareOptions(
        changeThreshold = DESKTOP_CHANGE_THRESHOLD,
    )

    val DEFAULT_SNAPSHOT_OPTIONS: RoborazziOptions by lazy {
        RoborazziOptions(
            compareOptions = DEFAULT_COMPARE_OPTIONS,
        )
    }

    val DESKTOP_SNAPSHOT_OPTIONS: RoborazziOptions by lazy {
        RoborazziOptions(
            compareOptions = DESKTOP_COMPARE_OPTIONS,
        )
    }

    fun defaultCompareOptionsForViewport(viewportWidthDp: Float): RoborazziOptions.CompareOptions = if (viewportWidthDp >= DESKTOP_SNAPSHOT_MIN_WIDTH_DP) {
        DESKTOP_COMPARE_OPTIONS
    } else {
        DEFAULT_COMPARE_OPTIONS
    }

    fun defaultSnapshotOptionsForViewport(viewportWidthDp: Float): RoborazziOptions = if (viewportWidthDp >= DESKTOP_SNAPSHOT_MIN_WIDTH_DP) {
        DESKTOP_SNAPSHOT_OPTIONS
    } else {
        DEFAULT_SNAPSHOT_OPTIONS
    }

    /**
     * Runs one snapshot capture. When [collectFailures] is non-null, a Roborazzi
     * changed/missing-golden [AssertionError] is appended to it instead of aborting,
     * so a multi-capture loop reports every changed snapshot in one run rather than
     * masking all captures after the first. Any other failure (crash, OOM,
     * not-displayed) rethrows immediately. Callers must assert the list is empty.
     */
    fun captureCollectingSnapshotFailures(
        collectFailures: MutableList<String>?,
        capture: () -> Unit,
    ) {
        try {
            capture()
        } catch (error: AssertionError) {
            val message = error.message.orEmpty()
            if (collectFailures == null || !message.startsWith("Roborazzi:")) {
                throw error
            }
            collectFailures += message
        }
    }

    fun invariantConfigNameForSnapshot(snapshotFileName: String): String {
        val base = snapshotFileName
            .removePrefix("app.linkpoint.viewer.ui.")
            .removeSuffix(".png")
        return base
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_]+"), "_")
            .trim('_')
    }

    /**
     * Captures a Roborazzi snapshot and enforces [LayoutInvariantChecker.collectSurfaceViolations]
     * against [LayoutInvariantBaseline.evaluate] on the same rendered surface.
     */
    fun captureAndAssertSurfaceInvariants(
        composeRule: ComposeContentTestRule,
        surfaceId: String,
        configName: String = surfaceId,
        viewportWidthDp: Float? = null,
        viewportHeightDp: Float? = null,
        filePath: String? = null,
        file: File? = null,
        targetNode: SemanticsNodeInteraction? = null,
        invariantRootNode: SemanticsNode? = null,
        useDialogRootIfPresent: Boolean = false,
        fontScale: Float? = null,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        hingeBoundsPx: HingeBoundsPx? = null,
        layoutDirection: LayoutDirection? = null,
        interactionMode: LayoutInteractionMode = LayoutInteractionMode.TOUCH,
        checkMidWordWrap: Boolean? = null,
        imeBottomDp: Float = 0f,
        roborazziOptions: RoborazziOptions? = null,
        baselineEntries: Set<String> = LayoutInvariantBaseline.loadEntries(),
        collectFailures: MutableList<String>? = null,
    ) {
        val configuration = ApplicationProvider.getApplicationContext<Context>().resources.configuration
        val resolvedWidthDp = viewportWidthDp ?: configuration.screenWidthDp.toFloat()
        val resolvedHeightDp = viewportHeightDp ?: configuration.screenHeightDp.toFloat()
        val resolvedRoborazziOptions = roborazziOptions ?: defaultSnapshotOptionsForViewport(resolvedWidthDp)
        val resolvedFontScale = fontScale ?: configuration.fontScale.takeIf { it > 0f } ?: 1.0f
        val resolvedDirection = layoutDirection ?: if (configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }

        val captureTarget = targetNode ?: if (useDialogRootIfPresent) {
            LayoutInvariantChecker.resolveTopmostDialogOrRootInteraction(composeRule)
        } else {
            composeRule.onRoot()
        }

        captureCollectingSnapshotFailures(collectFailures) {
            when {
                filePath != null -> captureTarget.captureRoboImage(
                    filePath = filePath,
                    roborazziOptions = resolvedRoborazziOptions,
                )

                file != null -> captureTarget.captureRoboImage(
                    file = file,
                    roborazziOptions = resolvedRoborazziOptions,
                )

                else -> captureTarget.captureRoboImage(
                    roborazziOptions = resolvedRoborazziOptions,
                )
            }
        }

        val resolvedCheckMidWordWrap = checkMidWordWrap ?: (resolvedWidthDp < 360f || resolvedFontScale >= 1.5f)
        val resolvedInvariantRoot = invariantRootNode ?: targetNode?.fetchSemanticsNode()
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = surfaceId,
            surfaceDisplayName = surfaceId,
            configName = configName,
            viewportWidthDp = resolvedWidthDp,
            viewportHeightDp = resolvedHeightDp,
            rootNode = resolvedInvariantRoot,
            useDialogRootIfPresent = useDialogRootIfPresent,
            fontScale = resolvedFontScale,
            postureKind = postureKind,
            hingeBoundsPx = hingeBoundsPx,
            layoutDirection = resolvedDirection,
            interactionMode = interactionMode,
            checkMidWordWrap = resolvedCheckMidWordWrap,
            imeBottomDp = imeBottomDp,
        )
        val evaluation = LayoutInvariantBaseline.evaluate(
            configName = configName,
            observedViolations = violations,
            baselineEntries = baselineEntries,
        )
        enforceLayoutInvariantEvaluation(
            evaluation = evaluation,
            collectFailures = collectFailures,
        )
    }

    /**
     * Captures a Roborazzi snapshot for a catalog screen entry (when [captureSnapshot] is true) and
     * collects [CatalogScreenRegistry.collectInvariantViolations] for batch evaluation via
     * [LayoutInvariantBaseline.evaluate].
     */
    fun captureAndCollectCatalogViolations(
        composeRule: ComposeContentTestRule,
        entry: CatalogScreenEntry,
        config: FormFactorMatrixConfig,
        filePath: String? = null,
        file: File? = null,
        captureSnapshot: Boolean = true,
        roborazziOptions: RoborazziOptions = defaultSnapshotOptionsForViewport(config.viewportWidthDp),
        collectFailures: MutableList<String>? = null,
    ): List<LayoutInvariantViolation> {
        if (entry.id == "cache") {
            val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
            runBlocking { host.awaitGridCacheIdle() }
            host.cacheTopologyEpoch.incrementAndGet()
            host.setCacheOverviewForTest(host.caches.initialOverview())
            if (!composeRule.mainClock.autoAdvance) {
                composeRule.mainClock.advanceTimeByFrame()
                composeRule.mainClock.advanceTimeByFrame()
            }
            composeRule.waitForIdle()
        }
        if (captureSnapshot) {
            captureCollectingSnapshotFailures(collectFailures) {
                when {
                    filePath != null -> composeRule.onRoot().captureRoboImage(
                        filePath = filePath,
                        roborazziOptions = roborazziOptions,
                    )

                    file != null -> composeRule.onRoot().captureRoboImage(
                        file = file,
                        roborazziOptions = roborazziOptions,
                    )

                    else -> composeRule.onRoot().captureRoboImage(
                        roborazziOptions = roborazziOptions,
                    )
                }
            }
        }
        return CatalogScreenRegistry.collectInvariantViolations(
            composeRule = composeRule,
            entry = entry,
            config = config,
        )
    }
}
