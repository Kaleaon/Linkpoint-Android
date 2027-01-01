package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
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
 * Shared specification for the phone Roborazzi visual snapshot suite ([PhoneCatalogVisualSnapshotTest])
 * and its completeness/deduplication guardrail ([CatalogVisualSnapshotCompletenessTest]).
 */
object PhoneCatalogVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "PhoneCatalogVisualSnapshotTest"

    const val SNAPSHOT_PREFIX = "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest"

    const val BUCKET_STANDARD_PHONE_412DP = "standardPhone412dp"
    const val BUCKET_LANDSCAPE_PHONE_640DP = "landscapePhone640dp"
    const val BUCKET_COMPACT_PHONE_320DP = "compactPhone320dp"
    const val BUCKET_STANDARD_PHONE_412DP_LIGHT = "standardPhone412dpLight"
    const val BUCKET_FLIP_PHONE_320DP = "flipPhone320dp"
    const val BUCKET_FLIP_PHONE_320DP_SHELL_CHROME = "flipPhone320dpShellChrome"
    const val BUCKET_COMPACT_PHONE_360DP_LIGHT = "compactPhone360dpLight"
    const val BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_1_5X = "standardPhone412dpFontScale150"
    const val BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_2_0X = "standardPhone412dpFontScale200"
    const val BUCKET_NAV_CHROME_PACK_PREFIX = "compactPhone360dpShellChromePack"
    const val BUCKET_LANDSCAPE_640DP_NAV_CHROME_PACK_PREFIX = "landscapePhone640dpShellChromePack"
    const val BUCKET_COMPACT_320DP_NAV_CHROME_PACK_PREFIX = "compactPhone320dpShellChromePack"

    val NAV_CHROME_PACK_BUCKET_PREFIXES: List<String> = listOf(
        BUCKET_NAV_CHROME_PACK_PREFIX,
        BUCKET_LANDSCAPE_640DP_NAV_CHROME_PACK_PREFIX,
        BUCKET_COMPACT_320DP_NAV_CHROME_PACK_PREFIX,
    )

    val REQUIRED_BUCKETS: List<String> = listOf(
        BUCKET_STANDARD_PHONE_412DP,
        BUCKET_LANDSCAPE_PHONE_640DP,
        BUCKET_COMPACT_PHONE_320DP,
        BUCKET_STANDARD_PHONE_412DP_LIGHT,
    )

    /**
     * Full 23-screen phone snapshot buckets unique to [PhoneCatalogVisualSnapshotTest]
     * (`compact_phone_360dp`, `compact_phone_360dp_light`, and `flip_phone_320dp` with shell
     * chrome are owned by [CatalogFormFactorVisualSnapshotTest]).
     */
    val ALL_23_SCREEN_BUCKETS: List<String> = listOf(
        BUCKET_STANDARD_PHONE_412DP,
        BUCKET_LANDSCAPE_PHONE_640DP,
    )

    /**
     * Representative phone screens covering HUD, shell chrome, lists, forms, maps, settings, and
     * login for frameless 320dp flip-phone snapshots.
     */
    val REPRESENTATIVE_PHONE_SCREEN_IDS: List<String> = listOf(
        "world",
        "chat",
        "inventory",
        "friends",
        "map",
        "settings",
        "more",
        "login",
    )

    val EXPANDED_REPRESENTATIVE_BUCKETS: List<String> = listOf(
        BUCKET_FLIP_PHONE_320DP,
        BUCKET_FLIP_PHONE_320DP_SHELL_CHROME,
        BUCKET_COMPACT_PHONE_360DP_LIGHT,
        BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_1_5X,
        BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_2_0X,
    )

    /**
     * All 48 registered screens in [CatalogScreenRegistry.ALL_ENTRIES] verified on standard 412dp
     * phone light theme (`w412dp-h915dp-port`, `material_design` light palette).
     */
    val STANDARD_PHONE_LIGHT_SCREEN_IDS: List<String> by lazy {
        CatalogScreenRegistry.ALL_ENTRIES.map { it.id }
    }

    const val NAV_CHROME_PACK_SCREEN_ID = "chat"

    fun invariantConfigNameForBucket(bucket: String): String = when (bucket) {
        BUCKET_LANDSCAPE_PHONE_640DP -> "landscape_phone_640dp"
        else -> "phone_catalog_$bucket"
    }

    fun navChromePackInvariantConfigName(
        pack: LayoutPack,
        bucketPrefix: String = BUCKET_NAV_CHROME_PACK_PREFIX,
    ): String = "phone_catalog_${bucketPrefix}_${pack.key}"

    override val invariantConfigNames: Set<String>
        get() = buildSet {
            for (bucket in REQUIRED_BUCKETS + EXPANDED_REPRESENTATIVE_BUCKETS) {
                add(invariantConfigNameForBucket(bucket))
            }
            for (bucketPrefix in NAV_CHROME_PACK_BUCKET_PREFIXES) {
                for (pack in LayoutPacks.ALL) {
                    add(navChromePackInvariantConfigName(pack = pack, bucketPrefix = bucketPrefix))
                }
            }
        }

    override val expectedSnapshotFileNames: List<String>
        get() = buildList {
            for (bucket in REQUIRED_BUCKETS) {
                for (screenId in expectedScreenIdsForBucket(bucket)) {
                    add(snapshotFileName(screenId = screenId, bucket = bucket))
                }
            }
            for (bucket in EXPANDED_REPRESENTATIVE_BUCKETS) {
                for (screenId in expectedScreenIdsForBucket(bucket)) {
                    add(snapshotFileName(screenId = screenId, bucket = bucket))
                }
            }
            for (bucketPrefix in NAV_CHROME_PACK_BUCKET_PREFIXES) {
                for (pack in LayoutPacks.ALL) {
                    add(navChromePackSnapshotFileName(pack = pack, bucketPrefix = bucketPrefix))
                }
            }
        }

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith("$SNAPSHOT_PREFIX.")
    fun expectedScreenIdsForBucket(bucket: String): List<String> {
        val allIds = CatalogScreenRegistry.CATALOG_ENTRIES.map { it.id }
        return when (bucket) {
            // `login` and `planet` have no shell chrome and are already captured at w320dp-h533dp by
            // CatalogFormFactorVisualSnapshotTest (`catalog_<id>_flip_phone_320dp.png`).
            BUCKET_COMPACT_PHONE_320DP -> allIds.filter { it != "login" && it != "planet" }

            BUCKET_FLIP_PHONE_320DP -> REPRESENTATIVE_PHONE_SCREEN_IDS

            BUCKET_FLIP_PHONE_320DP_SHELL_CHROME -> REPRESENTATIVE_PHONE_SCREEN_IDS.filter { it != "login" }

            BUCKET_COMPACT_PHONE_360DP_LIGHT -> REPRESENTATIVE_PHONE_SCREEN_IDS

            BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_1_5X -> REPRESENTATIVE_PHONE_SCREEN_IDS

            BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_2_0X -> REPRESENTATIVE_PHONE_SCREEN_IDS

            BUCKET_STANDARD_PHONE_412DP_LIGHT -> STANDARD_PHONE_LIGHT_SCREEN_IDS

            else -> allIds
        }
    }

    fun snapshotFileName(bucket: String, screenId: String): String = "$SNAPSHOT_PREFIX.${bucket}_$screenId.png"

    fun navChromePackSnapshotFileName(
        pack: LayoutPack,
        bucketPrefix: String = BUCKET_NAV_CHROME_PACK_PREFIX,
    ): String = "$SNAPSHOT_PREFIX.${bucketPrefix}_${pack.key}_$NAV_CHROME_PACK_SCREEN_ID.png"
}

