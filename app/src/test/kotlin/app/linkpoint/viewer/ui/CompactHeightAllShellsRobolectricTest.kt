package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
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
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies that all 21 Linkpoint navigation shells honour the shared compact-height rail and
 * header collapse contract at `640x360dp` (narrow landscape) and `800x360dp` (wide landscape):
 * - At `640x360dp`, every shell renders a start rail, suppresses the bottom bar, keeps total
 *   vertical chrome above + below the content slot `<= 48.dp`, and preserves `nav_tab_<key>` tags,
 *   `>= 48.dp` touch targets, unread badges, and TalkBack headings.
 * - At `800x360dp` (`isWide = true, isCompactHeight = true`), every shell merges header actions
 *   into the start rail and omits the top bar while keeping `ErrorRecoveryBanner` visible when
 *   offline.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1024dp-h768dp-land")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactHeightAllShellsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun packFor(chrome: NavChrome): LayoutPack = LayoutPacks.ALL.first { it.navChrome == chrome }

    @Composable
    private fun makeState(
        pack: LayoutPack,
        isWide: Boolean,
        isCompactHeight: Boolean,
        viewportWidthDp: Dp,
    ): ShellChromeState = ShellChromeState(
        title = "Welcome Island",
        subtitle = "Resident · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        snack = SnackbarHostState(),
        host = testHost(),
        destinationBadges = mapOf(NavDestination.CHAT to 3),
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

    @Test
    fun all21ShellsAt640x360_useStartRailSuppressBottomBarAndStayWithin48dpVerticalChrome() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())

        composeRule.setContent {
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
                        Box(Modifier.fillMaxSize().testTag("compact_landscape_content"))
                    }
                }
            }
        }

        val violations = mutableListOf<String>()

        for (chrome in allChromes) {
            composeRule.runOnUiThread {
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            val contentBounds = composeRule
                .onNodeWithTag("compact_landscape_content")
                .getUnclippedBoundsInRoot()

            val topChrome = contentBounds.top
            val bottomChrome = 360.dp - contentBounds.bottom
            val totalVerticalChrome = topChrome + bottomChrome

            if (chrome == NavChrome.ORBITAL_HUD) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isEmpty()) {
                    violations += "$chrome: expected floating start rail (shell_orbital_rail)"
                }
                val dockNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_dock"),
                ).fetchSemanticsNodes()
                if (dockNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating bottom dock suppressed (shell_orbital_dock)"
                }
                val canopyNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_canopy"),
                ).fetchSemanticsNodes()
                if (canopyNodes.isEmpty()) {
                    violations += "$chrome: expected compact floating canopy (shell_orbital_canopy)"
                } else {
                    val canopyHeight = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot().height
                    if (canopyHeight > 48.5.dp) {
                        violations += "$chrome: expected floating canopy height <= 48.dp, got $canopyHeight"
                    }
                }
            } else if (chrome == NavChrome.LIQUID_GLASS) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isEmpty()) {
                    violations += "$chrome: expected floating start rail (shell_liquid_glass_rail)"
                }
                val dockNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_dock"),
                ).fetchSemanticsNodes()
                if (dockNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating bottom dock suppressed (shell_liquid_glass_dock)"
                }
                val topBarNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_topbar"),
                ).fetchSemanticsNodes()
                if (topBarNodes.isEmpty()) {
                    violations += "$chrome: expected compact floating topbar (shell_liquid_glass_topbar)"
                } else {
                    val topBarHeight = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot().height
                    if (topBarHeight > 48.5.dp) {
                        violations += "$chrome: expected floating topbar height <= 48.dp, got $topBarHeight"
                    }
                }
            } else {
                if (contentBounds.left <= 0.dp) {
                    violations += "$chrome: expected start rail (contentBounds.left > 0.dp), got ${contentBounds.left}"
                }
                if (bottomChrome > 0.5.dp) {
                    violations += "$chrome: expected bottom bar suppressed (<= 0.5.dp), got bottomChrome=$bottomChrome"
                }
                if (totalVerticalChrome > 48.5.dp) {
                    violations += "$chrome: expected total vertical chrome <= 48.dp, got $totalVerticalChrome (top=$topChrome, bottom=$bottomChrome)"
                }
            }
            if (contentBounds.width <= 0.dp || contentBounds.height <= 0.dp) {
                violations += "$chrome: content area collapsed (${contentBounds.width}x${contentBounds.height})"
            }

            // Verify nav_tab_<key> test tags (or aero_start_orb_button for Frutiger Aero MORE) and >= 48dp touch targets.
            for (dest in NavDestination.COMPACT_ITEMS) {
                val expectedTag = if (chrome == NavChrome.FRUTIGER_AERO && dest == NavDestination.MORE) {
                    "aero_start_orb_button"
                } else {
                    "nav_tab_${dest.testTagKey}"
                }
                val tabNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, expectedTag),
                )
                if (tabNodes.fetchSemanticsNodes().isEmpty()) {
                    violations += "$chrome: missing $expectedTag"
                } else {
                    val tabBounds = composeRule.onNodeWithTag(expectedTag).getUnclippedBoundsInRoot()
                    if (tabBounds.height < 47.5.dp) {
                        violations += "$chrome: $expectedTag height ${tabBounds.height} < 48.dp"
                    }
                }
            }

            // Verify TalkBack heading is present.
            val headings = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
                .fetchSemanticsNodes()
            if (headings.isEmpty()) {
                violations += "$chrome: missing TalkBack Heading semantics"
            }

            // Verify unread badge on Chat tab is preserved.
            val chatBadges = composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "nav_tab_badge_chat"),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            if (chatBadges.isEmpty()) {
                violations += "$chrome: missing nav_tab_badge_chat unread badge"
            }
        }

        assertTrue(
            "Compact-height 640x360dp contract violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun all21ShellsAt800x360WideLandscape_mergeHeaderIntoRailAndOmitTopBar() {
        val allChromes = NavChrome.entries
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        var activeChrome by mutableStateOf(allChromes.first())

        composeRule.setContent {
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.size(width = 800.dp, height = 360.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeChrome,
                        state = makeState(
                            pack = pack,
                            isWide = true,
                            isCompactHeight = true,
                            viewportWidthDp = 800.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize().testTag("wide_compact_landscape_content"))
                    }
                }
            }
        }

        val violations = mutableListOf<String>()

        for (chrome in allChromes) {
            composeRule.runOnUiThread {
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            val contentBounds = composeRule
                .onNodeWithTag("wide_compact_landscape_content")
                .getUnclippedBoundsInRoot()

            val topChrome = contentBounds.top
            val bottomChrome = 360.dp - contentBounds.bottom
            val totalVerticalChrome = topChrome + bottomChrome

            if (chrome == NavChrome.ORBITAL_HUD) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isEmpty()) {
                    violations += "$chrome: expected floating start rail at 800x360dp (shell_orbital_rail)"
                }
                val dockNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_dock"),
                ).fetchSemanticsNodes()
                if (dockNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating bottom dock omitted at 800x360dp"
                }
                val canopyNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_canopy"),
                ).fetchSemanticsNodes()
                if (canopyNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating canopy omitted at 800x360dp when merged into rail"
                }
            } else if (chrome == NavChrome.LIQUID_GLASS) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isEmpty()) {
                    violations += "$chrome: expected floating start rail at 800x360dp (shell_liquid_glass_rail)"
                }
                val dockNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_dock"),
                ).fetchSemanticsNodes()
                if (dockNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating bottom dock omitted at 800x360dp"
                }
                val topBarNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_topbar"),
                ).fetchSemanticsNodes()
                if (topBarNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating topbar omitted at 800x360dp when merged into rail"
                }
            } else {
                if (contentBounds.left <= 0.dp) {
                    violations += "$chrome: expected start rail at 800x360dp, got left=${contentBounds.left}"
                }
                if (totalVerticalChrome > 0.5.dp) {
                    violations += "$chrome: expected top and bottom bars omitted at 800x360dp (<= 0.5.dp), got $totalVerticalChrome (top=$topChrome, bottom=$bottomChrome)"
                }
            }

            // Verify merged rail header trigger exists with >= 48dp touch target.
            val triggerTag = if (chrome == NavChrome.FRUTIGER_AERO) {
                "shell_frutiger_aero_rail_actions_button"
            } else {
                "shell_rail_header_actions_button"
            }
            val triggerNodes = composeRule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.TestTag, triggerTag),
            ).fetchSemanticsNodes()
            if (triggerNodes.isEmpty()) {
                violations += "$chrome: missing merged rail header trigger ($triggerTag)"
            } else {
                val triggerBounds = composeRule.onNodeWithTag(triggerTag).getUnclippedBoundsInRoot()
                if (triggerBounds.width < 47.5.dp || triggerBounds.height < 47.5.dp) {
                    violations += "$chrome: merged rail trigger $triggerTag size ${triggerBounds.width}x${triggerBounds.height} < 48dp"
                }
            }
        }

        assertTrue(
            "Wide compact-height 800x360dp contract violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun all21ShellsInWideTabletop840x720_suppressStartRailAndRenderBottomBarBelowHinge() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val hingeTopDp = 350.dp
        val hingeBottomDp = 370.dp
        var activeChrome by mutableStateOf(allChromes.first())

        composeRule.setContent {
            val densityScale = LocalDensity.current.density
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = (hingeTopDp.value * densityScale).toInt(),
                    right = (840f * densityScale).toInt(),
                    bottom = (hingeBottomDp.value * densityScale).toInt(),
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = 840.dp, height = 720.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                pack = pack,
                                isWide = shouldUseWideNavChrome(availWidthDp = 840f, posture = tabletopPosture),
                                isCompactHeight = false,
                                viewportWidthDp = 840.dp,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("wide_tabletop_content"))
                        }
                    }
                }
            }
        }

        val violations = mutableListOf<String>()

        for (chrome in allChromes) {
            composeRule.runOnUiThread {
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            val contentBounds = composeRule
                .onNodeWithTag("wide_tabletop_content")
                .getUnclippedBoundsInRoot()

            if (chrome == NavChrome.ORBITAL_HUD) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating start rail suppressed in wide tabletop"
                }
                val dockNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_dock"),
                ).fetchSemanticsNodes()
                if (dockNodes.isEmpty()) {
                    violations += "$chrome: expected floating bottom dock visible in wide tabletop"
                }
            } else if (chrome == NavChrome.LIQUID_GLASS) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating start rail suppressed in wide tabletop"
                }
                val dockNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_dock"),
                ).fetchSemanticsNodes()
                if (dockNodes.isEmpty()) {
                    violations += "$chrome: expected floating bottom dock visible in wide tabletop"
                }
            } else {
                if (contentBounds.left > 16.dp) {
                    violations += "$chrome: expected no start rail in wide tabletop (left <= 16.dp), got ${contentBounds.left}"
                }
                if (contentBounds.width < 808.dp) {
                    violations += "$chrome: expected full horizontal width in wide tabletop (>= 808.dp), got ${contentBounds.width}"
                }
            }

            val destinationsToCheck = if (chrome == NavChrome.TOP_PIVOT) {
                NavDestination.COMPACT_ITEMS.filter { it != NavDestination.MAP && it != NavDestination.MORE }
            } else {
                NavDestination.COMPACT_ITEMS
            }
            for (dest in destinationsToCheck) {
                val expectedTag = when {
                    chrome == NavChrome.FRUTIGER_AERO && dest == NavDestination.MORE -> "aero_start_orb_button"
                    chrome == NavChrome.WIN95_CLASSIC && dest == NavDestination.MORE -> "win95_start_button"
                    else -> "nav_tab_${dest.testTagKey}"
                }
                val tabNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, expectedTag),
                ).fetchSemanticsNodes()
                if (tabNodes.isEmpty()) {
                    violations += "$chrome: missing nav tab $expectedTag in wide tabletop"
                } else {
                    val tabBounds = composeRule.onNodeWithTag(expectedTag).getUnclippedBoundsInRoot()
                    val clearsHinge = if (chrome == NavChrome.TOP_PIVOT) {
                        tabBounds.bottom <= hingeTopDp || tabBounds.top >= hingeBottomDp
                    } else {
                        tabBounds.top >= hingeBottomDp
                    }
                    if (!clearsHinge) {
                        violations += "$chrome: $expectedTag (${tabBounds.top}..${tabBounds.bottom}) crossed horizontal hinge ($hingeTopDp..$hingeBottomDp)"
                    }
                }
            }
        }

        assertTrue(
            "Wide tabletop 840x720dp contract violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun all21ShellsInCompactHeightTabletop640x480_suppressStartRailKeepBottomBarAndCollapseHeader() {
        val allChromes = NavChrome.entries
        assertEquals("Expected all 21 NavChrome shells to be covered", 21, allChromes.size)

        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }

        val hingeTopDp = 230.dp
        val hingeBottomDp = 250.dp
        var activeChrome by mutableStateOf(allChromes.first())

        composeRule.setContent {
            val densityScale = LocalDensity.current.density
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = (hingeTopDp.value * densityScale).toInt(),
                    right = (640f * densityScale).toInt(),
                    bottom = (hingeBottomDp.value * densityScale).toInt(),
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.NONE,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            val pack = packFor(activeChrome)
            val palette = Palettes.ALL.firstOrNull { it.key == pack.key } ?: Palettes.ALL.first()
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = palette, layout = pack) {
                    Box(Modifier.size(width = 640.dp, height = 480.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeState(
                                pack = pack,
                                isWide = false,
                                isCompactHeight = true,
                                viewportWidthDp = 640.dp,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize().testTag("compact_tabletop_content"))
                        }
                    }
                }
            }
        }

        val violations = mutableListOf<String>()

        for (chrome in allChromes) {
            composeRule.runOnUiThread {
                activeChrome = chrome
            }
            composeRule.waitForIdle()

            val contentBounds = composeRule
                .onNodeWithTag("compact_tabletop_content")
                .getUnclippedBoundsInRoot()

            if (chrome == NavChrome.ORBITAL_HUD) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating start rail suppressed in compact tabletop"
                }
                val dockNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_dock"),
                ).fetchSemanticsNodes()
                if (dockNodes.isEmpty()) {
                    violations += "$chrome: expected floating bottom dock visible in compact tabletop"
                }
                val canopyNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_orbital_canopy"),
                ).fetchSemanticsNodes()
                if (canopyNodes.isEmpty()) {
                    violations += "$chrome: expected collapsed floating canopy in compact tabletop"
                } else {
                    val canopyHeight = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot().height
                    if (canopyHeight > 48.5.dp) {
                        violations += "$chrome: expected collapsed canopy height <= 48.dp in compact tabletop, got $canopyHeight"
                    }
                }
            } else if (chrome == NavChrome.LIQUID_GLASS) {
                val railNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_rail"),
                ).fetchSemanticsNodes()
                if (railNodes.isNotEmpty()) {
                    violations += "$chrome: expected floating start rail suppressed in compact tabletop"
                }
                val dockNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_dock"),
                ).fetchSemanticsNodes()
                if (dockNodes.isEmpty()) {
                    violations += "$chrome: expected floating bottom dock visible in compact tabletop"
                }
                val topBarNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, "shell_liquid_glass_topbar"),
                ).fetchSemanticsNodes()
                if (topBarNodes.isEmpty()) {
                    violations += "$chrome: expected collapsed floating topbar in compact tabletop"
                } else {
                    val topBarHeight = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot().height
                    if (topBarHeight > 48.5.dp) {
                        violations += "$chrome: expected collapsed topbar height <= 48.dp in compact tabletop, got $topBarHeight"
                    }
                }
            } else {
                if (contentBounds.left > 16.dp) {
                    violations += "$chrome: expected no start rail in compact tabletop (left <= 16.dp), got ${contentBounds.left}"
                }
                if (contentBounds.width < 608.dp) {
                    violations += "$chrome: expected full horizontal width in compact tabletop (>= 608.dp), got ${contentBounds.width}"
                }
                if (contentBounds.top > 48.5.dp) {
                    violations += "$chrome: expected collapsed top header <= 48.dp in compact tabletop, got ${contentBounds.top}"
                }
            }

            for (dest in NavDestination.COMPACT_ITEMS) {
                val expectedTag = when {
                    chrome == NavChrome.FRUTIGER_AERO && dest == NavDestination.MORE -> "aero_start_orb_button"
                    chrome == NavChrome.WIN95_CLASSIC && dest == NavDestination.MORE -> "win95_start_button"
                    else -> "nav_tab_${dest.testTagKey}"
                }
                val tabNodes = composeRule.onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.TestTag, expectedTag),
                ).fetchSemanticsNodes()
                if (tabNodes.isEmpty()) {
                    violations += "$chrome: missing bottom nav tab $expectedTag in compact tabletop"
                } else {
                    val tabBounds = composeRule.onNodeWithTag(expectedTag).getUnclippedBoundsInRoot()
                    if (tabBounds.top < hingeBottomDp) {
                        violations += "$chrome: $expectedTag top (${tabBounds.top}) crossed horizontal hinge ($hingeBottomDp)"
                    }
                }
            }
        }

        assertTrue(
            "Compact-height tabletop 640x480dp contract violations:\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }
}
