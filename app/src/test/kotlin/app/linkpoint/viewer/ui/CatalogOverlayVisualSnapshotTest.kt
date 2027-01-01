package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.TimeZone

/**
 * Shared specification for the canonical catalog overlay Roborazzi snapshot matrix and its
 * completeness guardrail in [CatalogVisualSnapshotCompletenessTest].
 */
object CatalogOverlayVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "CatalogOverlayVisualSnapshotTest"

    const val SNAPSHOT_PREFIX = "overlay_catalog_"

    const val BUCKET_PHONE_360DP = "phone_360dp"
    const val BUCKET_PHONE_360DP_LIGHT = "phone_360dp_light"
    const val BUCKET_TABLET_768DP = "tablet_768dp"
    const val BUCKET_DESKTOP_1024DP = "desktop_1024dp"

    const val BUCKET_PHONE_320DP = "phone_320dp"
    const val BUCKET_PHONE_360DP_IME_OPEN = "phone_360dp_ime_open"
    const val BUCKET_RTL_360DP = "rtl_360dp"
    const val BUCKET_FONT_SCALE_1_5X = "font_scale_1.5x"
    const val BUCKET_FONT_SCALE_2_0X = "font_scale_2.0x"
    const val BUCKET_LANDSCAPE_640X360DP = "landscape_640x360dp"
    const val BUCKET_FOLDABLE_BOOK_600DP = "foldable_book_600dp"
    const val BUCKET_FOLDABLE_TABLETOP_600DP = "foldable_tabletop_600dp"

    /**
     * Required form-factor and theme buckets captured for all snapshotted overlays (22 canonical
     * overlays + shared [app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog] shell
     * + baseline-violating concrete overlays).
     */
    val REQUIRED_FORM_FACTOR_BUCKETS: List<String> = listOf(
        BUCKET_PHONE_360DP,
        BUCKET_PHONE_360DP_LIGHT,
        BUCKET_TABLET_768DP,
        BUCKET_DESKTOP_1024DP,
    )

    /**
     * Concrete overlays from [OverlayRegistry.CONCRETE_ENTRIES] that hold layout-invariant baseline
     * debt and therefore require full Roborazzi snapshot and stress-bucket coverage alongside
     * [OverlayRegistry.SNAPSHOT_ENTRIES].
     */
    val BASELINE_CONCRETE_OVERLAY_SURFACE_IDS: List<String> = listOf(
        "world_tools_menu_sheet",
        "command_palette_sheet",
        "post_disconnect_chat_sheet",
        "pre_teleport_readiness_sheet",
        "build_studio_script_recompile_sheet",
        "change_thumbnail_sheet",
        "outfit_lookbook_sheet",
        "world_camera_controls_sheet",
        "my_environments_picker_sheet",
        "estate_top_objects_sheet",
        "teleport_rally_detail_sheet",
        "world_target_picker_sheet",
        "alt_account_switcher_dialog",
        "contact_sets_manager_sheet",
        "estate_covenant_notecard_picker_sheet",
        "local_mesh_manager_sheet",
        "offline_outbox_review_sheet",
        "profile_extras_dialog",
        "report_abuse_dialog",
        "texture_console_sheet",
        "world_object_details_dialog",
    )

    /**
     * Dense concrete overlays from [OverlayRegistry.CONCRETE_ENTRIES] requiring full Roborazzi
     * form-factor and stress-bucket snapshot coverage alongside [OverlayRegistry.SNAPSHOT_ENTRIES].
     */
    val DENSE_CONCRETE_OVERLAY_SURFACE_IDS: List<String> = listOf(
        "alt_monitor_sheet",
        "post_unpack_triage_sheet",
    )

    /**
     * Policy predicate determining whether a [ConcreteOverlayEntry] belongs to the full 12-bucket
     * primary snapshot tier ([PRIMARY_SNAPSHOT_SURFACE_IDS]).
     *
     * Promotes every high-risk interactive archetype ([OverlayArchetype.COMMERCE_CONFIRMATION_MODAL],
     * [OverlayArchetype.CREATIVE_STUDIO_SHEET], [OverlayArchetype.WORLD_HUD_DRAWER]) as well as any
     * entry using a non-[OverlayShellPolicy.PRODUCTION_SHELL] policy
     * ([OverlayShellPolicy.WRAPPED_CONTENT_IN_PRODUCTION_SHELL] or
     * [OverlayShellPolicy.EXPLICIT_UNWRAPPED_OPT_OUT]).
     */
    fun isPrimaryTierOverlay(entry: ConcreteOverlayEntry): Boolean = entry.shellPolicy != OverlayShellPolicy.PRODUCTION_SHELL ||
        entry.archetype == OverlayArchetype.COMMERCE_CONFIRMATION_MODAL ||
        entry.archetype == OverlayArchetype.CREATIVE_STUDIO_SHEET ||
        entry.archetype == OverlayArchetype.WORLD_HUD_DRAWER

    /**
     * Policy-promoted concrete overlays from [OverlayRegistry.CONCRETE_ENTRIES] satisfying
     * [isPrimaryTierOverlay], automatically promoted into [PRIMARY_SNAPSHOT_SURFACE_IDS] across all
     * 12 form-factor and stress buckets.
     */
    val POLICY_PROMOTED_CONCRETE_OVERLAY_SURFACE_IDS: List<String> by lazy {
        OverlayRegistry.CONCRETE_ENTRIES
            .filter(::isPrimaryTierOverlay)
            .map { it.surfaceId }
            .distinct()
    }

    val EXTRA_CONCRETE_OVERLAY_SURFACE_IDS: List<String> by lazy {
        val catalogIds = OverlayRegistry.SNAPSHOT_ENTRIES.map { it.surfaceId }.toSet()
        (
            BASELINE_CONCRETE_OVERLAY_SURFACE_IDS +
                DENSE_CONCRETE_OVERLAY_SURFACE_IDS +
                POLICY_PROMOTED_CONCRETE_OVERLAY_SURFACE_IDS +
                CONCRETE_SNAPSHOT_SURFACE_IDS
            ).distinct().filterNot { it in catalogIds }
    }

    /**
     * All primary overlays ([OverlayRegistry.SNAPSHOT_ENTRIES] + [EXTRA_CONCRETE_OVERLAY_SURFACE_IDS],
     * including every entry promoted by [isPrimaryTierOverlay]) verified across all 4
     * [REQUIRED_FORM_FACTOR_BUCKETS] and all 8 [STRESS_BUCKETS].
     */
    val PRIMARY_SNAPSHOT_SURFACE_IDS: List<String> by lazy {
        (OverlayRegistry.SNAPSHOT_ENTRIES.map { it.surfaceId } + EXTRA_CONCRETE_OVERLAY_SURFACE_IDS).distinct()
    }

    /**
     * Representative stress-tested overlay surface IDs always included in
     * [PRIMARY_SNAPSHOT_SURFACE_IDS].
     */
    val REPRESENTATIVE_STRESS_SURFACE_IDS: List<String> = listOf(
        "places_drawer",
        "build_studio_sheet",
        "buy_land_modal",
        "notecard_viewer_sheet",
        "themed_commerce_confirmation_dialog",
        "phototools_drawer",
        "sell_land_modal",
        "lsl_script_editor",
    ).plus(BASELINE_CONCRETE_OVERLAY_SURFACE_IDS).plus(DENSE_CONCRETE_OVERLAY_SURFACE_IDS).distinct()

    /** Resolve required non-catalog overlays once, for both capture and golden completeness. */
    val CONCRETE_SNAPSHOT_SURFACE_IDS: List<String> by lazy {
        val catalogIds = OverlayRegistry.SNAPSHOT_ENTRIES.map { it.surfaceId }.toSet()
        val concreteIds = OverlayRegistry.CONCRETE_ENTRIES.map { it.surfaceId }.toSet()
        val requiredIds = (
            BASELINE_CONCRETE_OVERLAY_SURFACE_IDS + DENSE_CONCRETE_OVERLAY_SURFACE_IDS +
                POLICY_PROMOTED_CONCRETE_OVERLAY_SURFACE_IDS + REPRESENTATIVE_STRESS_SURFACE_IDS
            ).distinct()
        requiredIds.filterNot { it in catalogIds }.onEach { id ->
            require(id in concreteIds) { "Unknown required concrete overlay surfaceId '$id'" }
        }
    }

    /**
     * Nine-bucket core form-factor, keyboard, and accessibility tier captured for the remaining
     * [OverlayArchetype.CONTENT_READER_SHEET] concrete overlays in
     * [CORE_CONCRETE_OVERLAY_SURFACE_IDS].
     */
    val CORE_CONCRETE_OVERLAY_BUCKETS: List<String> = listOf(
        BUCKET_PHONE_360DP,
        BUCKET_PHONE_360DP_LIGHT,
        BUCKET_PHONE_360DP_IME_OPEN,
        BUCKET_TABLET_768DP,
        BUCKET_RTL_360DP,
        BUCKET_FONT_SCALE_1_5X,
        BUCKET_PHONE_320DP,
        BUCKET_FONT_SCALE_2_0X,
        BUCKET_LANDSCAPE_640X360DP,
    )

    /**
     * Remaining concrete overlays in [OverlayRegistry.CONCRETE_ENTRIES] covered by the
     * nine-bucket core tier ([CORE_CONCRETE_OVERLAY_BUCKETS]).
     */
    val CORE_CONCRETE_OVERLAY_SURFACE_IDS: List<String> by lazy {
        val primarySet = PRIMARY_SNAPSHOT_SURFACE_IDS.toSet()
        OverlayRegistry.CONCRETE_ENTRIES
            .map { it.surfaceId }
            .distinct()
            .filter { it !in primarySet }
    }

    /**
     * All snapshotted overlays (primary overlays across 12 buckets + core-tier concrete
     * overlays across 9 buckets).
     */
    val ALL_SNAPSHOT_SURFACE_IDS: List<String> by lazy {
        PRIMARY_SNAPSHOT_SURFACE_IDS + CORE_CONCRETE_OVERLAY_SURFACE_IDS
    }

    val STRESS_BUCKETS: List<String> = listOf(
        BUCKET_PHONE_320DP,
        BUCKET_PHONE_360DP_IME_OPEN,
        BUCKET_RTL_360DP,
        BUCKET_FONT_SCALE_1_5X,
        BUCKET_FONT_SCALE_2_0X,
        BUCKET_LANDSCAPE_640X360DP,
        BUCKET_FOLDABLE_BOOK_600DP,
        BUCKET_FOLDABLE_TABLETOP_600DP,
    )

    fun snapshotFileName(surfaceId: String, bucket: String): String = "${SNAPSHOT_PREFIX}${surfaceId}_$bucket.png"

    fun invariantConfigName(bucket: String): String = "overlay_catalog_$bucket"

    val ALL_EXPECTED_SNAPSHOTS: List<String> by lazy {
        buildList {
            for (surfaceId in PRIMARY_SNAPSHOT_SURFACE_IDS) {
                for (bucket in REQUIRED_FORM_FACTOR_BUCKETS + STRESS_BUCKETS) {
                    add(snapshotFileName(surfaceId = surfaceId, bucket = bucket))
                }
            }
            for (surfaceId in CORE_CONCRETE_OVERLAY_SURFACE_IDS) {
                for (bucket in CORE_CONCRETE_OVERLAY_BUCKETS) {
                    add(snapshotFileName(surfaceId = surfaceId, bucket = bucket))
                }
            }
        }
    }

    val INVARIANT_CONFIG_NAMES: Set<String> = (REQUIRED_FORM_FACTOR_BUCKETS + STRESS_BUCKETS)
        .mapTo(linkedSetOf()) { invariantConfigName(it) }

    override val expectedSnapshotFileNames: List<String>
        get() = ALL_EXPECTED_SNAPSHOTS

    override val invariantConfigNames: Set<String>
        get() = INVARIANT_CONFIG_NAMES

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith(SNAPSHOT_PREFIX)
}