/**
 * Parameterized phone Roborazzi visual snapshot suite covering unique phone configurations not
 * already owned by [CatalogFormFactorVisualSnapshotTest]:
 * 1. Standard phone portrait (`w412dp-h915dp-port`, 1.0x font scale, all 23 canonical screens)
 * 2. Compact phone landscape (`w640dp-h360dp-land`, 1.0x font scale, all 23 canonical screens)
 * 3. Compact 320dp phone with shell chrome (`w320dp-h533dp`, non-login/non-planet screens)
 * 4. Standard phone light theme (`w412dp-h915dp-port`, representative light-theme screens)
 * 5. Representative phone screens across 320dp flip-phone, 320dp shell chrome, and 360dp light theme.
 * 6. All 21 [NavChrome] layout packs in [LayoutPacks.ALL] on 360dp phone shell chrome (`chat`).
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`), UTC timezone, reduced motion, and a 1% perceptual
 *   diff threshold (`changeThreshold = 0.01f`).
 * - Reuses one [ComposeContentTestRule] per Robolectric `@Config` qualifier bucket to keep CI
 *   execution fast.
 *
 * Local commands:
 * - Record / update golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*PhoneCatalogVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*PhoneCatalogVisualSnapshotTest" --dependency-verification=strict`
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneCatalogVisualSnapshotTest {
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

    private fun advanceDeterministicFrames(frameCount: Int = 6) {
        repeat(frameCount) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun snapshotOutputFile(fileName: String): File = File(
        roborazziSystemPropertyOutputDirectory(),
        fileName,
    )

    private fun representativeEntries(bucket: String): List<CatalogScreenEntry> = PhoneCatalogVisualSnapshotSpec.expectedScreenIdsForBucket(bucket).map { id ->
        val entry = CatalogScreenRegistry.BY_ID[id]
        assertNotNull("Representative phone screen '$id' missing from CatalogScreenRegistry.BY_ID", entry)
        entry!!
    }

    private fun captureEntries(
        entries: List<CatalogScreenEntry>,
        config: FormFactorMatrixConfig,
    ) {
        RuntimeEnvironment.setFontScale(config.fontScale)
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

        val bucket = config.name
        val invariantConfigName = PhoneCatalogVisualSnapshotSpec.invariantConfigNameForBucket(bucket)
        val effectiveConfig = config.copy(name = invariantConfigName)
        composeRule.mainClock.autoAdvance = false
        var activeEntry by mutableStateOf(entries.first())
        entries.first().setup(app)

        composeRule.setContent {
            key(activeEntry.id) {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = activeEntry,
                    config = effectiveConfig,
                )
            }
        }

        val allViolations = mutableListOf<LayoutInvariantViolation>()
        val snapshotFailures = mutableListOf<String>()
        for ((index, entry) in entries.withIndex()) {
            if (index > 0) {
                composeRule.runOnUiThread {
                    entry.setup(app)
                    activeEntry = entry
                }
            }
            advanceDeterministicFrames()
            if (entry.id == "cache") {
                kotlinx.coroutines.runBlocking {
                    app.host.lastCacheOverviewRefreshJob?.join()
                }
                app.host.setCacheOverviewForTest(deterministicZeroCacheOverview)
                advanceDeterministicFrames(frameCount = 2)
            }
            val snapshotFile = snapshotOutputFile(
                PhoneCatalogVisualSnapshotSpec.snapshotFileName(
                    bucket = bucket,
                    screenId = entry.id,
                ),
            )
            allViolations += VisualSnapshotTestSupport.captureAndCollectCatalogViolations(
                composeRule = composeRule,
                entry = entry,
                config = effectiveConfig,
                file = snapshotFile,
                collectFailures = snapshotFailures,
            )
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

    private fun captureAll23CanonicalScreens(config: FormFactorMatrixConfig) {
        val entries = CatalogScreenRegistry.CATALOG_ENTRIES
        CatalogVisualSnapshotSpec.assertRegistryContract()
        captureEntries(entries = entries, config = config)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpAll23CanonicalScreens() {
        captureAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP,
                viewportWidthDp = 412f,
                viewportHeightDp = 915f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscapePhone640dpAll23CanonicalScreens() {
        captureAll23CanonicalScreens(
            FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_LANDSCAPE_PHONE_640DP,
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
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpRepresentativePhoneScreens() {
        captureEntries(
            entries = representativeEntries(PhoneCatalogVisualSnapshotSpec.BUCKET_FLIP_PHONE_320DP),
            config = FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_FLIP_PHONE_320DP,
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
    fun compactPhone320dpShellChromeNonLoginCanonicalScreens() {
        val nonLoginEntries = CatalogScreenRegistry.CATALOG_ENTRIES.filter { it.id != "login" && it.id != "planet" }
        captureEntries(
            entries = nonLoginEntries,
            config = FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_320DP,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                keypadActive = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun flipPhone320dpShellChromeRepresentativePhoneScreens() {
        captureEntries(
            entries = representativeEntries(PhoneCatalogVisualSnapshotSpec.BUCKET_FLIP_PHONE_320DP_SHELL_CHROME),
            config = FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_FLIP_PHONE_320DP_SHELL_CHROME,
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
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLightThemeRepresentativePhoneScreens() {
        val lightPalette = Palettes.ALL.first { it.light }
        captureEntries(
            entries = representativeEntries(PhoneCatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP_LIGHT),
            config = FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP_LIGHT,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                palette = lightPalette,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpFontScale150RepresentativePhoneScreens() {
        captureEntries(
            entries = representativeEntries(PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_1_5X),
            config = FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_1_5X,
                viewportWidthDp = 412f,
                viewportHeightDp = 915f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpFontScale200RepresentativePhoneScreens() {
        captureEntries(
            entries = representativeEntries(PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_2_0X),
            config = FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP_FONT_SCALE_2_0X,
                viewportWidthDp = 412f,
                viewportHeightDp = 915f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 2.0f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpLightThemeRepresentativeScreens() {
        val representativeEntries = PhoneCatalogVisualSnapshotSpec.STANDARD_PHONE_LIGHT_SCREEN_IDS.map { id ->
            CatalogScreenRegistry.ALL_BY_ID.getValue(id)
        }
        captureEntries(
            entries = representativeEntries,
            config = FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_STANDARD_PHONE_412DP_LIGHT,
                viewportWidthDp = 412f,
                viewportHeightDp = 915f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                useShellChrome = true,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
        )
    }

    private fun captureAll21NavChromePacksShellChrome(
        bucketPrefix: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
    ) {
        val packs = LayoutPacks.ALL
        assertEquals("Expected all 21 NavChrome layout packs in LayoutPacks.ALL", 21, packs.size)
        assertEquals(
            "Expected LayoutPacks.ALL to cover every NavChrome enum value",
            NavChrome.entries.toSet(),
            packs.map { it.navChrome }.toSet(),
        )
        val entry = requireNotNull(
            CatalogScreenRegistry.BY_ID[PhoneCatalogVisualSnapshotSpec.NAV_CHROME_PACK_SCREEN_ID],
        ) {
            "Expected '${PhoneCatalogVisualSnapshotSpec.NAV_CHROME_PACK_SCREEN_ID}' in CatalogScreenRegistry.BY_ID"
        }
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false

        var activePack by mutableStateOf(packs.first())
        entry.setup(app)

        fun configFor(pack: LayoutPack): FormFactorMatrixConfig = FormFactorMatrixConfig(
            name = PhoneCatalogVisualSnapshotSpec.navChromePackInvariantConfigName(
                pack = pack,
                bucketPrefix = bucketPrefix,
            ),
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            postureKind = DevicePostureKind.FLAT,
            fontScale = 1.0f,
            useSplitHost = false,
            useShellChrome = true,
            layoutPack = pack,
        )

        composeRule.setContent {
            key(activePack.key) {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = entry,
                    config = configFor(activePack),
                )
            }
        }

        val baselineEntries = LayoutInvariantBaseline.loadEntries()
        val failureReports = mutableListOf<String>()
        for ((index, pack) in packs.withIndex()) {
            if (index > 0) {
                composeRule.runOnUiThread {
                    entry.setup(app)
                    activePack = pack
                }
            }
            advanceDeterministicFrames()
            val config = configFor(pack)
            val snapshotFile = snapshotOutputFile(
                PhoneCatalogVisualSnapshotSpec.navChromePackSnapshotFileName(
                    pack = pack,
                    bucketPrefix = bucketPrefix,
                ),
            )
            val violations = VisualSnapshotTestSupport.captureAndCollectCatalogViolations(
                composeRule = composeRule,
                entry = entry,
                config = config,
                file = snapshotFile,
                roborazziOptions = VisualSnapshotTestSupport.DEFAULT_SNAPSHOT_OPTIONS,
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

        assertTrue(
            "NavChrome layout-pack failures (${failureReports.size} failure(s)):\n" +
                failureReports.joinToString("\n"),
            failureReports.isEmpty(),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAll21NavChromePacksShellChrome() {
        captureAll21NavChromePacksShellChrome(
            bucketPrefix = PhoneCatalogVisualSnapshotSpec.BUCKET_NAV_CHROME_PACK_PREFIX,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun landscapePhone640dpAll21NavChromePacksShellChrome() {
        captureAll21NavChromePacksShellChrome(
            bucketPrefix = PhoneCatalogVisualSnapshotSpec.BUCKET_LANDSCAPE_640DP_NAV_CHROME_PACK_PREFIX,
            viewportWidthDp = 640f,
            viewportHeightDp = 360f,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactPhone320dpAll21NavChromePacksShellChrome() {
        captureAll21NavChromePacksShellChrome(
            bucketPrefix = PhoneCatalogVisualSnapshotSpec.BUCKET_COMPACT_320DP_NAV_CHROME_PACK_PREFIX,
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
        )
    }
}
