package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies that start-edge `navigationBars` and `displayCutout` insets are consumed once across
 * all 21 `NavChrome` shells in wide landscape (`1024x768dp`) and compact-height landscape
 * (`640x360dp`), while non-rail wide layouts (tall wide `Win95ClassicShell` and
 * `DesktopWorkspaceShell`) preserve their start-edge safe-area insets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
class StartRailInsetConsumptionAllShellsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun packFor(chrome: NavChrome): LayoutPack = LayoutPacks.ALL.first { it.navChrome == chrome }

    private fun dispatchStartInsets(
        view: View,
        navBarStartDp: Dp = 0.dp,
        cutoutStartDp: Dp = 0.dp,
    ) {
        val density = view.resources.displayMetrics.density
        val navStartPx = (navBarStartDp.value * density).toInt()
        val cutoutStartPx = (cutoutStartDp.value * density).toInt()
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(navStartPx, 0, 0, 0))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(cutoutStartPx, 0, 0, 0))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Composable
    private fun makeState(
        pack: LayoutPack,
        isWide: Boolean,
        isCompactHeight: Boolean,
        viewportWidthDp: Dp,
        isDesktopMode: Boolean = false,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        desktopChrome = DesktopChromeState(enabled = isDesktopMode),
        splitMode = if (isDesktopMode) SplitCockpitMode.DESKTOP_FLOATERS else SplitCockpitMode.NONE,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.CHAT,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
    )

    private fun headerLeftOrNull(): Dp? {
        val nodes = composeRule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_header_title_slot"),
        ).fetchSemanticsNodes()
        if (nodes.isEmpty()) return null
        return composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot().left
    }

    @Test
    fun all21Shells_wideLandscape1024x768_consumeStartInsetOnceWithoutDuplicateGutter() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())
        var observedOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        var observedOverlayStartDp by mutableStateOf(0.dp)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                        ),
                    ) {
                        val layoutDirection = LocalLayoutDirection.current
                        val overlay = LocalShellOverlayInsets.current
                        observedOverlayInsets = overlay
                        observedOverlayStartDp = overlay.calculateStartPadding(layoutDirection)
                        Box(Modifier.fillMaxSize().testTag("start_inset_test_content"))
                    }
                }
            }
        }

        val violations = mutableListOf<String>()
        val insetSources = listOf(
            "navigationBars" to (START_INSET_DP to 0.dp),
            "displayCutout" to (0.dp to START_INSET_DP),
        )

        for (chrome in allChromes) {
            composeRule.runOnUiThread {
                activeChrome = chrome
                dispatchStartInsets(hostView, navBarStartDp = 0.dp, cutoutStartDp = 0.dp)
            }
            composeRule.waitForIdle()

            val baseContentLeft = composeRule
                .onNodeWithTag("start_inset_test_content")
                .getUnclippedBoundsInRoot()
                .left
            val baseHeaderLeft = headerLeftOrNull()
            val baseLiquidRailLeft = if (chrome == NavChrome.LIQUID_GLASS) {
                composeRule.onNodeWithTag("shell_liquid_glass_rail").getUnclippedBoundsInRoot().left
            } else {
                0.dp
            }
            val baseLiquidOverlayStart = observedOverlayStartDp
            val baseM3TabBounds = if (chrome == NavChrome.M3_EXPRESSIVE) {
                composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot()
            } else {
                null
            }
            val baseM3RailRight = if (chrome == NavChrome.M3_EXPRESSIVE) {
                composeRule.onNodeWithTag("shell_m3_expressive_rail").getUnclippedBoundsInRoot().right
            } else {
                null
            }

            if (chrome == NavChrome.WIN95_CLASSIC) {
                if (baseContentLeft > 1.dp) {
                    violations += "$chrome (wide): expected no start rail (baseContentLeft <= 1.dp), got $baseContentLeft"
                }
            } else if (chrome != NavChrome.LIQUID_GLASS) {
                if (baseContentLeft <= 1.dp) {
                    violations += "$chrome (wide): expected start rail (baseContentLeft > 1.dp), got $baseContentLeft"
                }
            }

            for ((label, insetPair) in insetSources) {
                composeRule.runOnUiThread {
                    dispatchStartInsets(
                        hostView,
                        navBarStartDp = insetPair.first,
                        cutoutStartDp = insetPair.second,
                    )
                }
                composeRule.waitForIdle()

                val insetContentLeft = composeRule
                    .onNodeWithTag("start_inset_test_content")
                    .getUnclippedBoundsInRoot()
                    .left
                val insetHeaderLeft = headerLeftOrNull()

                if (chrome == NavChrome.LIQUID_GLASS) {
                    val insetRailLeft = composeRule
                        .onNodeWithTag("shell_liquid_glass_rail")
                        .getUnclippedBoundsInRoot()
                        .left
                    val railDelta = insetRailLeft - baseLiquidRailLeft
                    val overlayDelta = observedOverlayStartDp - baseLiquidOverlayStart
                    if (insetContentLeft > 1.dp) {
                        violations += "$chrome (wide/$label): expected full-bleed content left <= 1.dp, got $insetContentLeft"
                    }
                    if (railDelta !in SINGLE_INSET_RANGE) {
                        violations += "$chrome (wide/$label): expected floating rail start shift in $SINGLE_INSET_RANGE, got $railDelta"
                    }
                    if (overlayDelta !in SINGLE_INSET_RANGE) {
                        violations += "$chrome (wide/$label): expected LocalShellOverlayInsets start shift in $SINGLE_INSET_RANGE, got $overlayDelta (overlay=$observedOverlayInsets)"
                    }
                } else if (chrome == NavChrome.M3_EXPRESSIVE) {
                    val railRight = composeRule
                        .onNodeWithTag("shell_m3_expressive_rail")
                        .getUnclippedBoundsInRoot()
                        .right
                    val contentDelta = insetContentLeft - baseContentLeft
                    val gutterFromRail = insetContentLeft - railRight
                    // The edge-to-edge rail surface grows by the start inset, while its
                    // inner adaptive width stays unchanged. Content shifts once, not twice.
                    val railRightDelta = railRight - checkNotNull(baseM3RailRight)
                    val baseTab = checkNotNull(baseM3TabBounds)
                    val insetTab = composeRule
                        .onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
                        .getUnclippedBoundsInRoot()
                    val tabStartDelta = insetTab.left - baseTab.left
                    val tabWidthDelta = (insetTab.right - insetTab.left) - (baseTab.right - baseTab.left)
                    if (railRightDelta !in SINGLE_INSET_RANGE ||
                        contentDelta !in SINGLE_INSET_RANGE ||
                        gutterFromRail !in (-2).dp..2.dp
                    ) {
                        violations += "$chrome (wide/$label): expected content flush beside rail shifted exactly once " +
                            "(railDelta=$railRightDelta, contentDelta=$contentDelta, gutter=$gutterFromRail)"
                    }
                    if (tabStartDelta !in SINGLE_INSET_RANGE || tabWidthDelta !in ZERO_DELTA_RANGE) {
                        violations += "$chrome (wide/$label): expected rail tab to shift once with unchanged width " +
                            "(startDelta=$tabStartDelta, widthDelta=$tabWidthDelta)"
                    }
                    if (baseHeaderLeft != null && insetHeaderLeft != null) {
                        val headerDelta = insetHeaderLeft - baseHeaderLeft
                        if (headerDelta !in SINGLE_INSET_RANGE) {
                            violations += "$chrome (wide/$label): expected header start shift exactly once " +
                                "(delta=$headerDelta, base=$baseHeaderLeft, inset=$insetHeaderLeft)"
                        }
                    }
                } else {
                    val contentDelta = insetContentLeft - baseContentLeft
                    if (contentDelta !in SINGLE_INSET_RANGE) {
                        violations += "$chrome (wide/$label): expected content start shift in $SINGLE_INSET_RANGE (single 40dp inset, no double-count), " +
                            "got $contentDelta (base=$baseContentLeft, inset=$insetContentLeft)"
                    }
                    if (baseHeaderLeft != null && insetHeaderLeft != null) {
                        val headerDelta = insetHeaderLeft - baseHeaderLeft
                        if (headerDelta !in SINGLE_INSET_RANGE) {
                            violations += "$chrome (wide/$label): expected header start shift in $SINGLE_INSET_RANGE (single 40dp inset, no double-count), " +
                                "got $headerDelta (base=$baseHeaderLeft, inset=$insetHeaderLeft)"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Wide landscape 1024x768dp start-inset violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun all21Shells_compactHeight640x360_consumeStartInsetOnceWithoutDuplicateGutter() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())
        var observedOverlayStartDp by mutableStateOf(0.dp)
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = false,
                            isCompactHeight = true,
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        val layoutDirection = LocalLayoutDirection.current
                        observedOverlayStartDp = LocalShellOverlayInsets.current.calculateStartPadding(layoutDirection)
                        Box(Modifier.fillMaxSize().testTag("compact_start_inset_content"))
                    }
                }
            }
        }

        val violations = mutableListOf<String>()
        val insetSources = listOf(
            "navigationBars" to (START_INSET_DP to 0.dp),
            "displayCutout" to (0.dp to START_INSET_DP),
        )

        for (chrome in allChromes) {
            composeRule.runOnUiThread {
                activeChrome = chrome
                dispatchStartInsets(hostView, navBarStartDp = 0.dp, cutoutStartDp = 0.dp)
            }
            composeRule.waitForIdle()

            if (chrome == NavChrome.WIN95_CLASSIC) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_win95_compact_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isEmpty()) {
                    violations += "$chrome (compact): expected shell_win95_compact_rail to be rendered"
                }
            }

            val baseContentLeft = composeRule
                .onNodeWithTag("compact_start_inset_content")
                .getUnclippedBoundsInRoot()
                .left
            val baseHeaderLeft = headerLeftOrNull()
            val baseLiquidRailLeft = if (chrome == NavChrome.LIQUID_GLASS) {
                composeRule.onNodeWithTag("shell_liquid_glass_rail").getUnclippedBoundsInRoot().left
            } else {
                0.dp
            }
            val baseLiquidOverlayStart = observedOverlayStartDp
            val baseM3TabBounds = if (chrome == NavChrome.M3_EXPRESSIVE) {
                composeRule.onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}").getUnclippedBoundsInRoot()
            } else {
                null
            }
            val baseM3RailRight = if (chrome == NavChrome.M3_EXPRESSIVE) {
                composeRule.onNodeWithTag("shell_m3_expressive_rail").getUnclippedBoundsInRoot().right
            } else {
                null
            }

            if (chrome != NavChrome.LIQUID_GLASS && baseContentLeft <= 1.dp) {
                violations += "$chrome (compact): expected start rail (baseContentLeft > 1.dp), got $baseContentLeft"
            }

            for ((label, insetPair) in insetSources) {
                composeRule.runOnUiThread {
                    dispatchStartInsets(
                        hostView,
                        navBarStartDp = insetPair.first,
                        cutoutStartDp = insetPair.second,
                    )
                }
                composeRule.waitForIdle()

                val insetContentLeft = composeRule
                    .onNodeWithTag("compact_start_inset_content")
                    .getUnclippedBoundsInRoot()
                    .left
                val insetHeaderLeft = headerLeftOrNull()

                if (chrome == NavChrome.LIQUID_GLASS) {
                    val insetRailLeft = composeRule
                        .onNodeWithTag("shell_liquid_glass_rail")
                        .getUnclippedBoundsInRoot()
                        .left
                    val railDelta = insetRailLeft - baseLiquidRailLeft
                    val overlayDelta = observedOverlayStartDp - baseLiquidOverlayStart
                    if (insetContentLeft > 1.dp) {
                        violations += "$chrome (compact/$label): expected full-bleed content left <= 1.dp, got $insetContentLeft"
                    }
                    if (railDelta !in SINGLE_INSET_RANGE) {
                        violations += "$chrome (compact/$label): expected floating rail start shift in $SINGLE_INSET_RANGE, got $railDelta"
                    }
                    if (overlayDelta !in SINGLE_INSET_RANGE) {
                        violations += "$chrome (compact/$label): expected LocalShellOverlayInsets start shift in $SINGLE_INSET_RANGE, got $overlayDelta"
                    }
                } else if (chrome == NavChrome.M3_EXPRESSIVE) {
                    val railRight = composeRule
                        .onNodeWithTag("shell_m3_expressive_rail")
                        .getUnclippedBoundsInRoot()
                        .right
                    val contentDelta = insetContentLeft - baseContentLeft
                    val gutterFromRail = insetContentLeft - railRight
                    // The edge-to-edge rail surface grows by the start inset, while its
                    // inner adaptive width stays unchanged. Content shifts once, not twice.
                    val railRightDelta = railRight - checkNotNull(baseM3RailRight)
                    val baseTab = checkNotNull(baseM3TabBounds)
                    val insetTab = composeRule
                        .onNodeWithTag("nav_tab_${NavDestination.WORLD.testTagKey}")
                        .getUnclippedBoundsInRoot()
                    val tabStartDelta = insetTab.left - baseTab.left
                    val tabWidthDelta = (insetTab.right - insetTab.left) - (baseTab.right - baseTab.left)
                    if (railRightDelta !in SINGLE_INSET_RANGE ||
                        contentDelta !in SINGLE_INSET_RANGE ||
                        gutterFromRail !in (-2).dp..2.dp
                    ) {
                        violations += "$chrome (compact/$label): expected content flush beside rail shifted exactly once " +
                            "(railDelta=$railRightDelta, contentDelta=$contentDelta, gutter=$gutterFromRail)"
                    }
                    if (tabStartDelta !in SINGLE_INSET_RANGE || tabWidthDelta !in ZERO_DELTA_RANGE) {
                        violations += "$chrome (compact/$label): expected rail tab to shift once with unchanged width " +
                            "(startDelta=$tabStartDelta, widthDelta=$tabWidthDelta)"
                    }
                    if (baseHeaderLeft != null && insetHeaderLeft != null) {
                        val headerDelta = insetHeaderLeft - baseHeaderLeft
                        if (headerDelta !in SINGLE_INSET_RANGE) {
                            violations += "$chrome (compact/$label): expected header start shift exactly once " +
                                "(delta=$headerDelta, base=$baseHeaderLeft, inset=$insetHeaderLeft)"
                        }
                    }
                } else {
                    val contentDelta = insetContentLeft - baseContentLeft
                    if (contentDelta !in SINGLE_INSET_RANGE) {
                        violations += "$chrome (compact/$label): expected content start shift in $SINGLE_INSET_RANGE (single 40dp inset, no double-count), " +
                            "got $contentDelta (base=$baseContentLeft, inset=$insetContentLeft)"
                    }
                    if (baseHeaderLeft != null && insetHeaderLeft != null) {
                        val headerDelta = insetHeaderLeft - baseHeaderLeft
                        if (headerDelta !in SINGLE_INSET_RANGE) {
                            violations += "$chrome (compact/$label): expected header start shift in $SINGLE_INSET_RANGE (single 40dp inset, no double-count), " +
                                "got $headerDelta (base=$baseHeaderLeft, inset=$insetHeaderLeft)"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Compact-height 640x360dp start-inset violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun desktopWorkspaceShell_preservesStartSafeAreaInset() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val pack = LayoutPacks.ALL.first()
        val palette = Palettes.ALL.first()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopWorkspaceShell(
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = false,
                            viewportWidthDp = 1024.dp,
                            isDesktopMode = true,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("desktop_start_inset_content"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            dispatchStartInsets(hostView, navBarStartDp = 0.dp, cutoutStartDp = 0.dp)
        }
        composeRule.waitForIdle()

        val baseContentLeft = composeRule
            .onNodeWithTag("desktop_start_inset_content")
            .getUnclippedBoundsInRoot()
            .left
        assertTrue(
            "DesktopWorkspaceShell should have no start rail (baseContentLeft <= 1.dp), got $baseContentLeft",
            baseContentLeft <= 1.dp,
        )

        for ((label, insetPair) in listOf(
            "navigationBars" to (START_INSET_DP to 0.dp),
            "displayCutout" to (0.dp to START_INSET_DP),
        )) {
            composeRule.runOnUiThread {
                dispatchStartInsets(
                    hostView,
                    navBarStartDp = insetPair.first,
                    cutoutStartDp = insetPair.second,
                )
            }
            composeRule.waitForIdle()

            val insetContentLeft = composeRule
                .onNodeWithTag("desktop_start_inset_content")
                .getUnclippedBoundsInRoot()
                .left
            val contentDelta = insetContentLeft - baseContentLeft
            assertTrue(
                "DesktopWorkspaceShell ($label) must preserve the 40.dp start safe-area inset " +
                    "(expected delta in $SINGLE_INSET_RANGE, got $contentDelta; base=$baseContentLeft, inset=$insetContentLeft)",
                contentDelta in SINGLE_INSET_RANGE,
            )
        }
    }

    private companion object {
        val START_INSET_DP = 40.dp
        val SINGLE_INSET_RANGE = 38.dp..44.dp
        val ZERO_DELTA_RANGE = (-1).dp..1.dp
    }
}