/**
 * Roborazzi visual snapshot + layout-invariant suite covering all 22 canonical overlays from
 * `screen-catalog.json` plus the shared
 * [app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog] shell across:
 * - Phone (`w360dp-h800dp`), Tablet (`w768dp-h1024dp-port`), and Desktop (`w1024dp-h768dp-land`)
 * - Representative archetype buckets for RTL (`ldrtl-w360dp-h800dp`), `1.5x`/`2.0x` font scales,
 *   compact-height landscape (`w640dp-h360dp-land`), and foldable `BOOK` / `TABLETOP` postures.
 *
 * Local commands:
 * - Record / update golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*CatalogOverlayVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*CatalogOverlayVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogOverlayVisualSnapshotTest {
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

    private fun advanceDeterministicFrames(
        initialFrames: Int = 2,
        settleTimeMs: Long = 1_000L,
        finalFrames: Int = 4,
    ) {
        repeat(initialFrames) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
        if (settleTimeMs > 0L) {
            val half = settleTimeMs / 2L
            if (half > 0L) {
                composeRule.mainClock.advanceTimeBy(half)
                ShadowLooper.idleMainLooper()
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
            composeRule.mainClock.advanceTimeBy(settleTimeMs - half)
        }
        repeat(finalFrames) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun snapshotOutputPath(surfaceId: String, bucket: String): String = File(
        roborazziSystemPropertyOutputDirectory(),
        CatalogOverlayVisualSnapshotSpec.snapshotFileName(surfaceId = surfaceId, bucket = bucket),
    ).path

    private data class SnapshotOverlaySurface(
        val surfaceId: String,
        val displayName: String,
        val setup: (TestLinkpointApp) -> Unit,
        val content: @Composable (ViewerHost) -> Unit,
    )

    private fun primarySnapshotSurfaces(): List<SnapshotOverlaySurface> {
        val catalogSurfaces = OverlayRegistry.SNAPSHOT_ENTRIES.map { entry ->
            SnapshotOverlaySurface(
                surfaceId = entry.surfaceId,
                displayName = entry.displayName,
                setup = entry.setup,
                content = entry.content,
            )
        }
        val concreteBySurfaceId = OverlayRegistry.CONCRETE_ENTRIES.associateBy { it.surfaceId }
        val concreteSurfaces = CatalogOverlayVisualSnapshotSpec.EXTRA_CONCRETE_OVERLAY_SURFACE_IDS.map { id ->
            val entry = requireNotNull(concreteBySurfaceId[id]) {
                "Unknown concrete overlay surfaceId '$id' in OverlayRegistry.CONCRETE_ENTRIES"
            }
            SnapshotOverlaySurface(
                surfaceId = entry.surfaceId,
                displayName = entry.displayName,
                setup = entry.setup,
                content = entry.content,
            )
        }
        return catalogSurfaces + concreteSurfaces
    }

    private fun coreConcreteOverlaySurfaces(): List<SnapshotOverlaySurface> {
        val concreteBySurfaceId = OverlayRegistry.CONCRETE_ENTRIES.associateBy { it.surfaceId }
        return CatalogOverlayVisualSnapshotSpec.CORE_CONCRETE_OVERLAY_SURFACE_IDS.map { id ->
            val entry = requireNotNull(concreteBySurfaceId[id]) {
                "Unknown core concrete overlay surfaceId '$id' in OverlayRegistry.CONCRETE_ENTRIES"
            }
            SnapshotOverlaySurface(
                surfaceId = entry.surfaceId,
                displayName = entry.displayName,
                setup = entry.setup,
                content = entry.content,
            )
        }
    }

    private fun runBucketSnapshots(
        entries: List<SnapshotOverlaySurface>,
        bucket: String,
        config: OverlayMatrixConfig,
    ) {
        RuntimeEnvironment.setFontScale(config.fontScale)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeEntry by mutableStateOf(entries.first())
        activeEntry.setup(app)

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            val current = activeEntry
            key(current.surfaceId) {
                OverlayMatrixHost(
                    surfaceId = current.surfaceId,
                    config = config,
                ) {
                    current.content(app.host)
                }
            }
        }

        val invariantConfigName = CatalogOverlayVisualSnapshotSpec.invariantConfigName(bucket)
        val allObservedViolations = mutableListOf<LayoutInvariantViolation>()
        val snapshotFailures = mutableListOf<String>()

        for (entry in entries) {
            entry.setup(app)
            composeRule.runOnUiThread {
                activeEntry = entry
            }
            advanceDeterministicFrames()
            if (entry.surfaceId == "parcel_budget_inspector_sheet") {
                val deadlineMs = System.currentTimeMillis() + 2_000L
                while (!app.host.parcelBudgetSnapshotState.value.initialized && System.currentTimeMillis() < deadlineMs) {
                    Thread.sleep(10L)
                }
                advanceDeterministicFrames(initialFrames = 2, settleTimeMs = 0L, finalFrames = 2)
            }
            if (config.imeBottomDp > 0f) {
                val imeBottomPx = (config.imeBottomDp * composeRule.density.density).toInt()
                val imeInsets = WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeBottomPx))
                    .build()
                composeRule.runOnUiThread {
                    for (dialog in ShadowDialog.getShownDialogs()) {
                        if (dialog.isShowing) {
                            dialog.window?.decorView?.let { decor ->
                                val _ = ViewCompat.dispatchApplyWindowInsets(decor, imeInsets)
                            }
                        }
                    }
                }
                advanceDeterministicFrames(initialFrames = 1, settleTimeMs = 0L, finalFrames = 2)
            }

            val captureTarget = LayoutInvariantChecker.resolveTopmostDialogOrRootInteraction(composeRule)
            val filePath = snapshotOutputPath(surfaceId = entry.surfaceId, bucket = bucket)
            VisualSnapshotTestSupport.captureCollectingSnapshotFailures(snapshotFailures) {
                captureTarget.captureRoboImage(
                    filePath = filePath,
                    roborazziOptions = VisualSnapshotTestSupport.DEFAULT_SNAPSHOT_OPTIONS,
                )
            }

            val hingeBoundsPx = config.buildPostureState(composeRule.density.density).hingeBoundsPx
            allObservedViolations += LayoutInvariantChecker.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = entry.surfaceId,
                surfaceDisplayName = entry.displayName,
                configName = invariantConfigName,
                viewportWidthDp = config.viewportWidthDp,
                viewportHeightDp = config.viewportHeightDp,
                useDialogRootIfPresent = true,
                fontScale = config.fontScale,
                postureKind = config.postureKind,
                layoutDirection = config.layoutDirection,
                checkMidWordWrap = config.viewportWidthDp < 360f || config.fontScale >= 1.5f,
                imeBottomDp = config.imeBottomDp,
                hingeBoundsPx = hingeBoundsPx,
            )
        }

        val evaluation = LayoutInvariantBaseline.evaluate(
            configName = invariantConfigName,
            observedViolations = allObservedViolations,
            screenIds = entries.mapTo(linkedSetOf()) { it.surfaceId },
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

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureAllCatalogOverlaysOnPhone360dp() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureCoreConcreteOverlaysOnPhone360dp() {
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureAllCatalogOverlaysOnPhone360dpLight() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP_LIGHT,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP_LIGHT,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureCoreConcreteOverlaysOnPhone360dpLight() {
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP_LIGHT,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP_LIGHT,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                palette = CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun captureAllCatalogOverlaysOnTablet768dp() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_TABLET_768DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_TABLET_768DP,
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun captureCoreConcreteOverlaysOnTablet768dp() {
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_TABLET_768DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_TABLET_768DP,
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun captureAllCatalogOverlaysOnDesktop1024dp() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_DESKTOP_1024DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_DESKTOP_1024DP,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun capturePrimaryOverlaysOnPhone320dp() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_320DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_320DP,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun captureCoreConcreteOverlaysOnPhone320dp() {
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_320DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_320DP,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun capturePrimaryOverlaysOnPhone360dpImeOpen() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP_IME_OPEN,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP_IME_OPEN,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureCoreConcreteOverlaysOnPhone360dpImeOpen() {
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP_IME_OPEN,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_PHONE_360DP_IME_OPEN,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun capturePrimaryOverlaysOnRtl360dp() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_RTL_360DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_RTL_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureCoreConcreteOverlaysOnRtl360dp() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_RTL_360DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_RTL_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun capturePrimaryOverlaysAtFontScale1_5x() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_FONT_SCALE_1_5X,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_FONT_SCALE_1_5X,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureCoreConcreteOverlaysAtFontScale1_5x() {
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_FONT_SCALE_1_5X,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_FONT_SCALE_1_5X,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun capturePrimaryOverlaysAtFontScale2_0x() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_FONT_SCALE_2_0X,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_FONT_SCALE_2_0X,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 2.0f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun captureCoreConcreteOverlaysAtFontScale2_0x() {
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_FONT_SCALE_2_0X,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_FONT_SCALE_2_0X,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 2.0f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun capturePrimaryOverlaysOnCompactLandscape640x360dp() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_LANDSCAPE_640X360DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_LANDSCAPE_640X360DP,
                viewportWidthDp = 640f,
                viewportHeightDp = 360f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun captureCoreConcreteOverlaysOnCompactLandscape640x360dp() {
        runBucketSnapshots(
            entries = coreConcreteOverlaySurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_LANDSCAPE_640X360DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_LANDSCAPE_640X360DP,
                viewportWidthDp = 640f,
                viewportHeightDp = 360f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun capturePrimaryOverlaysOnFoldableBook600dp() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_FOLDABLE_BOOK_600DP,
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun capturePrimaryOverlaysOnFoldableTabletop600dp() {
        runBucketSnapshots(
            entries = primarySnapshotSurfaces(),
            bucket = CatalogOverlayVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP,
            config = OverlayMatrixConfig(
                name = CatalogOverlayVisualSnapshotSpec.BUCKET_FOLDABLE_TABLETOP_600DP,
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
            ),
        )
    }
}
