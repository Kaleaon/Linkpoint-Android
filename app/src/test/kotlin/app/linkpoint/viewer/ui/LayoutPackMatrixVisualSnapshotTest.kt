package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
 * Shared specification for the all-21 canonical layout-pack Roborazzi snapshot suite and its
 * completeness guardrail in [CatalogVisualSnapshotCompletenessTest].
 */
object LayoutPackVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "LayoutPackMatrixVisualSnapshotTest"

    const val BUCKET_PHONE_320DP = "phone_320dp"
    const val BUCKET_PHONE_360DP = "phone_360dp"
    const val BUCKET_TABLET_1024DP = "tablet_1024dp"
    const val BUCKET_PHONE_360DP_LIGHT = "phone_360dp_light"
    const val BUCKET_LANDSCAPE_640DP = "landscape_640dp"
    const val BUCKET_FOLDABLE_BOOK_600DP = "foldable_book_600dp"
    const val BUCKET_PHONE_360DP_RTL = "phone_360dp_rtl"
    const val BUCKET_FONT_SCALE_2_0X = "font_scale_2.0x"
    const val BUCKET_FOLDABLE_TABLETOP_600DP = "foldable_tabletop_600dp"
    const val BUCKET_TABLET_1024DP_LIGHT = "tablet_1024dp_light"
    const val BUCKET_TABLET_1024DP_CHAT = "tablet_1024dp_chat"
    const val BUCKET_TABLET_1024DP_INVENTORY = "tablet_1024dp_inventory"
    const val BUCKET_TABLET_PORTRAIT_800DP_CHAT = "tablet_portrait_800dp_chat"
    const val BUCKET_PHONE_360DP_IME_OPEN_CHAT = "phone_360dp_ime_open_chat"
    const val BUCKET_PHONE_360DP_IME_OPEN_LOGIN = "phone_360dp_ime_open_login"
    const val BUCKET_FOLDABLE_TABLETOP_600DP_LIGHT = "foldable_tabletop_600dp_light"
    const val BUCKET_DESKTOP_1280DP_CHAT = "desktop_1280dp_chat"

    /**
     * Canonical screen rendered inside each layout pack's navigation shell chrome.
     */
    const val CANONICAL_SCREEN_ID = "settings"

    /**
     * Core representative canonical screens verified across all 21 layout packs on phone
     * (`phone_360dp`), foldable (`foldable_book_600dp`), and tablet (`tablet_1024dp`) buckets.
     */
    val CORE_REPRESENTATIVE_SCREEN_IDS: List<String> = listOf(
        "world",
        "chat",
        "inventory",
        "map",
        "radar",
        "friends",
        "login",
    )

    /**
     * Representative multi-pane and input-heavy screens covered across all 21 packs on tablets.
     */
    val TABLET_REPRESENTATIVE_SCREEN_IDS: List<String> = listOf(
        CANONICAL_SCREEN_ID,
    ) + CORE_REPRESENTATIVE_SCREEN_IDS

    fun phone360dpScreenBucket(screenId: String): String = "${BUCKET_PHONE_360DP}_$screenId"

    fun foldableBook600dpScreenBucket(screenId: String): String = "${BUCKET_FOLDABLE_BOOK_600DP}_$screenId"

    fun tablet1024dpScreenBucket(screenId: String): String = "${BUCKET_TABLET_1024DP}_$screenId"

    val PHONE_360DP_CORE_SCREEN_BUCKETS: List<String> = CORE_REPRESENTATIVE_SCREEN_IDS.map(::phone360dpScreenBucket)

    val FOLDABLE_BOOK_600DP_CORE_SCREEN_BUCKETS: List<String> =
        CORE_REPRESENTATIVE_SCREEN_IDS.map(::foldableBook600dpScreenBucket)

    val TABLET_1024DP_EXTRA_CORE_SCREEN_IDS: List<String> = CORE_REPRESENTATIVE_SCREEN_IDS.filterNot {
        it == "chat" || it == "inventory"
    }

    val TABLET_1024DP_EXTRA_CORE_SCREEN_BUCKETS: List<String> =
        TABLET_1024DP_EXTRA_CORE_SCREEN_IDS.map(::tablet1024dpScreenBucket)

    val REQUIRED_BUCKETS: List<String> = listOf(
        BUCKET_PHONE_320DP,
        BUCKET_PHONE_360DP,
        BUCKET_TABLET_1024DP,
        BUCKET_PHONE_360DP_LIGHT,
        BUCKET_LANDSCAPE_640DP,
        BUCKET_FOLDABLE_BOOK_600DP,
        BUCKET_PHONE_360DP_RTL,
        BUCKET_FONT_SCALE_2_0X,
        BUCKET_FOLDABLE_TABLETOP_600DP,
        BUCKET_TABLET_1024DP_LIGHT,
        BUCKET_TABLET_1024DP_CHAT,
        BUCKET_TABLET_1024DP_INVENTORY,
        BUCKET_TABLET_PORTRAIT_800DP_CHAT,
        BUCKET_PHONE_360DP_IME_OPEN_CHAT,
        BUCKET_PHONE_360DP_IME_OPEN_LOGIN,
        BUCKET_FOLDABLE_TABLETOP_600DP_LIGHT,
        BUCKET_DESKTOP_1280DP_CHAT,
    ) + PHONE_360DP_CORE_SCREEN_BUCKETS +
        FOLDABLE_BOOK_600DP_CORE_SCREEN_BUCKETS +
        TABLET_1024DP_EXTRA_CORE_SCREEN_BUCKETS

    val ALL_INVARIANT_BUCKETS: List<String> = REQUIRED_BUCKETS

    fun invariantConfigName(bucket: String, packKey: String): String = "layout_pack_${bucket}_$packKey"

    val INVARIANT_CONFIG_NAMES: Set<String> = buildSet {
        for (pack in LayoutPacks.ALL) {
            for (bucket in ALL_INVARIANT_BUCKETS) {
                add(invariantConfigName(bucket, pack.key))
            }
        }
    }

    override val invariantConfigNames: Set<String>
        get() = INVARIANT_CONFIG_NAMES

    override val expectedSnapshotFileNames: List<String>
        get() = buildList {
            for (pack in LayoutPacks.ALL) {
                for (bucket in REQUIRED_BUCKETS) {
                    add(snapshotFileName(packKey = pack.key, bucket = bucket))
                }
            }
        }

    override val strictDesktopSnapshotFileNames: Set<String>
        get() = LayoutPacks.ALL.mapTo(linkedSetOf()) { pack ->
            snapshotFileName(packKey = pack.key, bucket = BUCKET_DESKTOP_1280DP_CHAT)
        }

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith("layout_pack_")

    fun snapshotFileName(packKey: String, bucket: String): String = "layout_pack_${packKey}_$bucket.png"
}

