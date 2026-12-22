package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DensityProfile
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.TimeZone

/**
 * Shared specification for the parameterized catalog Roborazzi snapshot matrix and its
 * completeness guardrail test ([CatalogVisualSnapshotCompletenessTest]).
 */
object CatalogVisualSnapshotSpec {
    const val BUCKET_COMPACT_PHONE_360DP = "compact_phone_360dp"
    const val BUCKET_FOLDABLE_BOOK_600DP = "foldable_book_600dp"
    const val BUCKET_FOLDABLE_TABLETOP_600DP = "foldable_tabletop_600dp"
    const val BUCKET_TABLET_1024DP = "tablet_1024dp"

    const val BUCKET_FONT_SCALE_1_5X = "font_scale_1.5x"
    const val BUCKET_DENSITY_COMPACT = "density_compact"
    const val BUCKET_DENSITY_COMFORTABLE = "density_comfortable"

    /**
     * The four required form-factor and posture buckets captured for every canonical screen in
     * [CatalogScreenRegistry.ENTRIES].
     */
    val REQUIRED_FORM_FACTOR_BUCKETS: List<String> = listOf(
        BUCKET_COMPACT_PHONE_360DP,
        BUCKET_FOLDABLE_BOOK_600DP,
        BUCKET_FOLDABLE_TABLETOP_600DP,
        BUCKET_TABLET_1024DP,
    )

    /**
     * Representative core and tooling screens verified under `1.5x` font scale and
     * [DensityProfile.COMPACT] / [DensityProfile.COMFORTABLE] density profiles.
     */
    val REPRESENTATIVE_ACCESSIBILITY_SCREEN_IDS: List<String> = listOf(
        "chat",
        "friends",
        "inventory",
        "settings",
        "more",
    )

    val ACCESSIBILITY_AND_DENSITY_BUCKETS: List<String> = listOf(
        BUCKET_FONT_SCALE_1_5X,
        BUCKET_DENSITY_COMPACT,
        BUCKET_DENSITY_COMFORTABLE,
    )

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

        for ((index, entry) in entries.withIndex()) {
            if (index > 0) {
                composeRule.runOnUiThread {
                    entry.setup(app)
                    activeEntry = entry
                }
            }
            advanceDeterministicFrames()
            composeRule.onRoot().captureRoboImage(
                filePath = snapshotOutputPath(screenId = entry.id, bucket = bucket),
                roborazziOptions = SNAPSHOT_OPTIONS,
            )
        }
    }

    private fun representativeEntries(): List<CatalogScreenEntry> = CatalogVisualSnapshotSpec.REPRESENTATIVE_ACCESSIBILITY_SCREEN_IDS.map { id ->
        val entry = CatalogScreenRegistry.BY_ID[id]
        assertNotNull("Representative screen '$id' missing from CatalogScreenRegistry.BY_ID", entry)
        entry!!
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAll23CanonicalScreensSnapshots() {
        val entries = CatalogScreenRegistry.ENTRIES
        assertEquals("Expected 23 canonical screens in CatalogScreenRegistry.ENTRIES", 23, entries.size)
        captureCatalogEntries(
            entries = entries,
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_COMPACT_PHONE_360DP,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun foldableBook600dpAll23CanonicalScreensSnapshots() {
        val entries = CatalogScreenRegistry.ENTRIES
        assertEquals("Expected 23 canonical screens in CatalogScreenRegistry.ENTRIES", 23, entries.size)
        captureCatalogEntries(
            entries = entries,
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP,
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun foldableTabletop600dpAll23CanonicalScreensSnapshots() {
        val entries = CatalogScreenRegistry.ENTRIES
        assertEquals("Expected 23 canonical screens in CatalogScreenRegistry.ENTRIES", 23, entries.size)
        captureCatalogEntries(
            entries = entries,
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP,
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpAll23CanonicalScreensSnapshots() {
        val entries = CatalogScreenRegistry.ENTRIES
        assertEquals("Expected 23 canonical screens in CatalogScreenRegistry.ENTRIES", 23, entries.size)
        captureCatalogEntries(
            entries = entries,
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = true,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_TABLET_1024DP,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun representativeCoreScreensFontScale150PercentSnapshots() {
        captureCatalogEntries(
            entries = representativeEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_FONT_SCALE_1_5X,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = false,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_FONT_SCALE_1_5X,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun representativeCoreScreensCompactDensitySnapshots() {
        captureCatalogEntries(
            entries = representativeEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_DENSITY_COMPACT,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                densityProfile = DensityProfile.COMPACT,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_DENSITY_COMPACT,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun representativeCoreScreensComfortableDensitySnapshots() {
        captureCatalogEntries(
            entries = representativeEntries(),
            config = FormFactorMatrixConfig(
                name = CatalogVisualSnapshotSpec.BUCKET_DENSITY_COMFORTABLE,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.0f,
                useSplitHost = false,
                densityProfile = DensityProfile.COMFORTABLE,
            ),
            bucket = CatalogVisualSnapshotSpec.BUCKET_DENSITY_COMFORTABLE,
        )
    }

    private companion object {
        val SNAPSHOT_OPTIONS = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                changeThreshold = 0.01f,
            ),
        )
    }
}
