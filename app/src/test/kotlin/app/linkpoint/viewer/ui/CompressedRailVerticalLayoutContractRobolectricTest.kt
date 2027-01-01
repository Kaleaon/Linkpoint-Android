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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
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
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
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
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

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

    private val sharedRailBadgeChromes: List<NavChrome> = listOf(
        NavChrome.BOTTOM_DOCK,
        NavChrome.FRUTIGER_AERO,
        NavChrome.MAC_AQUA,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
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
        // Production wide rails default to the six-slot PRIMARY_ITEMS slice; these
        // geometry suites exercise the full 12-destination rail, so pin it explicitly.
        navLayout = NavigationLayoutProjection(wideItems = NavDestination.ALL_ITEMS),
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

    @Test
    fun sharedRailShells_centerBadgedIconGlyphsAndKeepBadgesInsideTabBoundsInLtrAndRtl() {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val viewportWidth = 1024.dp
        val viewportHeight = 768.dp
        var activeChrome by mutableStateOf(sharedRailBadgeChromes.first())
        var activeLayoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(LocalLayoutDirection provides activeLayoutDirection) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(pack = pack, viewportWidthDp = viewportWidth),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("shared_rail_badge_contract_content"))
                        }
                    }
                }
            }
        }

        val violations = mutableListOf<String>()
        val badgedDestinations = listOf(NavDestination.CHAT, NavDestination.FRIENDS)

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            for (chrome in sharedRailBadgeChromes) {
                composeRule.runOnUiThread {
                    activeLayoutDirection = direction
                    activeChrome = chrome
                }
                composeRule.waitForIdle()

                val unbadgedGlyphBounds = composeRule
                    .onNodeWithTag("nav_tab_icon_glyph_${NavDestination.WORLD.testTagKey}", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val unbadgedGlyphCenterX = (unbadgedGlyphBounds.left.value + unbadgedGlyphBounds.right.value) / 2f

                for (dest in badgedDestinations) {
                    val key = dest.testTagKey
                    val ctx = "$chrome/$direction[$key]"
                    val tabBounds = composeRule
                        .onNodeWithTag("nav_tab_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    val iconBounds = composeRule
                        .onNodeWithTag("nav_tab_icon_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    val glyphBounds = composeRule
                        .onNodeWithTag("nav_tab_icon_glyph_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    val badgeBounds = composeRule
                        .onNodeWithTag("nav_tab_badge_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    val labelBounds = composeRule
                        .onNodeWithTag("nav_tab_label_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()

                    if (iconBounds.left < tabBounds.left - 0.5.dp ||
                        iconBounds.right > tabBounds.right + 0.5.dp ||
                        iconBounds.top < tabBounds.top - 0.5.dp ||
                        iconBounds.bottom > tabBounds.bottom + 0.5.dp
                    ) {
                        violations += "$ctx: icon container ($iconBounds) clips outside tab ($tabBounds)"
                    }
                    if (glyphBounds.left < tabBounds.left - 0.5.dp ||
                        glyphBounds.right > tabBounds.right + 0.5.dp ||
                        glyphBounds.top < tabBounds.top - 0.5.dp ||
                        glyphBounds.bottom > tabBounds.bottom + 0.5.dp
                    ) {
                        violations += "$ctx: icon glyph ($glyphBounds) clips outside tab ($tabBounds)"
                    }
                    if (badgeBounds.left < tabBounds.left - 0.5.dp ||
                        badgeBounds.right > tabBounds.right + 0.5.dp ||
                        badgeBounds.top < tabBounds.top - 0.5.dp ||
                        badgeBounds.bottom > tabBounds.bottom + 0.5.dp
                    ) {
                        violations += "$ctx: badge ($badgeBounds) clips outside tab ($tabBounds)"
                    }
                    if (badgeBounds.bottom > labelBounds.top + 1.dp) {
                        violations += "$ctx: badge bottom (${badgeBounds.bottom}) overlaps label top (${labelBounds.top})"
                    }

                    val glyphCenterX = (glyphBounds.left.value + glyphBounds.right.value) / 2f
                    if (abs(glyphCenterX - unbadgedGlyphCenterX) > 1.0f) {
                        violations += "$ctx: badged glyph center ($glyphCenterX) drifted from unbadged center ($unbadgedGlyphCenterX)"
                    }

                    if (chrome == NavChrome.STARGATE_COMMAND) {
                        val chevronBounds = composeRule
                            .onNodeWithTag("stargate_chevron_lock_$key", useUnmergedTree = true)
                            .getUnclippedBoundsInRoot()
                        if (chevronBounds.left < tabBounds.left - 0.5.dp ||
                            chevronBounds.right > tabBounds.right + 0.5.dp ||
                            chevronBounds.top < tabBounds.top - 0.5.dp ||
                            chevronBounds.bottom > tabBounds.bottom + 0.5.dp
                        ) {
                            violations += "$ctx: StargateChevronLockBar ($chevronBounds) clips outside tab ($tabBounds)"
                        }
                        if (chevronBounds.bottom > glyphBounds.top + 0.5.dp) {
                            violations += "$ctx: StargateChevronLockBar bottom (${chevronBounds.bottom}) overlaps icon glyph top (${glyphBounds.top})"
                        }
                        if (chevronBounds.bottom > badgeBounds.top + 0.5.dp) {
                            violations += "$ctx: StargateChevronLockBar bottom (${chevronBounds.bottom}) overlaps badge top (${badgeBounds.top})"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Shared rail badge geometry violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun verticalStackShellsAt1_5xStandardAndLargeType_neverClipBadgedIconsLabelsOrChrome() {
        val host = testApp().host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val targetChromes = listOf(
            NavChrome.MAC_AQUA,
            NavChrome.STARGATE_COMMAND,
            NavChrome.BOTTOM_DOCK,
            NavChrome.COMPACT_DOCK,
            NavChrome.M3_EXPRESSIVE,
            NavChrome.SWISS_GRID,
            NavChrome.BRUTALIST,
            NavChrome.SKEUOMORPH,
            NavChrome.PSP_XMB,
            NavChrome.FRUTIGER_AERO,
            NavChrome.WINAMP_CLASSIC,
            NavChrome.PIP_BOY,
            NavChrome.LEFT_RAIL,
            NavChrome.CYBERPUNK,
            NavChrome.ORBITAL_HUD,
            NavChrome.LIQUID_GLASS,
        )
        val viewportWidth = 1024.dp
        val viewportHeight = 768.dp
        var activeChrome by mutableStateOf(targetChromes.first())
        var largeTypeEnabled by mutableStateOf(false)
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = pack,
                    largeTypeEnabled = largeTypeEnabled,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(pack = pack, viewportWidthDp = viewportWidth).copy(
                                selectedDestination = selectedDestination,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("large_type_rail_contract_content"))
                        }
                    }
                }
            }
        }

        val violations = mutableListOf<String>()

        for (isLargeType in listOf(false, true)) {
            for (chrome in targetChromes) {
                composeRule.runOnUiThread {
                    largeTypeEnabled = isLargeType
                    activeChrome = chrome
                    selectedDestination = NavDestination.CHAT
                }
                composeRule.waitForIdle()

                val modeLabel = if (isLargeType) "LargeType" else "Standard"
                val key = NavDestination.CHAT.testTagKey
                val ctx = "$chrome/$modeLabel@1.5x[$key]"

                val tabBounds = composeRule
                    .onNodeWithTag("nav_tab_$key", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val badgeBounds = composeRule
                    .onNodeWithTag("nav_tab_badge_$key", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val glyphBounds = composeRule
                    .onNodeWithTag("nav_tab_icon_glyph_$key", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()

                if (badgeBounds.top < tabBounds.top - 0.5.dp || badgeBounds.bottom > tabBounds.bottom + 0.5.dp) {
                    violations += "$ctx: badge ($badgeBounds) clips vertically outside tab ($tabBounds)"
                }
                if (glyphBounds.top < tabBounds.top - 0.5.dp || glyphBounds.bottom > tabBounds.bottom + 0.5.dp) {
                    violations += "$ctx: icon glyph ($glyphBounds) clips vertically outside tab ($tabBounds)"
                }

                // Shells using ShellVerticalRailItemContent/Column expose nav_tab_icon_* and nav_tab_label_*.
                val hasIconContainerTag = chrome != NavChrome.ORBITAL_HUD && chrome != NavChrome.LIQUID_GLASS
                if (hasIconContainerTag) {
                    val iconBounds = composeRule
                        .onNodeWithTag("nav_tab_icon_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    val labelBounds = composeRule
                        .onNodeWithTag("nav_tab_label_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()

                    if (iconBounds.top < tabBounds.top - 0.5.dp || iconBounds.bottom > tabBounds.bottom + 0.5.dp) {
                        violations += "$ctx: ShellBadgedTabIcon ($iconBounds) clips vertically outside tab ($tabBounds)"
                    }
                    if (labelBounds.top < tabBounds.top - 0.5.dp || labelBounds.bottom > tabBounds.bottom + 0.5.dp) {
                        violations += "$ctx: label ($labelBounds) clips vertically outside tab ($tabBounds)"
                    }
                    if (iconBounds.bottom > labelBounds.top + 1.dp) {
                        violations += "$ctx: icon bottom (${iconBounds.bottom}) overlaps label top (${labelBounds.top})"
                    }
                }

                if (chrome == NavChrome.MAC_AQUA) {
                    val dotBounds = composeRule
                        .onNodeWithTag("mac_aqua_active_dot_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    if (dotBounds.top < tabBounds.top - 0.5.dp || dotBounds.bottom > tabBounds.bottom + 0.5.dp) {
                        violations += "$ctx: MacAqua active dot ($dotBounds) clips vertically outside tab ($tabBounds)"
                    }
                }
                if (chrome == NavChrome.STARGATE_COMMAND) {
                    val chevronBounds = composeRule
                        .onNodeWithTag("stargate_chevron_lock_$key", useUnmergedTree = true)
                        .getUnclippedBoundsInRoot()
                    if (chevronBounds.top < tabBounds.top - 0.5.dp || chevronBounds.bottom > tabBounds.bottom + 0.5.dp) {
                        violations += "$ctx: StargateChevronLockBar ($chevronBounds) clips vertically outside tab ($tabBounds)"
                    }
                }
            }
        }

        assertTrue(
            "1.5x Standard/LargeType vertical clipping violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}
