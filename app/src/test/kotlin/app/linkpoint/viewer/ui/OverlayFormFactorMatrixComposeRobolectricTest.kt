package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.ViewCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedDialog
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
import java.util.TimeZone

/**
 * Shared configuration names for [OverlayFormFactorMatrixComposeRobolectricTest] registered in
 * [CatalogFormFactorMatrixComposeRobolectricTest]'s known-config guardrail.
 */
object OverlayFormFactorMatrixSpec {
    const val CONFIG_PHONE_320DP = "overlay_matrix_phone_320dp"
    const val CONFIG_FLIP_PHONE_320DP = "overlay_matrix_flip_phone_sc3218_320dp"
    const val CONFIG_FLIP_PHONE_320DP_FONT_SCALE_1_5X = "overlay_matrix_flip_phone_sc3218_320dp_font_scale_1.5x"
    const val CONFIG_FLIP_PHONE_320DP_FONT_SCALE_2_0X = "overlay_matrix_flip_phone_sc3218_320dp_font_scale_2.0x"
    const val CONFIG_FONT_SCALE_1_5X_320DP_IME_OPEN = "overlay_matrix_font_scale_1.5x_320dp_ime_open"
    const val CONFIG_FONT_SCALE_2_0X_320DP_IME_OPEN = "overlay_matrix_font_scale_2.0x_320dp_ime_open"
    const val CONFIG_PHONE_360DP = "overlay_matrix_phone_360dp"
    const val CONFIG_PHONE_360DP_IME_OPEN = "overlay_matrix_phone_360dp_ime_open"
    const val CONFIG_PHONE_412DP = "overlay_matrix_phone_412dp"
    const val CONFIG_LANDSCAPE_640X360DP = "overlay_matrix_landscape_640x360dp"
    const val CONFIG_LANDSCAPE_640X360DP_IME_OPEN = "overlay_matrix_landscape_640x360dp_ime_open"
    const val CONFIG_TABLET_768DP = "overlay_matrix_tablet_768dp"
    const val CONFIG_TABLET_PORTRAIT_840DP = "overlay_matrix_tablet_portrait_840dp"
    const val CONFIG_TABLET_1024DP = "overlay_matrix_tablet_1024dp"
    const val CONFIG_TABLET_1280DP = "overlay_matrix_tablet_1280dp"
    const val CONFIG_RTL_360DP = "overlay_matrix_rtl_360dp"
    const val CONFIG_RTL_TABLET_1024DP = "overlay_matrix_rtl_tablet_1024dp"
    const val CONFIG_FONT_SCALE_1_5X_320DP = "overlay_matrix_font_scale_1.5x_320dp"
    const val CONFIG_FONT_SCALE_2_0X_320DP = "overlay_matrix_font_scale_2.0x_320dp"
    const val CONFIG_FONT_SCALE_1_5X_360DP = "overlay_matrix_font_scale_1.5x_360dp"
    const val CONFIG_FONT_SCALE_2_0X_360DP = "overlay_matrix_font_scale_2.0x_360dp"
    const val CONFIG_FONT_SCALE_1_5X_TABLET_1024DP = "overlay_matrix_font_scale_1.5x_tablet_1024dp"
    const val CONFIG_FONT_SCALE_2_0X_TABLET_1024DP = "overlay_matrix_font_scale_2.0x_tablet_1024dp"
    const val CONFIG_FOLDABLE_BOOK_600DP = "overlay_matrix_foldable_book_600dp"
    const val CONFIG_FOLDABLE_BOOK_600DP_RTL = "overlay_matrix_foldable_book_600dp_rtl"
    const val CONFIG_FOLDABLE_TABLETOP_600DP = "overlay_matrix_foldable_tabletop_600dp"
    const val CONFIG_FOLDABLE_TABLETOP_600DP_RTL = "overlay_matrix_foldable_tabletop_600dp_rtl"
    const val CONFIG_FOLDABLE_BOOK_840DP = "overlay_matrix_foldable_book_840dp"
    const val CONFIG_FOLDABLE_BOOK_840DP_IME_OPEN = "overlay_matrix_foldable_book_840dp_ime_open"
    const val CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_1_5X = "overlay_matrix_foldable_book_840dp_font_scale_1.5x"
    const val CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_2_0X = "overlay_matrix_foldable_book_840dp_font_scale_2.0x"
    const val CONFIG_FOLDABLE_TABLETOP_840DP = "overlay_matrix_foldable_tabletop_840dp"
    const val CONFIG_FOLDABLE_TABLETOP_840DP_IME_OPEN = "overlay_matrix_foldable_tabletop_840dp_ime_open"
    const val CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_1_5X = "overlay_matrix_foldable_tabletop_840dp_font_scale_1.5x"
    const val CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_2_0X = "overlay_matrix_foldable_tabletop_840dp_font_scale_2.0x"
    const val CONFIG_PHONE_360DP_PACK_LCARS = "overlay_matrix_phone_360dp_pack_lcars"
    const val CONFIG_PHONE_360DP_PACK_WIN95 = "overlay_matrix_phone_360dp_pack_win95"
    const val CONFIG_PHONE_360DP_PACK_PIP_BOY = "overlay_matrix_phone_360dp_pack_pip_boy"
    const val CONFIG_PHONE_360DP_PACK_TERMINAL = "overlay_matrix_phone_360dp_pack_terminal"
    const val CONFIG_PHONE_360DP_PACK_ORBITAL = "overlay_matrix_phone_360dp_pack_orbital"
    const val CONFIG_PHONE_360DP_PACK_LIQUID_GLASS = "overlay_matrix_phone_360dp_pack_liquid_glass"
    const val CONFIG_TABLET_1024DP_PACK_LCARS = "overlay_matrix_tablet_1024dp_pack_lcars"
    const val CONFIG_TABLET_1024DP_PACK_WIN95 = "overlay_matrix_tablet_1024dp_pack_win95"
    const val CONFIG_TABLET_1024DP_PACK_PIP_BOY = "overlay_matrix_tablet_1024dp_pack_pip_boy"
    const val CONFIG_TABLET_1024DP_PACK_TERMINAL = "overlay_matrix_tablet_1024dp_pack_terminal"
    const val CONFIG_TABLET_1024DP_PACK_ORBITAL = "overlay_matrix_tablet_1024dp_pack_orbital"
    const val CONFIG_TABLET_1024DP_PACK_LIQUID_GLASS = "overlay_matrix_tablet_1024dp_pack_liquid_glass"

