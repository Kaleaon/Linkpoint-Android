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
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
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
 * Shared specification for the all-21 canonical layout-pack Roborazzi snapshot suite and its
 * completeness guardrail in [CatalogVisualSnapshotCompletenessTest].
 */
object LayoutPackVisualSnapshotSpec {
    const val BUCKET_PHONE_360DP = "phone_360dp"
    const val BUCKET_TABLET_1024DP = "tablet_1024dp"

    /**
     * Canonical screen rendered inside each layout pack's navigation shell chrome.
     */
    const val CANONICAL_SCREEN_ID = "settings"

    val REQUIRED_BUCKETS: List<String> = listOf(
        BUCKET_PHONE_360DP,
        BUCKET_TABLET_1024DP,
    )

    fun snapshotFileName(packKey: String, bucket: String): String = "layout_pack_${packKey}_$bucket.png"
}

/**
 * Parameterized Roborazzi visual snapshot suite covering all 21 canonical layout packs in
 * [LayoutPacks.ALL] across compact phone (`w360dp-h800dp`) and tablet (`w1024dp-h768dp-land`)
 * navigation shells.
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
    private fun snapshotOutputPath(packKey: String, bucket: String): String = File(
        roborazziSystemPropertyOutputDirectory(),
        LayoutPackVisualSnapshotSpec.snapshotFileName(packKey = packKey, bucket = bucket),
    ).path

    private fun captureAll21LayoutPacks(
        bucket: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        useSplitHost: Boolean,
    ) {
        val packs = LayoutPacks.ALL
        assertEquals("Expected 21 canonical layout packs in LayoutPacks.ALL", 21, packs.size)
        val entry = CatalogScreenRegistry.BY_ID[LayoutPackVisualSnapshotSpec.CANONICAL_SCREEN_ID]
        assertNotNull(
            "Canonical screen '${LayoutPackVisualSnapshotSpec.CANONICAL_SCREEN_ID}' missing from CatalogScreenRegistry.BY_ID",
            entry,
        )
        val screenEntry = entry!!

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        screenEntry.setup(app)

        var activePack: LayoutPack by mutableStateOf(packs.first())
        composeRule.setContent {
            key(activePack.key) {
                CatalogScreenRegistry.MatrixScreenHost(
                    host = app.host,
                    entry = screenEntry,
                    config = FormFactorMatrixConfig(
                        name = "${bucket}_${activePack.key}",
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        postureKind = DevicePostureKind.FLAT,
                        fontScale = 1.0f,
                        useSplitHost = useSplitHost,
                        useShellChrome = true,
                        layoutPack = activePack,
                    ),
                )
            }
        }

        for ((index, pack) in packs.withIndex()) {
            if (index > 0) {
                composeRule.runOnUiThread {
                    screenEntry.setup(app)
                    activePack = pack
                }
            }
            advanceDeterministicFrames()
            composeRule.onRoot().captureRoboImage(
                filePath = snapshotOutputPath(packKey = pack.key, bucket = bucket),
                roborazziOptions = SNAPSHOT_OPTIONS,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpAll21LayoutPacksSnapshots() {
        captureAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_PHONE_360DP,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            useSplitHost = false,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpAll21LayoutPacksSnapshots() {
        captureAll21LayoutPacks(
            bucket = LayoutPackVisualSnapshotSpec.BUCKET_TABLET_1024DP,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            useSplitHost = true,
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
