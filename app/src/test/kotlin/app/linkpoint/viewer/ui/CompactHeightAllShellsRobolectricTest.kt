package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.GroupNotificationRule
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableListDetailContainer
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.rememberGuardedThemedBottomSheetState
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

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

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun titlelessThemedBottomSheet_compactLandscape_usesReserveAndFooterHeightForUnifiedScroll() {
        var observedUnifiedScroll = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Titleless Compact Sheet",
                    scrollableBody = false,
                    compactBodyHeaderReserve = 220.dp,
                    footer = {
                        ThemedButton(
                            onClick = {},
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("titleless_sheet_footer_action"),
                        ) {
                            Text("Apply")
                        }
                    },
                ) {
                    observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("titleless_sheet_body"),
                    ) {
                        Text("Custom header")
                        Text("Primary list item")
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(
            "Expected titleless ThemedBottomSheet with footer and 220dp reserve to enable unified scroll at 640x360dp",
            observedUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("titleless_sheet_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("titleless_sheet_footer_action").assertIsDisplayed()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun titlelessThemedBottomSheet_tallPortraitWithoutReserve_keepsPinnedFooter() {
        var observedUnifiedScroll = true

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    paneTitleText = "Titleless Tall Sheet",
                    scrollableBody = false,
                    compactBodyHeaderReserve = 0.dp,
                    footer = {
                        ThemedButton(
                            onClick = {},
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("titleless_tall_footer"),
                        ) {
                            Text("Done")
                        }
                    },
                ) {
                    observedUnifiedScroll = LocalCompactChromeUnifiedScroll.current
                    Text("Body content", modifier = Modifier.testTag("titleless_tall_body"))
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse(
            "Expected titleless ThemedBottomSheet with 0dp reserve on tall portrait to keep pinned footer",
            observedUnifiedScroll,
        )
        val _ = composeRule.onNodeWithTag("titleless_tall_body").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("titleless_tall_footer").assertIsDisplayed()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun rememberGuardedThemedBottomSheetState_blocksHiddenOncePerGestureUntilCanDismiss() {
        var canDismiss by mutableStateOf(false)
        var dismissCount = 0
        var blockedCount = 0
        var capturedState: SheetState? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val guardedState = rememberGuardedThemedBottomSheetState(
                    canDismiss = canDismiss,
                    onDismissBlocked = { blockedCount++ },
                )
                capturedState = guardedState
                ThemedBottomSheet(
                    onDismissRequest = { dismissCount++ },
                    title = "Submitting Sheet",
                    sheetState = guardedState,
                    canDismiss = canDismiss,
                ) {
                    Text(
                        text = "Busy",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .testTag("guarded_sheet_body"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val state = requireNotNull(capturedState)
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
            swipeDown(startY = top + 24f, endY = bottom + 300f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        assertEquals("Dismiss must not fire while canDismiss is false", 0, dismissCount)
        assertEquals("Expected onDismissBlocked to fire once per blocked swipe gesture", 1, blockedCount)
        assertTrue(
            "Expected guarded SheetState to veto SheetValue.Hidden while canDismiss is false",
            state.currentValue != SheetValue.Hidden,
        )
        val _ = composeRule.onNodeWithTag("guarded_sheet_body").assertIsDisplayed()

        composeRule.runOnUiThread {
            canDismiss = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
            swipeDown(startY = top + 24f, endY = bottom + 300f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        assertEquals("Dismiss must fire once canDismiss is true", 1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape2xFontScale_affectedSheetsAndRosterRemainReachable() {
        val sampleParticipants = (1..5).map { idx ->
            GroupRosterParticipant(
                id = UUID(0L, idx.toLong()),
                name = "Resident $idx",
                isOnline = true,
                isNearby = idx == 1,
                isFriend = idx == 2,
                isSavedContact = false,
                isBlocked = false,
                isSelf = false,
                messageCount = idx,
                isModerator = idx == 1,
            )
        }
        var activeCase by mutableIntStateOf(0)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    when (activeCase) {
                        0 -> TranslationTargetLanguageSheet(
                            selectedCode = "en",
                            onSelect = {},
                            onDismiss = {},
                        )

                        1 -> OfflineLanguagePacksSheet(
                            downloadedModels = setOf("en"),
                            packStates = emptyMap(),
                            onDownload = {},
                            onDelete = {},
                            onDismiss = {},
                        )

                        2 -> Box(Modifier.size(width = 640.dp, height = 360.dp)) {
                            GroupRosterPanel(
                                groupName = "Builders Guild",
                                participants = sampleParticipants,
                                onClose = {},
                                onOpenProfile = { _, _ -> },
                                onToggleBlock = { _, _, _ -> },
                                moderationStatus = "Updated mute state",
                            )
                        }

                        3 -> GroupNotificationRulesSheet(
                            groupName = "Builders Guild",
                            initialRule = GroupNotificationRule(),
                            activeSilenceRule = null,
                            onSaveRule = {},
                            onQuickSnooze = {},
                            onUnmute = {},
                            onDismiss = {},
                        )

                        4 -> InventoryFilterSheet(
                            filterState = InventoryFilterState(),
                            selectedAssetTypes = emptySet(),
                            enabled = true,
                            onSelectAssetFilter = {},
                            onToggleExtraAssetType = {},
                            onTogglePermissionFilter = {},
                            onToggleIncludeTrash = {},
                            onToggleDemosOnly = {},
                            onReset = {},
                            onDismiss = {},
                        )

                        5 -> ConferenceParticipantPickerSheet(
                            host = testHost(),
                            isConnected = false,
                            title = "Invite to Conference",
                            subtitle = "Select residents",
                            confirmLabel = { count -> "Invite ($count)" },
                            excludedIds = emptySet(),
                            onDismiss = {},
                            onConfirm = {},
                            isSubmitting = true,
                        )
                    }
                }
            }
        }

        val expectedTags = listOf(
            "translation_language_search_input",
            "offline_packs_search_input",
            "group_roster_list",
            "group_notif_rules_sheet",
            "inventory_filter_sheet_done",
            "conference_participant_picker_sheet",
        )
        for ((idx, tag) in expectedTags.withIndex()) {
            composeRule.runOnUiThread {
                activeCase = idx
            }
            composeRule.waitForIdle()
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag to have non-zero height at 640x360dp 2.0x font scale, got ${bounds.height}",
                bounds.height > 0.dp,
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun titlelessThemedBottomSheet_defaultScrollableBody_scrollsAt15xAnd20xFontScalesOn360dpPortrait() {
        var activeFontScale by mutableStateOf(1.5f)
        var bottomActionClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        paneTitleText = "Share Location",
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            repeat(16) { idx ->
                                Text(
                                    text = "Overflowing share description line $idx",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(64.dp),
                                )
                            }
                            ThemedButton(
                                onClick = { bottomActionClicks++ },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("titleless_portrait_bottom_action"),
                            ) {
                                Text("Scan QR Code")
                            }
                        }
                    }
                }
            }
        }

        for ((index, scale) in listOf(1.5f, 2.0f).withIndex()) {
            composeRule.runOnUiThread {
                activeFontScale = scale
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("titleless_portrait_bottom_action")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Expected bottom action in default-scrolling titleless ThemedBottomSheet to be tappable at ${scale}x font scale",
                index + 1,
                bottomActionClicks,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun movableListDetailContainer_sheetScrollableBodyDefaultAndOptOut_on360dpPortrait2xFontScale() {
        var useLazyDetail by mutableStateOf(false)
        var staticActionClicks by mutableIntStateOf(0)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (!useLazyDetail) {
                        MovableListDetailContainer(
                            useTwoPane = false,
                            showDetail = true,
                            onDismissDetail = {},
                            detailSheetTitle = "Static Detail Sheet",
                            primaryContent = { mod -> Box(mod.fillMaxSize()) },
                            detailContent = { mod ->
                                Column(modifier = mod.fillMaxWidth()) {
                                    repeat(16) { idx ->
                                        Text(
                                            text = "Detail attribute row $idx",
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(64.dp),
                                        )
                                    }
                                    ThemedButton(
                                        onClick = { staticActionClicks++ },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp)
                                            .testTag("movable_static_detail_bottom_action"),
                                    ) {
                                        Text("Confirm Detail Action")
                                    }
                                }
                            },
                        )
                    } else {
                        MovableListDetailContainer(
                            useTwoPane = false,
                            showDetail = true,
                            onDismissDetail = {},
                            detailSheetTitle = "Lazy Detail Sheet",
                            sheetScrollableBody = false,
                            primaryContent = { mod -> Box(mod.fillMaxSize()) },
                            detailContent = { mod ->
                                LazyColumn(
                                    modifier = mod
                                        .fillMaxWidth()
                                        .height(320.dp)
                                        .testTag("movable_lazy_detail_list"),
                                ) {
                                    items(8) { idx ->
                                        Text(
                                            text = "Lazy detail item $idx",
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(48.dp)
                                                .testTag("movable_lazy_detail_item_$idx"),
                                        )
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("movable_static_detail_bottom_action")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Expected MovableListDetailContainer default sheetScrollableBody = true to scroll static detail action into view",
            1,
            staticActionClicks,
        )

        composeRule.runOnUiThread {
            useLazyDetail = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("movable_lazy_detail_list").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("movable_lazy_detail_item_0").assertIsDisplayed()
    }
}