    val INVARIANT_CONFIG_NAMES: Set<String> = linkedSetOf(
        CONFIG_PHONE_320DP,
        CONFIG_FLIP_PHONE_320DP,
        CONFIG_FLIP_PHONE_320DP_FONT_SCALE_1_5X,
        CONFIG_FLIP_PHONE_320DP_FONT_SCALE_2_0X,
        CONFIG_FONT_SCALE_1_5X_320DP_IME_OPEN,
        CONFIG_FONT_SCALE_2_0X_320DP_IME_OPEN,
        CONFIG_PHONE_360DP,
        CONFIG_PHONE_360DP_IME_OPEN,
        CONFIG_PHONE_412DP,
        CONFIG_LANDSCAPE_640X360DP,
        CONFIG_LANDSCAPE_640X360DP_IME_OPEN,
        CONFIG_TABLET_768DP,
        CONFIG_TABLET_PORTRAIT_840DP,
        CONFIG_TABLET_1024DP,
        CONFIG_TABLET_1280DP,
        CONFIG_RTL_360DP,
        CONFIG_RTL_TABLET_1024DP,
        CONFIG_FONT_SCALE_1_5X_320DP,
        CONFIG_FONT_SCALE_2_0X_320DP,
        CONFIG_FONT_SCALE_1_5X_360DP,
        CONFIG_FONT_SCALE_2_0X_360DP,
        CONFIG_FONT_SCALE_1_5X_TABLET_1024DP,
        CONFIG_FONT_SCALE_2_0X_TABLET_1024DP,
        CONFIG_FOLDABLE_BOOK_600DP,
        CONFIG_FOLDABLE_BOOK_600DP_RTL,
        CONFIG_FOLDABLE_TABLETOP_600DP,
        CONFIG_FOLDABLE_TABLETOP_600DP_RTL,
        CONFIG_FOLDABLE_BOOK_840DP,
        CONFIG_FOLDABLE_BOOK_840DP_IME_OPEN,
        CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_1_5X,
        CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_2_0X,
        CONFIG_FOLDABLE_TABLETOP_840DP,
        CONFIG_FOLDABLE_TABLETOP_840DP_IME_OPEN,
        CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_1_5X,
        CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_2_0X,
        CONFIG_PHONE_360DP_PACK_LCARS,
        CONFIG_PHONE_360DP_PACK_WIN95,
        CONFIG_PHONE_360DP_PACK_PIP_BOY,
        CONFIG_PHONE_360DP_PACK_TERMINAL,
        CONFIG_PHONE_360DP_PACK_ORBITAL,
        CONFIG_PHONE_360DP_PACK_LIQUID_GLASS,
        CONFIG_TABLET_1024DP_PACK_LCARS,
        CONFIG_TABLET_1024DP_PACK_WIN95,
        CONFIG_TABLET_1024DP_PACK_PIP_BOY,
        CONFIG_TABLET_1024DP_PACK_TERMINAL,
        CONFIG_TABLET_1024DP_PACK_ORBITAL,
        CONFIG_TABLET_1024DP_PACK_LIQUID_GLASS,
    )
}

