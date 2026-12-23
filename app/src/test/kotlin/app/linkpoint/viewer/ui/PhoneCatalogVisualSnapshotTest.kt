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
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.After
import org.junit.Assert.assertTrue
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
 * Shared specification for the phone Roborazzi visual snapshot suite ([PhoneCatalogVisualSnapshotTest])
 * and its completeness/deduplication guardrail ([CatalogVisualSnapshotCompletenessTest]).
 */
object PhoneCatalogVisualSnapshotSpec {
    const val SNAPSHOT_PREFIX = "app.linkpoint.viewer.ui.PhoneCatalogVisualSnapshotTest"

    const val BUCKET_STANDARD_PHONE_412DP = "standardPhone412dp"
    const val BUCKET_LANDSCAPE_PHONE_640DP = "landscapePhone640dp"
    const val BUCKET_FONT_SCALE_150_PHONE_360DP = "fontScale150Phone360dp"

    val REQUIRED_BUCKETS: List<String> = listOf(
        BUCKET_STANDARD_PHONE_412DP,
        BUCKET_LANDSCAPE_PHONE_640DP,
        BUCKET_FONT_SCALE_150_PHONE_360DP,
    )

    fun expectedScreenIdsForBucket(bucket: String): List<String> {
        val allIds = CatalogScreenRegistry.ENTRIES.map { it.id }
        return if (bucket == BUCKET_FONT_SCALE_150_PHONE_360DP) {
            val representativeIds = CatalogVisualSnapshotSpec.REPRESENTATIVE_ACCESSIBILITY_SCREEN_IDS.toSet()
            allIds.filter { it !in representativeIds }
        } else {
            allIds
        }
    }

    fun snapshotFileName(screenId: String, bucket: String): String = "$SNAPSHOT_PREFIX.${bucket}_$screenId.png"
}

/**
 * Parameterized phone Roborazzi visual snapshot suite covering unique phone configurations not
 * already owned by [CatalogFormFactorVisualSnapshotTest]:
 * 1. Standard phone portrait (`w412dp-h915dp-port`, 1.0x font scale, all 23 canonical screens)
 * 2. Compact phone landscape (`w640dp-h360dp-land`, 1.0x font scale, all 23 canonical screens)
 * 3. Compact phone large font (`w360dp-h800dp`, 1.5x font scale via [LocalDensity]) for the 18
 *    canonical screens outside [CatalogVisualSnapshotSpec.REPRESENTATIVE_ACCESSIBILITY_SCREEN_IDS]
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
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneCatalogVisualSnapshotTest {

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

    private fun advanceDeterministicFrames(frameCount: Int = 6) {
        repeat(frameCount) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureCatalogScreens(
        entries: List<CatalogScreenEntry>,
        config: FormFactorMatrixConfig,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertTrue("Expected non-empty screen list for ${config.name}", entries.isNotEmpty())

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
            val snapshotFile = File(
                SNAPSHOT_DIR,
                PhoneCatalogVisualSnapshotSpec.snapshotFileName(screenId = entry.id, bucket = config.name),
            )
            composeRule.onRoot().captureRoboImage(
                file = snapshotFile,
                roborazziOptions = SNAPSHOT_OPTIONS,
            )
        }
    }

    private fun captureAll23CanonicalScreens(config: FormFactorMatrixConfig) {
        val entries = CatalogScreenRegistry.ENTRIES
        assertTrue("Expected 23 canonical screens in registry, got ${entries.size}", entries.size == 23)
        captureCatalogScreens(entries = entries, config = config)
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
    @Config(qualifiers = "w360dp-h800dp")
    fun fontScale150PercentPhone360dpNonOverlappingCanonicalScreens() {
        val representativeIds = CatalogVisualSnapshotSpec.REPRESENTATIVE_ACCESSIBILITY_SCREEN_IDS.toSet()
        val nonOverlappingEntries = CatalogScreenRegistry.ENTRIES.filter { it.id !in representativeIds }
        captureCatalogScreens(
            entries = nonOverlappingEntries,
            config = FormFactorMatrixConfig(
                name = PhoneCatalogVisualSnapshotSpec.BUCKET_FONT_SCALE_150_PHONE_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.FLAT,
                fontScale = 1.5f,
                useSplitHost = false,
                useShellChrome = true,
            ),
        )
    }

    private companion object {
        const val SNAPSHOT_DIR = "src/test/snapshots"

        val SNAPSHOT_OPTIONS = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                changeThreshold = 0.01f,
            ),
        )
    }
}