/**
 * Parameterized Roborazzi visual snapshot and layout-invariant suite covering all 21 canonical
 * layout packs in [LayoutPacks.ALL] across compact phone (`w360dp-h800dp`) and tablet
 * (`w1024dp-h768dp-land`) navigation shells, plus light-theme and compact-height landscape
 * invariant checks on representative packs.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`), UTC timezone, reduced motion, and a 1% perceptual
 *   diff threshold (`changeThreshold = 0.01f`).
 * - Reuses one [ComposeContentTestRule] per Robolectric `@Config` qualifier bucket to keep PR CI
 *   runtime bounded.
 *
 * Local commands:
 * - Record / update layout-pack golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*LayoutPackMatrixVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*LayoutPackMatrixVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutPackMatrixVisualSnapshotTest {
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
    private fun snapshotOutputPath(packKey: String, bucket: String): String = File(
        roborazziSystemPropertyOutputDirectory(),
        LayoutPackVisualSnapshotSpec.snapshotFileName(packKey = packKey, bucket = bucket),
    ).path

    private fun runLayoutPackSweep(
        packs: List<LayoutPack>,
        bucket: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        useSplitHost: Boolean,
        screenId: String = LayoutPackVisualSnapshotSpec.CANONICAL_SCREEN_ID,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        fontScale: Float = 1.0f,
        palette: PaletteDef = Palettes.ALL.first(),
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        imeBottomDp: Float = 0f,
        statusBarTopDp: Float = 0f,
        navigationBarBottomDp: Float = 0f,
        captureSnapshots: Boolean,
        roborazziOptions: RoborazziOptions? = null,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val entry = CatalogScreenRegistry.BY_ID[screenId]
        assertNotNull(
            "Canonical screen '$screenId' missing from CatalogScreenRegistry.BY_ID",
            entry,
        )
        val screenEntry = entry!!

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        screenEntry.setup(app)

        var activePack: LayoutPack by mutableStateOf(packs.first())
        fun configFor(pack: LayoutPack): FormFactorMatrixConfig = FormFactorMatrixConfig(
            name = LayoutPackVisualSnapshotSpec.invariantConfigName(bucket = bucket, packKey = pack.key),
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            postureKind = postureKind,
            fontScale = fontScale,
            useSplitHost = useSplitHost,
            useShellChrome = true,
            layoutPack = pack,
            palette = palette,
            layoutDirection = layoutDirection,
            imeBottomDp = imeBottomDp,
            statusBarTopDp = statusBarTopDp,
            navigationBarBottomDp = navigationBarBottomDp,
        )

        var hostView: android.view.View? = null
        composeRule.setContent {
            hostView = androidx.compose.ui.platform.LocalView.current
            key(activePack.key) {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = screenEntry,
                    config = configFor(activePack),
                )
            }
        }
        advanceDeterministicFrames()
        val initialConfig = configFor(packs.first())
        val resolvedHostView = hostView
        if (initialConfig.hasDispatchedWindowInsets && resolvedHostView != null) {
            composeRule.runOnIdle {
                val insets = CatalogScreenRegistry.buildWindowInsetsCompat(
                    density = resolvedHostView.resources.displayMetrics.density,
                    imeBottomDp = initialConfig.imeBottomDp,
                    statusBarTopDp = initialConfig.statusBarTopDp,
                    navigationBarBottomDp = initialConfig.navigationBarBottomDp,
                    displayCutoutTopDp = initialConfig.displayCutoutTopDp,
                    displayCutoutStartDp = initialConfig.displayCutoutStartDp,
                    displayCutoutEndDp = initialConfig.displayCutoutEndDp,
                )
                val _ = androidx.core.view.ViewCompat.dispatchApplyWindowInsets(resolvedHostView, insets)
            }
            advanceDeterministicFrames()
        }

        val baselineEntries = LayoutInvariantBaseline.loadEntries()
        val failureReports = mutableListOf<String>()
        try {
            for ((index, pack) in packs.withIndex()) {
                if (index > 0) {
                    composeRule.runOnUiThread {
                        screenEntry.setup(app)
                        activePack = pack
                    }
                }
                advanceDeterministicFrames()
                val config = configFor(pack)
                val violations = VisualSnapshotTestSupport.captureAndCollectCatalogViolations(
                    composeRule = composeRule,
                    entry = screenEntry,
                    config = config,
                    filePath = if (captureSnapshots) {
                        snapshotOutputPath(packKey = pack.key, bucket = bucket)
                    } else {
                        null
                    },
                    captureSnapshot = captureSnapshots,
                    roborazziOptions = roborazziOptions
                        ?: VisualSnapshotTestSupport.defaultSnapshotOptionsForViewport(config.viewportWidthDp),
                    collectFailures = failureReports,
                )
                val evaluation = LayoutInvariantBaseline.evaluate(
                    configName = config.name,
                    observedViolations = violations,
                    baselineEntries = baselineEntries,
                )
                VisualSnapshotTestSupport.enforceLayoutInvariantEvaluation(
                    evaluation = evaluation,
                    collectFailures = failureReports,
                )
            }
        } finally {
            if (initialConfig.hasDispatchedWindowInsets && resolvedHostView != null) {
                composeRule.runOnIdle {
                    val _ = androidx.core.view.ViewCompat.dispatchApplyWindowInsets(
                        resolvedHostView,
                        CatalogScreenRegistry.clearedWindowInsetsCompat(),
                    )
                }
            }
        }

        assertTrue(
            "Layout-pack failures for bucket '$bucket' (${failureReports.size} failure(s)):\n" +
                failureReports.joinToString("\n"),
            failureReports.isEmpty(),
        )
    }

    private fun runAll21LayoutPacksAcrossScreens(
        screenBuckets: List<Pair<String, String>>,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        useSplitHost: Boolean,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        fontScale: Float = 1.0f,
        palette: PaletteDef = Palettes.ALL.first(),
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        imeBottomDp: Float = 0f,
        statusBarTopDp: Float = 0f,
        navigationBarBottomDp: Float = 0f,
    ) {
        val packs = LayoutPacks.ALL
        assertEquals("Expected 21 canonical layout packs in LayoutPacks.ALL", 21, packs.size)
        RuntimeEnvironment.setFontScale(fontScale)
        val resolvedEntries = screenBuckets.map { (screenId, bucket) ->
            val entry = CatalogScreenRegistry.BY_ID[screenId]
            assertNotNull(
                "Canonical screen '$screenId' missing from CatalogScreenRegistry.BY_ID",
                entry,
            )
            entry!! to bucket
        }

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        val firstPair = resolvedEntries.first()
        firstPair.first.setup(app)

        var activeEntry: CatalogScreenEntry by mutableStateOf(firstPair.first)
        var activeBucket: String by mutableStateOf(firstPair.second)
        var activePack: LayoutPack by mutableStateOf(packs.first())
        fun configFor(bucket: String, pack: LayoutPack): FormFactorMatrixConfig = FormFactorMatrixConfig(
            name = LayoutPackVisualSnapshotSpec.invariantConfigName(bucket = bucket, packKey = pack.key),
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            postureKind = postureKind,
            fontScale = fontScale,
            useSplitHost = useSplitHost,
            useShellChrome = true,
            layoutPack = pack,
            palette = palette,
            layoutDirection = layoutDirection,
            imeBottomDp = imeBottomDp,
            statusBarTopDp = statusBarTopDp,
            navigationBarBottomDp = navigationBarBottomDp,
        )

        var hostView: android.view.View? = null
        composeRule.setContent {
            hostView = androidx.compose.ui.platform.LocalView.current
            androidx.compose.foundation.layout.Box(
                modifier = androidx.compose.ui.Modifier.fillMaxSize(),
            ) {
                key("${activeEntry.id}:${activePack.key}") {
                    CatalogScreenRegistry.MatrixScreenHost(
                        host = app.host,
                        entry = activeEntry,
                        config = configFor(activeBucket, activePack),
                    )
                }
                if (imeBottomDp > 0f) {
                    androidx.compose.foundation.layout.Box(
                        modifier = androidx.compose.ui.Modifier
                            .align(androidx.compose.ui.Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(imeBottomDp.dp)
                            .background(
                                androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
                            )
                            .testTag("ime_keyboard_scrim"),
                    )
                }
            }
        }
        val initialConfig = configFor(firstPair.second, packs.first())

        val baselineEntries = LayoutInvariantBaseline.loadEntries()
        val failureReports = mutableListOf<String>()
        var step = 0
        try {
            for ((screenEntry, bucket) in resolvedEntries) {
                for (pack in packs) {
                    if (step > 0) {
                        composeRule.runOnUiThread {
                            screenEntry.setup(app)
                            activeEntry = screenEntry
                            activeBucket = bucket
                            activePack = pack
                        }
                    }
                    step++
                    advanceDeterministicFrames()
                    val config = configFor(bucket, pack)
                    if (config.hasDispatchedWindowInsets) {
                        hostView?.let { view ->
                            val insets = CatalogScreenRegistry.buildWindowInsetsCompat(
                                density = view.resources.displayMetrics.density,
                                imeBottomDp = config.imeBottomDp,
                                statusBarTopDp = config.statusBarTopDp,
                                navigationBarBottomDp = config.navigationBarBottomDp,
                                displayCutoutTopDp = config.displayCutoutTopDp,
                                displayCutoutStartDp = config.displayCutoutStartDp,
                                displayCutoutEndDp = config.displayCutoutEndDp,
                                layoutDirection = config.layoutDirection,
                            )
                            composeRule.runOnUiThread {
                                val _ = androidx.core.view.ViewCompat.dispatchApplyWindowInsets(view, insets)
                            }
                            advanceDeterministicFrames(frameCount = 4)
                        }
                    }
                    val violations = VisualSnapshotTestSupport.captureAndCollectCatalogViolations(
                        composeRule = composeRule,
                        entry = screenEntry,
                        config = config,
                        filePath = snapshotOutputPath(packKey = pack.key, bucket = bucket),
                        captureSnapshot = true,
                        collectFailures = failureReports,
                    )
                    val evaluation = LayoutInvariantBaseline.evaluate(
                        configName = config.name,
                        observedViolations = violations,
                        baselineEntries = baselineEntries,
                    )
                    VisualSnapshotTestSupport.enforceLayoutInvariantEvaluation(
                        evaluation = evaluation,
                        collectFailures = failureReports,
                    )
                }
            }
        } finally {
            if (initialConfig.hasDispatchedWindowInsets) {
                hostView?.let { view ->
                    composeRule.runOnUiThread {
                        val _ = androidx.core.view.ViewCompat.dispatchApplyWindowInsets(
                            view,
                            CatalogScreenRegistry.clearedWindowInsetsCompat(),
                        )
                    }
                }
            }
        }

        assertTrue(
            "Layout-pack multi-screen sweep failures (${failureReports.size} failure(s)):\n" +
                failureReports.joinToString("\n"),
            failureReports.isEmpty(),
        )
    }

    private fun runAll21LayoutPacks(
        bucket: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        useSplitHost: Boolean,
        screenId: String = LayoutPackVisualSnapshotSpec.CANONICAL_SCREEN_ID,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        fontScale: Float = 1.0f,
        palette: PaletteDef = Palettes.ALL.first(),
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        imeBottomDp: Float = 0f,
        statusBarTopDp: Float = 0f,
        navigationBarBottomDp: Float = 0f,
        captureSnapshots: Boolean,
        roborazziOptions: RoborazziOptions? = null,
    ) {
        val packs = LayoutPacks.ALL
        assertEquals("Expected 21 canonical layout packs in LayoutPacks.ALL", 21, packs.size)
        runLayoutPackSweep(
            packs = packs,
            bucket = bucket,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            useSplitHost = useSplitHost,
            screenId = screenId,
            postureKind = postureKind,
            fontScale = fontScale,
            palette = palette,
            layoutDirection = layoutDirection,
            imeBottomDp = imeBottomDp,
            statusBarTopDp = statusBarTopDp,
            navigationBarBottomDp = navigationBarBottomDp,
            captureSnapshots = captureSnapshots,
            roborazziOptions = roborazziOptions,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactPhone320dpAll21LayoutPacksSnapshots() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_PHONE_320DP,
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            useSplitHost = false,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAll21LayoutPacksSnapshots() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_PHONE_360DP,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            useSplitHost = false,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpAll21LayoutPacksSnapshots() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_TABLET_1024DP,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            useSplitHost = true,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun all21LayoutPacksLightThemeSnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_PHONE_360DP_LIGHT,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            useSplitHost = false,
            palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun all21LayoutPacksCompactHeightLandscapeInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_LANDSCAPE_640DP,
            viewportWidthDp = 640f,
            viewportHeightDp = 360f,
            useSplitHost = false,
            screenId = "login",
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun all21LayoutPacksFoldableBookInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP,
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            useSplitHost = true,
            postureKind = DevicePostureKind.BOOK,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun all21LayoutPacksRtlSnapshotsAndInvariants() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_PHONE_360DP_RTL,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            useSplitHost = false,
            screenId = "chat",
            layoutDirection = LayoutDirection.Rtl,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun all21LayoutPacksFontScale200PercentSnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_FONT_SCALE_2_0X,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            useSplitHost = false,
            screenId = "login",
            fontScale = 2.0f,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun all21LayoutPacksFoldableTabletop600dpSnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP,
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            useSplitHost = true,
            screenId = "chat",
            postureKind = DevicePostureKind.TABLETOP,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun all21LayoutPacksTablet1024dpLightSnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_TABLET_1024DP_LIGHT,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            useSplitHost = true,
            palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun all21LayoutPacksTablet1024dpChatSnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_TABLET_1024DP_CHAT,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            useSplitHost = true,
            screenId = "chat",
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun all21LayoutPacksTablet1024dpInventorySnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_TABLET_1024DP_INVENTORY,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            useSplitHost = true,
            screenId = "inventory",
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun all21LayoutPacksTabletPortrait800dpChatSnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_TABLET_PORTRAIT_800DP_CHAT,
            viewportWidthDp = 800f,
            viewportHeightDp = 1280f,
            useSplitHost = true,
            screenId = "chat",
            statusBarTopDp = 24f,
            navigationBarBottomDp = 24f,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun all21LayoutPacksPhone360dpCoreRepresentativeScreensSnapshots() {
        runAll21LayoutPacksAcrossScreens(
            screenBuckets = LayoutPackVisualSnapshotSpec.CORE_REPRESENTATIVE_SCREEN_IDS.map { screenId ->
                screenId to LayoutPackVisualSnapshotSpec.phone360dpScreenBucket(screenId)
            },
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            useSplitHost = false,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun all21LayoutPacksFoldableBook600dpCoreRepresentativeScreensSnapshots() {
        runAll21LayoutPacksAcrossScreens(
            screenBuckets = LayoutPackVisualSnapshotSpec.CORE_REPRESENTATIVE_SCREEN_IDS.map { screenId ->
                screenId to LayoutPackVisualSnapshotSpec.foldableBook600dpScreenBucket(screenId)
            },
            viewportWidthDp = 600f,
            viewportHeightDp = 900f,
            useSplitHost = true,
            postureKind = DevicePostureKind.BOOK,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun all21LayoutPacksTablet1024dpCoreRepresentativeScreensSnapshots() {
        runAll21LayoutPacksAcrossScreens(
            screenBuckets = LayoutPackVisualSnapshotSpec.TABLET_1024DP_EXTRA_CORE_SCREEN_IDS.map { screenId ->
                screenId to LayoutPackVisualSnapshotSpec.tablet1024dpScreenBucket(screenId)
            },
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            useSplitHost = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun all21LayoutPacksPhone360dpImeOpenChatAndLoginSnapshots() {
        runAll21LayoutPacksAcrossScreens(
            screenBuckets = listOf(
                "chat" to LayoutPackVisualSnapshotSpec.BUCKET_PHONE_360DP_IME_OPEN_CHAT,
                "login" to LayoutPackVisualSnapshotSpec.BUCKET_PHONE_360DP_IME_OPEN_LOGIN,
            ),
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            useSplitHost = false,
            imeBottomDp = 280f,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun all21LayoutPacksFoldableTabletop600dpLightSnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP_LIGHT,
            viewportWidthDp = 600f,
            viewportHeightDp = 800f,
            useSplitHost = true,
            postureKind = DevicePostureKind.TABLETOP,
            palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            captureSnapshots = true,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun all21LayoutPacksDesktop1280dpChatSnapshotsAndInvariants() {
        runAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_DESKTOP_1280DP_CHAT,
            viewportWidthDp = 1280f,
            viewportHeightDp = 800f,
            useSplitHost = true,
            screenId = "chat",
            captureSnapshots = true,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }
}
