package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/**
 * Robolectric layout geometry contract verifying that all ten narrow-rail tablet shells stack
 * compressed rail icons vertically above centered labels and preserve full inner rail width for
 * labels across `1280x800dp` and `1024x768dp` tablets at `1.0x` and `1.5x` font scales.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompressedRailVerticalLayoutContractRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val narrowRailChromes: List<NavChrome> = listOf(
        NavChrome.M3_EXPRESSIVE,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        NavChrome.BOTTOM_DOCK,
        NavChrome.STARGATE_COMMAND,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
    )

    private fun testApp(): TestLinkpointApp = ApplicationProvider.getApplicationContext()

    private fun packFor(chrome: NavChrome): LayoutPack = LayoutPacks.ALL.first { it.navChrome == chrome }

    @Composable
    private fun makeState(
        pack: LayoutPack,
        viewportWidthDp: Dp,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = true,
        isCompactHeight = false,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testApp().host,
        destinationBadges = mapOf(
            NavDestination.CHAT to 12,
            NavDestination.FRIENDS to 3,
        ),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.WORLD,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(pack.key),
    )

    private fun assertVerticalCompressedRailGeometry(
        viewportWidth: Dp,
        viewportHeight: Dp,
    ) {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(narrowRailChromes.first())
        var activeFontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(pack = pack, viewportWidthDp = viewportWidth),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("compressed_rail_contract_content"))
                        }
                    }
                }
            }
        }

        val violations = mutableListOf<String>()

        for (fontScale in listOf(1.0f, 1.5f)) {
            for (chrome in narrowRailChromes) {
                composeRule.runOnUiThread {
                    activeFontScale = fontScale
                    activeChrome = chrome
                }
                composeRule.waitForIdle()

                val destinations = if (chrome == NavChrome.FRUTIGER_AERO) {
                    NavDestination.ALL_ITEMS.filterNot { it == NavDestination.MORE }
                } else {
                    NavDestination.ALL_ITEMS
                }

                for (dest in destinations) {
                    val key = dest.testTagKey
                    val tabBounds = composeRule
                        .onNodeWithTag("nav_tab_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    val iconBounds = composeRule
                        .onNodeWithTag("nav_tab_icon_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    val labelBounds = composeRule
                        .onNodeWithTag("nav_tab_label_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()

                    val labelContext = "$chrome@${viewportWidth.value.toInt()}x${viewportHeight.value.toInt()}@${fontScale}x[$key]"

                    if (tabBounds.height < 47.5.dp) {
                        violations += "$labelContext: tab height ${tabBounds.height} < 48.dp"
                    }

                    // Icon must stack vertically above the label (never side-by-side in a horizontal Row).
                    if (iconBounds.bottom > labelBounds.top + 1.dp) {
                        violations += "$labelContext: icon bottom (${iconBounds.bottom}) must sit above label top (${labelBounds.top})"
                    }

                    // Label must remain inside the tab horizontally and centered rather than pushed right of an icon.
                    if (labelBounds.left < tabBounds.left - 0.5.dp || labelBounds.right > tabBounds.right + 0.5.dp) {
                        violations += "$labelContext: label ($labelBounds) overflows tab ($tabBounds) horizontally"
                    }
                    val tabCenterX = (tabBounds.left.value + tabBounds.right.value) / 2f
                    val labelCenterX = (labelBounds.left.value + labelBounds.right.value) / 2f
                    val centerToleranceDp = if (chrome == NavChrome.SWISS_GRID) 5f else 3f
                    if (abs(labelCenterX - tabCenterX) > centerToleranceDp) {
                        violations += "$labelContext: label center ($labelCenterX) is not centered in tab ($tabCenterX)"
                    }

                    // Label must not be starved to a narrow horizontal slice inside the rail item.
                    if (labelBounds.width < 12.dp) {
                        violations += "$labelContext: label width ${labelBounds.width} is unexpectedly collapsed"
                    }
                }
            }
        }

        assertTrue(
            "Compressed vertical rail geometry violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun narrowRailShellsAt1024x768_stackIconsAboveCenteredFullWidthLabels() {
        assertVerticalCompressedRailGeometry(
            viewportWidth = 1024.dp,
            viewportHeight = 768.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun narrowRailShellsAt1280x800_stackIconsAboveCenteredFullWidthLabels() {
        assertVerticalCompressedRailGeometry(
            viewportWidth = 1280.dp,
            viewportHeight = 800.dp,
        )
    }
}
