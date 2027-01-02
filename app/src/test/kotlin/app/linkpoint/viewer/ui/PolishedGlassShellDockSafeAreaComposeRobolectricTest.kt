package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishedGlassShellDockSafeAreaComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val polishedPack = LayoutPacks.ALL.first { it.navChrome == NavChrome.BOTTOM_DOCK }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean = false,
        viewportWidthDp: Dp = 411.dp,
        selected: NavDestination = NavDestination.WORLD,
        snack: SnackbarHostState = remember { SnackbarHostState() },
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = false,
        viewportWidthDp = viewportWidthDp,
        snack = snack,
        host = testHost(),
        destinationBadges = emptyMap(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        compactItems = NavDestination.COMPACT_ITEMS,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(polishedPack.key),
        subscreenHeader = null,
    )

    private fun dispatchInsets(
        view: View,
        statusTop: Int = 0,
        navBottom: Int = 0,
        cutoutLeft: Int = 0,
        cutoutTop: Int = 0,
        cutoutRight: Int = 0,
        cutoutBottom: Int = 0,
    ) {
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, statusTop, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, navBottom))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(cutoutLeft, cutoutTop, cutoutRight, cutoutBottom),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    @Test
    fun compactNonZeroNavBottomAnchorsDockFlushToBottomWithHorizontalCutoutAndTabClearance() {
        val viewportWidth = 411.dp
        val viewportHeight = 800.dp
        lateinit var hostView: View
        var measuredInsets = PaddingValues(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                Box(
                    modifier = Modifier
                        .size(width = viewportWidth, height = viewportHeight)
                        .testTag("polished_root_viewport"),
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeState(
                            isWide = false,
                            viewportWidthDp = viewportWidth,
                            selected = NavDestination.WORLD,
                        ),
                    ) {
                        measuredInsets = LocalShellOverlayInsets.current
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density
        val statusTopDp = 28f
        val navBottomDp = 48f
        val cutoutRightDp = 20f

        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTop = (statusTopDp * density).toInt(),
                navBottom = (navBottomDp * density).toInt(),
                cutoutRight = (cutoutRightDp * density).toInt(),
            )
        }
        composeRule.waitForIdle()

        val rootBounds = composeRule.onNodeWithTag("polished_root_viewport").getUnclippedBoundsInRoot()
        val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()

        val bottomOverlayDp = measuredInsets.calculateBottomPadding().value
        assertTrue(
            "Bottom overlay inset ($bottomOverlayDp) must include navBottom ($navBottomDp)",
            bottomOverlayDp > navBottomDp,
        )
        assertEquals(
            "Polished dock bottom must sit flush with root viewport bottom when navBottom is non-zero",
            rootBounds.bottom.value,
            dockBounds.bottom.value,
            1.5f,
        )
        assertEquals(
            "Polished dock start edge must preserve 8dp outer margin",
            rootBounds.left.value + 8f,
            dockBounds.left.value,
            1.5f,
        )
        assertEquals(
            "Polished dock right edge must clear right-edge display cutout plus 8dp outer margin",
            rootBounds.right.value - cutoutRightDp - 8f,
            dockBounds.right.value,
            1.5f,
        )
        for (dest in NavDestination.COMPACT_ITEMS) {
            val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
            assertTrue(
                "Tab ${dest.testTagKey} bottom (${tabBounds.bottom}) must stay above ${navBottomDp}dp navBottom inset",
                tabBounds.bottom.value <= rootBounds.bottom.value - navBottomDp + 1.5f,
            )
            assertTrue(
                "Tab ${dest.testTagKey} height (${tabBounds.height}) must remain >= 48dp",
                tabBounds.height.value >= 48f - 0.5f,
            )
        }
    }

    @Test
    fun bookPosturePolishedDockExtendsBehindNavBarAndOmitsTrailingCutoutInset() {
        RuntimeEnvironment.setQualifiers("w640dp-h600dp-land")
        val viewportWidth = 640.dp
        val viewportHeight = 600.dp
        val hingeHalfWidthDp = 8f
        val hingeLeftDp = viewportWidth.value / 2f - hingeHalfWidthDp
        val hingeRightDp = viewportWidth.value / 2f + hingeHalfWidthDp
        val navBottomDp = 48f
        val cutoutLeftDp = 20f
        val cutoutRightDp = 20f
        lateinit var hostView: View
        var directionState by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
                hingeBoundsPx = HingeBoundsPx(
                    left = with(density) { hingeLeftDp.dp.roundToPx() },
                    top = 0,
                    right = with(density) { hingeRightDp.dp.roundToPx() },
                    bottom = with(density) { viewportHeight.roundToPx() },
                ),
            )
            CompositionLocalProvider(
                LocalWindowPosture provides bookPosture,
                LocalLayoutDirection provides directionState,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = polishedPack) {
                    Box(
                        modifier = Modifier
                            .size(width = viewportWidth, height = viewportHeight)
                            .testTag("polished_book_root_viewport"),
                    ) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeState(
                                isWide = false,
                                viewportWidthDp = viewportWidth,
                                selected = NavDestination.WORLD,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val density = hostView.resources.displayMetrics.density

        for (layoutDirection in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            directionState = layoutDirection
            composeRule.runOnUiThread {
                dispatchInsets(
                    view = hostView,
                    statusTop = (24f * density).toInt(),
                    navBottom = (navBottomDp * density).toInt(),
                    cutoutLeft = if (layoutDirection == LayoutDirection.Rtl) (cutoutLeftDp * density).toInt() else 0,
                    cutoutRight = if (layoutDirection == LayoutDirection.Ltr) (cutoutRightDp * density).toInt() else 0,
                )
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onNodeWithTag("polished_book_root_viewport").getUnclippedBoundsInRoot()
            val dockBounds = composeRule.onNodeWithTag("shell_polished_dock").getUnclippedBoundsInRoot()

            assertEquals(
                "BOOK ($layoutDirection) Polished dock bottom must sit flush with viewport bottom when navBottom=$navBottomDp",
                rootBounds.bottom.value,
                dockBounds.bottom.value,
                1.5f,
            )
            if (layoutDirection == LayoutDirection.Ltr) {
                assertEquals(
                    "LTR BOOK Polished dock left must preserve 8dp outer margin",
                    rootBounds.left.value + 8f,
                    dockBounds.left.value,
                    1.5f,
                )
                assertEquals(
                    "LTR BOOK Polished dock right must clamp to leading pane ($hingeLeftDp) - 8dp margin without trailing cutout inset",
                    hingeLeftDp - 8f,
                    dockBounds.right.value,
                    1.5f,
                )
            } else {
                assertEquals(
                    "RTL BOOK Polished dock right must preserve 8dp outer margin",
                    rootBounds.right.value - 8f,
                    dockBounds.right.value,
                    1.5f,
                )
                assertEquals(
                    "RTL BOOK Polished dock left must clamp to leading pane ($hingeRightDp) + 8dp margin without trailing cutout inset",
                    hingeRightDp + 8f,
                    dockBounds.left.value,
                    1.5f,
                )
            }
            for (dest in NavDestination.COMPACT_ITEMS) {
                val tabBounds = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}").getUnclippedBoundsInRoot()
                assertTrue(
                    "BOOK ($layoutDirection) tab ${dest.testTagKey} bottom (${tabBounds.bottom}) must stay above ${navBottomDp}dp navBottom",
                    tabBounds.bottom.value <= rootBounds.bottom.value - navBottomDp + 1.5f,
                )
                assertTrue(
                    "BOOK ($layoutDirection) tab ${dest.testTagKey} height (${tabBounds.height}) must remain >= 48dp",
                    tabBounds.height.value >= 48f - 0.5f,
                )
            }
        }
    }
}