/**
 * Automated Robolectric layout-invariant matrix covering all concrete overlays registered in
 * [OverlayRegistry.CONCRETE_ENTRIES] (both standalone overlay files and embedded `*Ui.kt` modals)
 * using the single-host `key(activeEntry.surfaceId)` swap pattern (without committing pixel-diff
 * golden PNGs for non-catalog utility overlays).
 *
 * Verifies every concrete overlay across:
 * - Flip phone (`w320dp-h533dp`, `keypadActive = true`)
 * - Phone (`w360dp-h800dp`)
 * - Compact-height landscape (`w640dp-h360dp-land`)
 * - Tablets (`w768dp-h1024dp-port`, `w840dp-h1200dp-port`, `w1024dp-h768dp-land`, `w1280dp-h800dp-land`)
 * - RTL (`ldrtl-w360dp-h800dp` and `ldrtl-w1024dp-h768dp-land`)
 * - `1.5x` and `2.0x` font scales via `LocalDensity` at `320dp` small phone, `360dp` phone, and `1024dp` tablet
 * - Foldable `BOOK` (`w600dp-h900dp-port`) and `TABLETOP` (`w600dp-h800dp-port`) postures
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverlayFormFactorMatrixComposeRobolectricTest {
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

    private fun assertAllConcreteOverlaysPassInvariants(config: OverlayMatrixConfig) {
        RuntimeEnvironment.setFontScale(config.fontScale)
        val entries = OverlayRegistry.CONCRETE_ENTRIES
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeEntry by mutableStateOf(entries.first())
        activeEntry.setup(app)
        var hostView: android.view.View? = null

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            hostView = LocalView.current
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

        val allViolations = mutableListOf<LayoutInvariantViolation>()
        for (entry in entries) {
            try {
                entry.setup(app)
                composeRule.runOnUiThread {
                    activeEntry = entry
                }
                advanceDeterministicFrames()
                if (config.hasDispatchedWindowInsets) {
                    val dialogInsets = CatalogScreenRegistry.buildWindowInsetsCompat(
                        density = composeRule.density.density,
                        statusBarTopDp = config.statusBarTopDp,
                        navigationBarBottomDp = config.navigationBarBottomDp,
                        displayCutoutTopDp = config.displayCutoutTopDp,
                        displayCutoutStartDp = config.displayCutoutStartDp,
                        displayCutoutEndDp = config.displayCutoutEndDp,
                        imeBottomDp = config.imeBottomDp,
                        layoutDirection = config.layoutDirection,
                    )
                    composeRule.runOnUiThread {
                        hostView?.let { view ->
                            val _ = ViewCompat.dispatchApplyWindowInsets(view, dialogInsets)
                        }
                        dispatchOverlayWindowInsetsToShownDialogs(dialogInsets)
                    }
                    advanceDeterministicFrames(initialFrames = 1, settleTimeMs = 0L, finalFrames = 2)
                }
                OverlayRegistry.assertOverlayShellContract(
                    composeRule = composeRule,
                    entry = entry,
                )

                val hingeBoundsPx = config.buildPostureState(composeRule.density.density).hingeBoundsPx
                allViolations += LayoutInvariantChecker.collectSurfaceViolations(
                    composeRule = composeRule,
                    surfaceId = entry.surfaceId,
                    surfaceDisplayName = entry.displayName,
                    configName = config.name,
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
            } catch (t: Throwable) {
                throw AssertionError(
                    "Failed rendering concrete overlay '${entry.surfaceId}' (${entry.registryKey}) " +
                        "in config '${config.name}': ${t.message}",
                    t,
                )
            }
        }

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
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone320dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_320DP,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnFlipPhone320dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FLIP_PHONE_320DP,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                keypadActive = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnFlipPhone320dpAtFontScale1_5x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FLIP_PHONE_320DP_FONT_SCALE_1_5X,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                fontScale = 1.5f,
                keypadActive = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnFlipPhone320dpAtFontScale2_0x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FLIP_PHONE_320DP_FONT_SCALE_2_0X,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                fontScale = 2.0f,
                keypadActive = true,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone320dpAtFontScale1_5xImeOpen() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FONT_SCALE_1_5X_320DP_IME_OPEN,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                fontScale = 1.5f,
                imeBottomDp = 220f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone320dpAtFontScale2_0xImeOpen() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FONT_SCALE_2_0X_320DP_IME_OPEN,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                fontScale = 2.0f,
                imeBottomDp = 220f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone360dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone360dpImeOpen() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP_IME_OPEN,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone412dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_412DP,
                viewportWidthDp = 412f,
                viewportHeightDp = 915f,
            ),
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun overlayMatrixHostPropagatesImeInsetsToSeparateDialogAndModalBottomSheetWindows() {
        var showSheet by mutableStateOf(false)
        var dialogImeBottomPx = 0
        var sheetImeBottomPx = 0

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            OverlayMatrixHost(
                surfaceId = "ime_modal_propagation_probe",
                config = OverlayMatrixConfig(
                    name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP_IME_OPEN,
                    viewportWidthDp = 360f,
                    viewportHeightDp = 800f,
                    imeBottomDp = 280f,
                ),
            ) {
                if (!showSheet) {
                    ThemedDialog(
                        title = "IME Probe Dialog",
                        onDismissRequest = {},
                    ) {
                        val density = LocalDensity.current
                        dialogImeBottomPx = WindowInsets.ime.getBottom(density)
                        Text("Dialog body")
                    }
                } else {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        sheetState = sheetState,
                        title = "IME Probe Sheet",
                    ) {
                        val density = LocalDensity.current
                        sheetImeBottomPx = WindowInsets.ime.getBottom(density)
                        Text("Sheet body")
                    }
                }
            }
        }
        advanceDeterministicFrames()
        assertTrue(
            "Expected OverlayMatrixHost to propagate synthetic IME bottom insets to ThemedDialog window, got ${dialogImeBottomPx}px",
            dialogImeBottomPx > 0,
        )

        composeRule.runOnUiThread {
            showSheet = true
        }
        advanceDeterministicFrames()
        assertTrue(
            "Expected OverlayMatrixHost to propagate synthetic IME bottom insets to ThemedBottomSheet window, got ${sheetImeBottomPx}px",
            sheetImeBottomPx > 0,
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun overlayMatrixHostProvidesCompactHeightWindowLayoutClassInLandscape() {
        var observed: WindowLayoutClass? = null
        composeRule.setContent {
            OverlayMatrixHost(
                surfaceId = "window_layout_class_probe",
                config = OverlayMatrixConfig(
                    name = OverlayFormFactorMatrixSpec.CONFIG_LANDSCAPE_640X360DP,
                    viewportWidthDp = 640f,
                    viewportHeightDp = 360f,
                ),
            ) {
                observed = LocalWindowLayoutClass.current
            }
        }
        composeRule.waitForIdle()
        val layoutClass = requireNotNull(observed) {
            "Expected OverlayMatrixHost to provide LocalWindowLayoutClass"
        }
        assertTrue(
            "Expected LocalWindowLayoutClass.current.isCompactHeight to be true for 640x360dp landscape, got $layoutClass",
            layoutClass.isCompactHeight,
        )
        assertEquals(640f, layoutClass.widthDp, 0.01f)
        assertEquals(360f, layoutClass.heightDp, 0.01f)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnCompactLandscape640x360dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_LANDSCAPE_640X360DP,
                viewportWidthDp = 640f,
                viewportHeightDp = 360f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnCompactLandscape640x360dpImeOpen() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_LANDSCAPE_640X360DP_IME_OPEN,
                viewportWidthDp = 640f,
                viewportHeightDp = 360f,
                imeBottomDp = 160f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet768dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_768DP,
                viewportWidthDp = 768f,
                viewportHeightDp = 1024f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnTabletPortrait840dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_PORTRAIT_840DP,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_1024DP,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1280dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_1280DP,
                viewportWidthDp = 1280f,
                viewportHeightDp = 800f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnRtl360dp() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_RTL_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnRtlTablet1024dp() {
        RuntimeEnvironment.setQualifiers("ldrtl-w1024dp-h768dp-land")
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_RTL_TABLET_1024DP,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone320dpAtFontScale1_5x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FONT_SCALE_1_5X_320DP,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone320dpAtFontScale2_0x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FONT_SCALE_2_0X_320DP,
                viewportWidthDp = 320f,
                viewportHeightDp = 533f,
                fontScale = 2.0f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsAtFontScale1_5x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FONT_SCALE_1_5X_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsAtFontScale2_0x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FONT_SCALE_2_0X_360DP,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                fontScale = 2.0f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dpAtFontScale1_5x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FONT_SCALE_1_5X_TABLET_1024DP,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dpAtFontScale2_0x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FONT_SCALE_2_0X_TABLET_1024DP,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                fontScale = 2.0f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableBook600dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_BOOK_600DP,
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h900dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableBook600dpRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w600dp-h900dp-port")
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_BOOK_600DP_RTL,
                viewportWidthDp = 600f,
                viewportHeightDp = 900f,
                postureKind = DevicePostureKind.BOOK,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableTabletop600dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_TABLETOP_600DP,
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableTabletop600dpRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w600dp-h800dp-port")
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_TABLETOP_600DP_RTL,
                viewportWidthDp = 600f,
                viewportHeightDp = 800f,
                postureKind = DevicePostureKind.TABLETOP,
                layoutDirection = LayoutDirection.Rtl,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableBook840dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_BOOK_840DP,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.BOOK,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableBook840dpImeOpen() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_BOOK_840DP_IME_OPEN,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.BOOK,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableBook840dpAtFontScale1_5x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_1_5X,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableBook840dpAtFontScale2_0x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_BOOK_840DP_FONT_SCALE_2_0X,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.BOOK,
                fontScale = 2.0f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableTabletop840dp() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_TABLETOP_840DP,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.TABLETOP,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableTabletop840dpImeOpen() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_TABLETOP_840DP_IME_OPEN,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.TABLETOP,
                imeBottomDp = 280f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableTabletop840dpAtFontScale1_5x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_1_5X,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 1.5f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun allConcreteOverlaysPassLayoutInvariantsOnFoldableTabletop840dpAtFontScale2_0x() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_FOLDABLE_TABLETOP_840DP_FONT_SCALE_2_0X,
                viewportWidthDp = 840f,
                viewportHeightDp = 1200f,
                postureKind = DevicePostureKind.TABLETOP,
                fontScale = 2.0f,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone360dpLcarsPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP_PACK_LCARS,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutPack = LayoutPacks.LCARS,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone360dpWin95Pack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP_PACK_WIN95,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutPack = LayoutPacks.WIN95,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone360dpPipBoyPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP_PACK_PIP_BOY,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutPack = LayoutPacks.PIP_BOY,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone360dpTerminalPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP_PACK_TERMINAL,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutPack = LayoutPacks.TERMINAL,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone360dpOrbitalPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP_PACK_ORBITAL,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutPack = LayoutPacks.ORBITAL,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun allConcreteOverlaysPassLayoutInvariantsOnPhone360dpLiquidGlassPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_PHONE_360DP_PACK_LIQUID_GLASS,
                viewportWidthDp = 360f,
                viewportHeightDp = 800f,
                layoutPack = LayoutPacks.LIQUID_GLASS,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dpLcarsPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_1024DP_PACK_LCARS,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutPack = LayoutPacks.LCARS,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dpWin95Pack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_1024DP_PACK_WIN95,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutPack = LayoutPacks.WIN95,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dpPipBoyPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_1024DP_PACK_PIP_BOY,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutPack = LayoutPacks.PIP_BOY,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dpTerminalPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_1024DP_PACK_TERMINAL,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutPack = LayoutPacks.TERMINAL,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dpOrbitalPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_1024DP_PACK_ORBITAL,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutPack = LayoutPacks.ORBITAL,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allConcreteOverlaysPassLayoutInvariantsOnTablet1024dpLiquidGlassPack() {
        assertAllConcreteOverlaysPassInvariants(
            OverlayMatrixConfig(
                name = OverlayFormFactorMatrixSpec.CONFIG_TABLET_1024DP_PACK_LIQUID_GLASS,
                viewportWidthDp = 1024f,
                viewportHeightDp = 768f,
                layoutPack = LayoutPacks.LIQUID_GLASS,
            ),
        )
    }
}
